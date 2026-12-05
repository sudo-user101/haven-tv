package com.homeswitch.launcher;

import android.content.Context;
import android.util.AtomicFile;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayDeque;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** One serial worker owns ranking, event ordering and on-disk state for every profile and mode. */
final class ForYouStore {
    private static final Handler CLOCK = new Handler(Looper.getMainLooper());
    private static final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private static boolean running;
    private static final Map<String, State> states = new HashMap<>();
    static synchronized void enqueue(final Runnable task) {
        queue.addLast(task);
        if (!running) next();
    }

    private static synchronized void next() {
        final Runnable task = queue.pollFirst();
        running = task != null;
        if (!running) return;
        Workers.IO.execute(new Runnable() {
            @Override public void run() {
                try { task.run(); }
                finally { next(); }
            }
        });
    }

    interface Work { void run(ForYou feed); }

    /** Work on this profile's For You as seen by its active viewing mode (Just Me = the profile's own). */
    static void submit(Context context, String profile, boolean changed, Work work) {
        submit(context, profile, ModePrefs.get(context, profile).active.id, changed, work);
    }

    static void submit(Context context, final String profile, final String mode, final boolean changed, final Work work) {
        final Context app = context.getApplicationContext();
        final String scope = ModeTastes.scope(profile, mode);
        enqueue(new Runnable() { @Override public void run() {
            State state = states.get(scope);
            if (state == null) {
                state = new State(new File(app.getFilesDir(), "for-you-" + scope + ".json"));
                states.put(scope, state);
            }
            state.feed.liked.clear();
            ModeTastes tastes = ModePrefs.tastes(app, profile, mode);
            for (String genre : tastes.genres)
                state.feed.liked.add(genre.toLowerCase(java.util.Locale.ROOT));
            state.feed.full.favouriteArtists(tastes.artists);
            state.feed.full.songTastes(tastes);
            if (!state.votesLoaded) {
                try {
                    HistoryDb.get(app).readVotes(profile, mode, state.feed);
                    state.votesLoaded = true;
                } catch (android.database.SQLException e) {
                    android.util.Log.w("HomeLauncher", "Could not read playback feedback", e);
                }
            }
            work.run(state.feed);
            if (changed) state.schedule();
        } });
    }

    static void reset(Context context, String profile) {
        final Context app = context.getApplicationContext();
        final String mode = ModePrefs.get(app, profile).active.id;
        final HistoryScope scope = new HistoryScope(profile, mode);
        submit(app, profile, mode, true, new Work() { @Override public void run(ForYou feed) {
            feed.resetImplicit();
            Feeds feeds = Feeds.get(app);
            feeds.music.clearHistory(app, feeds, scope);
        } });
    }

    /** Called on the serial worker, in order with playback, votes and pending affinity writes. */
    static boolean deleteScope(Context context, HistoryScope scope) {
        for (Map.Entry<String, State> entry : states.entrySet()) {
            if (!scope.matchesRanking(entry.getKey())) continue;
            State state = entry.getValue();
            state.feed.reset();
            if (state.pending != null) CLOCK.removeCallbacks(state.pending);
            state.pending = null;
            state.votesLoaded = false;
        }
        Feeds feeds = Feeds.get(context);
        feeds.music.clearHistory(context, feeds, scope);
        File[] files = context.getFilesDir().listFiles();
        if (files == null) return false;
        boolean deleted = true;
        String prefix = "for-you-";
        for (File file : files) {
            String name = file.getName();
            int end = name.lastIndexOf(".json");
            if (!name.startsWith(prefix) || end < prefix.length()) continue;
            String suffix = name.substring(end);
            if (!suffix.equals(".json") && !suffix.equals(".json.bak") && !suffix.equals(".json.new")) continue;
            if (scope.matchesRanking(name.substring(prefix.length(), end)) && !file.delete() && file.exists())
                deleted = false;
        }
        return deleted;
    }

    static java.util.Set<String> shows(ForYou feed, Feeds feeds) {
        java.util.Set<String> shows = new java.util.HashSet<>();
        Map<String, String> known = null;
        for (Map.Entry<String, ForYou.Seen> entry : feed.history.entrySet()) {
            ForYou.Seen seen = entry.getValue();
            String title = seen.show;
            // Legacy history recorded a full-screen playback without a matching home impression.
            if (title == null && seen.played > seen.impressed) {
                if (known == null) known = feeds.cachedShowTitles();
                title = known.get(entry.getKey());
            }
            if (title != null && !title.trim().isEmpty()) shows.add(title.trim());
        }
        return shows;
    }

    private static final class State {
        final AtomicFile file;
        final ForYou feed = new ForYou();
        Runnable pending;
        boolean votesLoaded;

