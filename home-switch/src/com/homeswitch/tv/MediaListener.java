package com.homeswitch.tv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Notification access (granted once via ADB): lets Control Center read what's playing and
 * show the TV's notifications.
 */
public class MediaListener extends NotificationListenerService {
    private static volatile MediaListener live;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<MediaSession.Token, Session> sessions = new LinkedHashMap<>();
    private MediaSessionManager manager;
    private Session selected;
    private long pauseUntil;
    private boolean playing;
    private MediaMetadata publishedMetadata;
    private String mediaId;
    private int trackVersion;
    private Intent lastItem;

    private final Runnable pauseExpired = new Runnable() {
        @Override public void run() { publishPlaying(); }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener activeSessions =
            new MediaSessionManager.OnActiveSessionsChangedListener() {
                @Override public void onActiveSessionsChanged(List<MediaController> controllers) {
                    setSessions(controllers);
                }
            };

    private final class Session extends MediaController.Callback {
        final MediaController controller;
        Session(MediaController controller) { this.controller = controller; }
        @Override public void onPlaybackStateChanged(PlaybackState state) { publishPlaying(); }
        @Override public void onMetadataChanged(MediaMetadata metadata) { publishPlaying(); }
        @Override public void onSessionDestroyed() {
            Session removed = sessions.remove(controller.getSessionToken());
            if (removed != null) removed.controller.unregisterCallback(removed);
            publishPlaying();
        }
    }

    @Override public void onListenerConnected() {
        live = this;
        manager = getSystemService(MediaSessionManager.class);
        ComponentName listener = new ComponentName(this, MediaListener.class);
        try {
            manager.addOnActiveSessionsChangedListener(activeSessions, listener, handler);
            setSessions(manager.getActiveSessions(listener));
        } catch (SecurityException e) {
            android.util.Log.d("HomeSwitch", "Could not observe active media sessions", e);
        }
    }

    @Override public void onListenerDisconnected() {
        if (live == this) live = null;
        if (manager != null) manager.removeOnActiveSessionsChangedListener(activeSessions);
        setSessions(null);
    }

    @Override public void onDestroy() {
        onListenerDisconnected();
        super.onDestroy();
    }

    static void syncIsland(Context context) {
        MediaListener listener = live;
        Intent state = listener == null ? null : listener.lastItem;
        if (state != null && listener.pauseUntil > 0 && listener.pauseUntil <= SystemClock.elapsedRealtime())
            state = null;
        IslandReceiver.send(context, state == null ? IslandReceiver.item("nowplaying", "end")
                : new Intent(state).putExtra("state", "start"));
    }

    private void setSessions(List<MediaController> controllers) {
        Map<MediaSession.Token, Session> previous = new LinkedHashMap<>(sessions);
        sessions.clear();
        if (controllers != null) for (MediaController controller : controllers) {
            // The launcher owns the home-screen video and its previews.
            if ("com.homeswitch.launcher".equals(controller.getPackageName())) continue;
            MediaSession.Token token = controller.getSessionToken();
            Session session = previous.remove(token);
            if (session == null) {
                session = new Session(controller);
                controller.registerCallback(session, handler);
            }
            sessions.put(token, session);
        }
        for (Session session : previous.values()) session.controller.unregisterCallback(session);
        publishPlaying();
    }

    private static int state(Session session) {
        PlaybackState state = session.controller.getPlaybackState();
        return state == null ? PlaybackState.STATE_NONE : state.getState();
    }

    private void publishPlaying() {
        Session next = null;
        for (Session session : sessions.values()) {
            if (state(session) == PlaybackState.STATE_PLAYING) {
                next = session;
                if (next == selected) break;
                // Keep the first playing session unless the selected one is still playing.
                if (selected == null || state(selected) != PlaybackState.STATE_PLAYING) break;
            }
        }
        if (next == null && selected != null && sessions.containsValue(selected)
                && state(selected) == PlaybackState.STATE_PAUSED) next = selected;
        long now = SystemClock.elapsedRealtime();
        boolean isPlaying = next != null && state(next) == PlaybackState.STATE_PLAYING;
        handler.removeCallbacks(pauseExpired);
        if (isPlaying || next == null) pauseUntil = 0;
        else {
            if (pauseUntil == 0) pauseUntil = now + 120_000;
            if (now >= pauseUntil) next = null;
            else handler.postDelayed(pauseExpired, pauseUntil - now);
        }
        Session previous = selected;
        selected = next;
        if (next == null) {
            if (lastItem != null) IslandReceiver.send(this, IslandReceiver.item("nowplaying", "end"));
            lastItem = null;
            publishedMetadata = null;
            mediaId = null;
            pauseUntil = 0;
            return;
        }
        MediaMetadata metadata = next.controller.getMetadata();
        if (next == previous && playing == isPlaying && metadata == publishedMetadata) return;
        Intent item = IslandReceiver.item("nowplaying", next == previous ? "update" : "start")
                .putExtra("playing", isPlaying).putExtra("pauseUntil", pauseUntil);
        if (next == previous && metadata == publishedMetadata && lastItem != null) {
            item.putExtra("title", lastItem.getStringExtra("title"))
                    .putExtra("track", trackVersion)
                    .putExtra("artist", lastItem.getStringExtra("artist"))
                    .putExtra("art", lastItem.getByteArrayExtra("art"));
        } else {
            MediaDescription description = metadata == null ? null : metadata.getDescription();
            CharSequence title = description == null ? null : description.getTitle();
            CharSequence artist = metadata == null ? null : metadata.getText(MediaMetadata.METADATA_KEY_ARTIST);
            if (artist == null && description != null) artist = description.getSubtitle();
            String id = description == null ? null : description.getMediaId();
            if (next != previous || !java.util.Objects.equals(mediaId, id)) trackVersion++;
            mediaId = id;
            item.putExtra("track", trackVersion)
                    .putExtra("title", displayText(title, "Now Playing"))
                    .putExtra("artist", displayText(artist, null))
                    .putExtra("art", artwork(description == null ? null : description.getIconBitmap()));
        }
        playing = isPlaying;
        publishedMetadata = metadata;
        lastItem = item;
        IslandReceiver.send(this, item);
    }

    private static String displayText(CharSequence text, String fallback) {
        return text == null || text.length() == 0 ? fallback
                : text.subSequence(0, Math.min(200, text.length())).toString();
    }

    private static byte[] artwork(Bitmap bitmap) {
        if (bitmap == null) return null;
        int width = bitmap.getWidth(), height = bitmap.getHeight();
        float scale = Math.min(1f, 96f / Math.max(width, height));
        Bitmap small = Bitmap.createScaledBitmap(bitmap, Math.max(1, Math.round(width * scale)),
                Math.max(1, Math.round(height * scale)), true);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean encoded = small.compress(Bitmap.CompressFormat.PNG, 100, bytes);
        if (small != bitmap) small.recycle();
        return encoded && bytes.size() <= 40 * 1024 ? bytes.toByteArray() : null;
    }

    private String lastKey = "";

    /** A new notification: hand it to the home screen, which shows it inside the clock pill. */
    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            android.app.Notification n = sbn.getNotification();
            if (n == null || sbn.getPackageName().equals(getPackageName()) || sbn.isOngoing()) return;
            if ((n.flags & android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return;
            android.os.Bundle x = n.extras;
            if (x == null || x.containsKey(android.app.Notification.EXTRA_MEDIA_SESSION)) return;
            CharSequence t = x.getCharSequence(android.app.Notification.EXTRA_TITLE), b = x.getCharSequence(android.app.Notification.EXTRA_TEXT);
            if (t == null || t.toString().trim().isEmpty()) return;
            String key = sbn.getKey() + "|" + t + "|" + b;
            if (key.equals(lastKey)) return;                // the same notification updated again
            lastKey = key;
            Notices.toPill(this, sbn.getPackageName(), t.toString(), b == null ? null : b.toString());
        } catch (Exception e) { android.util.Log.d("HomeSwitch", "Could not show media notification (" + e.getClass().getSimpleName() + ")"); }
    }

    /** Current notifications, newest first; empty when access isn't granted. */
    static StatusBarNotification[] active() {
        MediaListener l = live;
        if (l == null) return new StatusBarNotification[0];
        try {
            StatusBarNotification[] a = l.getActiveNotifications();
            if (a == null) return new StatusBarNotification[0];
            java.util.Arrays.sort(a, new java.util.Comparator<StatusBarNotification>() {
                @Override public int compare(StatusBarNotification x, StatusBarNotification y) { return Long.compare(y.getPostTime(), x.getPostTime()); }
            });
            return a;
        } catch (Exception e) {
            return new StatusBarNotification[0];
        }
    }
}
