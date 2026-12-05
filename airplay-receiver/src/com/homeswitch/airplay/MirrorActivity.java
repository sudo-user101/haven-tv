package com.homeswitch.airplay;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Full-screen black stage; the mirrored picture is centred and letterboxed to its own shape.
 *
 * Most TV sets overscan (zoom HDMI by a few percent and hide the edges), which cuts off the edges of a
 * mirrored desktop. Like Apple TV's overscan setting, the picture is shrunk a little — 95% by default, the
 * standard TV safe area — and ▲ / ▼ on the remote make it larger / smaller while mirroring (remembered).
 */
public class MirrorActivity extends Activity implements SurfaceHolder.Callback, VideoRenderer.SizeListener {

    private static volatile MirrorActivity showing;

    static final int DEFAULT_SIZE = 95, MIN_SIZE = 80, MAX_SIZE = 100;
    private static final int HINT_SESSIONS = 3;

    private FrameLayout root;
    private SurfaceView video;
    private TextView hint;
    private SharedPreferences prefs;
    private int size;                  // percent of the screen the picture may use
    private int videoW, videoH;

    static void finishIfShowing() {
        final MirrorActivity a = showing;
        if (a != null) a.runOnUiThread(new Runnable() { @Override public void run() { a.finish(); } });
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        prefs = getSharedPreferences("mirror", MODE_PRIVATE);
        size = clamp(prefs.getInt("size", DEFAULT_SIZE));
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        video = new SurfaceView(this);
        video.getHolder().addCallback(this);
        root.addView(video, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        hint = new TextView(this);
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        hint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        int ph = dp(18), pv = dp(9);
        hint.setPadding(ph, pv, ph, pv);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(Color.argb(170, 28, 28, 30));
        pill.setCornerRadius(dp(20));
        hint.setBackground(pill);
        hint.setAlpha(0f);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hp.bottomMargin = dp(48);
        root.addView(hint, hp);
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int bt, int ol, int ot, int or, int ob) { applySize(); }
        });
        setContentView(root);
        root.setAlpha(0f);
        root.animate().alpha(1f).setDuration(350).start();
        showing = this;
        int sessions = prefs.getInt("sessions", 0);
        prefs.edit().putInt("sessions", sessions + 1).apply();
        if (sessions < HINT_SESSIONS) {
            root.postDelayed(new Runnable() { @Override public void run() { showHint(); } }, 1500);
        }
    }

    @Override protected void onDestroy() {
        if (showing == this) showing = null;
        super.onDestroy();
    }

    @Override public void surfaceCreated(SurfaceHolder h) { VideoRenderer.get().setSurface(h.getSurface(), this); }

    @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int ht) { }

    @Override public void surfaceDestroyed(SurfaceHolder h) { VideoRenderer.get().setSurface(null, null); }

    /** Fit the picture inside the chosen share of the screen, keeping its shape (portrait phones get side bars). */
    @Override public void onVideoSize(final int w, final int h) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                videoW = w;
                videoH = h;
                applySize();
            }
        });
    }

    private void applySize() {
        int sw = root.getWidth(), sh = root.getHeight();
        if (videoW <= 0 || videoH <= 0 || sw <= 0 || sh <= 0) return;
        float scale = Math.min(sw / (float) videoW, sh / (float) videoH) * size / 100f;
        int w = Math.round(videoW * scale), h = Math.round(videoH * scale);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) video.getLayoutParams();
        if (lp.width == w && lp.height == h) return;
        video.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
    }

    private void showHint() {
        hint.setText("Picture size " + size + "%   ·   ▲ larger   ▼ smaller");
        hint.animate().cancel();
        hint.animate().alpha(1f).setDuration(200).withEndAction(new Runnable() {
            @Override public void run() { hint.animate().alpha(0f).setStartDelay(2500).setDuration(600).start(); }
        }).setStartDelay(0).start();
    }

    /** Back ends the mirroring session; ▲ / ▼ resize the picture. */
    @Override public boolean onKeyDown(int keyCode, KeyEvent e) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BACK:
                ReceiverService.disconnectAll();
                finish();
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                int next = clamp(size + (keyCode == KeyEvent.KEYCODE_DPAD_UP ? 1 : -1));
                if (next != size) {
                    size = next;
                    prefs.edit().putInt("size", size).apply();
                    applySize();
                }
                showHint();
                return true;
            default:
                return super.onKeyDown(keyCode, e);
        }
    }

    private static int clamp(int s) { return Math.max(MIN_SIZE, Math.min(MAX_SIZE, s)); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