        State(File path) {
            file = new AtomicFile(path);
            try {
                JSONObject json = new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
                JSONArray scores = json.getJSONArray("affinities");
                for (int i = 0; i < scores.length() && i < 2000; i++) {
                    JSONArray a = scores.getJSONArray(i);
                    feed.affinities.put(a.getString(0), new ForYou.Affinity(a.getDouble(1), a.getLong(2)));
                }
                JSONArray history = json.getJSONArray("history");
                for (int i = 0; i < history.length() && i < 2000; i++) {
                    JSONArray a = history.getJSONArray(i);
                    ForYou.Seen s = new ForYou.Seen();
                    s.impressed = a.getLong(1);
                    s.watched = a.getLong(2);
                    s.impressions = a.getInt(3);
                    s.played = a.optLong(4, s.impressed);
                    s.show = a.isNull(5) ? null : a.optString(5, null);
                    s.showAt = a.optLong(6);
                    s.fullShown = a.optInt(7);
                    s.lastFull = a.optLong(8);
                    s.skips = a.optInt(9);
                    s.lastSkip = a.optLong(10);
                    s.completes = a.optInt(11);
                    s.lastComplete = a.optLong(12);
                    s.recording = a.isNull(13) ? null : a.optString(13, null);
                    s.musicPlayedAt = a.optLong(14);
                    JSONArray skips = a.optJSONArray(15);
                    if (skips != null) for (int j = 0; j < skips.length(); j++)
                        s.skipTimes.addLast(skips.getLong(j));
                    s.completedChannel = a.isNull(16) ? null : a.optString(16, null);
                    s.completedGenre = a.isNull(17) ? null : a.optString(17, null);
                    s.previousMusicComplete = a.optLong(18, s.completes >= 2 ? s.lastComplete : 0);
                    s.musicArtist = a.isNull(19) ? null : a.optString(19, null);
                    feed.history.put(a.getString(0), s);
                }
                JSONArray variety = json.optJSONArray("musicVariety");
                for (int i = 0; variety != null && i < variety.length(); i++) {
                    JSONArray row = variety.getJSONArray(i);
                    MusicVariety.Part part = feed.full.variety.part(row.getString(0),
                            MusicSequence.Target.valueOf(row.getString(1)));
                    if (!row.isNull(2)) part.lead = MusicGenre.Family.valueOf(row.getString(2));
                    part.picks = row.getInt(3);
                    part.leadPicks = row.getInt(4);
                    part.likes = row.getInt(5);
                    part.discoveries = row.getInt(6);
                    part.crossGenre = row.getInt(7);
                    part.lastLiked = row.getBoolean(8);
                    part.starPicks = row.optInt(9);
                    part.guestRun = row.optInt(10);
                    part.guestGoal = row.optInt(11, 1);
                    part.band = row.optInt(12);
                    part.starAt = row.optLong(13);
                    String genre = row.optString(14, "");
                    if (!genre.isEmpty()) part.starSong = new MusicSequence.Song(part.band, genre, null, null, null);
                }
                JSONArray chances = json.optJSONArray("musicChances");
                for (int i = 0; chances != null && i < chances.length(); i++) {
                    JSONArray row = chances.getJSONArray(i);
                    feed.full.chances.put(row.getString(0), new MusicListening.Chance(row.getLong(1),
                            row.getString(2), row.getBoolean(3)));
                }
                JSONArray rare = json.optJSONArray("rareSongs");
                for (int i = 0; rare != null && i < rare.length(); i++) {
                    JSONArray row = rare.getJSONArray(i);
                    feed.full.rarePlays.put(row.getString(0), row.getLong(1));
                }
                JSONArray listens = json.optJSONArray("privateListens");
                for (int i = 0; listens != null && i < listens.length(); i++) {
                    JSONArray row = listens.getJSONArray(i);
                    String key = row.getString(0);
                    java.util.List<MusicListening.Play> plays = feed.full.privateListens.get(key);
                    if (plays == null) {
                        plays = new java.util.ArrayList<>();
                        feed.full.privateListens.put(key, plays);
                    }
                    plays.add(new MusicListening.Play(row.getLong(1), row.getLong(2), row.getLong(3),
                            row.getBoolean(4), row.getBoolean(5)));
                }
                JSONArray musicHeard = json.optJSONArray("musicHeard");
                for (int i = 0; musicHeard != null && i < musicHeard.length(); i++) {
                    JSONArray row = musicHeard.getJSONArray(i);
                    feed.full.variety.heard(row.getString(0), row.getString(1), MusicSequence.Target.valueOf(row.getString(2)));
                }
                if (musicHeard == null) for (ForYou.Seen seen : feed.history.values()) {
                    long at = Math.max(seen.musicPlayedAt, seen.lastFull);
                    if (seen.recording != null && at > 0)
                        feed.full.musicHeard(seen.recording, MusicSequence.window(at, true, false));
                }
                feed.full.variety.prune(MusicSequence.day(System.currentTimeMillis()));
                JSONArray anchors = json.optJSONArray("discoveryAnchors");
                for (int i = 0; anchors != null && i < anchors.length() && i < Discovery.ANCHOR_LIMIT; i++) {
                    JSONArray a = anchors.getJSONArray(i);
                    java.util.Set<String> credits = new java.util.LinkedHashSet<>();
                    JSONArray keys = a.getJSONArray(3);
                    for (int j = 0; j < keys.length() && j < 12; j++) credits.add(keys.getString(j));
                    feed.discovery.remember(a.getString(0), new Discovery.Identity(a.getString(1), a.getString(2), credits));
                }
                JSONArray heard = json.optJSONArray("mixHeard");
                if (heard != null) for (int i = 0; i < heard.length() && i < 1500; i++) {
                    JSONArray track = heard.getJSONArray(i);
                    feed.full.heardInMix(track.getString(0), track.getLong(1));
                }
                JSONArray parents = json.optJSONArray("parentLast");
                if (parents != null) for (int i = 0; i < parents.length() && i < FullRotation.PARENT_LIMIT; i++) {
                    JSONArray parent = parents.getJSONArray(i);
                    feed.full.parentLast.put(parent.getString(0), parent.getLong(1));
                }
                JSONArray artists = json.optJSONArray("heardArtists");
                for (int i = 0; artists != null && i < artists.length() && i < ForYou.HEARD_ARTIST_LIMIT; i++)
                    feed.heardArtist(artists.optString(i, null));
                JSONArray burstArtists = json.optJSONArray("burstFamiliar");
                for (int i = 0; burstArtists != null && i < burstArtists.length() && i < ForYou.HEARD_ARTIST_LIMIT; i++) {
                    JSONArray artist = burstArtists.getJSONArray(i);
                    feed.full.rememberBurstArtist(artist.getString(0), artist.getLong(1));
                }
                feed.familiarPercent = Math.max(40, Math.min(80, json.optInt("musicFamiliar", MusicSequence.INITIAL_FAMILIAR)));
                JSONArray songs = json.optJSONArray("music");
                if (songs != null) for (int i = 0; i < songs.length() && i < 40; i++) {
                    JSONArray song = songs.getJSONArray(i);
                    feed.rememberMusic(song.getString(0), song.getString(1));
                }
                JSONArray recent = json.optJSONArray("recent");
                if (recent != null) for (int i = 0; i < recent.length() && i < 7; i++) {
                    JSONArray a = recent.getJSONArray(i);
                    feed.append(new ForYou.Item(a.getString(0), a.isNull(1) ? null : a.getString(1),
                            a.isNull(2) ? null : a.getString(2), null, null, 0, 0));
                }
            } catch (java.io.FileNotFoundException e) {
                // A new profile has no history yet.
            } catch (Exception e) {
                feed.reset();
                android.util.Log.w("HomeLauncher", "Could not read For You history", e);
            }
        }

