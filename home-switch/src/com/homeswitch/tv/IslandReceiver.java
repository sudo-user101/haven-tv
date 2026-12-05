package com.homeswitch.tv;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;

/** Publishes Home Switch state and receives the sleep alarm. */
public final class IslandReceiver extends BroadcastReceiver {
    private static final String CONTROL = "com.homeswitch.permission.CONTROL";
    private static final String SYNC = "com.homeswitch.ISLAND_SYNC";
    private static final String SLEEP = "com.homeswitch.tv.SLEEP_ALARM";

    static Intent item(String id, String state) {
        return new Intent("com.homeswitch.launcher.ISLAND").setPackage("com.homeswitch.launcher")
                .putExtra("id", id).putExtra("state", state);
    }

    static void send(Context context, Intent item) {
        context.sendBroadcast(item, CONTROL);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("sleep", Context.MODE_PRIVATE);
    }

    private static int boot(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    static long remaining(Context context) {
        SharedPreferences prefs = prefs(context);
        if (prefs.getInt("boot", -2) != boot(context)) return 0;
        return Math.max(0, prefs.getLong("deadline", 0) - SystemClock.elapsedRealtime());
    }

    private static PendingIntent alarm(Context context) {
        return PendingIntent.getBroadcast(context, 0, new Intent(context, IslandReceiver.class).setAction(SLEEP),
                PendingIntent.FLAG_IMMUTABLE);
    }

    static void setSleep(Context context, int minutes) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (minutes > 0) {
            long deadline = SystemClock.elapsedRealtime() + minutes * 60_000L;
            prefs(context).edit().putInt("boot", boot(context)).putLong("deadline", deadline)
                    .putLong("totalMs", minutes * 60_000L).apply();
            manager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, alarm(context));
        } else {
            manager.cancel(alarm(context));
            prefs(context).edit().clear().apply();
        }
        publishSleep(context);
    }

    private static void publishSleep(Context context) {
        long remaining = remaining(context);
        send(context, remaining == 0 ? item("sleep", "end") : item("sleep", "start")
                .putExtra("endTime", System.currentTimeMillis() + remaining)
                .putExtra("endElapsed", prefs(context).getLong("deadline", 0))
                .putExtra("totalMs", prefs(context).getLong("totalMs", remaining)));
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (com.homeswitch.apps.AppsPress.REQUEST.equals(intent.getAction())) {
            HomeKeyService.requestApps(intent);
        } else if (SYNC.equals(intent.getAction())) {
            MediaListener.syncIsland(context);
            publishSleep(context);
        } else if (SLEEP.equals(intent.getAction())) {
            SharedPreferences prefs = prefs(context);
            if (prefs.getInt("boot", -2) != boot(context) || !prefs.contains("deadline") || remaining(context) > 0) return;
            setSleep(context, 0);
            final PendingResult pending = goAsync();
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override public void run() {
                    try { HomeKeyService.sleep(); }
                    finally { pending.finish(); }
                }
            }, 450);
        }
    }
}
