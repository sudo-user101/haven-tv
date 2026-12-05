package com.homeswitch.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.function.BooleanSupplier;

/** Keyless Deezer endpoint cache and shared worker-side rate limit. */
final class Deezer implements MusicRadio.Source {
    static final long TTL = 7 * 86_400_000L;
    private static final String BASE = "https://api.deezer.com";
    private static long nextRequest;
    private static volatile long retryAt;

    private final SharedPreferences cache;
    private final BooleanSupplier active;
    private final long ttl;

    Deezer(Context app, BooleanSupplier active) {
        this(app, active, TTL);
    }

    Deezer(Context app, BooleanSupplier active, long ttl) {
        this.ttl = ttl;
        cache = app.getSharedPreferences(MetadataPrefs.DEEZER, Context.MODE_PRIVATE);
        this.active = active;
    }

    static String artistGenre(Context context, MusicRadio.Artist artist) throws IOException {
        Deezer source = new Deezer(context, new BooleanSupplier() {
            @Override public boolean getAsBoolean() { return !Net.offline(); }
        });
        String key = "artist-genre:" + artist.id;
        long now = System.currentTimeMillis();
        String saved = source.cache.getString(key, null);
        try {
            if (saved != null) {
                JSONObject entry = new JSONObject(saved);
                long at = entry.optLong("at");
                if (at <= now && now - at < TTL) return entry.optString("genre", null);
            }
            String genre = MusicRadio.artistGenre(source, artist);
            JSONObject entry = new JSONObject().put("at", now).put("genre", genre);
            MetadataPrefs.save(source.cache, MetadataPrefs.DEEZER, source.cache.edit().putString(key, entry.toString()));
            return genre;
        } catch (JSONException ignored) {
            return null;
        }
    }

    @Override public Object read(String path) throws IOException {
        if (!active.getAsBoolean()) throw new InterruptedIOException();
        long now = System.currentTimeMillis();
        String saved = cache.getString(path, null);
        if (saved != null) {
            try {
                JSONObject entry = new JSONObject(saved);
                if (entry.optLong("at") > 0 && entry.optLong("at") <= now && now - entry.optLong("at") < ttl)
                    return new JsonValue(entry.getString("body"), 0).value(0);
            } catch (JSONException | IllegalArgumentException ignored) { }
        }
        String body = request(path, active);
        if (body == null) return null;
        Object response = new JsonValue(body, 0).value(0);
        Object error = MusicRadio.field(response, "error");
        if (error != null) {
            if (Integer.valueOf(4).equals(code(error))) {
                coolDown();
                throw new IOException("Deezer quota exceeded");
            }
            if (!Integer.valueOf(800).equals(code(error))) return null;
        }
        if (body.length() <= 96 * 1024) {
            try {
                JSONObject entry = new JSONObject().put("at", now).put("body", body);
                MetadataPrefs.save(cache, MetadataPrefs.DEEZER, cache.edit().putString(path, entry.toString()));
            } catch (JSONException ignored) { }
        }
        return response;
    }

    private static Integer code(Object error) {
        Object value = MusicRadio.field(error, "code");
        return value instanceof Number ? ((Number) value).intValue() : null;
    }

    private static void coolDown() { retryAt = SystemClock.elapsedRealtime() + 60_000; }

    private static synchronized String request(String path, BooleanSupplier active) throws IOException {
        long now = SystemClock.elapsedRealtime();
        if (now < retryAt) throw new IOException("Deezer cooling down");
        long delay = nextRequest - now;
        if (delay > 0) SystemClock.sleep(delay);
        if (!active.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        try {
            return Net.getWithoutRedirects(BASE + path, null);
        } catch (Net.HttpError e) {
            if (e.code == 429) coolDown();
            if (e.code == 404) return null;
            throw e;
        } finally {
            nextRequest = SystemClock.elapsedRealtime() + 105;
        }
    }
}
