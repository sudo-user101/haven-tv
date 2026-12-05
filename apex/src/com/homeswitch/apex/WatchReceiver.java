package com.homeswitch.apex;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Every 15 minutes (and after boot): run the server checks, keep storage healthy, and show a
 * small top-right notice when something you watch goes down or comes back.
 */
public class WatchReceiver extends BroadcastReceiver {
    static final String ACTION = "com.homeswitch.apex.WATCH";
    static volatile boolean appInFront;

    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 0,
                new Intent(ACTION).setClass(c, WatchReceiver.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 2 * 60_000,
                AlarmManager.INTERVAL_FIFTEEN_MINUTES, pi);
    }

    @Override public void onReceive(final Context c, Intent i) {
        final Context app = c.getApplicationContext();
        final boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(i.getAction());
        final boolean updated = Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction());
        if (boot || updated) schedule(app);
        else if (!ACTION.equals(i.getAction())) return;
        PerformanceService.start(app);
        if (updated) return;
        final PendingResult pr = goAsync();
        // Android 11 treats a background broadcast held for ~60 s as not responding. Release it
        // after at most 50 s; slow server checks simply carry on in this thread.
        final java.util.concurrent.atomic.AtomicBoolean released = new java.util.concurrent.atomic.AtomicBoolean();
        final Runnable release = new Runnable() { @Override public void run() { if (released.compareAndSet(false, true)) pr.finish(); } };
        new Handler(Looper.getMainLooper()).postDelayed(release, 50_000);
        new Thread(new Runnable() {
            @Override public void run() {
                long holdUntil = 0;
                try {
                    AdbShell sh = AdbShell.get(app);
                    RemoteButtons.sync(app, sh);
                    if (boot) return;
                    if (appInFront) return;                     // the app refreshes itself while open
                    List<Watch.Check[]> changed = Watch.get(app).runAll(sh);
                    if (!changed.isEmpty() && alertsOn(app)) {
                        Watch.Check[] first = changed.get(0);
                        notice(app, first[1], changed.size() - 1);
                        holdUntil = SystemClock.uptimeMillis() + 9_000;
                    }
                } catch (Throwable t) {
                    android.util.Log.w("Apex", "watch failed", t);
                } finally {
                    long wait = holdUntil - SystemClock.uptimeMillis();
                    if (wait > 0) try { Thread.sleep(wait); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    release.run();
                }
            }
        }, "apex-watch").start();
    }

    static boolean alertsOn(Context c) { return Storage.prefs(c).getBoolean("alerts", true); }
    static void setAlerts(Context c, boolean on) { Storage.prefs(c).edit().putBoolean("alerts", on).apply(); }

    /** A compact frosted notice, top-right like Control Center, gone after 8 seconds. */
    static void notice(final Context c, final Watch.Check now, final int more) {
        if (!Settings.canDrawOverlays(c)) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                try {
                    final WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
                    float d = c.getResources().getDisplayMetrics().density;
                    LinearLayout box = new LinearLayout(c);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding((int) (20 * d), (int) (14 * d), (int) (22 * d), (int) (14 * d));
                    GradientDrawable bg = new GradientDrawable();
                    bg.setCornerRadius(18 * d);
                    bg.setColor(Color.argb(235, 30, 30, 34));
                    bg.setStroke(Math.max(1, (int) d), Color.argb(50, 255, 255, 255));
                    box.setBackground(bg);
                    boolean down = now.state == Watch.DOWN;
                    TextView t = new TextView(c);
                    t.setText((down ? "●  " : "●  ") + now.name + (down ? " is down" : " is back"));
                    t.setTextColor(Color.WHITE);
                    t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                    t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                    android.text.SpannableString sp = new android.text.SpannableString(t.getText());
                    sp.setSpan(new android.text.style.ForegroundColorSpan(down ? Ui.RED : Ui.GREEN), 0, 1, 0);
                    t.setText(sp);
                    box.addView(t);
                    TextView s = new TextView(c);
                    s.setText((now.value == null ? "" : now.value) + (more > 0 ? "  ·  +" + more + " more in Apex" : ""));
                    s.setTextColor(Color.argb(170, 255, 255, 255));
                    s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    s.setPadding((int) (22 * d), (int) (3 * d), 0, 0);
                    box.addView(s);
                    WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                            PixelFormat.TRANSLUCENT);
                    lp.gravity = Gravity.TOP | Gravity.END;
                    lp.x = (int) (36 * d);
                    lp.y = (int) (30 * d);
                    final View v = box;
                    v.setAlpha(0f);
                    v.setTranslationY(-12 * d);
                    wm.addView(v, lp);
                    v.animate().alpha(1f).translationY(0).setDuration(350).start();
                    v.postDelayed(new Runnable() {
                        @Override public void run() {
                            v.animate().alpha(0f).setDuration(400).withEndAction(new Runnable() {
                                @Override public void run() { try { wm.removeView(v); } catch (Exception e) { android.util.Log.d("Apex", "Could not remove alert view", e); } }
                            }).start();
                        }
                    }, 8_000);
                } catch (Exception e) { android.util.Log.d("Apex", "Could not display alert view", e); }
            }
        });
    }
}
