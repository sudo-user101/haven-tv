package com.homeswitch.tv;

import com.homeswitch.motion.Motion;
import com.homeswitch.motion.Spring;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;


import java.util.List;

/**
 * Apple TV-style Control Center: a frosted panel that slides in from the right with the
 * time, what's playing (with controls), volume, and quick tiles. Back closes it.
 */
public class ControlCenterActivity extends Activity {

    private View veil;
    private LinearLayout panel;
    private boolean closing;

    private MediaController media;
    private ImageView npArt;
    private TextView npTitle, npSub;
    private RoundButton playPause;
    private View nowPlayingCard;
    private AudioManager audio;
    private View volFill;
    private LinearLayout volTrack;
    private TextView volText;

    private final MediaController.Callback mediaCb = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState s) { updateNowPlaying(); }
        @Override public void onMetadataChanged(MediaMetadata m) { updateNowPlaying(); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        FrameLayout root = new FrameLayout(this);

        veil = new View(this);
        veil.forceHasOverlappingRendering(false);
        veil.setBackgroundColor(Color.argb(70, 0, 0, 0));
        veil.setAlpha(0f);
        root.addView(veil, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(16), dp(18), dp(18));
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(236, 44, 44, 50), Color.argb(240, 26, 26, 30)});
        glass.setCornerRadius(dp(24));
        glass.setStroke(Math.max(1, dp(1)), Color.argb(45, 255, 255, 255));
        panel.setBackground(glass);
        panel.setElevation(dp(30));
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(dp(290), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        pl.setMargins(0, dp(26), dp(28), 0);
        root.addView(panel, pl);

        buildHeader();
        buildProfiles();
        buildNowPlaying();
        // Refresh the profile list and retrieve the current profile's modes when the cache is empty.
        sendBroadcast(profileRequest().addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
                "com.homeswitch.permission.CONTROL");
        buildVolume();
        buildTiles();
        buildNotifications();      // below the Wi-Fi / AirPlay controls


        setContentView(root);

        panel.setPivotX(dp(290));
        panel.setPivotY(0);
        panel.setAlpha(0f);
        Motion.transform(panel, dp(16), -dp(32), .96f, Spring.SHEET, true);
        Motion.transform(panel, 0, 0, 1, Spring.SHEET, false);
        int fade = Motion.reduced(this) ? Motion.REDUCED : 300;
        Motion.fade(panel, 1, fade, null);
        Motion.fadeDirect(veil, 1, fade, null);

        connectMedia();
        updateNowPlaying();
        updateVolume();
        (media != null && playPause != null ? playPause : firstTile).requestFocus();
    }

    private boolean appOpened;

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        OverlaySignal.close(this, getIntent(), "cc", appOpened);
        setIntent(intent);
        appOpened = false;
    }

    @Override public void finish() {
        if (!isFinishing()) OverlaySignal.close(this, getIntent(), "cc", appOpened);
        super.finish();
    }

    @Override protected void onDestroy() {
        if (isFinishing()) OverlaySignal.close(this, getIntent(), "cc", appOpened);
        if (media != null) media.unregisterCallback(mediaCb);
        super.onDestroy();
    }

    private void close() {
        if (closing) return;
        closing = true;
        int fade = Motion.reduced(this) ? Motion.REDUCED : Spring.SHEET;
        Motion.transform(panel, dp(16), -dp(32), .96f, Spring.SHEET, false);
        Motion.fadeDirect(veil, 0, fade, null);
        Motion.fade(panel, 0, fade, new Runnable() {
            @Override public void run() { finish(); overridePendingTransition(0, 0); }
        });
    }

    private final Motion.Input remote = new Motion.Input();

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        View previous = getCurrentFocus();
        remote.key(event, previous);
        boolean handled = super.dispatchKeyEvent(event);
        remote.afterDirection(event, previous, getCurrentFocus());
        return handled;
    }

    @Override public void onBackPressed() { close(); }

    @Override protected void onPause() {
        remote.clear();
        super.onPause();
        if (!closing) { closing = true; finish(); overridePendingTransition(0, 0); }
    }

    // ---- header --------------------------------------------------------------------------

    private void buildHeader() {
        // Time and date on the left, who's watching on the right.
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout clock = new LinearLayout(this);
        clock.setOrientation(LinearLayout.VERTICAL);
        TextClock time = new TextClock(this);
        time.setFormat12Hour("h:mm");
        time.setFormat24Hour("HH:mm");
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        time.setTextColor(Color.WHITE);
        time.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clock.addView(time);
        TextClock date = new TextClock(this);
        date.setFormat12Hour("EEEE, d MMMM");
        date.setFormat24Hour("EEEE, d MMMM");
        date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        date.setTextColor(Color.argb(160, 255, 255, 255));
        date.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        clock.addView(date);
        top.addView(clock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout me = new LinearLayout(this);
        me.setOrientation(LinearLayout.VERTICAL);
        me.setGravity(Gravity.CENTER_HORIZONTAL);
        meAvatar = new ImageView(this);
        me.addView(meAvatar, new LinearLayout.LayoutParams(dp(40), dp(40)));
        meName = label("", 11, Color.argb(200, 255, 255, 255), true);
        meName.setPadding(0, dp(4), 0, 0);
        me.addView(meName);
        top.addView(me);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.bottomMargin = dp(12);
        panel.addView(top, tl);
        showMe();
    }

    private ImageView meAvatar;
    private TextView meName;

    /** The profiles the launcher shared with us: {id, name, colour}. */
    private java.util.List<String[]> profiles() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(getSharedPreferences("profiles", MODE_PRIVATE).getString("list", "[]"));
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                out.add(new String[]{o.getString("id"), o.getString("name"), String.valueOf(o.getInt("color"))});
            }
        } catch (Exception e) { android.util.Log.d("HomeSwitch", "Could not read synced profiles (" + e.getClass().getSimpleName() + ")"); }
        if (out.isEmpty()) out.add(new String[]{"p1", "Viewer", String.valueOf(0xFF0A84FF)});
        return out;
    }

    private String currentProfile() { return getSharedPreferences("profiles", MODE_PRIVATE).getString("current", "p1"); }

    private void showMe() {
        for (String[] pr : profiles()) {
            if (pr[0].equals(currentProfile())) {
                meAvatar.setImageDrawable(new Avatar(pr[1], Integer.parseInt(pr[2])));
                meName.setText(pr[1]);
                return;
            }
        }
        String[] first = profiles().get(0);
        meAvatar.setImageDrawable(new Avatar(first[1], Integer.parseInt(first[2])));
        meName.setText(first[1]);
    }

    /** Everyone's avatars in a row (select one to switch), plus "+" to add someone. */
    private void buildProfiles() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        final TextView caption = label("", 11, Color.argb(170, 255, 255, 255), true);
        for (final String[] pr : profiles()) {
            final FrameLayout b = new FrameLayout(this);
            b.setFocusable(true);
            final ImageView av = new ImageView(this);
            av.setImageDrawable(new Avatar(pr[1], Integer.parseInt(pr[2])));
            b.addView(av, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
            final GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(Color.TRANSPARENT);
            ring.setStroke(dp(2), pr[0].equals(currentProfile()) ? Color.WHITE : Color.TRANSPARENT);
            b.setForeground(ring);
            b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean has) {
                    Motion.focus(v, has ? 1.15f : 1f, 0, remote.settle(v), false);
                    if (has) caption.setText(pr[0].equals(currentProfile()) ? pr[1] + " · watching now" : "Switch to " + pr[1]);
                }
            });
            b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                if (pr[0].equals(currentProfile())) return;
                sendBroadcast(profileRequest().putExtra("switch", pr[0]), "com.homeswitch.permission.CONTROL");
                getSharedPreferences("profiles", MODE_PRIVATE).edit().putString("current", pr[0]).apply();
                showMe();
                caption.setText("Welcome, " + pr[1]);
                panel.postDelayed(new Runnable() { @Override public void run() { close(); } }, 700);
            } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(44), dp(44));
            if (row.getChildCount() > 0) lp.leftMargin = dp(8);
            row.addView(b, lp);
        }
        // "+": add a profile in Settings
        FrameLayout add = new FrameLayout(this);
        add.setFocusable(true);
        final GradientDrawable addBg = new GradientDrawable();
        addBg.setShape(GradientDrawable.OVAL);
        addBg.setColor(Color.argb(34, 255, 255, 255));
        add.setBackground(addBg);
        TextView plus = label("+", 20, Color.WHITE, false);
        plus.setGravity(Gravity.CENTER);
        add.addView(plus, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        add.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                addBg.setColor(has ? Color.argb(245, 255, 255, 255) : Color.argb(34, 255, 255, 255));
                ((TextView) ((FrameLayout) v).getChildAt(0)).setTextColor(has ? Color.BLACK : Color.WHITE);
                if (has) caption.setText("Add a profile");
            }
        });
        add.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            launch(new Intent(Intent.ACTION_MAIN).setClassName("com.homeswitch.launcher", "com.homeswitch.launcher.SettingsActivity").putExtra("page", "profiles"));
        } });
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(dp(36), dp(36));
        al.leftMargin = dp(12);
        row.addView(add, al);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        panel.addView(row, rl);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cl.topMargin = dp(4);
        cl.bottomMargin = dp(12);
        caption.setText("Profiles");
        panel.addView(caption, cl);
    }

    private static Intent profileRequest() {
        return new Intent("com.homeswitch.launcher.PROFILE")
                .setClassName("com.homeswitch.launcher", "com.homeswitch.launcher.ProfileReceiver");
    }

    // ---- now playing ---------------------------------------------------------------------

    private void buildNowPlaying() {
        LinearLayout card = card();
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        npArt = new ImageView(this);
        npArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable artBg = new GradientDrawable();
        artBg.setCornerRadius(dp(9));
        artBg.setColor(Color.argb(40, 255, 255, 255));
        npArt.setBackground(artBg);
        npArt.setClipToOutline(true);
        top.addView(npArt, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, 0, 0);
        npTitle = label("Not Playing", 13, Color.WHITE, true);
        npTitle.setMaxLines(1);
        npTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        npSub = label("", 11, Color.argb(150, 255, 255, 255), false);
        npSub.setMaxLines(1);
        npSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(npTitle);
        texts.addView(npSub);
        top.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(top);

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(10), 0, 0);
        controls.setClipChildren(false);
        RoundButton prev = new RoundButton(Glyph.PREV, 34);
        playPause = new RoundButton(Glyph.PLAY, 40);
        RoundButton next = new RoundButton(Glyph.NEXT, 34);
        prev.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (media != null) media.getTransportControls().skipToPrevious(); } });
        next.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (media != null) media.getTransportControls().skipToNext(); } });
        playPause.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            if (media == null) return;
            PlaybackState s = media.getPlaybackState();
            if (s != null && s.getState() == PlaybackState.STATE_PLAYING) media.getTransportControls().pause();
            else media.getTransportControls().play();
        } });
        controls.addView(prev);
        LinearLayout.LayoutParams mid = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mid.setMargins(dp(18), 0, dp(18), 0);
        controls.addView(playPause, mid);
        controls.addView(next);
        card.addView(controls);
        nowPlayingCard = card;
        addCard(card);
    }

    private void connectMedia() {
        try {
            MediaSessionManager msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> list = msm.getActiveSessions(new ComponentName(this, MediaListener.class));
            for (MediaController c : list) {
                PlaybackState s = c.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) { media = c; break; }
            }
            if (media == null && !list.isEmpty()) media = list.get(0);
            if (media != null) media.registerCallback(mediaCb);
        } catch (SecurityException e) {
            media = null; // listener access not granted yet
        }
    }

    private void updateNowPlaying() {
        nowPlayingCard.setVisibility(media == null ? View.GONE : View.VISIBLE);
        if (media == null) {
            npTitle.setText("Not Playing");
            npSub.setText("");
            npArt.setImageDrawable(new Glyph(Glyph.PLAY, null).tint(Color.argb(90, 255, 255, 255)));
            playPause.setGlyph(Glyph.PLAY);
            return;
        }
        MediaMetadata m = media.getMetadata();
        String title = null, sub = null;
        Bitmap art = null;
        if (m != null) {
            title = first(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE), m.getString(MediaMetadata.METADATA_KEY_TITLE));
            sub = first(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE), m.getString(MediaMetadata.METADATA_KEY_ARTIST));
            art = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        }
        String app = media.getPackageName();
        try { app = getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(app, 0)).toString(); } catch (Exception e) { android.util.Log.d("HomeSwitch", "Could not load media app label (" + e.getClass().getSimpleName() + ")"); }
        npTitle.setText(title != null ? title : app);
        npSub.setText(sub != null ? sub + "  ·  " + app : app);
        if (art != null) npArt.setImageBitmap(art);
        else {
            try { npArt.setImageDrawable(getPackageManager().getApplicationIcon(media.getPackageName())); } catch (Exception e) { android.util.Log.d("HomeSwitch", "Could not load media app icon (" + e.getClass().getSimpleName() + ")"); }
        }
        PlaybackState s = media.getPlaybackState();
        playPause.setGlyph(s != null && s.getState() == PlaybackState.STATE_PLAYING ? Glyph.PAUSE : Glyph.PLAY);
    }

    private static String first(String a, String b) { return a != null && !a.isEmpty() ? a : (b != null && !b.isEmpty() ? b : null); }

    // ---- volume --------------------------------------------------------------------------

    private void buildVolume() {
        final LinearLayout card = card();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setFocusable(true);
        ImageView spk = new ImageView(this);
        spk.setImageDrawable(new Glyph(Glyph.SPEAKER, null));
        card.addView(spk, new LinearLayout.LayoutParams(dp(18), dp(18)));
        volTrack = new LinearLayout(this);
        GradientDrawable track = new GradientDrawable();
        track.setCornerRadius(dp(5));
        track.setColor(Color.argb(55, 255, 255, 255));
        volTrack.setBackground(track);
        volFill = new View(this);
        GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(dp(5));
        fill.setColor(Color.WHITE);
        volFill.setBackground(fill);
        volTrack.addView(volFill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, dp(6), 1f);
        tl.setMargins(dp(10), 0, dp(10), 0);
        card.addView(volTrack, tl);
        volText = label("", 11, Color.argb(170, 255, 255, 255), true);
        volText.setMinWidth(dp(30));
        volText.setGravity(Gravity.END);
        card.addView(volText);
        card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) { focusLook(card, has, 1.03f); }
        });
        card.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int k, KeyEvent e) {
                if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            k == KeyEvent.KEYCODE_DPAD_RIGHT ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
                    updateVolume();
                    return true;
                }
                if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0);
                    updateVolume();
                    return true;
                }
                return false;
            }
        });
        addCard(card);
    }

    private void updateVolume() {
        final int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        final int cur = audio.isStreamMute(AudioManager.STREAM_MUSIC) ? 0 : audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        volText.setText(cur == 0 ? "Mute" : String.valueOf(cur * 100 / max));
        volTrack.post(new Runnable() { @Override public void run() {
            ViewGroup.LayoutParams lp = volFill.getLayoutParams();
            lp.width = Math.round(volTrack.getWidth() * cur / (float) max);
            volFill.setLayoutParams(lp);
        } });
    }

    // ---- tiles ---------------------------------------------------------------------------

    private View firstTile;

    private void buildTiles() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        tileCaption = label("", 12, Color.argb(200, 255, 255, 255), true);
        tileCaption.setGravity(Gravity.CENTER);
        firstTile = tile(row, Glyph.MOON, "Sleep", new Runnable() { @Override public void run() {
            showSleepChoices();
        } });
        tile(row, Glyph.AIRPLAY, "Screen Mirroring", new Runnable() { @Override public void run() {
            launch(new Intent(Intent.ACTION_MAIN).setClassName("com.homeswitch.launcher", "com.homeswitch.launcher.SettingsActivity"));
        } });
        tile(row, Glyph.WIFI, "Wi-Fi · " + wifiName(), new Runnable() { @Override public void run() { launch(new Intent(Settings.ACTION_WIFI_SETTINGS)); } });
        tile(row, Glyph.SETTINGS, "Settings", new Runnable() { @Override public void run() {
            launch(new Intent(Intent.ACTION_MAIN).setClassName("com.homeswitch.launcher", "com.homeswitch.launcher.SettingsActivity"));
        } });
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rl.topMargin = dp(2);
        panel.addView(row, rl);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cl.topMargin = dp(10);
        panel.addView(tileCaption, cl);
    }

    private void showSleepChoices() {
        final int[] minutes = {0, 15, 30, 60, 90, 0};
        final String[] choices = {"Sleep now", "15 min", "30 min", "60 min", "90 min", "Cancel timer"};
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(16), dp(8), dp(16), dp(12));
        final android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle("Sleep").setView(row).create();
        int count = IslandReceiver.remaining(this) > 0 ? choices.length : choices.length - 1;
        for (int i = 0; i < count; i++) {
            final int choice = i;
            android.widget.Button button = new android.widget.Button(this);
            button.setText(choices[i]);
            button.setAllCaps(false);
            button.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    IslandReceiver.setSleep(ControlCenterActivity.this, minutes[choice]);
                    dialog.dismiss();
                    if (choice == 0) HomeKeyService.sleep();
                    close();
                }
            });
            row.addView(button);
        }
        dialog.show();
        dialog.getWindow().setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row.getChildAt(1).requestFocus();
    }

    private TextView tileCaption;

    /** A round icon button, like tvOS: white when focused; its name shows under the row. */
    private View tile(LinearLayout row, int glyph, final String title, final Runnable action) {
        final FrameLayout t = new FrameLayout(this);
        t.setFocusable(true);
        final GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.argb(34, 255, 255, 255));
        t.setBackground(bg);
        final ImageView ic = new ImageView(this);
        final Glyph g = new Glyph(glyph, null);
        ic.setImageDrawable(g);
        t.addView(ic, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                bg.setColor(has ? Color.argb(245, 255, 255, 255) : Color.argb(34, 255, 255, 255));
                g.tint(has ? Color.BLACK : Color.WHITE);
                ic.invalidate();
                if (has) tileCaption.setText(title);
                v.setTranslationZ(has && !Motion.reduced(ControlCenterActivity.this) && !remote.fast() ? dp(8) : 0);
                Motion.focus(v, has ? 1.12f : 1f, 0, remote.settle(v), false);
            }
        });
        t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { action.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        if (row.getChildCount() > 0) lp.leftMargin = dp(18);
        row.addView(t, lp);
        return t;
    }

    private String wifiName() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo wi = wm.getConnectionInfo();
            if (wi == null || wi.getNetworkId() == -1) return "Not Connected";
            String s = wi.getSSID();
            return s == null || s.contains("unknown") ? "Connected" : s.replace("\"", "");
        } catch (Exception e) {
            return "";
        }
    }

    private void launch(Intent i) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            appOpened = true;
        } catch (Exception e) {
            android.util.Log.d("HomeSwitch", "Could not open Control Center shortcut (" + e.getClass().getSimpleName() + ")");
        }
        closing = true;
        finish();
        overridePendingTransition(0, 0);
    }

    // ---- small parts ---------------------------------------------------------------------

    // ---- notifications -------------------------------------------------------------------

    /**
     * Bedroom TV's own notices (artwork updates, Apex server alerts) and the TV's Android
     * notifications, newest first. Hidden when there's nothing to say.
     */
    private void buildNotifications() {
        List<Notices.Item> items = Notices.all(this);
        if (items.isEmpty()) return;
        LinearLayout card = card();
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(6), dp(8), dp(6), dp(6));
        TextView head = label("Notifications", 11, Color.argb(140, 255, 255, 255), true);
        head.setPadding(dp(8), 0, 0, dp(4));
        card.addView(head);
        int shown = Math.min(3, items.size());
        for (int i = 0; i < shown; i++) card.addView(noticeRow(items.get(i)));
        if (items.size() > shown) {
            TextView more = label("+" + (items.size() - shown) + " more", 11, Color.argb(110, 255, 255, 255), false);
            more.setPadding(dp(8), dp(2), 0, 0);
            card.addView(more);
        }
        addCard(card);
    }

    private View noticeRow(final Notices.Item it) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(6), dp(8), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(Color.TRANSPARENT);
        row.setBackground(bg);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(it.icon);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        row.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, 0, 0);
        TextView t = label(it.title, 12, Color.WHITE, true);
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        if (it.text != null && !it.text.isEmpty()) {
            TextView s = label(it.text, 11, Color.argb(150, 255, 255, 255), false);
            s.setMaxLines(2);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(s);
        }
        if (it.progress >= 0) {
            ProgressLine pl = new ProgressLine(it.progress / 100f, it.color);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
            lp.topMargin = dp(5);
            texts.addView(pl, lp);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView when = label(it.when, 10, Color.argb(110, 255, 255, 255), false);
        when.setPadding(dp(6), 0, 0, 0);
        row.addView(when);
        row.setFocusable(it.open != null);
        row.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                ((GradientDrawable) v.getBackground()).setColor(has ? Color.argb(60, 255, 255, 255) : Color.TRANSPARENT);
                Motion.focus(v, has ? 1.03f : 1f, 0, remote.settle(v), false);
            }
        });
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { it.open.run(); } catch (Exception e) { android.util.Log.d("HomeSwitch", "Could not open notice (" + e.getClass().getSimpleName() + ")"); }
                close();
            }
        });
        return row;
    }

    /** Thin progress line for notices like "Updating artwork". */
    private final class ProgressLine extends View {
        private final float frac; private final int color;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        ProgressLine(float frac, int color) { super(ControlCenterActivity.this); this.frac = frac; this.color = color; }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float h = getHeight(), w = getWidth();
            p.setColor(Color.argb(45, 255, 255, 255));
            c.drawRoundRect(0, 0, w, h, h / 2, h / 2, p);
            p.setColor(color);
            c.drawRoundRect(0, 0, Math.max(h, w * frac), h, h / 2, h / 2, p);
        }
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(Color.argb(30, 255, 255, 255));
        c.setBackground(bg);
        c.setClipChildren(false);
        return c;
    }

    private void addCard(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        panel.addView(v, lp);
    }

    private void focusLook(View v, boolean has, float scale) {
        GradientDrawable bg = (GradientDrawable) v.getBackground();
        bg.setColor(has ? Color.argb(70, 255, 255, 255) : Color.argb(30, 255, 255, 255));
        Motion.focus(v, has ? scale : 1f, 0, remote.settle(v), false);
    }

    /** A round, focusable media button: white when focused, like tvOS. */
    private final class RoundButton extends FrameLayout {
        private final Glyph glyph;
        private final ImageView icon;
        private int type;

        RoundButton(int type, int sizeDp) {
            super(ControlCenterActivity.this);
            this.type = type;
            setFocusable(true);
            final GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(Color.argb(30, 255, 255, 255));
            setBackground(bg);
            setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
            glyph = new Glyph(type, null);
            icon = new ImageView(ControlCenterActivity.this);
            icon.setImageDrawable(glyph);
            addView(icon, new LayoutParams(dp(sizeDp * 0.42f), dp(sizeDp * 0.42f), Gravity.CENTER));
            setOnFocusChangeListener(new OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean has) {
                    bg.setColor(has ? Color.argb(245, 255, 255, 255) : Color.argb(30, 255, 255, 255));
                    glyph.tint(has ? Color.BLACK : Color.WHITE);
                    icon.invalidate();
                    Motion.focus(v, has ? 1.12f : 1f, 0, remote.settle(v), false);
                }
            });
        }

        void setGlyph(int t) {
            if (t == type) return;
            type = t;
            Glyph g = new Glyph(t, null).tint(hasFocus() ? Color.BLACK : Color.WHITE);
            icon.setImageDrawable(g);
        }
    }

    private TextView label(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return t;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
