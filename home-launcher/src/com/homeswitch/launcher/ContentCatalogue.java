package com.homeswitch.launcher;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Discovery snapshots and source membership. Call only from workers. */
final class ContentCatalogue {
    static final String MODE = "mode:", APP = "app:", MUSIC = "music", MUSIC_VERIFIED = "music:verified";
    private static final String[] VERIFIED = {TrendingClient.TRAILERS, TrendingClient.TOP15, TrendingClient.CREATORS,
            TrendingClient.SABC, TrendingClient.MOVIES, TrendingClient.TV, TrendingClient.POPULAR,
            TrendingClient.FEATURED, MUSIC_VERIFIED};

    private final Context app;
    private final PlexClient plex;

    ContentCatalogue(Context app, PlexClient plex) {
        this.app = app;
        this.plex = plex;
    }

    int write(String route, String profile, String mode, List<ShelfItem> items) {
        if (items == null || items.isEmpty()) return 0;
        int discovered = 0;
        long start = android.os.SystemClock.elapsedRealtime();
        try {
            SQLiteDatabase db = HistoryDb.get(app).getWritableDatabase();
            db.beginTransaction();
            try {
                long now = System.currentTimeMillis();
                for (ShelfItem item : items) {
                    if (writeItem(db, route, profile, mode, item, now)) discovered++;
                }
                db.execSQL(CatalogueSchema.TRIM);
                db.execSQL(CatalogueSchema.TRIM_ROUTES);
                db.execSQL(CatalogueSchema.ORPHANS);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            Log.d(TrendingClient.TAG, "catalogue write: new=" + discovered
                    + " ms=" + (android.os.SystemClock.elapsedRealtime() - start));
            return discovered;
        } catch (Exception e) {
            Log.w(TrendingClient.TAG, "Catalogue write failed", e);
            return 0;
        }
    }

    private boolean writeItem(SQLiteDatabase db, String route, String profile, String mode, ShelfItem item, long now)
            throws Exception {
        boolean nativeItem = ShelfItem.PLEX.equals(item.source);
        String provider = nativeItem ? ShelfItem.PLEX : item.youtubeId == null ? item.source : ShelfItem.YOUTUBE;
        if (provider == null || item.title == null || item.title.isEmpty()) return false;
        String id = !nativeItem && item.youtubeId != null ? item.youtubeId : HomeActivity.feedId(item);
        JSONObject payload = nativeItem ? plex.cataloguePayload(item) : item.toJson();
        String url = nativeItem ? Credits.character(payload, "previewUrl") : item.youtubeId == null
                ? item.openUri : "https://www.youtube.com/watch?v=" + item.youtubeId;
        boolean playable = item.youtubeId != null || Credits.character(payload, "previewUrl") != null;
        String genre = item.music() ? item.musicGenre : Genres.cached(app, item);
        String parent = null;
        if (item.music() && !item.mix()) {
            String upload = item.musicUploadTitle == null ? item.title : item.musicUploadTitle;
            parent = item.musicRecordingKey == null ? MusicRules.recording(upload, item.channelName, null, null).key
                    : item.musicRecordingKey;
        } else if (HomeActivity.filmTrailer(item)) {
            JSONObject cached = Credits.cachedTitle(app, item);
            JSONObject consensus = cached == null ? null : cached.optJSONObject("consensus");
            parent = DiscoveryMetadata.titleParent(item, consensus);
            if (parent == null) {
                LookupTitle title = item.catalogueTitle();
                parent = FullRotation.parent(title.name, item.lookupYear(title), null);
            } else payload.put("catalogueId", parent);
        }
        ContentValues content = new ContentValues();
        content.put("url", url);
        content.put("title", item.title);
        content.put("creator", item.pillChannelName());
        content.put("kind", item.kind());
        content.put("genre", genre);
        content.put("parent_id", parent);
        content.put("published", item.published);
        content.put("last_verified", now);
        content.put("availability", playable ? 1 : 0);
        boolean verifiedParent = TrailerParent.verified(parent) != null;
        double confidence = verifiedParent ? 1.0 : parent == null ? 0.0 : .5;
        content.put("confidence", confidence);
        content.put("source", item.source);
        content.put("provider", provider);
        content.put("content_id", id);
        content.put("first_seen", now);
        boolean discovered = db.insertWithOnConflict("catalogue", null, content, SQLiteDatabase.CONFLICT_IGNORE) != -1;
        if (!discovered) {
            String key = "provider=? AND content_id=?";
            String[] args = {provider, id};
            content.remove("first_seen");
            if (!verifiedParent) {
                content.remove("parent_id");
                content.remove("confidence");
                ContentValues fallback = new ContentValues();
                fallback.put("parent_id", parent);
                fallback.put("confidence", confidence);
                db.update("catalogue", fallback, key + " AND confidence<1", args);
            }
            db.update("catalogue", content, key, args);
        }

        ContentValues membership = new ContentValues();
        membership.put("provider", provider);
        membership.put("content_id", id);
        membership.put("route", route);
        membership.put("profile", profile);
        membership.put("mode", mode);
        membership.put("payload", payload.toString());
        membership.put("verified", now);
        db.insertWithOnConflict("catalogue_route", null, membership, SQLiteDatabase.CONFLICT_REPLACE);
        return discovered;
    }

    interface Row { boolean accept(ShelfItem item, boolean sameRoute); }

    void read(String profile, String mode, Set<String> routes, boolean music, Row row) {
        long start = android.os.SystemClock.elapsedRealtime();
        if (routes.isEmpty()) return;
        List<String> eligible = new ArrayList<>(routes);
        for (String route : VERIFIED) {
            if (music == MUSIC_VERIFIED.equals(route) && !routes.contains(route)) eligible.add(route);
        }
        String[] args = new String[eligible.size() + routes.size() + 2];
        args[0] = profile;
        args[1] = mode;
        StringBuilder placeholders = new StringBuilder();
        for (int i = 0; i < eligible.size(); i++) {
            if (i > 0) placeholders.append(',');
            placeholders.append('?');
            args[i + 2] = eligible.get(i);
        }
        StringBuilder direct = new StringBuilder();
        int next = eligible.size() + 2;
        for (String route : routes) {
            if (direct.length() > 0) direct.append(',');
            direct.append('?');
            args[next++] = route;
        }
        String sql = CatalogueSchema.read(placeholders.toString(), direct.toString());
        try (Cursor rows = HistoryDb.get(app).getReadableDatabase().rawQuery(sql, args)) {
            while (rows.moveToNext()) {
                ShelfItem item;
                try {
                    item = ShelfItem.fromJson(new JSONObject(rows.getString(1)));
                } catch (org.json.JSONException e) {
                    continue;
                }
                if (item.catalogueId == null && HomeActivity.filmTrailer(item))
                    item.catalogueId = TrailerParent.verified(rows.getString(2));
                if (ShelfItem.PLEX.equals(item.source) && !plex.restoreCatalogueItem(item)) continue;
                if (row.accept(item, routes.contains(rows.getString(0)))) break;
            }
        } catch (RuntimeException e) {
            Log.w(TrendingClient.TAG, "Catalogue refill read failed", e);
        }
        Log.d(TrendingClient.TAG, "catalogue read: ms=" + (android.os.SystemClock.elapsedRealtime() - start));
    }
}
