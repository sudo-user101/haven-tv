package com.homeswitch.airplay;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.VideoView;

import java.util.Collections;

public final class DirectMediaActivity extends Activity {
    private static volatile DirectMediaActivity showing;
    private VideoView player;
    private static volatile boolean prepared;
    private static volatile double duration, position, rate;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        player = new VideoView(this);
        root.addView(player, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        setContentView(root);
        showing = this;
        open(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        open(intent);
    }

    private void open(Intent intent) {
        player.stopPlayback();
        prepared = false;
        duration = position = rate = 0;
        String url = intent.getStringExtra("url");
        if (url == null) { finish(); return; }
        final double start = intent.getDoubleExtra("start", 0);
        player.setOnPreparedListener(new android.media.MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(android.media.MediaPlayer media) {
                prepared = true;
                duration = Math.max(0, player.getDuration()) / 1000.0;
                if (start > 0 && duration > 0) player.seekTo((int) (start * duration * 1000));
                player.start();
                refreshTimeline();
            }
        });
        player.setOnCompletionListener(new android.media.MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(android.media.MediaPlayer media) { finish(); }
        });
        player.setOnErrorListener(new android.media.MediaPlayer.OnErrorListener() {
            @Override public boolean onError(android.media.MediaPlayer media, int what, int extra) {
                android.util.Log.w(AirPlayServer.TAG, "Direct media decoder error " + what + "/" + extra);
                finish();
                return true;
            }
        });
        player.setVideoURI(Uri.parse(url), Collections.singletonMap("android-allow-cross-domain-redirect", "0"));
    }

    private final Runnable timeline = new Runnable() {
        @Override public void run() { refreshTimeline(); }
    };

    private void refreshTimeline() {
        player.removeCallbacks(timeline);
        if (!prepared || showing != this) return;
        position = Math.max(0, player.getCurrentPosition()) / 1000.0;
        rate = player.isPlaying() ? 1 : 0;
        player.postDelayed(timeline, 250);
    }

    static void stop() {
        DirectMediaActivity current = showing;
        if (current != null) current.runOnUiThread(new Runnable() {
            @Override public void run() { current.finish(); }
        });
    }

    static void seek(double seconds) {
        DirectMediaActivity current = showing;
        if (current != null) current.runOnUiThread(new Runnable() {
            @Override public void run() {
                if (prepared && showing == current)
                    current.player.seekTo((int) Math.min(Integer.MAX_VALUE, seconds * 1000));
            }
        });
    }

    static void play(boolean play) {
        DirectMediaActivity current = showing;
        if (current != null) current.runOnUiThread(new Runnable() {
            @Override public void run() {
                if (!prepared || showing != current) return;
                if (play) current.player.start();
                else current.player.pause();
                current.refreshTimeline();
            }
        });
    }

    static boolean active() { return showing != null; }
    static boolean ready() { return prepared; }
    static double duration() { return duration; }
    static double position() { return position; }
    static double rate() { return rate; }

    @Override protected void onDestroy() {
        player.removeCallbacks(timeline);
        player.stopPlayback();
        if (showing == this) {
            showing = null;
            prepared = false;
        }
        super.onDestroy();
    }
}
