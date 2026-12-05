package com.homeswitch.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.EnumSet;
import java.util.Set;

/** Uses the same 30-day store and budget as the music artwork. Called on a network worker. */
final class SongDetailsCache {
    static final long RETRY_MS = 30 * 60_000L;

    static final class Recording {
        final String artist, title, key;
        final boolean live;

        Recording(ShelfItem item) {
            this(new SongMatch.Upload(item.channelName, item.title, item.musicUploadTitle));
        }

        Recording(String artist, String title) {
            this(new SongMatch.Upload(artist, title, null));
        }

        private Recording(SongMatch.Upload upload) {
            artist = upload.artist;
            title = upload.title;
            live = upload.live;
            key = key(artist, title);
        }

        private static String key(String artist, String title) {
            String owner = SongMatch.normalize(artist), track = SongMatch.normalize(title);
            return owner.isEmpty() || track.isEmpty() ? null : "details|" + owner + "|" + track;
        }
    }

    static final class Entry {
        final SongDetails details;
        final long retryAt, readyAt;

        Entry(SongDetails details, long retryAt) {
            this.details = details;
            this.retryAt = retryAt;
            readyAt = android.os.SystemClock.elapsedRealtime();
        }
    }

    static JSONObject cachedMusic(Context context, ShelfItem item) {
        if (SongDetails.unidentifiedMix(item.title, item.musicUploadTitle)) return null;
        String key = new Recording(item).key;
        return key == null ? null : MusicArtwork.cached(MusicArtwork.cache(context), key);
    }

    static JSONObject cachedMusic(SharedPreferences cache, String artist, String title) {
        String key = new Recording(artist, title).key;
        return key == null ? null : MusicArtwork.cached(cache, key);
    }

    static JSONArray cachedArtistCredits(Context context, Recording song) {
        String key = song.key;
        JSONObject saved = key == null ? null : MusicArtwork.cached(MusicArtwork.cache(context), key);
        return saved == null ? null : saved.optJSONArray("artistIds");
    }

    static int cachedDuration(Context context, String artist, String title) {
        String key = new Recording(artist, title).key;
        JSONObject saved = key == null ? null : MusicArtwork.cached(MusicArtwork.cache(context), key);
        if (saved != null && saved.optInt("durationSeconds") > 0) return saved.optInt("durationSeconds");
        saved = MusicArtwork.cached(MusicArtwork.cache(context), MusicArtwork.key(artist, title));
        return saved == null ? 0 : saved.optInt("durationSeconds");
    }

    static Entry lookup(Context context, Recording song) {
        SharedPreferences cache = MusicArtwork.cache(context);
        JSONObject saved = MusicArtwork.cached(cache, song.key);
        long now = System.currentTimeMillis();
        long retryAt = saved == null ? 0 : saved.optLong("retryAt");
        SongDetails previous = saved == null ? null : read(saved, song);
        if (previous != null && (retryAt != 0 && now < retryAt || retryAt == 0 && saved.has("artistIds"))) {
            return new Entry(previous, retryAt == 0 ? saved.optLong("at") + MusicArtwork.TTL : retryAt);
        }
        if (Net.offline()) return new Entry(previous, now + RETRY_MS);
        SongDetailsSources.Result result;
        Net.titleTimeouts(true);
        try {
            result = new SongDetailsSources.Result(song.artist, song.title, new SongDetailsSources.Http() {
                @Override public String get(String url) throws java.io.IOException { return Net.get(url, null); }
            });
        } finally {
            Net.titleTimeouts(false);
        }
        now = System.currentTimeMillis();
        SongDetails details = result.details;
        if (result.deezerArtistId > 0 && MusicGenre.family(details.genre) == MusicGenre.Family.POP) {
            try {
                String genre = Deezer.artistGenre(context, new MusicRadio.Artist(result.deezerArtistId, song.artist));
                String classified = MusicRadio.sacredGenre(details.genre, genre);
                details = new SongDetails(details.artist, details.title, details.releaseType, details.releaseTitle,
                        details.label, details.year, classified, details.sources);
            } catch (java.io.IOException ignored) { }
        }
        retryAt = result.failures.isEmpty() ? 0 : now + RETRY_MS;
        if (retryAt != 0 && previous != null && !details.sources.containsAll(previous.sources))
            return new Entry(previous, retryAt);
        if (retryAt == 0 || !details.sources.isEmpty()) {
            try {
                JSONObject entry = new JSONObject().put("at", now).put("retryAt", retryAt)
                        .put("type", details.releaseType.name()).put("release", details.releaseTitle)
                        .put("label", details.label).put("year", details.year).put("genre", details.genre)
                        .put("explicit", result.explicit || saved != null && saved.optBoolean("explicit"))
                        .put("durationSeconds", result.durationSeconds).put("artistIds", new JSONArray(result.artistIds))
                        .put("deezerArtistId", result.deezerArtistId > 0 ? result.deezerArtistId
                                : saved == null ? 0 : saved.optLong("deezerArtistId"));
                JSONArray sources = new JSONArray();
                for (SongDetails.Source source : details.sources) sources.put(source.name());
                entry.put("sources", sources);
                MetadataPrefs.save(cache, MetadataPrefs.MUSIC_ARTWORK, cache.edit().putString(song.key, entry.toString()));
            } catch (JSONException ignored) { }
        }
        return new Entry(details, retryAt == 0 ? now + MusicArtwork.TTL : retryAt);
    }

    private static SongDetails read(JSONObject entry, Recording song) {
        Set<SongDetails.Source> sources = EnumSet.noneOf(SongDetails.Source.class);
        JSONArray names = entry.optJSONArray("sources");
        try {
            for (int i = 0; names != null && i < names.length(); i++)
                sources.add(SongDetails.Source.valueOf(names.getString(i)));
            return new SongDetails(song.artist, song.title, SongDetails.ReleaseType.valueOf(entry.getString("type")),
                    entry.optString("release", null), entry.optString("label", null), entry.optInt("year"),
                    entry.optString("genre", null), sources);
        } catch (JSONException | IllegalArgumentException e) {
            return null;
        }
    }
}
