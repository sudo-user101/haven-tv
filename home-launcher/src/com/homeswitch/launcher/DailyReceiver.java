package com.homeswitch.launcher;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.util.Calendar;

/**
 * Every night at 12:00 AM: fresh video links for the streaming lists (trailers, YouTube
 * top 15, SABC top 10), so the home screen never feels repetitive. Also re-arms itself at boot.
 */
public class DailyReceiver extends BroadcastReceiver {

    static final String ACTION = "com.homeswitch.launcher.DAILY";

    @Override public void onReceive(final Context c, Intent i) {
        schedule(c);                                       // always arm the next midnight first
        if (!ACTION.equals(i.getAction())) {
            IslandRefresh.schedule(c);
            return;
        }
        final PendingResult done = goAsync();
        // A background broadcast must finish within ~60 s or Android 11 treats it as not responding (and may
        // kill the process). The refresh can take minutes, so release the broadcast after 50 s at most and let
        // the refresh carry on: the launcher is the home app, so its process stays alive.
        final java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean();
        final Runnable release = new Runnable() { @Override public void run() { if (finished.compareAndSet(false, true)) done.finish(); } };
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(release, 50_000);
        Workers.bulk(new Runnable() { @Override public void run() {
            try {
                Feeds.get(c).dailyRefresh();
            } catch (Throwable t) {
                Log.w(TrendingClient.TAG, "daily refresh failed: " + t);
            } finally {
                release.run();
            }
        } });
    }

    /** Arms the alarm for the next local midnight (replacing any earlier one). */
    static void schedule(Context c) {
        try {
            Calendar next = Calendar.getInstance();
            next.add(Calendar.DAY_OF_YEAR, 1);
            next.set(Calendar.HOUR_OF_DAY, 0);
            next.set(Calendar.MINUTE, 0);
            next.set(Calendar.SECOND, 0);
            next.set(Calendar.MILLISECOND, 0);
            PendingIntent pi = PendingIntent.getBroadcast(c, 1,
                    new Intent(c, DailyReceiver.class).setAction(ACTION), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pi);
        } catch (Throwable t) {
            Log.w(TrendingClient.TAG, "could not schedule daily refresh: " + t);
        }
    }
}
