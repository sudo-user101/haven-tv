package com.homeswitch.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.io.File;
import java.util.Calendar;
import java.util.Map;

final class ModePrefs {
    static final String CHANGED = "com.homeswitch.launcher.MODE_CHANGED";
    static final String CONTROL = "com.homeswitch.permission.CONTROL";

    private ModePrefs() { }

    private static SharedPreferences prefs(Context c, String profile) {
        return c.getSharedPreferences("viewing_modes_" + profile, Context.MODE_PRIVATE);
    }

    static ViewingModes get(Context c, String profile) {
        SharedPreferences prefs = prefs(c, profile);
        Map<String, ?> values = prefs.getAll();
        ViewingModes modes = ViewingModes.load(values);
        if (values.isEmpty()) save(prefs, modes);
        return modes;
    }

    private static void save(SharedPreferences prefs, ViewingModes modes) {
        save(prefs, modes, 0);
    }

    private static void save(SharedPreferences prefs, ViewingModes modes, long switchedAt) {
        SharedPreferences.Editor edit = prefs.edit();
        if (switchedAt > 0 && !ViewingModes.DEFAULT.equals(modes.active.id))
            edit.putLong(modes.active.id + ".visitStart", switchedAt);
        for (Map.Entry<String, Object> entry : modes.save().entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Integer) edit.putInt(entry.getKey(), (Integer) value);
            else edit.putString(entry.getKey(), (String) value);
        }
        edit.apply();
    }

    static void remove(Context c, String profile) {
        for (ViewingModes.Mode mode : get(c, profile).modes) {
            File dir = posters(c, profile, mode.id);
            File[] files = dir.listFiles();
            if (files != null) for (File file : files) file.delete();
            dir.delete();
        }
        prefs(c, profile).edit().clear().apply();
    }

    static synchronized ModeTastes tastes(Context c, String profile, String mode) {
        SharedPreferences prefs = prefs(c, profile);
        ModeTastes tastes = ModeTastes.load(prefs.getString(mode + ".tastes", null));
        return tastes;
    }

    static DayPart mood(Context c, String profile, String mode, ModeTastes tastes, long now) {
        if (ViewingModes.DEFAULT.equals(mode)) return DayPart.NEUTRAL;
        return mood(c, profile, mode, tastes, now, Calendar.getInstance());
    }

    enum ListeningMode {
        AUTO("Auto"), DISCOVER("Discover"), CHILL("Chill"), PARTY("Party");
        final String label;
        ListeningMode(String label) { this.label = label; }
    }

    static ListeningMode listeningMode(Context c, String profile, String mode) {
        String saved = prefs(c, profile).getString(mode + ".listeningMode", "");
        for (ListeningMode option : ListeningMode.values()) if (option.name().equals(saved)) return option;
        return curatedGuestMode(c, profile, mode) ? ListeningMode.DISCOVER : ListeningMode.AUTO;
    }

    static boolean curatedGuestMode(Context c, String profile, String mode) {
        ViewingModes.Mode viewing = get(c, profile).find(mode);
        return viewing != null && !ViewingModes.DEFAULT.equals(mode) && viewing.name != null
                && prefs(c, profile).getBoolean(mode + ".friendModeMigration", false);
    }

    static void listeningMode(Context c, String profile, String mode, ListeningMode selection) {
        android.content.SharedPreferences preferences = prefs(c, profile);
        if (selection == listeningMode(c, profile, mode)
                && preferences.contains(mode + ".listeningModeSince")) return;
        preferences.edit().putString(mode + ".listeningMode", selection.name())
                .putLong(mode + ".listeningModeSince", System.currentTimeMillis()).apply();
    }

    static MusicSequence.Channel channel(Context c, String profile, String mode) {
        String saved = prefs(c, profile).getString(mode + ".musicChannel", "");
        for (MusicSequence.Channel option : MusicSequence.Channel.values()) if (option.name().equals(saved)) return option;
        return MusicSequence.Channel.DEFAULT;
    }

    static void channel(Context c, String profile, String mode, MusicSequence.Channel channel) {
        prefs(c, profile).edit().putString(mode + ".musicChannel", channel.name()).apply();
    }

    static MusicSequence.Window musicWindow(Context c, String profile, String mode, long now) {
        ListeningMode selection = listeningMode(c, profile, mode);
        if (selection == ListeningMode.PARTY)
            return MusicSequence.partyWindow(now, prefs(c, profile).getLong(mode + ".listeningModeSince", 0));
        if (selection != ListeningMode.AUTO)
            return new MusicSequence.Window(MusicSequence.day(now), MusicSequence.Target.valueOf(selection.name()));
        boolean windDown = musicMood(c, profile, mode, tastes(c, profile, mode), now) == DayPart.WIND_DOWN;
        return MusicSequence.window(now, true, windDown);
    }

    static DayPart musicMood(Context c, String profile, String mode, ModeTastes tastes, long now) {
        return mood(c, profile, mode, tastes, now,
                Calendar.getInstance(java.util.TimeZone.getTimeZone(MusicSequence.ZONE.getId())));
    }

    private static DayPart mood(Context c, String profile, String mode, ModeTastes tastes, long now, Calendar today) {
        today.setTimeInMillis(now);
        int minute = minute(today);
        if (tastes.livesWithMe || tastes.leavesAt < 0) return DayPart.clock(today.get(Calendar.DAY_OF_WEEK), minute);
        long switchedAt = prefs(c, profile).getLong(mode + ".visitStart", 0);
        Calendar start = (Calendar) today.clone();
        start.setTimeInMillis(switchedAt);
        if (switchedAt > 0 && switchedAt <= now) {
            int startMinute = minute(start);
            boolean wraps = tastes.leavesAt < 360 && startMinute >= 18 * 60;
            if (sameDate(start, today))
                return wraps ? DayPart.visit(minute - DayPart.MINUTES_PER_DAY,
                        startMinute - DayPart.MINUTES_PER_DAY, tastes.leavesAt)
                        : DayPart.visit(minute, startMinute, tastes.leavesAt);
            Calendar yesterday = (Calendar) today.clone();
            yesterday.add(Calendar.DATE, -1);
            if (sameDate(start, yesterday)) {
                if (wraps) return DayPart.visit(minute, startMinute - DayPart.MINUTES_PER_DAY, tastes.leavesAt);
                if (minute < 360) return DayPart.NEUTRAL;
            }
        }
        return DayPart.visit(minute, DayPart.UNKNOWN_START, tastes.leavesAt);
    }

    private static int minute(Calendar date) {
        return date.get(Calendar.HOUR_OF_DAY) * 60 + date.get(Calendar.MINUTE);
    }

    private static boolean sameDate(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    static File posters(Context c, String profile, String mode) {
        return new File(c.getFilesDir(), "mode-posters/" + profile + "/" + mode);
    }

    static boolean saveTastes(Context c, String profile, String mode, ModeTastes tastes) {
        boolean known = false;
        for (AppPrefs.Profile candidate : AppPrefs.profiles(c)) if (profile.equals(candidate.id)) known = true;
        if (!known || get(c, profile).find(mode) == null) return false;
        prefs(c, profile).edit().putString(mode + ".tastes", tastes.save()).apply();
        if (profile.equals(AppPrefs.currentId(c)) && mode.equals(get(c, profile).active.id))
            activeChanged(c, profile, get(c, profile).active);
        return true;
    }

    static void switchTo(Context c, String profile, String id) {
        if (AppPrefs.currentId(c).equals(profile)) select(c, profile, id);
    }

    static void select(Context c, String profile, String id) {
        ViewingModes before = get(c, profile);
        ViewingModes after = before.select(id);
        boolean current = AppPrefs.currentId(c).equals(profile);
        if (after != before) {
            save(prefs(c, profile), after, System.currentTimeMillis());
            if (current) activeChanged(c, profile, after.active);
        }
    }

    static void add(Context c, String profile, String name, int color) {
        ViewingModes before = get(c, profile);
        update(c, profile, before, before.add(name, color));
    }

    static ModeTastes videoTastes(Context c, String profile, String mode) {
        ModeTastes result = tastes(c, profile, mode);
        if (!ViewingModes.COUPLE.equals(mode)) return result;
        result.interests.addAll(tastes(c, profile, ViewingModes.DEFAULT).interests);
        String partner = couplePartner(c, profile);
        if (!partner.isEmpty()) result.interests.addAll(tastes(c, profile, partner).interests);
        return result;
    }

    static String couplePartner(Context c, String profile) {
        ViewingModes modes = get(c, profile);
        String saved = tastes(c, profile, ViewingModes.COUPLE).couplePartner;
        if (saved == null) return modes.find(ViewingModes.WIFE) == null ? "" : ViewingModes.WIFE;
        return ViewingModes.DEFAULT.equals(saved) || ViewingModes.COUPLE.equals(saved) || modes.find(saved) == null
                ? "" : saved;
    }

    static void profileChanged(Context c, String profile) {
        activeChanged(c, profile, get(c, profile).active);
    }

    private static void activeChanged(Context c, String profile, ViewingModes.Mode mode) {
        ModeEffects.onChanged(c, profile, mode);
        notifyHome(c);
    }

    static void rename(Context c, String profile, String id, String name) {
        ViewingModes before = get(c, profile);
        update(c, profile, before, before.rename(id, name));
    }

    static void recolor(Context c, String profile, String id, int color) {
        ViewingModes before = get(c, profile);
        update(c, profile, before, before.recolor(id, color));
    }

    private static void update(Context c, String profile, ViewingModes before, ViewingModes after) {
        if (after == before) return;
        save(prefs(c, profile), after);
        if (profile.equals(AppPrefs.currentId(c))) notifyHome(c);
    }

    private static void notifyHome(Context c) {
        c.sendBroadcast(new Intent(CHANGED).setPackage(c.getPackageName()), CONTROL);
    }
}
