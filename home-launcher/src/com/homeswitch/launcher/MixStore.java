package com.homeswitch.launcher;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;

/** Globally cached public video metadata. All access is from workers. */
final class MixStore {
    static final class Entry {
        final long fetched;
        final MixTracklist tracklist;

        Entry(long fetched, MixTracklist tracklist) {
            this.fetched = fetched;
            this.tracklist = tracklist;
        }
    }

    static MixTracklist load(HistoryDb history, ShelfItem item, long now) {
        if (item.mixFetched > now - MixRules.TTL) return item.mixTracklist;
        Entry entry = read(history.getReadableDatabase(), item.youtubeId, now);
        item.mixTracklist = entry == null ? null : entry.tracklist;
        item.mixFetched = entry == null ? 0 : entry.fetched;
        return item.mixTracklist;
    }

    static Entry read(SQLiteDatabase db, String id, long now) {
        // Read metadata and tracks in a single snapshot while refresh/prune can run on another worker.
        try (Cursor rows = db.rawQuery("SELECT m.fetched, m.confidence, t.start_ms, t.artist, t.title,"
                + " t.confidence"
                + " FROM mix m LEFT JOIN mix_track t ON t.video_id=m.video_id"
                + " WHERE m.video_id=? AND m.fetched>? ORDER BY t.position",
                new String[]{id, Long.toString(now - MixRules.TTL)})) {
            if (!rows.moveToFirst()) return null;
            long fetched = rows.getLong(0);
            double confidence = rows.getDouble(1);
            List<MixTracklist.Track> tracks = new ArrayList<>();
            do {
                if (!rows.isNull(2)) tracks.add(new MixTracklist.Track(rows.getLong(2), rows.getString(3),
                        rows.getString(4), rows.getDouble(5)));
            } while (rows.moveToNext());
            return new Entry(fetched, new MixTracklist(tracks, confidence));
        }
    }

    static void save(SQLiteDatabase db, AreaFinder.Video video, String genre, int band, Entry entry) {
        ContentValues mix = new ContentValues();
        mix.put("video_id", video.id);
        mix.put("title", video.title);
        mix.put("channel", video.channel);
        mix.put("duration_ms", video.duration * 1000L);
        mix.put("genre", genre);
        mix.put("band", band);
        mix.put("confidence", entry.tracklist.confidence);
        mix.put("fetched", entry.fetched);
        db.beginTransaction();
        try {
            // Deleting the parent also removes tracks from the previous revision.
            db.delete("mix", "video_id=?", new String[]{video.id});
            db.insertOrThrow("mix", null, mix);
            int position = 0;
            for (MixTracklist.Track track : entry.tracklist.tracks) {
                ContentValues row = new ContentValues();
                row.put("video_id", video.id);
                row.put("position", position++);
                row.put("start_ms", track.startMs);
                row.put("artist", track.artist);
                row.put("title", track.title);
                row.put("recording_key", track.recordingKey);
                row.put("confidence", track.confidence);
                db.insertOrThrow("mix_track", null, row);
            }
            enforceCaps(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    static void expire(SQLiteDatabase db, long now) {
        db.delete("mix", MixSchema.EXPIRE, new String[]{Long.toString(now - MixRules.TTL)});
    }

    private static void enforceCaps(SQLiteDatabase db) {
        db.delete("mix", MixSchema.OVER_MIX_CAP, null);
        String oldest = null, fetched = null;
        try (Cursor rows = db.rawQuery(MixSchema.TRACK_COUNTS, null)) {
            int tracks = 0;
            while (rows.moveToNext()) {
                tracks += rows.getInt(2);
                if (tracks <= MixRules.MAX_TRACKS) continue;
                oldest = rows.getString(0);
                fetched = rows.getString(1);
                break;
            }
        }
        if (oldest != null) db.delete("mix", MixSchema.OVER_TRACK_CAP, new String[]{fetched, fetched, oldest});
    }
}
