package com.homeswitch.launcher;

import android.graphics.Color;
import android.os.Handler;
import android.os.SystemClock;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class ArtistScreenSaver {
    private static final long IDLE_MS = 30 * 60_000L, CLIP_MS = 60_000L;
    private static final String EMBED = "https://www.youtube.com/embed/";
    private final FrameLayout root;
    private final Handler main;
    private final TrendingClient youtube;
    private ShelfItem song;
    private long pausedAt;
    private boolean requested;
    private WebView player;
    private List<String> clips = Collections.emptyList();
    private int clip;
    private final Runnable next = new Runnable() {
        @Override public void run() { playNext(); }
    };

    ArtistScreenSaver(FrameLayout root, Handler main, TrendingClient youtube) {
        this.root = root;
        this.main = main;
        this.youtube = youtube;
    }

    void update(final ShelfItem item) {
        long now = SystemClock.elapsedRealtime();
        if (song != item) {
            reset();
            song = item;
            pausedAt = now;
            root.setKeepScreenOn(true);
        }
        if (requested || now - pausedAt < IDLE_MS) return;
        final String artist = item.channelName;
        if (artist == null || artist.trim().isEmpty()) {
            requested = true;
            root.setKeepScreenOn(false);
            return;
        }
        requested = true;
        final long requestPause = pausedAt;
        Workers.IO.execute(new Runnable() {
            @Override public void run() {
                final List<String> ids = findClips(youtube.searchPage(artist + " interview behind the scenes"), artist,
                        item.youtubeId);
                main.post(new Runnable() { @Override public void run() {
                    if (song != item || pausedAt != requestPause || !requested) return;
                    if (ids.isEmpty() || !root.hasWindowFocus()) {
                        root.setKeepScreenOn(false);
                        return;
                    }
                    clips = ids;
                    clip = 0;
                    playNext();
                } });
            }
        });
    }

    private static List<String> findClips(String page, String artist, String current) {
        List<String> ids = new ArrayList<>();
        if (page == null) return ids;
        Set<String> seen = new HashSet<>();
        for (AreaFinder.Video video : AreaFinder.parse(page, 36)) {
            if (!MusicRules.videoId(video.id) || video.id.equals(current) || video.ageRestricted
                    || YouTubeTileRules.artistMoment(video.title, video.duration, artist,
                        video.verified || video.artist, false, true, true) == null
                    || !seen.add(video.id)) continue;
            ids.add(video.id);
        }
        Collections.shuffle(ids);
        return ids;
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private void playNext() {
        if (player == null) {
            player = new WebView(root.getContext());
            player.setBackgroundColor(Color.BLACK);
            player.setFocusable(false);
            player.setKeepScreenOn(true);
            player.getSettings().setJavaScriptEnabled(true);
            player.getSettings().setMediaPlaybackRequiresUserGesture(false);
            player.getSettings().setAllowFileAccess(false);
            player.getSettings().setAllowContentAccess(false);
            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(player, false);
            player.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return request.isForMainFrame();
                }

                @Override public void onPageFinished(WebView view, String url) {
                    if (view != player || !url.startsWith(EMBED)) return;
                    view.evaluateJavascript("(function(){function mute(){document.querySelectorAll('video,audio')"
                            + ".forEach(function(media){media.muted=true;media.volume=0;});}"
                            + "mute();setInterval(mute,500);})()", null);
                }
            });
            root.addView(player, new FrameLayout.LayoutParams(-1, -1));
            player.bringToFront();
        }
        player.loadUrl(EMBED + clips.get(clip) + "?autoplay=1&mute=1&controls=0&disablekb=1&playsinline=1",
                Collections.singletonMap("Referer", "https://bedroom-tv.local/"));
        clip = (clip + 1) % clips.size();
        main.postDelayed(next, CLIP_MS);
    }

    boolean reset() {
        if (song != null) root.setKeepScreenOn(false);
        song = null;
        requested = false;
        clips = Collections.emptyList();
        main.removeCallbacks(next);
        if (player == null) return false;
        WebView closing = player;
        player = null;
        root.removeView(closing);
        closing.stopLoading();
        closing.destroy();
        return true;
    }
}
