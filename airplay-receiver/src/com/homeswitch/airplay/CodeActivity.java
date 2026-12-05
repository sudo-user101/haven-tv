package com.homeswitch.airplay;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Require Code: the 4-digit code a sender must type, shown full screen until pairing ends (or 2 minutes). */
public class CodeActivity extends Activity {

    private static volatile CodeActivity showing;
    private TextView digits;

    static void show(Context c, String code) {
        Intent i = new Intent(c, CodeActivity.class).putExtra("code", code)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        c.startActivity(i);
    }

    static void hide() {
        final CodeActivity a = showing;
        if (a != null) a.runOnUiThread(new Runnable() { @Override public void run() { a.finish(); } });
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setBackgroundColor(Color.rgb(12, 12, 14));
        TextView title = text("AirPlay Code", 30, Color.WHITE, "sans-serif-medium");
        digits = text("", 96, Color.WHITE, "sans-serif-light");
        digits.setLetterSpacing(0.35f);
        TextView sub = text("Enter this code on your iPhone, iPad or Mac.", 20, Color.argb(150, 255, 255, 255), "sans-serif");
        col.addView(title);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-2, -2);
        dp.topMargin = dp(28);
        dp.bottomMargin = dp(28);
        col.addView(digits, dp);
        col.addView(sub);
        setContentView(col);
        col.setAlpha(0f);
        col.animate().alpha(1f).setDuration(300).start();
        setCode(getIntent());
        showing = this;
        root = col;
        restartTimeout();
    }

    private View root;
    private final Runnable timeout = new Runnable() { @Override public void run() { finish(); } };

    /** Each code gets the full entry time (a replacement code used to inherit the first one's timer). */
    private void restartTimeout() {
        if (root == null) return;
        root.removeCallbacks(timeout);
        root.postDelayed(timeout, AirPlayServer.CODE_ENTRY_TIMEOUT_MS);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setCode(i);                      // a new code replaces the old one (e.g. after a wrong attempt)
        restartTimeout();
    }

    private void setCode(Intent i) {
        String c = i.getStringExtra("code");
        digits.setText(c == null ? "" : c);
    }

    @Override protected void onDestroy() {
        if (root != null) root.removeCallbacks(timeout);
        if (showing == this) {
            showing = null;
            IslandReceiver.code(this, false);
        }
        super.onDestroy();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent e) {
        if (keyCode == KeyEvent.KEYCODE_BACK) { finish(); return true; }
        return super.onKeyDown(keyCode, e);
    }

    private TextView text(String s, int sp, int color, String face) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(face, Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