        void schedule() {
            if (pending != null) CLOCK.removeCallbacks(pending);
            pending = new Runnable() {
                @Override public void run() {
                    final Runnable scheduled = this;
                    enqueue(new Runnable() {
                        @Override public void run() {
                            if (pending != scheduled) return;
                            pending = null;
                            write();
                        }
                    });
                }
            };
            CLOCK.postDelayed(pending, 1200);
        }

        void write() {
            FileOutputStream output = null;
            try {
                feed.prune(System.currentTimeMillis());
                JSONArray scores = new JSONArray(), history = new JSONArray();
                for (Map.Entry<String, ForYou.Affinity> entry : feed.affinities.entrySet()) {
                    ForYou.Affinity a = entry.getValue();
                    scores.put(new JSONArray().put(entry.getKey()).put(a.score).put(a.at));
                }
                for (Map.Entry<String, ForYou.Seen> entry : feed.history.entrySet()) {
                    ForYou.Seen s = entry.getValue();
                    JSONArray row = new JSONArray().put(entry.getKey()).put(s.impressed).put(s.watched)
                            .put(s.impressions).put(s.played).put(s.show).put(s.showAt);
                    if (s.fullShown > 0 || s.skips > 0 || s.completes > 0 || s.musicPlayedAt > 0) {
                        row.put(s.fullShown).put(s.lastFull).put(s.skips).put(s.lastSkip)
                                .put(s.completes).put(s.lastComplete).put(s.recording).put(s.musicPlayedAt)
                                .put(new JSONArray(s.skipTimes)).put(s.completedChannel).put(s.completedGenre)
                                .put(s.previousMusicComplete).put(s.musicArtist);
                    }
                    history.put(row);
                }
                JSONArray parents = new JSONArray();
                for (Map.Entry<String, Long> parent : feed.full.parentLast.entrySet())
                    parents.put(new JSONArray().put(parent.getKey()).put(parent.getValue()));
                JSONArray recent = new JSONArray();
                for (ForYou.Item item : feed.recent) {
                    recent.put(new JSONArray().put(item.id).put(item.channel).put(item.genre));
                }
                JSONArray songs = new JSONArray();
                for (Map.Entry<String, String> song : feed.music.entrySet())
                    songs.put(new JSONArray().put(song.getKey()).put(song.getValue()));
                JSONArray heard = new JSONArray();
                for (Map.Entry<String, Long> track : feed.full.mixHeard.entrySet())
                    heard.put(new JSONArray().put(track.getKey()).put(track.getValue()));
                JSONArray anchors = new JSONArray();
                JSONArray burstArtists = new JSONArray();
                for (Map.Entry<String, Long> artist : feed.burstFamiliar.entrySet())
                    burstArtists.put(new JSONArray().put(artist.getKey()).put(artist.getValue()));
                for (Map.Entry<String, Discovery.Identity> anchor : feed.discovery.anchors.entrySet()) {
                    Discovery.Identity identity = anchor.getValue();
                    anchors.put(new JSONArray().put(anchor.getKey()).put(identity.id).put(identity.title)
                            .put(new JSONArray(identity.credits)));
                }
                JSONArray variety = new JSONArray();
                for (Map.Entry<String, Map<MusicSequence.Target, MusicVariety.Part>> day
                        : feed.full.variety.days.entrySet()) {
                    for (Map.Entry<MusicSequence.Target, MusicVariety.Part> entry : day.getValue().entrySet()) {
                        MusicVariety.Part part = entry.getValue();
                        variety.put(new JSONArray().put(day.getKey()).put(entry.getKey().name())
                                .put(part.lead == null ? JSONObject.NULL : part.lead.name()).put(part.picks)
                                .put(part.leadPicks).put(part.likes).put(part.discoveries).put(part.crossGenre)
                                .put(part.lastLiked).put(part.starPicks).put(part.guestRun).put(part.guestGoal)
                                .put(part.band).put(part.starAt).put(part.starSong == null ? "" : part.starSong.genre));
                    }
                }
                JSONArray musicHeard = new JSONArray();
                for (Map.Entry<MusicSequence.Target, Map<String, String>> part : feed.full.variety.heard.entrySet())
                    for (Map.Entry<String, String> song : part.getValue().entrySet())
                        musicHeard.put(new JSONArray().put(song.getKey()).put(song.getValue()).put(part.getKey().name()));
                JSONArray chances = new JSONArray(), rare = new JSONArray();
                for (Map.Entry<String, MusicListening.Chance> entry : feed.full.chances.entrySet()) {
                    MusicListening.Chance chance = entry.getValue();
                    chances.put(new JSONArray().put(entry.getKey()).put(chance.at).put(chance.day).put(chance.used));
                }
                for (Map.Entry<String, Long> entry : feed.full.rarePlays.entrySet())
                    rare.put(new JSONArray().put(entry.getKey()).put(entry.getValue()));
                JSONArray listens = new JSONArray();
                long now = System.currentTimeMillis();
                for (Map.Entry<String, java.util.List<MusicListening.Play>> entry : feed.full.privateListens.entrySet())
                    for (MusicListening.Play play : entry.getValue()) if (now - play.started < HistoryRetention.MAX_AGE)
                        listens.put(new JSONArray().put(entry.getKey()).put(play.started).put(play.played)
                                .put(play.duration).put(play.completed).put(play.earlySkip));
                JSONObject json = new JSONObject().put("privateListens", listens).put("musicChances", chances).put("rareSongs", rare).put("musicVariety", variety).put("musicHeard", musicHeard).put("discoveryAnchors", anchors).put("mixHeard", heard).put("affinities", scores).put("history", history)
                        .put("recent", recent).put("music", songs).put("parentLast", parents)
                        .put("musicFamiliar", feed.familiarPercent).put("heardArtists", new JSONArray(feed.heardArtists))
                        .put("burstFamiliar", burstArtists);
                output = file.startWrite();
                output.write(json.toString().getBytes(StandardCharsets.UTF_8));
                file.finishWrite(output);
            } catch (Exception e) {
                if (output != null) file.failWrite(output);
                android.util.Log.w("HomeLauncher", "Could not save For You history", e);
            }
        }
    }
}
