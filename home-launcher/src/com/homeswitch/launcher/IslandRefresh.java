package com.homeswitch.launcher;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.Set;

/** Keep the caches warm while other apps are open without waking a sleeping TV. */
public class IslandRefresh extends BroadcastReceiver {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static void schedule(Context context) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        PendingIntent alarm = PendingIntent.getBroadcast(context, 0, new Intent(context, IslandRefresh.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        android.content.SharedPreferences prefs = AppPrefs.p(context);
        if (!prefs.getBoolean(IslandInfo.LOAD, false) && !prefs.getBoolean(IslandInfo.SPORTS, false)
                && !prefs.getBoolean(IslandInfo.EPISODES, false)) {
            alarms.cancel(alarm);
            return;
        }
        ZonedDateTime next = ZonedDateTime.now().withSecond(0).withNano(0);
        next = next.plusMinutes(30 - next.getMinute() % 30);
        try { alarms.setExact(AlarmManager.RTC, next.toInstant().toEpochMilli(), alarm); }
        catch (SecurityException ignored) { alarms.set(AlarmManager.RTC, next.toInstant().toEpochMilli(), alarm); }
    }

    @Override public void onReceive(Context context, Intent intent) {
        schedule(context);
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        if (!power.isInteractive() || Workers.lowPower()) return;
        final Context app = context.getApplicationContext();
        final String profile = AppPrefs.currentId(app);
        final PendingResult pending = goAsync();
        final Fetch fetch = new Fetch(app, profile, pending);
        MAIN.postDelayed(fetch.finish, 40_000);
        if (!AppPrefs.p(app).getBoolean(IslandInfo.EPISODES, false)) {
            fetch.run();
            return;
        }
        ForYouStore.submit(app, profile, false, new ForYouStore.Work() {
            @Override public void run(ForYou feed) {
                final Set<String> shows = ForYouStore.shows(feed, Feeds.get(app));
                MAIN.post(new Runnable() { @Override public void run() {
                    fetch.shows = shows;
                    fetch.run();
                } });
            }
        });
    }

    private static final class Fetch implements Runnable {
        final Context context;
        final String profile;
        final PendingResult pending;
        final IslandInfo info;
        Set<String> shows = Collections.emptySet();
        boolean finished;
        final Runnable finish = new Runnable() { @Override public void run() {
            if (finished) return;
            finished = true;
            MAIN.removeCallbacks(this);
            pending.finish();
        } };

        Fetch(Context context, String profile, PendingResult pending) {
            this.context = context;
            this.profile = profile;
            this.pending = pending;
            info = new IslandInfo(context, null, this);
        }

        @Override public void run() {
            if (finished) return;
            if (profile.equals(AppPrefs.currentId(context))) {
                info.prefetch(shows);
                if (info.pending()) return;
            }
            finish.run();
        }
    }
}
