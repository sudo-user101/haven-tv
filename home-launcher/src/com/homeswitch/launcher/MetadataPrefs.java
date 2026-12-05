package com.homeswitch.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.Map;

final class MetadataPrefs {
    static final String CREDITS = "credits8", HIGHLIGHTS = "youtube-highlights",
            ISLAND = "island-cache", RATINGS = "ratings", MUSIC_ARTWORK = "music-artwork", PROVIDERS = "providers";
    static final String DEEZER = "deezer";
    private static final String[] ISLAND_FIELDS = {".attempt", ".success", ".failed", ".failures", ".value"};

    static void trimAsync(Context context) {
        final Context app = context.getApplicationContext();
        Workers.IO.execute(new Runnable() {
            @Override public void run() {
                for (String name : new String[]{CREDITS, HIGHLIGHTS, ISLAND, RATINGS, MUSIC_ARTWORK, PROVIDERS, DEEZER})
                    trim(app.getSharedPreferences(name, Context.MODE_PRIVATE), name);
            }
        });
    }

    // Trimming parses every cached entry, so it ran thousands of JSON parses per save and kept
    // the workers busy for whole sessions. Parsed dates are remembered per stored value and each
    // cache is trimmed at most every TRIM_INTERVAL; the budget may overshoot briefly, never grow.
    private static final long TRIM_INTERVAL = 30_000;
    private static final Map<String, Long> lastTrim = new HashMap<>();
    private static final Map<String, Map<String, Object[]>> parsedDates = new HashMap<>();

    static synchronized void save(SharedPreferences prefs, String name, SharedPreferences.Editor edit) {
        edit.apply();
        long now = android.os.SystemClock.elapsedRealtime();
        Long last = lastTrim.get(name);
        if (last != null && now - last < TRIM_INTERVAL) return;
        trim(prefs, name);
    }

    private static synchronized void trim(SharedPreferences prefs, String name) {
        lastTrim.put(name, android.os.SystemClock.elapsedRealtime());
        Map<String, ?> all = prefs.getAll();
        Map<String, Object[]> known = parsedDates.get(name);
        if (known == null) parsedDates.put(name, known = new HashMap<>());
        known.keySet().retainAll(all.keySet());
        Map<String, Long> dates = new HashMap<>();
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            if (ISLAND.equals(name)) {
                int dot = key.lastIndexOf('.');
                if (dot < 0) continue;
                String group = key.substring(0, dot);
                dates.put(group, Math.max(time(all.get(group + ".success")), time(all.get(group + ".attempt"))));
            } else if (HIGHLIGHTS.equals(name)) {
                if (key.endsWith(".at")) key = key.substring(0, key.length() - 3);
                dates.put(key, time(all.get(key + ".at")));
            } else {
                Object value = entry.getValue();
                Object[] seen = known.get(key);
                if (seen == null || (seen[0] != value && (seen[0] == null || !seen[0].equals(value)))) {
                    seen = new Object[]{value, date(value, name)};
                    known.put(key, seen);
                }
                dates.put(key, (Long) seen[1]);
            }
        }
        SharedPreferences.Editor edit = prefs.edit();
        boolean changed = false;
        long now = System.currentTimeMillis();
        if (DEEZER.equals(name))
            dates.replaceAll(new java.util.function.BiFunction<String, Long, Long>() {
                @Override public Long apply(String key, Long at) { return now - at >= Deezer.TTL ? 0 : at; }
            });
        for (String key : MetadataBudget.evict(dates, now)) {
            changed = true;
            if (ISLAND.equals(name)) {
                for (String suffix : ISLAND_FIELDS) edit.remove(key + suffix);
            } else {
                edit.remove(key);
                if (HIGHLIGHTS.equals(name)) edit.remove(key + ".at");
            }
        }
        if (changed) edit.apply();
    }

    private static long time(Object value) { return value instanceof Long ? (Long) value : 0; }

    private static long date(Object value, String name) {
        if (!(value instanceof String)) return 0;
        try {
            JSONObject entry = new JSONObject((String) value);
            if (PROVIDERS.equals(name)) return Math.max(entry.optLong("checkedAt"), entry.optLong("failAt"));
            if (RATINGS.equals(name)) return entry.optLong("at", entry.optLong("expires") - 7 * 24 * 3600_000L);
            return entry.optLong("at");
        } catch (org.json.JSONException ignored) {
            return 0;
        }
    }
}
