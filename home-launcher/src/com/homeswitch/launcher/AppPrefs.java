package com.homeswitch.launcher;

import com.homeswitch.ui.Avatar;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The user's choices, shared with the other two apps.
 *
 * Profiles: each person gets their own dock order, hidden apps and tile backgrounds. The first
 * profile keeps the original settings file, so nothing is lost when profiles are introduced.
 * TV name, AirPlay and Control Center options are shared by everyone.
 */
final class AppPrefs {

    static final String SETTINGS_TILE = "settings";
    static final List<String> DEFAULT_DOCK = Arrays.asList("com.google.android.youtube.tv", "com.plexapp.android",
            "tv.sabcplus.vod", "com.mitv.tvhome.mitvplus", SETTINGS_TILE);
    /** Hidden by default: Android's own Settings (our Settings app replaces it). */
    static final Set<String> DEFAULT_HIDDEN = new HashSet<>(Arrays.asList("com.android.tv.settings"));

    /** Avatar colours, Apple-like. */
    static final int[] COLORS = {0xFF0A84FF, 0xFFFF9F0A, 0xFF30D158, 0xFFBF5AF2, 0xFFFF375F, 0xFF64D2FF, 0xFFFFD60A};

    static final String FIRST_PROFILE = "p1";
    static final String FIRST_NAME = "Viewer";

    private AppPrefs() { }

    /** Shared settings (TV name, AirPlay, Control Center, profile list). */
    private static SharedPreferences g(Context c) { return c.getSharedPreferences("apps", Context.MODE_PRIVATE); }

    static synchronized long musicSalt(Context c) {
        SharedPreferences prefs = g(c);
        if (!prefs.contains("musicSalt"))
            prefs.edit().putLong("musicSalt", new java.security.SecureRandom().nextLong()).apply();
        return prefs.getLong("musicSalt", 0);
    }

    /** The current profile's own settings. */
    static SharedPreferences p(Context c) { return p(c, currentId(c)); }

    static SharedPreferences p(Context c, String id) {
        return id.equals(FIRST_PROFILE) ? g(c) : c.getSharedPreferences("apps_" + id, Context.MODE_PRIVATE);
    }

    enum MusicLyrics { CLEAN, ALLOW, PREFER, EXPLICIT_ONLY }

    static boolean preferExplicitUpload(String profile, MusicSequence.Channel channel, MusicLyrics choice) {
        return FIRST_PROFILE.equals(profile) && channel == MusicSequence.Channel.HIP_HOP && choice == MusicLyrics.PREFER;
    }

    static MusicLyrics musicLyrics(Context c, String profile) {
        String saved = p(c, profile).getString("musicLyrics", "");
        for (MusicLyrics choice : MusicLyrics.values()) if (choice.name().equals(saved)) return choice;
        return FIRST_PROFILE.equals(profile) ? MusicLyrics.PREFER : MusicLyrics.CLEAN;
    }

    static void musicLyrics(Context c, String profile, String value) {
        p(c, profile).edit().putString("musicLyrics", value).apply();
    }

    // ---- profiles ------------------------------------------------------------------------

    static final class Profile {
        final String id, name;
        final int color;
        Profile(String id, String name, int color) { this.id = id; this.name = name; this.color = color; }
    }

    private static String profileJson;
    private static List<Profile> profileCache;

