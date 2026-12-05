package com.homeswitch.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/** One request per cache key, even if Home is recreated while a request is in flight. */
final class IslandCache {
    interface Fetch { JSONObject get(JSONObject previous) throws Exception; }
    private static final Map<String, Entry> IN_FLIGHT = new HashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final android.util.LruCache<String, Entry> ENTRIES = new android.util.LruCache<>(256);

    private static final class Entry {
        long attempt, success, failed;
        int failures;
        boolean busy;
        JSONObject value;
        final Set<Runnable> callbacks = new LinkedHashSet<>();

        Entry(SharedPreferences prefs, String key) {
            attempt = prefs.getLong(key + ".attempt", 0);
            success = prefs.getLong(key + ".success", 0);
            failed = prefs.getLong(key + ".failed", 0);
            failures = prefs.getInt(key + ".failures", 0);
            try { value = new JSONObject(prefs.getString(key + ".value", "")); }
            catch (Exception ignored) {}
        }
    }

    static void trimMemory() { ENTRIES.evictAll(); }

    private final SharedPreferences prefs;
    IslandCache(Context context) {
        prefs = context.getSharedPreferences(MetadataPrefs.ISLAND, Context.MODE_PRIVATE);
    }

    JSONObject read(final String key, long now, final long interval, long refreshAfter,
                    final Fetch fetch, Runnable changed) {
        Entry found = IN_FLIGHT.get(key);
        if (found == null) found = ENTRIES.get(key);
        if (found == null) {
            found = new Entry(prefs, key);
            ENTRIES.put(key, found);
        }
        final Entry entry = found;
        if (Net.offline()) {
            long age = now - entry.success;
            return age >= 0 && age <= MetadataBudget.AGE ? entry.value : null;
        }
        if (entry.busy) entry.callbacks.add(changed);
        else if ((entry.attempt == 0 || now < entry.attempt || now - entry.attempt >= interval)
                && (entry.success == 0 || now < entry.success || entry.attempt < refreshAfter
                    || entry.failures > 0)
                && Backoff.mayRetry(entry.failed, entry.failures, now)) {
            entry.attempt = now;
            entry.busy = true;
            IN_FLIGHT.put(key, entry);
            entry.callbacks.add(changed);
            final JSONObject previous = entry.value;

            ExecutorService worker = Workers.NETWORK;
            worker.execute(new Runnable() { @Override public void run() {
                final long attempted = System.currentTimeMillis();
                JSONObject value;
                try { value = fetch.get(previous); }
                catch (Exception ignored) { value = null; }
                final JSONObject result = value;
                MAIN.post(new Runnable() { @Override public void run() {
                    entry.busy = false;
                    entry.attempt = attempted;
                    IN_FLIGHT.remove(key);
                    ENTRIES.put(key, entry);
                    if (result != null) {
                        entry.value = result;
                        entry.success = System.currentTimeMillis();
                        entry.failures = 0;
                        entry.failed = 0;
                    } else {
                        entry.failures++;
                        entry.failed = System.currentTimeMillis();
                    }
                    SharedPreferences.Editor edit = prefs.edit().putLong(key + ".attempt", attempted)
                            .putLong(key + ".success", entry.success)
                            .putInt(key + ".failures", entry.failures).putLong(key + ".failed", entry.failed);
                    if (result != null) edit.putString(key + ".value", result.toString());
                    MetadataPrefs.save(prefs, MetadataPrefs.ISLAND, edit);
                    Runnable[] callbacks = entry.callbacks.toArray(new Runnable[0]);
                    entry.callbacks.clear();
                    for (Runnable callback : callbacks) callback.run();
                } });
            } });
        }
        boolean fresh = interval == 0 || entry.success >= refreshAfter - interval;
        return entry.failures == 0 && fresh ? entry.value : null;
    }

    boolean awaiting(Runnable callback) {
        for (Entry entry : IN_FLIGHT.values()) if (entry.callbacks.contains(callback)) return true;
        return false;
    }
}
