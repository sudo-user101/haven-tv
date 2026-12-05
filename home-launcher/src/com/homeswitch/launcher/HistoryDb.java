package com.homeswitch.launcher;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.SQLException;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Database and ranking mutations share the For You serial worker. */
final class HistoryDb extends SQLiteOpenHelper {
    private static final String TAG = "HomeLauncher";
    private static final String SCOPE = "profile=? AND mode=?";
    private static final String ITEM = SCOPE + " AND provider=? AND content_id=?";
    private static HistoryDb instance;
    private final Context app;
    private String session;
    private long lastPrune = -1;

    static synchronized HistoryDb get(Context context) {
        if (instance == null) instance = new HistoryDb(context.getApplicationContext());
        return instance;
    }

    private HistoryDb(Context app) {
        super(app, "history.db", null, ListeningSchema.VERSION);
        this.app = app;
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE playback (id TEXT PRIMARY KEY, profile TEXT NOT NULL, mode TEXT NOT NULL,"
                + " session TEXT NOT NULL, started INTEGER NOT NULL, ended INTEGER, provider TEXT NOT NULL,"
                + " content_id TEXT NOT NULL, url TEXT, title TEXT, creator TEXT, channel_id TEXT, genre TEXT,"
                + " kind TEXT, tile TEXT, tile_label TEXT, duration_ms INTEGER, start_ms INTEGER, played_ms INTEGER,"
                + " completion TEXT CHECK(completion IN ('opened','partial','mostly','completed') OR completion IS NULL),"
                + " end_reason TEXT, music_day TEXT, recording_key TEXT, music_part TEXT, recommended_at INTEGER, " + DiscoverySchema.DEFINITION + ")");
        db.execSQL("CREATE INDEX playback_scope_start ON playback(profile, mode, started)");
        indexMusicDays(db);
        db.execSQL("CREATE TABLE feedback (profile TEXT NOT NULL, mode TEXT NOT NULL, provider TEXT NOT NULL,"
                + " content_id TEXT NOT NULL, value INTEGER NOT NULL CHECK(value IN (-1,1)), ts INTEGER NOT NULL,"
                + " title TEXT, creator TEXT, PRIMARY KEY(profile, mode, provider, content_id))");
        db.execSQL("CREATE TABLE feedback_event (id INTEGER PRIMARY KEY, profile TEXT, mode TEXT,"
                + " provider TEXT, content_id TEXT, value INTEGER, ts INTEGER, recording_key TEXT)");
        db.execSQL("CREATE INDEX feedback_event_scope ON feedback_event(profile, mode)");
        db.execSQL("CREATE TABLE feedback_delta (profile TEXT, mode TEXT, provider TEXT, content_id TEXT,"
                + " feature TEXT, affinity REAL, session REAL, PRIMARY KEY(profile, mode, provider, content_id, feature),"
                + " FOREIGN KEY(profile, mode, provider, content_id) REFERENCES feedback ON DELETE CASCADE)");
        db.execSQL("CREATE TABLE history_meta (last_prune INTEGER NOT NULL)");
        db.execSQL("INSERT INTO history_meta VALUES (0)");
        for (String sql : MixSchema.CREATE) db.execSQL(sql);
        for (String sql : CatalogueSchema.CREATE) db.execSQL(sql);
        indexListening(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1) db.execSQL("ALTER TABLE playback ADD COLUMN tile_label TEXT");
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE playback ADD COLUMN music_day TEXT");
            indexMusicDays(db);
        }
        for (String sql : MixSchema.upgrade(oldVersion, newVersion)) db.execSQL(sql);
        for (String sql : DiscoverySchema.upgrade(oldVersion, newVersion)) db.execSQL(sql);
        for (String sql : CatalogueSchema.upgrade(oldVersion, newVersion)) db.execSQL(sql);
        if (oldVersion < ListeningSchema.RECORDING_VERSION && newVersion >= ListeningSchema.RECORDING_VERSION) {
            for (String sql : ListeningSchema.UPGRADE) db.execSQL(sql);
            indexListening(db);
        }
        if (oldVersion < ListeningSchema.VERSION && newVersion >= ListeningSchema.VERSION)
            db.execSQL(ListeningSchema.ADD_RECOMMENDED_AT);
    }

    private static void indexListening(SQLiteDatabase db) {
        for (String sql : ListeningSchema.INDEXES) db.execSQL(sql);
    }

    private static void indexMusicDays(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX playback_music_day ON playback(profile, mode, music_day) WHERE music_day IS NOT NULL");
    }

    static final class Attempt {
        final String profile, mode, tile;
        final ShelfItem item;
        final long started;
        long recommendedAt;
        final FullPlayback playback;
        final String nativeUrl;
        final String id = UUID.randomUUID().toString();
        MixTracklist.Track lastMixTrack;
        boolean musicProgressSent, replay;
        Discovery.Tag discovery; // Only accessed on the For You worker.
        boolean logged; // Only accessed on the For You worker.

        Attempt(String profile, String mode, String tile, ShelfItem item, long started,
                long position, long duration, String nativeUrl) {
            this.profile = profile;
            this.mode = mode;
            this.tile = tile;
            this.item = item;
            this.started = started;
            this.nativeUrl = nativeUrl;
            playback = new FullPlayback(position, duration);
        }
    }

    void start(Attempt attempt, long duration, String genre, String musicDay, String musicSession,
               MusicRules.Recording recording) {
        try {
            if (session == null) session = UUID.randomUUID().toString();
            ShelfItem item = attempt.item;
            String provider = attempt.nativeUrl == null ? ShelfItem.YOUTUBE : provider(item, false);
            ContentValues row = identity(attempt.profile, attempt.mode, provider, contentId(item, provider));
            row.put("id", attempt.id);
            row.put("session", musicSession == null ? session : musicSession);
            if (musicDay != null) row.put("music_day", musicDay);
            if (item.music() && !item.mix()) {
                row.put("recording_key", recording == null || recording.key == null
                        ? recordingKey(item) : MusicVariety.songKey(recording.key));
                row.put("music_part", MusicListening.part(attempt.started).name());
            }
            row.put("started", attempt.started);
            if (item.music() && !item.mix() && attempt.recommendedAt > 0)
                row.put("recommended_at", attempt.recommendedAt);
            row.put("url", attempt.nativeUrl == null ? "https://www.youtube.com/watch?v=" + item.youtubeId
                    : Uri.parse(attempt.nativeUrl).buildUpon().clearQuery().fragment(null).build().toString());
            row.put("title", item.title);
            row.put("creator", item.pillChannelName());
            row.put("channel_id", item.channelId);
            row.put("genre", genre);
            row.put("kind", item.music() && !item.mix() ? "song" : item.kind());
            row.put("tile", attempt.tile);
            row.put("tile_label", tileLabel(attempt.tile));
            row.put("start_ms", attempt.playback.startMs);
            if (attempt.discovery != null) {
                row.put("strategy", Discovery.name(attempt.discovery.strategy));
                row.put("reason_type", Discovery.name(attempt.discovery.reasonType));
                row.put("related_id", attempt.discovery.relatedId);
                row.put("related_title", attempt.discovery.relatedTitle);
            }
            if (duration > 0) row.put("duration_ms", duration);
            SQLiteDatabase db = getWritableDatabase();
            db.insertOrThrow("playback", null, row);
            attempt.logged = true;
            prune(db, System.currentTimeMillis());
        } catch (SQLException e) {
            Log.w(TAG, "Could not write playback start", e);
        }
    }

    boolean settle(Attempt attempt, long ended, FullPlayback.Completion completion, FullPlayback.Reason reason, Integer code) {
        if (!attempt.logged) return false;
        try {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues values = new ContentValues();
            values.put("ended", ended);
            if (attempt.playback.durationMs > 0) values.put("duration_ms", attempt.playback.durationMs);
            values.put("played_ms", attempt.playback.playedMs);
            if (completion != null) values.put("completion", completion.name().toLowerCase(Locale.ROOT));
            String endReason = reason.name().toLowerCase(Locale.ROOT);
            values.put("end_reason", code == null ? endReason : endReason + ":" + code);
            db.beginTransaction();
            try {
                int updated = db.update("playback", values, "id=? AND ended IS NULL", new String[]{attempt.id});
                db.setTransactionSuccessful();
                return updated != 0;
            } finally {
                db.endTransaction();
            }
        } catch (SQLException e) {
            Log.w(TAG, "Could not settle playback history", e);
            return false;
        }
    }

    private static String provider(ShelfItem item, boolean youtube) {
        return youtube ? ShelfItem.YOUTUBE : item.source == null ? "unknown" : item.source;
    }

    private static String contentId(ShelfItem item, String provider) {
        return ShelfItem.YOUTUBE.equals(provider) && item.youtubeId != null ? item.youtubeId : HomeActivity.feedId(item);
    }

    private static ContentValues identity(String profile, String mode, String provider, String id) {
        ContentValues values = new ContentValues();
        values.put("profile", profile);
        values.put("mode", mode);
        values.put("provider", provider);
        values.put("content_id", id);
        return values;
    }

    private static final String MUSIC_FAMILY = "music-family:", MUSIC_ARTIST = "music-artist:",
            MUSIC_UPLOAD = "music-upload:", MUSIC_CREDIT = "music-credit:", MUSIC_RECORDING = "music-recording:";
    private static final String TITLE_PARENT = "title-parent:";

    private static final String CARD = "feedback-card:";

    static final class FeedbackCard {
        final FeedbackCards.Vote vote;
        final ShelfItem item;
        final String tile;
        MusicListening.Love love;

        FeedbackCard(FeedbackCards.Vote vote, ShelfItem item, String tile) {
            this.vote = vote;
            this.item = item;
            this.tile = tile;
        }
    }

    List<FeedbackCard> feedbackCards(String profile, String mode) {
        String sql = "SELECT f.provider, f.content_id, f.value, f.ts, f.title, f.creator,"
                + " p.kind, p.channel_id, p.genre, p.tile, parent.feature, k.feature, card.feature, g.feature"
                + " FROM feedback f LEFT JOIN playback p ON p.rowid=(SELECT recent.rowid FROM playback recent"
                + " WHERE recent.profile=f.profile AND recent.mode=f.mode AND recent.provider=f.provider"
                + " AND recent.content_id=f.content_id ORDER BY recent.started DESC, recent.rowid DESC LIMIT 1)"
                + feedbackDetail("parent", "title-parent:") + feedbackDetail("k", "kind:")
                + feedbackDetail("card", CARD) + feedbackDetail("g", "genre:")
                + " WHERE f.profile=? AND f.mode=?";
        List<FeedbackCard> cards = new ArrayList<>();
        try (Cursor rows = getReadableDatabase().rawQuery(sql, new String[]{profile, mode})) {
            while (rows.moveToNext()) {
                String parent = rows.getString(10), kindFeature = rows.getString(11);
                JSONObject saved = new JSONObject();
                String snapshot = rows.getString(12);
                if (snapshot != null) {
                    try { saved = new JSONObject(snapshot.substring(CARD.length())); }
                    catch (org.json.JSONException ignored) { }
                }
                FeedbackCards.Vote vote = new FeedbackCards.Vote(rows.getString(0), rows.getString(1),
                        rows.getString(4), rows.getString(5), rows.getInt(2), rows.getLong(3),
                        Credits.character(saved, "cardKind"), rows.getString(6),
                        kindFeature == null ? null : kindFeature.substring("kind:".length()), parent != null);
                ShelfItem item = ShelfItem.fromJson(saved);
                item.title = vote.title == null || vote.title.isEmpty() ? vote.id : vote.title;
                if (item.channelName == null) item.channelName = vote.creator;
                if (item.channelId == null) item.channelId = rows.getString(7);
                String genre = rows.getString(13);
                if (item.musicGenre == null) item.musicGenre = genre == null ? rows.getString(8) : genre.substring(6);
                item.feedbackProvider = vote.provider;
                item.feedbackContentId = vote.id;
                item.youtubeId = Credits.character(saved, "videoId");
                if (item.youtubeId == null && ShelfItem.YOUTUBE.equals(vote.provider)) item.youtubeId = vote.id;
                if (vote.kind == FeedbackCards.Kind.SONGS) item.source = "music";
                else if (vote.kind == FeedbackCards.Kind.FILMS) {
                    String[] fields = parent == null ? new String[0] : parent.substring(TITLE_PARENT.length()).split("[|]", -1);
                    if (item.source == null) item.source = ShelfItem.YOUTUBE.equals(vote.provider)
                            ? TrendingClient.TRAILERS : vote.provider;
                    if (item.kind == null) item.kind = fields.length == 3 ? fields[0]
                            : "tv".equals(rows.getString(6)) || "kind:show".equals(kindFeature) ? "tv" : "movie";
                    if (item.trailerYear == 0 && fields.length == 3) {
                        try { item.trailerYear = Integer.parseInt(fields[1]); }
                        catch (NumberFormatException ignored) { }
                    }
                } else if (item.source == null) item.source = vote.provider;
                cards.add(new FeedbackCard(vote, item, saved.optString("tile", rows.getString(9))));
            }
            Map<String, MusicListening.Love> love = musicLove(profile, mode, System.currentTimeMillis());
            for (FeedbackCard card : cards) if (card.vote.kind == FeedbackCards.Kind.SONGS && card.vote.value == 1)
                card.love = love.get(recordingKey(card.item));
            return cards;
        } catch (SQLException e) {
            Log.w(TAG, "Could not load feedback cards", e);
            return null;
        }
    }

    static String recordingKey(ShelfItem item) {
        if (item.musicRecordingKey != null) return MusicVariety.songKey(item.musicRecordingKey);
        SongMatch.Upload upload = new SongMatch.Upload(item.channelName, item.title, item.musicUploadTitle);
        String key = SongVideo.recordingKey(upload.artist, upload.title);
        return key == null ? null : MusicVariety.songKey(key);
    }

    Map<String, MusicListening.Love> musicLove(String profile, String mode, long now) {
        Map<String, MusicListening.Love> love = new LinkedHashMap<>();
        Map<String, String> aliases = new LinkedHashMap<>();
        String[] scope = {profile, mode};
        try {
            for (ForYou.Vote vote : votes(profile, mode, now, false)) {
                if (vote.musicTitle == null || vote.musicArtist == null || !vote.id.startsWith("youtube:")) continue;
                String key = vote.musicRecordingKey;
                if (key == null) {
                    SongMatch.Upload upload = new SongMatch.Upload(vote.musicArtist, vote.musicTitle, vote.musicUpload);
                    key = SongVideo.recordingKey(upload.artist, upload.title);
                    if (key != null) key = MusicVariety.songKey(key);
                }
                if (key == null) continue;
                aliases.put(vote.id.substring(8), key);
                if (vote.value > 0) love.putIfAbsent(key, new MusicListening.Love(vote.at, vote.at));
            }
            if (love.isEmpty()) return love;
            Map<String, long[]> times = new LinkedHashMap<>();
            SQLiteDatabase db = getReadableDatabase();
            try (Cursor rows = db.rawQuery("SELECT recording_key, content_id, min(ts), max(ts) FROM feedback_event"
                    + " WHERE profile=? AND mode=? AND value=1 AND provider='youtube'"
                    + " GROUP BY recording_key, content_id", scope)) {
                while (rows.moveToNext()) {
                    String key = rows.isNull(0) ? aliases.get(rows.getString(1)) : rows.getString(0);
                    if (!love.containsKey(key)) continue;
                    long[] dates = times.get(key);
                    if (dates == null) times.put(key, new long[]{rows.getLong(2), rows.getLong(3)});
                    else {
                        dates[0] = Math.min(dates[0], rows.getLong(2));
                        dates[1] = Math.max(dates[1], rows.getLong(3));
                    }
                }
            }
            long since = Long.MAX_VALUE;
            for (Map.Entry<String, MusicListening.Love> entry : love.entrySet()) {
                long[] dates = times.get(entry.getKey());
                if (dates != null) entry.setValue(new MusicListening.Love(dates[0], dates[1]));
                since = Math.min(since, entry.getValue().latestLike);
            }
            for (Map.Entry<String, MusicListening.Love> entry : love.entrySet()) {
                String[] args = {profile, mode, entry.getKey(), Long.toString(entry.getValue().latestLike)};
                try (Cursor rows = db.rawQuery(ListeningSchema.PLAYS, args)) {
                    collectLove(rows, love, aliases, now);
                }
            }
            try (Cursor rows = db.rawQuery(ListeningSchema.PLAYS.replace("recording_key IS ?", "recording_key IS NULL"),
                    new String[]{profile, mode, Long.toString(since)})) {
                collectLove(rows, love, aliases, now);
            }
        } catch (SQLException e) {
            Log.w(TAG, "Could not read song listening history", e);
        }
        return love;
    }

    private static void collectLove(Cursor rows, Map<String, MusicListening.Love> love,
                                    Map<String, String> aliases, long now) {
        while (rows.moveToNext()) {
            String key = rows.getString(0);
            if (key == null) key = aliases.get(rows.getString(1));
            if (key == null) {
                SongMatch.Upload upload = new SongMatch.Upload(rows.getString(3), rows.getString(2), null);
                key = SongVideo.recordingKey(upload.artist, upload.title);
                if (key != null) key = MusicVariety.songKey(key);
            }
            MusicListening.Love score = love.get(key);
            if (score == null) continue;
            long played = rows.getLong(5);
            String reason = rows.getString(8), completion = rows.getString(7);
            if (reason != null && reason.startsWith("error")) continue;
            DayPart part = rows.isNull(9) ? MusicListening.part(rows.getLong(4)) : DayPart.valueOf(rows.getString(9));
            score.played(rows.getLong(4), now, played, rows.getLong(6), "completed".equals(completion),
                    "next".equals(reason) && played < 15_000 && completion == null, part);
        }
    }

    private static String feedbackDetail(String alias, String prefix) {
        return " LEFT JOIN feedback_delta " + alias + " ON " + alias + ".profile=f.profile AND "
                + alias + ".mode=f.mode AND " + alias + ".provider=f.provider AND " + alias
                + ".content_id=f.content_id AND " + alias + ".feature LIKE '" + prefix + "%'";
    }

    private static String cardSnapshot(ShelfItem item, String tile, ForYou.Vote vote) throws org.json.JSONException {
        String cardKind = item.music() && !item.mix() ? "song"
                : HomeActivity.filmTrailer(item) ? item.kind() : "video";
        JSONObject card = new JSONObject().put("cardKind", cardKind)
                .put("source", item.source).put("kind", item.kind()).put("tile", tile)
                .put("channelName", item.channelName).put("channelId", item.channelId)
                .put("catalogueId", item.catalogueId).put("facts", item.facts())
                .put("videoId", item.youtubeId)
                .put("trailerYear", item.trailerYear).put("trailerTitle", item.trailerTitle)
                .put("musicGenre", item.musicGenre).put("musicUploadTitle", item.musicUploadTitle)
                .put("musicRecordingKey", vote.musicRecordingKey == null ? item.musicRecordingKey : vote.musicRecordingKey)
                .put("musicSeconds", item.musicSeconds)
                .put("musicVersion", item.musicVersion).put("musicExplicit", item.musicExplicit)
                .put("musicDeezerArtist", item.musicDeezerArtist).put("musicTrackVerified", item.musicTrackVerified);
        // Plex artwork and stream URLs can carry account credentials.
        if (!ShelfItem.PLEX.equals(item.source)) card.put("posterUrl", item.posterUrl).put("imageUrl", item.imageUrl);
        return CARD + card;
    }

    List<String[]> likedTitles(String profile, String mode) {
        List<String[]> titles = new ArrayList<>();
        String sql = "SELECT f.title, d.feature, (SELECT p.kind FROM playback p WHERE p.profile=f.profile"
                + " AND p.mode=f.mode AND p.provider=f.provider AND p.content_id=f.content_id"
                + " ORDER BY p.started DESC LIMIT 1) FROM feedback f LEFT JOIN feedback_delta d"
                + " ON d.profile=f.profile AND d.mode=f.mode AND d.provider=f.provider AND d.content_id=f.content_id"
                + " AND d.feature LIKE 'title-parent:%' WHERE f.profile=? AND f.mode=? AND f.value=1"
                + " AND (d.feature IS NOT NULL OR EXISTS (SELECT 1 FROM playback k WHERE k.profile=f.profile"
                + " AND k.mode=f.mode AND k.provider=f.provider AND k.content_id=f.content_id"
                + " AND k.kind IN ('movie','tv'))) ORDER BY f.ts DESC LIMIT 200";
        try (Cursor rows = getReadableDatabase().rawQuery(sql, new String[]{profile, mode})) {
            while (rows.moveToNext()) {
                String name = rows.getString(0), feature = rows.getString(1), kind = rows.getString(2);
                if (name == null || name.isEmpty()) continue;
                String[] fields = feature == null ? new String[0] : feature.substring(TITLE_PARENT.length()).split("[|]", -1);
                if (fields.length == 3) titles.add(new String[]{name, fields[0], fields[1], fields[2]});
                else if ("movie".equals(kind) || "tv".equals(kind)) titles.add(new String[]{name, kind, "0", ""});
            }
        } catch (SQLException e) {
            Log.w(TAG, "Could not load liked titles", e);
        }
        return titles;
    }

    // Keep optional recording metadata with the current vote using the existing cascading delta table.
    private static void writeVoteDetail(SQLiteDatabase db, ContentValues identity, String feature) {
        ContentValues detail = new ContentValues(identity);
        detail.put("feature", feature);
        detail.put("affinity", 0);
        detail.put("session", 0);
        db.insertOrThrow("feedback_delta", null, detail);
    }

    boolean writeVote(String profile, String mode, ShelfItem item, String tile, ForYou.Vote vote) {
        String provider = item.feedbackProvider == null ? provider(item, item.youtubeId != null) : item.feedbackProvider;
        String id = item.feedbackContentId == null ? contentId(item, provider) : item.feedbackContentId;
        ContentValues event = identity(profile, mode, provider, id);
        event.put("ts", vote.at);
        event.put("value", vote.value);
        if (item.music() && !item.mix())
            event.put("recording_key", vote.musicRecordingKey == null ? recordingKey(item) : vote.musicRecordingKey);
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                if (vote.value == 0) db.delete("feedback", ITEM, new String[]{profile, mode, provider, id});
                else {
                    ContentValues row = new ContentValues(event);
                    row.remove("recording_key");
                    row.put("title", HomeActivity.filmTrailer(item) ? item.catalogueTitle().name : item.title);
                    row.put("creator", item.pillChannelName());
                    db.replaceOrThrow("feedback", null, row);
                    try { writeVoteDetail(db, identity(profile, mode, provider, id), cardSnapshot(item, tile, vote)); }
                    catch (org.json.JSONException e) { Log.w(TAG, "Could not encode feedback card", e); }
                    if (HomeActivity.filmTrailer(item)) {
                        LookupTitle title = item.catalogueTitle();
                        JSONObject cached = Credits.cachedTitle(app, item);
                        String parent = DiscoveryMetadata.titleParent(item, cached == null ? null : cached.optJSONObject("consensus"));
                        writeVoteDetail(db, identity(profile, mode, provider, id), TITLE_PARENT + item.kind() + "|"
                                + item.lookupYear(title) + "|" + (parent == null ? "" : parent));
                    }
                    if (vote.musicRecordingKey != null)
                        writeVoteDetail(db, identity(profile, mode, provider, id), MUSIC_RECORDING + vote.musicRecordingKey);
                    if (vote.musicFamily != null)
                        writeVoteDetail(db, identity(profile, mode, provider, id), MUSIC_FAMILY + MusicGenre.id(vote.musicFamily));
                    if (vote.musicArtistId > 0)
                        writeVoteDetail(db, identity(profile, mode, provider, id), MUSIC_ARTIST + vote.musicArtistId);
                    if (vote.musicUpload != null)
                        writeVoteDetail(db, identity(profile, mode, provider, id), MUSIC_UPLOAD + vote.musicUpload);
                    if (vote.musicCredits != null) for (String credit : vote.musicCredits)
                        writeVoteDetail(db, identity(profile, mode, provider, id), MUSIC_CREDIT + credit);
                    for (Map.Entry<String, ForYou.VoteDelta> entry : vote.deltas.entrySet()) {
                        ContentValues delta = identity(profile, mode, provider, id);
                        delta.put("feature", entry.getKey());
                        delta.put("affinity", entry.getValue().affinity);
                        delta.put("session", entry.getValue().session);
                        db.insertOrThrow("feedback_delta", null, delta);
                    }
                }
                db.insertOrThrow("feedback_event", null, event);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            return true;
        } catch (SQLException e) {
            Log.w(TAG, "Could not write playback feedback", e);
            return false;
        }
    }

    void readVotes(String profile, String mode, ForYou feed) {
        for (ForYou.Vote vote : votes(profile, mode, 0, false)) feed.applyVote(vote);
    }

    List<ForYou.Vote> sharedLikes(String profile, String mode, long now) {
        return votes(profile, mode, now, true);
    }

    List<ForYou.Vote> coupleLikes(String profile, String mode, long now) {
        return votes(profile, mode, now, true, 0);
    }

    private List<ForYou.Vote> votes(String profile, String mode, long now, boolean shared) {
        return votes(profile, mode, now, shared, now - SharedLikes.WINDOW);
    }

    private List<ForYou.Vote> votes(String profile, String mode, long now, boolean shared, long since) {
        Map<String, ForYou.Vote> votes = new LinkedHashMap<>();
        String sql = "SELECT f.provider, f.content_id, f.value, f.ts, d.feature, d.affinity, d.session, f.creator, f.title"
                + " FROM feedback f LEFT JOIN feedback_delta d USING(profile, mode, provider, content_id)"
                + " WHERE f.profile=? AND f.mode=?";
        String[] args = {profile, mode};
        if (shared) {
            sql += " AND f.provider='youtube' AND f.value=1 AND f.ts>=? AND f.ts<=?"
                    + " AND EXISTS (SELECT 1 FROM feedback_delta k WHERE k.profile=f.profile AND k.mode=f.mode"
                    + " AND k.provider=f.provider AND k.content_id=f.content_id AND k.feature='kind:music')"
                    + " ORDER BY f.ts DESC, f.content_id";
            args = new String[]{profile, mode, Long.toString(since), Long.toString(now)};
        }
        try (Cursor rows = getReadableDatabase().rawQuery(sql, args)) {
            while (rows.moveToNext()) {
                String id = rows.getString(1);
                if (ShelfItem.YOUTUBE.equals(rows.getString(0))) id = ShelfItem.YOUTUBE + ":" + id;
                ForYou.Vote vote = votes.get(id);
                if (vote == null) {
                    vote = new ForYou.Vote(id, rows.getInt(2), rows.getLong(3));
                    votes.put(id, vote);
                }
                if (!rows.isNull(4)) {
                    String feature = rows.getString(4);
                    if (feature.startsWith(MUSIC_RECORDING)) {
                        vote.musicRecordingKey = feature.substring(MUSIC_RECORDING.length());
                        continue;
                    }
                    if (feature.startsWith(MUSIC_FAMILY)) {
                        String familyId = feature.substring(MUSIC_FAMILY.length());
                        for (MusicGenre.Family family : MusicGenre.Family.values())
                            if (MusicGenre.id(family).equals(familyId)) vote.musicFamily = family;
                        continue;
                    }
                    if (feature.startsWith(MUSIC_ARTIST)) {
                        try { vote.musicArtistId = Long.parseLong(feature.substring(MUSIC_ARTIST.length())); }
                        catch (NumberFormatException ignored) { }
                        continue;
                    }
                    if (feature.startsWith(MUSIC_UPLOAD)) {
                        vote.musicUpload = feature.substring(MUSIC_UPLOAD.length());
                        continue;
                    }
                    if (feature.startsWith(MUSIC_CREDIT)) {
                        if (vote.musicCredits == null) vote.musicCredits = new ArrayList<>();
                        vote.musicCredits.add(feature.substring(MUSIC_CREDIT.length()));
                        continue;
                    }
                    if (feature.startsWith(TITLE_PARENT) || feature.startsWith(CARD)) continue;
                    vote.deltas.put(feature, new ForYou.VoteDelta(rows.getDouble(5), rows.getDouble(6)));
                    if ("kind:music".equals(feature)) {
                        vote.musicArtist = rows.getString(7);
                        vote.musicTitle = rows.getString(8);
                    } else if (feature.startsWith("genre:")) vote.musicGenre = feature.substring(6);
                }
            }
        }
        return new ArrayList<>(votes.values());
    }

    private void prune(SQLiteDatabase db, long now) {
        if (lastPrune < 0) {
            try (Cursor row = db.rawQuery("SELECT last_prune FROM history_meta", null)) {
                lastPrune = row.moveToFirst() ? row.getLong(0) : 0;
            }
        }
        if (now - lastPrune < ForYou.DAY) return;
        long cutoff = now - HistoryRetention.MAX_AGE;
        db.beginTransaction();
        try {
            List<String[]> scopes = new ArrayList<>();
            try (Cursor rows = db.rawQuery(HistoryRetention.SCOPES, null)) {
                while (rows.moveToNext())
                    scopes.add(new String[]{rows.getString(0), rows.getString(1)});
            }
            for (String[] scope : scopes) {
                String profile = scope[0], mode = scope[1];
                // Either limit expires a row: older than 180 days, or beyond the newest 20,000 in this scope.
                db.delete("playback", HistoryRetention.PRUNE_SCOPE,
                        new String[]{profile, mode, Long.toString(cutoff), profile, mode});
            }
            MixStore.expire(db, now);
            db.execSQL("UPDATE history_meta SET last_prune=?", new Object[]{now});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        lastPrune = now;
    }

    private String tileLabel(String tile) {
        if (tile == null) return null;
        if (AppPrefs.SETTINGS_TILE.equals(tile)) return "Settings";
        try {
            android.content.pm.PackageManager pm = app.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(tile, 0)).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return tile;
        }
    }

    void logStats() {
        String sql = "WITH scopes AS (SELECT profile, mode FROM playback UNION SELECT profile, mode FROM feedback"
                + " UNION SELECT profile, mode FROM feedback_event)"
                + " SELECT profile, mode,"
                + " (SELECT count(*) FROM playback p WHERE p.profile=s.profile AND p.mode=s.mode),"
                + " (SELECT coalesce(title,'') || '|' || coalesce(completion,'') || '|' || coalesce(played_ms,'')"
                + " || '|' || coalesce(end_reason,'') FROM playback p WHERE p.profile=s.profile AND p.mode=s.mode"
                + " ORDER BY started DESC, id DESC LIMIT 1),"
                + " (SELECT count(*) FROM feedback f WHERE f.profile=s.profile AND f.mode=s.mode AND value=1),"
                + " (SELECT count(*) FROM feedback f WHERE f.profile=s.profile AND f.mode=s.mode AND value=-1)"
                + " FROM scopes s ORDER BY profile, mode";
        try (Cursor rows = getReadableDatabase().rawQuery(sql, null)) {
            while (rows.moveToNext()) {
                String last = rows.isNull(3) ? "-" : rows.getString(3).replace('\n', ' ').replace('\r', ' ');
                Log.i(TAG, "history: " + rows.getString(0) + ":" + rows.getString(1)
                        + " playback=" + rows.getLong(2) + " last=" + last
                        + " votes=+" + rows.getLong(4) + "/-" + rows.getLong(5));
            }
        } catch (SQLException e) {
            Log.w(TAG, "Could not read history stats", e);
        }
    }

    boolean deleteScope(HistoryScope scope) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            String where = scope.where();
            String[] args = scope.args();
            db.beginTransaction();
            try {
                db.delete("playback", where, args);
                db.delete("feedback", where, args);
                db.delete("feedback_event", where, args);
                db.delete("catalogue_route", where == null ? "profile<>''" : "profile<>'' AND (" + where + ")", args);
                db.execSQL(CatalogueSchema.ORPHANS);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            boolean ranking = ForYouStore.deleteScope(app, scope);
            boolean rotation = HomeActivity.clearRotation(app, scope);
            boolean finder = ModeEffects.clearFinder(app, scope);
            return ranking && rotation && finder;
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not delete playback history", e);
            return false;
        }
    }

    static final class Export {
        final File folder;
        long playback, votes, events, watchlist;

        Export(File folder) { this.folder = folder; }
    }

    Export exportHistory() throws IOException {
        File root = app.getExternalFilesDir("exports");
        if (root == null) throw new IOException("Export storage is unavailable");
        java.time.LocalDateTime minute = java.time.LocalDateTime.now();
        java.time.format.DateTimeFormatter format = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm", Locale.ROOT);
        File target = new File(root, format.format(minute));
        while (target.exists()) {
            minute = minute.plusMinutes(1);
            target = new File(root, format.format(minute));
        }
        File staging = new File(root, ".export-" + UUID.randomUUID());
        if (!staging.mkdir()) throw new IOException("Could not create export folder");
        try {
            Export result = new Export(target);
            List<AppPrefs.Profile> profiles = AppPrefs.profiles(app);
            Map<String, String> names = new HashMap<>(), modes = new HashMap<>(), labels = new HashMap<>();
            for (AppPrefs.Profile profile : profiles) {
                names.put(profile.id, profile.name);
                for (ViewingModes.Mode mode : ModePrefs.get(app, profile.id).modes)
                    modes.put(profile.id + ":" + mode.id, mode.name);
            }
            SQLiteDatabase db = getReadableDatabase();
            try (BufferedWriter out = writer(staging, "fullscreen_history.jsonl");
                 Cursor rows = db.rawQuery("SELECT started, ended, profile, mode, title, creator, genre, kind, tile,"
                         + " completion, played_ms, duration_ms, end_reason, url, tile_label, " + DiscoverySchema.COLUMNS
                         + ", recommended_at FROM playback ORDER BY profile, mode, started, id", null)) {
                while (rows.moveToNext()) {
                    String tile = rows.getString(14);
                    if (tile == null) {
                        String pkg = rows.getString(8);
                        if (!labels.containsKey(pkg)) labels.put(pkg, tileLabel(pkg));
                        tile = labels.get(pkg);
                    }
                    writeLine(out, HistoryExport.playbackLine(number(rows, 0), number(rows, 1),
                            name(names, rows.getString(2)), modeName(modes, rows),
                            rows.getString(4), rows.getString(5), rows.getString(6), rows.getString(7), tile,
                            rows.getString(9), number(rows, 10), number(rows, 11), rows.getString(12), rows.getString(13),
                            rows.getString(15), rows.getString(16), rows.getString(17), rows.getString(18), number(rows, 19)));
                    result.playback++;
                }
            }
            try (BufferedWriter out = writer(staging, "likes_dislikes.jsonl")) {
                result.votes = exportVotes(db, out, names, modes, false);
                result.events = exportVotes(db, out, names, modes, true);
            }
            try (BufferedWriter out = writer(staging, "watchlist.json")) {
                out.write("[");
                boolean first = true;
                for (AppPrefs.Profile profile : profiles) {
                    if (!first) out.write(",");
                    first = false;
                    out.write("\n{\"profile\":");
                    StringBuilder quoted = new StringBuilder();
                    Watchlist.quote(quoted, profile.name);
                    out.write(quoted.toString());
                    out.write(",\"entries\":[");
                    boolean firstEntry = true;
                    for (Watchlist.Entry entry : WatchlistStore.get(app, profile.id).entries()) {
                        if (!firstEntry) out.write(",");
                        firstEntry = false;
                        out.write(HistoryExport.object("title", entry.title, "year", entry.year > 0 ? entry.year : null,
                                "source", entry.source, "saved_at", HistoryExport.time(entry.savedAt)));
                        result.watchlist++;
                    }
                    out.write("]}");
                }
                out.write("\n]\n");
            }
            try (BufferedWriter out = writer(staging, "README.txt")) {
                out.write("Bedroom TV history export\n\n"
                        + "fullscreen_history.jsonl has one playback attempt per line.\n"
                        + "started, ended, recommended_at: UTC times in ISO 8601.\n"
                        + "profile, mode: display names, with saved IDs for deleted profiles or modes.\n"
                        + "title, creator, genre, kind: video metadata. tile: app label, or package ID if unavailable.\n"
                        + "completion: opened, partial, mostly, or completed.\n"
                        + "played_seconds: observed play time. duration_seconds: total video length.\n"
                        + "end_reason: ended, next, previous, exit, or error (possibly followed by a player code).\n"
                        + "url: video address where available. null means a value was unavailable or unrecorded.\n"
                        + "strategy and reason_type describe the recommendation. related_id and related_title identify its reference.\n\n"
                        + "likes_dislikes.jsonl: type is current (saved vote) or event (a change).\n"
                        + "provider and content_id identify the video. value: 1 liked, -1 disliked, 0 cleared.\n"
                        + "time: UTC vote time. title and creator are included for current votes when available.\n\n"
                        + "watchlist.json: entries grouped by profile with title, release year, source and UTC saved_at.\n");
            }
            if (target.exists() || !staging.renameTo(target)) throw new IOException("Could not finish export");
            return result;
        } finally {
            File[] files = staging.listFiles();
            if (files != null) for (File file : files) file.delete();
            if (staging.exists()) staging.delete();
        }
    }

    private static long exportVotes(SQLiteDatabase db, BufferedWriter out, Map<String, String> names,
                                    Map<String, String> modes, boolean events) throws IOException {
        String query = "SELECT ts, value, profile, mode, provider, content_id, "
                + (events ? "NULL, NULL FROM feedback_event ORDER BY ts, id"
                          : "title, creator FROM feedback ORDER BY ts, profile, mode, provider, content_id");
        long count = 0;
        try (Cursor rows = db.rawQuery(query, null)) {
            while (rows.moveToNext()) {
                writeLine(out, HistoryExport.object("type", events ? "event" : "current",
                        "time", HistoryExport.time(number(rows, 0)), "value", rows.getInt(1),
                        "profile", name(names, rows.getString(2)), "mode", modeName(modes, rows),
                        "provider", rows.getString(4), "content_id", rows.getString(5),
                        "title", rows.getString(6), "creator", rows.getString(7)));
                count++;
            }
        }
        return count;
    }

    private static String modeName(Map<String, String> modes, Cursor row) {
        String mode = row.getString(3);
        String label = modes.get(row.getString(2) + ":" + mode);
        if (label != null) return label;
        return ViewingModes.DEFAULT.equals(mode) ? "Just Me" : mode;
    }

    private static String name(Map<String, String> names, String id) {
        String label = names.get(id);
        return label == null ? id : label;
    }

    private static Long number(Cursor rows, int column) {
        return rows.isNull(column) ? null : rows.getLong(column);
    }

    private static BufferedWriter writer(File folder, String name) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(new FileOutputStream(new File(folder, name)), StandardCharsets.UTF_8));
    }

    private static void writeLine(BufferedWriter out, String line) throws IOException {
        out.write(line);
        out.newLine();
    }
}