    static synchronized List<Profile> profiles(Context c) {
        String json = g(c).getString("profiles", "[]");
        if (json.equals(profileJson) && profileCache != null) return new ArrayList<>(profileCache);
        List<Profile> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Profile(o.getString("id"), o.getString("name"), o.getInt("color")));
            }
        } catch (Exception e) { android.util.Log.d("HomeLauncher", "Could not read saved profiles (" + e.getClass().getSimpleName() + ")"); }
        if (out.isEmpty()) out.add(new Profile(FIRST_PROFILE, FIRST_NAME, COLORS[0]));
        profileJson = json;
        profileCache = out;
        return new ArrayList<>(out);
    }

    static synchronized void saveProfiles(Context c, List<Profile> list) {
        JSONArray a = new JSONArray();
        try {
            for (Profile p : list) a.put(new JSONObject().put("id", p.id).put("name", p.name).put("color", p.color));
        } catch (Exception e) { android.util.Log.d("HomeLauncher", "Could not encode profiles for storage (" + e.getClass().getSimpleName() + ")"); }
        profileJson = a.toString();
        profileCache = new ArrayList<>(list);
        g(c).edit().putString("profiles", profileJson).apply();
    }

    static String currentId(Context c) { return g(c).getString("currentProfile", FIRST_PROFILE); }

    static Profile current(Context c) {
        String id = currentId(c);
        List<Profile> list = profiles(c);
        for (Profile p : list) if (p.id.equals(id)) return p;
        return list.get(0);
    }

    static void switchTo(Context c, String id) {
        boolean known = false;
        for (Profile p : profiles(c)) if (p.id.equals(id)) known = true;
        if (!known || id.equals(currentId(c))) { syncProfiles(c); return; }
        g(c).edit().putString("currentProfile", id).putInt("switches", g(c).getInt("switches", 0) + 1).apply();
        ModePrefs.profileChanged(c, id);
        syncProfiles(c);
    }

    static Profile addProfile(Context c, String name) {
        List<Profile> list = profiles(c);
        int n = 1;
        for (Profile p : list) {
            try { n = Math.max(n, Integer.parseInt(p.id.substring(1)) + 1); } catch (Exception e) { android.util.Log.d("HomeLauncher", "Could not parse profile ID (" + e.getClass().getSimpleName() + ")"); }
        }
        Profile p = new Profile("p" + n, name, COLORS[list.size() % COLORS.length]);
        list.add(p);
        saveProfiles(c, list);
        syncProfiles(c);
        return p;
    }

    static void renameProfile(Context c, String id, String name) {
        List<Profile> list = profiles(c), out = new ArrayList<>();
        for (Profile p : list) out.add(p.id.equals(id) ? new Profile(p.id, name, p.color) : p);
        saveProfiles(c, out);
        syncProfiles(c);
    }

    static boolean removeProfile(Context c, String id) {
        List<Profile> list = profiles(c);
        if (list.size() <= 1) return false;
        List<Profile> out = new ArrayList<>();
        for (Profile p : list) if (!p.id.equals(id)) out.add(p);
        saveProfiles(c, out);
        ModePrefs.remove(c, id);
        WatchlistStore.deleteProfile(c, id);
        if (!id.equals(FIRST_PROFILE)) c.getSharedPreferences("apps_" + id, Context.MODE_PRIVATE).edit().clear().apply();
        MetadataPrefs.trimAsync(c);
        if (id.equals(currentId(c))) switchTo(c, out.get(0).id); else syncProfiles(c);
        return true;
    }

    /** Tells Home Switch (Control Center) who's here and who else can switch in. */
    static void syncProfiles(Context c) {
        PillSyncReceiver.publish(c);
        JSONArray a = new JSONArray();
        try {
            for (Profile p : profiles(c)) a.put(new JSONObject().put("id", p.id).put("name", p.name).put("color", p.color));
        } catch (Exception e) { android.util.Log.d("HomeLauncher", "Could not encode profiles for sync (" + e.getClass().getSimpleName() + ")"); }
        String profile = currentId(c);
        Intent sync = new Intent("com.homeswitch.tv.PROFILES")
                .setClassName("com.homeswitch.tv", "com.homeswitch.tv.ConfigReceiver")
                .putExtra("profiles", a.toString()).putExtra("current", profile);
        c.sendBroadcast(sync, ModePrefs.CONTROL);
    }

    // ---- per-profile settings --------------------------------------------------------------

    static synchronized List<String> dock(Context c) {
        SharedPreferences prefs = p(c);
        String saved = prefs.getString("dock", null);
        List<String> dock = new ArrayList<>();
        if (saved == null) dock.addAll(DEFAULT_DOCK);
        else for (String pkg : saved.split(",")) if (!pkg.isEmpty()) dock.add(pkg);
        if (prefs.getBoolean("musicDockMigrated", false)) return dock;
        android.content.pm.PackageManager pm = c.getPackageManager();
        boolean installed = pm.getLeanbackLaunchIntentForPackage(MusicRules.PACKAGE) != null
                || pm.getLaunchIntentForPackage(MusicRules.PACKAGE) != null;
        List<String> updated = MusicRules.migrateDock(dock, SETTINGS_TILE, installed, false);
        if (installed) {
            SharedPreferences.Editor edit = prefs.edit().putBoolean("musicDockMigrated", true);
            if (updated != dock) edit.putString("dock", String.join(",", updated))
                    .putInt("version", prefs.getInt("version", 0) + 1);
            edit.apply();
        }
        return updated;
    }

    static synchronized void setDock(Context c, List<String> dock) { p(c).edit().putString("dock", String.join(",", dock)).apply(); bump(c); }

    static Set<String> hidden(Context c) {
        Set<String> s = p(c).getStringSet("hidden", null);
        return s == null ? new HashSet<>(DEFAULT_HIDDEN) : new HashSet<>(s);
    }

    static synchronized void setHidden(Context c, Set<String> hidden) { p(c).edit().putStringSet("hidden", hidden).apply(); bump(c); }

    /** Changes whenever the dock, hidden apps or the profile change, so the home screen knows to rebuild. */
    static int version(Context c) { return g(c).getInt("switches", 0) * 100_000 + p(c).getInt("version", 0); }

    private static void bump(Context c) { p(c).edit().putInt("version", p(c).getInt("version", 0) + 1).apply(); }

    /** Key prefix for per-profile values stored elsewhere (tile backgrounds). */
    static String profileKey(Context c) {
        String id = currentId(c);
        return id.equals(FIRST_PROFILE) ? "" : id + ":";
    }

    // ---- shared by everyone ----------------------------------------------------------------

    static String tvName(Context c) { return g(c).getString("tvName", "Bedroom TV"); }

    static boolean airplayOn(Context c) { return g(c).getBoolean("airplay", true); }

    static boolean ccOn(Context c) { return g(c).getBoolean("cc", true); }

    static int ccHoldMs(Context c) { return g(c).getInt("ccHold", 2000); }

    static void setTvName(Context c, String name) {
        g(c).edit().putString("tvName", name).apply();
        sendAirPlay(c);
    }

    static void setAirplayOn(Context c, boolean on) {
        g(c).edit().putBoolean("airplay", on).apply();
        sendAirPlay(c);
    }

    /** AirPlay "Require Code": new devices must type a code shown on the TV the first time. */
    static boolean airplayCode(Context c) { return g(c).getBoolean("airplayCode", false); }

    static void setAirplayCode(Context c, boolean on) {
        g(c).edit().putBoolean("airplayCode", on).apply();
        sendAirPlay(c);
    }

    /** Every device must enter the code again next time. */
    static void forgetAirplayDevices(Context c) {
        c.sendBroadcast(new Intent("com.homeswitch.airplay.CONFIG").setPackage("com.homeswitch.airplay")
                .putExtra("enabled", airplayOn(c)).putExtra("name", tvName(c))
                .putExtra("requireCode", airplayCode(c)).putExtra("forgetDevices", true));
    }

    static void setControlCenter(Context c, boolean on, int holdMs) {
        g(c).edit().putBoolean("cc", on).putInt("ccHold", holdMs).apply();
        c.sendBroadcast(new Intent("com.homeswitch.tv.CONFIG").setPackage("com.homeswitch.tv")
                .putExtra("cc_enabled", on).putExtra("cc_hold_ms", holdMs));
    }

    private static void sendAirPlay(Context c) {
        c.sendBroadcast(new Intent("com.homeswitch.airplay.CONFIG").setPackage("com.homeswitch.airplay")
                .putExtra("enabled", airplayOn(c)).putExtra("name", tvName(c)).putExtra("requireCode", airplayCode(c)));
    }
}
