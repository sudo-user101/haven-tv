package com.homeswitch.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

final class MusicArtwork {
    static final long TTL = 30 * 86_400_000L;

    private MusicArtwork() { }

    static final class Release {
        final String title, id;
        Release(String title, String id) { this.title = title; this.id = id; }
    }

    private static final class Cover {
        final String url;
        final Release release;
        final int durationSeconds;
        Cover(String url, Release release, int durationSeconds) {
            this.url = url;
            this.release = release;
            this.durationSeconds = durationSeconds;
        }
    }

    static Release cachedRelease(Context context, ShelfItem item, String uploadTitle) {
        SongMatch.Upload song = new SongMatch.Upload(item.channelName, item.title, uploadTitle);
        JSONObject cached = cached(cache(context), key(song.artist, song.title));
        if (cached == null) return null;
        String title = cached.optString("release", null), id = cached.optString("releaseId", null);
        return title == null && id == null ? null : new Release(title, id);
    }

    static SharedPreferences cache(Context context) {
        return context.getSharedPreferences(MetadataPrefs.MUSIC_ARTWORK, Context.MODE_PRIVATE);
    }

    static String key(String artist, String song) {
        return SongMatch.normalize(artist) + "|" + SongMatch.normalize(song);
    }

    static JSONObject cached(SharedPreferences cache, String key) {
        String saved = cache.getString(key, null);
        if (saved == null) return null;
        try {
            JSONObject result = new JSONObject(saved);
            if (result.optLong("at") + TTL > System.currentTimeMillis()) return result;
        } catch (org.json.JSONException ignored) { }
        return null;
    }

    static String lookup(Context context, ShelfItem item) {
        SongMatch.Upload song = new SongMatch.Upload(item.channelName, item.title, item.musicUploadTitle);
        return lookup(context, song.artist, song.title);
    }

    static String lookup(Context context, String artist, String title) {
        String song = SongMatch.title(title, artist);
        if (artist == null || artist.trim().isEmpty() || song.isEmpty()) return null;
        String key = key(artist, song);
        SharedPreferences cache = cache(context);
        long now = System.currentTimeMillis();
        JSONObject cached = cached(cache, key);
        if (cached != null && !cached.isNull("url")) return cached.optString("url", null);
        if (cached != null && now - cached.optLong("at") < SongDetailsCache.RETRY_MS) return null;
        if (Net.offline()) return null;

        boolean failed = false;
        Cover art = null;
        try { art = apple(artist, song); }
        catch (Exception e) { failed = true; }
        if (art == null) {
            try { art = deezer(artist, song); }
            catch (Exception e) { failed = true; }
        }
        if (art == null) {
            try { art = musicBrainz(artist, song); }
            catch (Exception e) { failed = true; }
        }
        if (art != null || !failed) {
            try {
                JSONObject saved = new JSONObject().put("at", now)
                        .put("url", art == null ? JSONObject.NULL : art.url);
                if (art != null) saved.put("release", art.release.title).put("releaseId", art.release.id)
                        .put("durationSeconds", art.durationSeconds);
                MetadataPrefs.save(cache, MetadataPrefs.MUSIC_ARTWORK, cache.edit().putString(key, saved.toString()));
            } catch (org.json.JSONException ignored) { }
        }
        return art == null ? null : art.url;
    }

    static String artistPortrait(Context context, String artist) {
        if (Net.offline()) return null;
        Deezer source = new Deezer(context, new java.util.function.BooleanSupplier() {
            @Override public boolean getAsBoolean() { return !Net.offline(); }
        });
        try {
            MusicRadio.Artist match = MusicRadio.resolve(source, artist);
            if (match == null) return null;
            Object photo = MusicRadio.field(source.read("/artist/" + match.id), "picture_medium");
            return photo instanceof String && ((String) photo).startsWith("https://") ? (String) photo : null;
        } catch (java.io.IOException | IllegalArgumentException e) {
            return null;
        }
    }

    private static Cover apple(String artist, String song) throws Exception {
        SongDetailsSources.Apple hit = SongDetailsSources.apple(
                Net.get(SongDetailsSources.appleUrl(artist, song), null), artist, song, true);
        if (hit == null) return null;
        return new Cover(hit.artwork.replaceFirst("^http:", "https:").replace("100x100", "600x600"),
                new Release(hit.collectionTitle, hit.collectionId == null ? null : "itunes:" + hit.collectionId), hit.durationSeconds);
    }

    private static Cover deezer(String artist, String song) throws Exception {
        String raw = Net.get("https://api.deezer.com/search?q=" + Net.enc(artist + " " + song), null);
        Object track = SongDetailsSources.deezerTrack(new JsonValue(raw, 0).value(0), artist, song);
        Object album = MusicRadio.field(track, "album"), id = MusicRadio.field(album, "id");
        Object art = MusicRadio.field(album, "cover_medium"), title = MusicRadio.field(album, "title");
        Object duration = MusicRadio.field(track, "duration");
        if (!(id instanceof Number) || !(art instanceof String) || !((String) art).startsWith("https://")) return null;
        return new Cover((String) art, new Release(title instanceof String ? (String) title : null, "deezer:album:" + id),
                duration instanceof Number ? ((Number) duration).intValue() : 0);
    }

    private static Cover musicBrainz(String artist, String song) throws Exception {
        String query = "recording:" + SongDetailsSources.quoted(song) + " AND artist:" + SongDetailsSources.quoted(artist);
        JSONArray hits = new JSONObject(Net.get(SongDetailsSources.MUSICBRAINZ + "recording?fmt=json&limit=5&query="
                + Net.enc(query), null)).optJSONArray("recordings");
        java.util.Set<String> checked = new java.util.HashSet<>();
        for (int i = 0; hits != null && i < hits.length() && checked.size() < 4; i++) {
            JSONObject hit = hits.optJSONObject(i);
            if (hit == null) continue;
            JSONArray credits = hit.optJSONArray("artist-credit");
            JSONObject first = credits == null ? null : credits.optJSONObject(0);
            if (first == null) continue;
            JSONObject identity = first.optJSONObject("artist");
            String name = first.optString("name", identity == null ? "" : identity.optString("name"));
            String title = hit.optString("title");
            if (MusicRules.liveRecording(title) || !SongMatch.matches(artist, song, name, title)) continue;
            JSONArray releases = hit.optJSONArray("releases");
            for (int r = 0; releases != null && r < releases.length() && checked.size() < 4; r++) {
                JSONObject release = releases.optJSONObject(r);
                if (release == null || !"Official".equals(release.optString("status"))) continue;
                String id = release.optString("id");
                if (!id.matches("[0-9a-f-]{36}") || !checked.add(id)) continue;
                String base = "https://coverartarchive.org/release/" + id;
                try {
                    JSONArray images = new JSONObject(Net.get(base, null)).optJSONArray("images");
                    for (int n = 0; images != null && n < images.length(); n++) {
                        JSONObject image = images.optJSONObject(n);
                        if (image != null && image.optBoolean("front") && image.optBoolean("approved"))
                            return new Cover(base + "/front-250", new Release(release.optString("title", null), "mb:" + id), 0);
                    }
                } catch (Net.HttpError e) {
                    if (e.code != 404) throw e;
                }
            }
        }
        return null;
    }

}
