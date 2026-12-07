package com.homeswitch.launcher;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.WeakHashMap;

/** Full-screen and music rotation. All mutable state is owned by the For You worker. */
final class FullRotation {
    private static final int TOP = 8;
    static final int REFILL_BELOW = 10, PARENT_LIMIT = 6000;
    private static final long DAY = ForYou.DAY;
    private static final long RAPID_WINDOW = 20_000;
    private static final int SHOWN = 1, SKIPPED = 2, COMPLETED = 4, MUSIC_PLAYED = 8, DISCOVERY_SONG = 16;

    enum Relaxed {
        NONE("none"), SHOWN_48H("48h"), SKIP("skip"), COMPLETED_30D("completed-30d"), PARENT("parent");

        final String label;
        Relaxed(String label) { this.label = label; }
    }

    static final class Choice {
        final ForYou.Item item;
        final int eligible;
        final Relaxed relaxed;
        final double temperature;
        final boolean familiar, related;
        final Discovery.Decision discovery;
        final MusicSequence.Burst burst;
        final int burstSize;
        final Discovery.Tag burstTag, crossGenreTag;

        Choice(ForYou.Item item, int eligible, Relaxed relaxed, double temperature) {
            this(item, eligible, relaxed, temperature, false, false);
        }

        Choice(ForYou.Item item, int eligible, Relaxed relaxed, double temperature, boolean familiar, boolean related) {
            this(item, eligible, relaxed, temperature, familiar, related, null);
        }

        Choice(ForYou.Item item, int eligible, Relaxed relaxed, double temperature, boolean familiar, boolean related,
               Discovery.Decision discovery) {
            this(item, eligible, relaxed, temperature, familiar, related, discovery, null, 0, null);
        }

        Choice(ForYou.Item item, int eligible, Relaxed relaxed, double temperature, boolean familiar, boolean related,
               Discovery.Decision discovery, MusicSequence.Burst burst, int burstSize, Discovery.Tag burstTag) {
            this(item, eligible, relaxed, temperature, familiar, related, discovery, burst, burstSize, burstTag, null);
        }

        Choice(ForYou.Item item, int eligible, Relaxed relaxed, double temperature, boolean familiar, boolean related,
               Discovery.Decision discovery, MusicSequence.Burst burst, int burstSize, Discovery.Tag burstTag,
               Discovery.Tag crossGenreTag) {
            this.crossGenreTag = crossGenreTag;
            this.discovery = discovery;
            this.burst = burst;
            this.burstSize = burstSize;
            this.burstTag = burstTag;
            this.item = item;
            this.familiar = familiar;
            this.related = related;
            this.eligible = eligible;
            this.relaxed = relaxed;
            this.temperature = temperature;
        }
    }

    private static final class Candidate {
        final ForYou.Item item;
        final double base, shown, skip, parent;
        final boolean completed, diverse;
        double score;
        boolean familiar, liked;
        Discovery.Tag crossGenre;

        Candidate(ForYou.Item item, double base, double shown, double skip, double parent,
                  boolean completed, boolean diverse) {
            this.item = item;
            this.base = base;
            this.shown = shown;
            this.skip = skip;
            this.parent = parent;
            this.completed = completed;
            this.diverse = diverse;
        }

        boolean eligible(Relaxed relaxed) {
            return (!completed || relaxed.ordinal() >= Relaxed.COMPLETED_30D.ordinal())
                    && (diverse || relaxed == Relaxed.PARENT);
        }

        void score(Relaxed relaxed) {
            score = base - (relaxed == Relaxed.NONE ? shown : 0)
                    - (relaxed.ordinal() < Relaxed.SKIP.ordinal() ? skip : 0)
                    - (relaxed == Relaxed.PARENT ? 0 : parent);
        }
    }

    private static final class SongExposure {
        long played, completed;
        boolean liked;
    }

    private ModeTastes tastes = new ModeTastes();
    private List<MusicVibe> vibes = Collections.emptyList();
    private Map<String, MusicListening.Love> loves = Collections.emptyMap();
    private final MusicListening.SessionTaste sessionTaste = new MusicListening.SessionTaste();
    final Map<String, MusicListening.Chance> chances = new LinkedHashMap<>();
    final Map<String, Long> rarePlays = new LinkedHashMap<>();
    final Map<String, List<MusicListening.Play>> privateListens = new LinkedHashMap<>();

    void songTastes(ModeTastes tastes) { this.tastes = tastes; }

    private boolean guestMusic, preferExplicitMusic;

    void preferExplicitMusic(boolean prefer) { preferExplicitMusic = prefer; }

    void musicEvidence(List<MusicVibe> vibes, Map<String, MusicListening.Love> loves) {
        musicEvidence(vibes, loves, false);
    }

    void musicEvidence(List<MusicVibe> vibes, Map<String, MusicListening.Love> loves, boolean guestMusic) {
        this.vibes = vibes;
        this.loves = loves;
        this.guestMusic = guestMusic;
    }

    private VibeSeed seed(ForYou.Item item) {
        if (item.recording == null) return null;
        String upload = item.id.startsWith("youtube:") ? item.id.substring(8) : null;
        return tastes.song(recordingId(item), upload);
    }

    boolean songAllowed(ForYou.Item item, long now) {
        VibeSeed seed = seed(item);
        if (seed == null || seed.play == VibeSeed.Play.NORMAL) return true;
        long last = rarePlays.getOrDefault(seed.key, 0L);
        if (seed.play == VibeSeed.Play.RARE && last == 0) for (Map.Entry<String, ForYou.Seen> entry : feed.history.entrySet()) {
            ForYou.Seen seen = entry.getValue();
            String id = entry.getKey();
            if (seed.matches(seen.recording, id.startsWith("youtube:") ? id.substring(8) : null))
                last = Math.max(last, Math.max(seen.lastFull, seen.musicPlayedAt));
        }
        return MusicListening.seedAllowed(seed, last, now);
    }

    void musicStarted(ForYou.Item item, long now) {
        if (item.recording == null) return;
        rareStarted(item, now);
        MusicListening.Chance chance = chances.get(MusicVariety.songKey(recordingId(item)));
        if (chance != null && chance.due(MusicSequence.day(now))) {
            chance.used = true;
            chance.at = now;
        }
    }

    void sessionListen(ForYou.Item item, double fraction, boolean skip, long now) {
        if (item.recording == null) return;
        expireMusic(now);
        String key = MusicVariety.songKey(recordingId(item));
        boolean liked = feed.vote(item.id) > 0 || loves.containsKey(key);
        sessionTaste.record(key, item.song, fraction, liked, skip, now);
    }

    boolean musicPlanOutdated(long at, long now) {
        return sessionTaste.changedSince(at, now);
    }

    void privateListen(ForYou.Item item, long started, FullPlayback playback, boolean completed, boolean skip) {
        if (item.recording == null) return;
        String key = MusicVariety.songKey(recordingId(item));
        if (!likedRecordings().contains(key) && feed.vote(item.id) <= 0) return;
        List<MusicListening.Play> listens = privateListens.get(key);
        if (listens == null) {
            listens = new ArrayList<>();
            privateListens.put(key, listens);
        }
        listens.add(new MusicListening.Play(started, playback.playedMs, playback.durationMs, completed, skip));
        while (listens.size() > 200) listens.remove(0);
        while (privateListens.size() > 200) privateListens.remove(privateListens.keySet().iterator().next());
    }

    void privateLove(String key, MusicListening.Love love, long now) {
        List<MusicListening.Play> listens = privateListens.get(key);
        if (listens != null) for (MusicListening.Play play : listens)
            if (now - play.started < HistoryRetention.MAX_AGE) play.addTo(love, now);
    }

    void rareStarted(ForYou.Item item, long now) {
        VibeSeed seed = seed(item);
        if (seed != null && seed.play == VibeSeed.Play.RARE) rarePlays.put(seed.key, now);
    }

    boolean musicInterrupted(ForYou.Item item, long now, double fraction, boolean skip, boolean disliked,
                             FullPlayback.Reason reason) {
        if (item.recording == null || !MusicListening.qualifies(fraction, skip, disliked, reason)) return false;
        String key = MusicVariety.songKey(recordingId(item));
        MusicListening.Chance chance = chances.get(key);
        if (chance != null && chance.coolingDown(now)) return false;
        chances.put(key, new MusicListening.Chance(now, MusicSequence.day(now), false));
        return true;
    }

    private boolean secondChance(ForYou.Item item, ForYou.Item current, MusicSequence.Target target, String day) {
        if (item.recording == null || !fitsRecall(target, item.song)) return false;
        String key = MusicVariety.songKey(recordingId(item));
        MusicListening.Chance chance = chances.get(key);
        return chance != null && chance.due(day) && (current == null || current.recording == null
                || !key.equals(MusicVariety.songKey(recordingId(current))));
    }

    private static boolean fitsRecall(MusicSequence.Target target, MusicSequence.Song song) {
        return MusicVariety.fits(target, song) || target.limitedHype && song.band == 4;
    }

    private double anchorScore(ForYou.Item item, MusicSequence.Target target, long now) {
        if (item.recording == null) return 0;
        double best = Double.NEGATIVE_INFINITY, sum = 0;
        int matched = 0;
        for (MusicVibe vibe : vibes) {
            if (!vibe.placed(target, now) || vibe.seed.matches(recordingId(item), null)) continue;
            int year = item.radio == null ? 0 : item.radio.year;
            double gain = item.radio == null ? Double.NaN : item.radio.gain;
            Boolean explicit = item.radio == null ? null : item.radio.reportedExplicit;
            double score = vibe.similarity(item.song, artistKey(item), year, gain, explicit);
            best = Math.max(best, score);
            if (vibe.song.genreFamily != MusicGenre.Family.OTHER) {
                sum += score;
                matched++;
            }
        }
        if (best == Double.NEGATIVE_INFINITY) return 0;
        // Let a strong match surface while rewarding overlap across the reference tracks.
        return guestMusic && matched > 0 ? .65 * best + .35 * sum / matched : best;
    }

    private Map<MusicGenre.Family, double[]> listeningPatterns(long now) {
        Map<MusicGenre.Family, double[]> patterns = new java.util.EnumMap<>(MusicGenre.Family.class);
        DayPart clock = MusicListening.part(now);
        for (ForYou.Vote vote : feed.likedSongs()) {
            if (vote.musicGenre == null || vote.musicGenre.isEmpty() || vote.musicTitle == null) continue;
            MusicListening.Love love = loves.get(vote.musicRecordingKey);
            if (love == null) {
                String recording = SongVideo.recordingKey(vote.musicArtist, vote.musicTitle);
                if (recording != null) love = loves.get(MusicVariety.songKey(recording));
            }
            MusicSequence.Song song = MusicSequence.infer(vote.musicGenre, 0, null, 0, null,
                    vote.musicArtist, vote.musicTitle, vote.musicUpload);
            if (song.genreFamily == MusicGenre.Family.OTHER) continue;
            double[] bands = patterns.get(song.genreFamily);
            if (bands == null) {
                bands = new double[5];
                patterns.put(song.genreFamily, bands);
            }
            double strength = .45 + (love == null ? 0 : love.timeAffinity(clock));
            bands[song.band] = Math.max(bands[song.band], strength);
        }
        return patterns;
    }

    private static double patternScore(Map<MusicGenre.Family, double[]> patterns, MusicSequence.Song song) {
        double[] bands = patterns.get(song.genreFamily);
        if (bands == null) return 0;
        double adjacent = Math.max(bands[song.band - 1], song.band < 4 ? bands[song.band + 1] : 0);
        return Math.max(bands[song.band], adjacent * .45);
    }

    boolean livePerformanceEligible(ForYou.Item item) {
        if (item.recording == null) return false;
        String key = MusicVariety.songKey(recordingId(item));
        MusicListening.Love love = loves.get(key);
        return (feed.vote(item.id) > 0 || likedRecordings().contains(key))
                && love != null && love.liveReady();
    }

    private double loveScore(ForYou.Item item, long now) {
        MusicListening.Love love = loves.get(MusicVariety.songKey(recordingId(item)));
        return love == null ? 1 : love.score(MusicListening.part(now));
    }

    private final ForYou feed;
    final Map<String, Long> parentLast = new LinkedHashMap<>();
    // Pending playback callbacks keep the attempt ID alive. Finished attempts need no retention.
    private final Map<String, Integer> attempts = new WeakHashMap<>();
    private final Map<String, MusicRules.Recording> recentReleases = new LinkedHashMap<>();
    final Map<String, Long> mixHeard = new LinkedHashMap<>();
    private static final long EARLY_MUSIC_SKIP_MS = 15_000;
    private static final long MUSIC_RECOVERY_MS = 10 * 60_000;
    private String lastEarlyRecording, lastEarlyArtist, previousEarlyArtist;
    private long lastEarlySkipAt;

    private final Set<String> skippedRecordings = new HashSet<>(), skippedArtists = new HashSet<>();
    private final java.util.ArrayDeque<Long> skippedDjMixes = new java.util.ArrayDeque<>();
    private final Set<String> sessionMixes = new HashSet<>();
    private final Set<String> sessionIds = new HashSet<>(), sessionRecordings = new HashSet<>();
    private final ArrayDeque<ForYou.Item> recent = new ArrayDeque<>(), recentSongs = new ArrayDeque<>();
    private final ArrayDeque<ForYou.Item> artistPicks = new ArrayDeque<>();
    private final Set<String> favourites = new HashSet<>();
    private final Map<String, MusicRadio.Neighbourhood> neighbourhoods = new LinkedHashMap<>();
    private final ArrayDeque<Long> presses = new ArrayDeque<>();
    private long fullAt, musicAt;
    private int rapidPicks;
    private MusicSequence.Session music;
    final MusicVariety variety = new MusicVariety();
    private final SharedLikes.Cadence sharedCadence = new SharedLikes.Cadence();
    private MusicGenre.Context musicContext = new MusicGenre.Context();
    private String musicContextId;
    private String lastFlowSkipId;

    FullRotation(ForYou feed) { this.feed = feed; }

    static String parent(String title, int year, String channel) {
        String name = SongMatch.normalize(title);
        if (!name.isEmpty()) return "title:" + name + "|" + year;
        return channel == null || channel.isEmpty() ? null : "channel:" + channel;
    }

    void reset() {
        endSession();
        clearMusicSpacing();
        artistPicks.clear();
        neighbourhoods.clear();
        music = null;
        musicContext = new MusicGenre.Context();
        musicContextId = null;
        parentLast.clear();
        attempts.clear();
        mixHeard.clear();
        variety.clear();
        chances.clear();
        rarePlays.clear();
        privateListens.clear();
        musicEvidence(Collections.<MusicVibe>emptyList(), Collections.<String, MusicListening.Love>emptyMap());
    }

    void endSession() {
        sessionTaste.clear();
        sessionIds.clear();
        recent.clear();
        presses.clear();
        rapidPicks = 0;
        fullAt = 0;
    }

    void active(long now) {
        expireFull(now);
        fullAt = now;
    }

    void active(long now, boolean music) {
        active(now);
        if (music) {
            expireMusic(now);
            musicAt = now;
        }
    }

    private boolean expireFull(long now) {
        if (fullAt == 0 || now - fullAt < ForYou.SESSION) return false;
        endSession();
        return true;
    }

    private void clearMusicSpacing() {
        sessionTaste.clear();
        sessionRecordings.clear();
        sessionMixes.clear();
        skippedDjMixes.clear();
        skippedRecordings.clear();
        skippedArtists.clear();
        clearMusicRecovery();
        lastFlowSkipId = null;
        if (music != null) music.flow.reset();
        recentSongs.clear();
        recentReleases.clear();
        musicAt = 0;
    }

    private void expireMusic(long now) {
        if (musicAt == 0 || now - musicAt < ForYou.SESSION) return;
        clearMusicSpacing();
        if (music != null) {
            feed.clearSessionBoosts();
            music = new MusicSequence.Session(music.scope, music.day, music.salt, music.breakNumber + 1);
        }
    }

    boolean currentMusicDay(long at) {
        return music == null || at >= music.startsAt;
    }

    String beginMusic(String scope, String day, long salt) {
        if (music == null || !day.equals(music.day) || !scope.equals(music.scope)) {
            if (music != null) {
                clearMusicSpacing();
                feed.clearSessionBoosts();
            }
            music = new MusicSequence.Session(scope, day, salt);
        }
        return music.id;
    }

    String beginMusic(String scope, String day, long salt, long now) {
        beginMusic(scope, day, salt);
        expireMusic(now);
        return music.id;
    }

    void promoteMusic(Choice choice, ForYou.Item previous, MusicSequence.Window window, long now,
                      String scope, long salt) {
        beginMusic(scope, window.day, salt, now);
        music.burstPick(choice.burst, choice.burstSize,
                choice.item.recording == null ? null : recordingId(choice.item), choice.burstTag, now);
        MusicGenre.Context context = contextFor(previous);
        int goal = 2 + (int) Math.floorMod(music.salt + music.picks, 3L);
        musicContext = context.append(choice.item.song, goal);
        if (musicContext.sacredCount == 1) music.sacredBlocks++;
        musicContextId = musicIdentity(choice.item);
        sharedCadence.picked(choice.item.shared);
        MusicVariety.Part part = variety.part(window.day, window.target);
        boolean liked = liked(choice.item, null, likedRecordings())
                || secondChance(choice.item, previous, window.target, window.day);
        Discovery.Tag cross = choice.familiar || liked ? null : choice.crossGenreTag;
        music.crossGenreTag = cross;
        music.crossGenreSong = cross == null ? null : recordingId(choice.item);
        if (choice.item.recording != null) {
            variety.picked(part, choice.item.song.genreFamily, liked, !choice.familiar && !liked, cross != null);
            variety.starPicked(part, choice.item.song, choice.item.radio, artistKey(choice.item), now);
        }
        music.picked(choice.item.id, context.last, choice.item.song,
                window.target, !choice.item.mix && choice.familiar);
        if (choice.item.mix) musicMixShown(choice.item, now);
        else {
            music.flow.pickedSong(choice.item.song, choice.item.verifiedSong);
            String genre = MusicSequence.genreKey(choice.item.genre);
            music.songPicks++;
            if (OwnerMusic.GENRES.contains(genre)) music.genreLast.put(genre, music.songPicks);
            if (hipHop(genre)) music.hipHopPicks++;
            songShown(choice.item, now);
        }
    }

    private MusicGenre.Context contextFor(ForYou.Item current) {
        if (current == null || current.song == null) return new MusicGenre.Context();
        if (musicIdentity(current).equals(musicContextId)) return musicContext.withLast(current.song);
        return new MusicGenre.Context().append(current.song, 2);
    }

    private static String musicIdentity(ForYou.Item item) {
        return item.recording == null ? item.id : recordingId(item);
    }

    void favouriteArtists(Iterable<String> saved) {
        favourites.clear();
        for (String artist : saved) {
            int split = artist.indexOf('|');
            if (split >= 0) favourites.add(MusicRules.artistKey(artist.substring(split + 1)));
        }
    }

    void musicNeighbourhood(String artist, MusicRadio.Neighbourhood neighbourhood) {
        neighbourhoods.remove(artist);
        if (neighbourhood != null) neighbourhoods.put(artist, neighbourhood);
        if (neighbourhoods.size() > 12) neighbourhoods.remove(neighbourhoods.keySet().iterator().next());
    }

    void rememberBurstArtist(String artist, long now) {
        if (artist == null || artist.isEmpty()) return;
        long last = feed.burstFamiliar.getOrDefault(artist, 0L);
        feed.burstFamiliar.remove(artist);
        feed.burstFamiliar.put(artist, Math.max(last, now));
        if (feed.burstFamiliar.size() > ForYou.HEARD_ARTIST_LIMIT)
            feed.burstFamiliar.remove(feed.burstFamiliar.keySet().iterator().next());
    }

    Discovery.Tag musicBurstTag(ForYou.Item item) {
        return music != null && item.recording != null && recordingId(item).equals(music.burstSong)
                ? music.burstTag : null;
    }

    Discovery.Tag musicDiscoveryTag(ForYou.Item item) {
        Discovery.Tag burst = musicBurstTag(item);
        if (burst != null || music == null || item.recording == null) return burst;
        return recordingId(item).equals(music.crossGenreSong) ? music.crossGenreTag : null;
    }

    boolean musicProgress(ForYou.Item item, long now, boolean liked, double fraction) {
        if (item.recording == null || item.song == null || !liked && fraction < .7) return false;
        expireMusic(now);
        if (artistKey(item) == null || music == null || !music.day.equals(MusicSequence.day(now)) || recentSongs.isEmpty()
                || !recordingId(item).equals(recordingId(recentSongs.peekLast()))) return false;
        if (musicBurstTag(item) != null) rememberBurstArtist(artistKey(item), now);
        if (item.song.genreFamily == MusicGenre.Family.SACRED) return false;
        MusicSequence.Burst before = music.burst;
        music.discoveryOpportunity(recordingId(item), artistKey(item), item.song.band, now);
        return music.burst != before;
    }

    boolean earlyBurstSkip(ForYou.Item item, long now) {
        expireMusic(now);
        return music != null && item.recording != null && music.earlyBurstSkip(recordingId(item));
    }

    boolean skipMusicSlot(String id) {
        if (music == null || music.flow.slot() != MusicSequence.Flow.Slot.RELATED || id.equals(lastFlowSkipId)) return false;
        lastFlowSkipId = id;
        music.flow.skipped();
        return true;
    }

    boolean familiarMusic(ForYou.Item item, String attempt) {
        return familiarMusic(item, attempt, System.currentTimeMillis());
    }

    private boolean familiarMusic(ForYou.Item item, String attempt, long now) {
        if (attempt != null && hasAttempt(attempt)) return (attempts.get(attempt) & DISCOVERY_SONG) == 0;
        if (musicBurstTag(item) != null) return false;
        return item.recording != null && (music != null && item.id.equals(music.lastPick) ? music.lastFamiliar
                : familiar(item, songHistory().get(recordingId(item)), now));
    }

    void musicFeedback(ForYou.Item item, long now, boolean positive) {
        if (item.recording != null) musicFeedback(item, now, positive, familiarMusic(item, null));
    }

    void musicFeedback(ForYou.Item item, long now, boolean positive, boolean familiar) {
        if (item.recording == null || !currentMusicDay(now)) return;
        expireMusic(now);
        feed.familiarPercent = MusicRadio.feedback(feed.familiarPercent, familiar, positive);
        if (!positive) {
            rememberSkip(skippedRecordings, recordingId(item));
            rememberSkip(skippedArtists, item.recording.artist);
        }
    }

    private void clearMusicRecovery() {
        lastEarlyRecording = lastEarlyArtist = previousEarlyArtist = null;
        lastEarlySkipAt = 0;
    }

    private void recordEarlyMusicSkip(ForYou.Item item, long now) {
        if (item.recording == null || item.recording.artist == null) return;
        if (!within(lastEarlySkipAt, now, MUSIC_RECOVERY_MS)) clearMusicRecovery();
        String recording = recordingId(item);
        if (recording.equals(lastEarlyRecording)) return;
        previousEarlyArtist = lastEarlyArtist;
        lastEarlyArtist = item.recording.artist;
        lastEarlyRecording = recording;
        lastEarlySkipAt = now;
    }

    boolean recoveringMusic(long now) {
        return previousEarlyArtist != null && within(lastEarlySkipAt, now, MUSIC_RECOVERY_MS);
    }

    private static void rememberSkip(Set<String> keys, String key) {
        if (key != null && keys.size() < 256) keys.add(key);
    }

    private boolean familiar(ForYou.Item item, SongExposure exposure, long now) {
        ForYou.Seen seen = feed.history.get(item.id);
        boolean played = seen == null || seen.recording == null ? feed.music.containsKey(item.id)
                : seen.musicPlayedAt > 0;
        return played || item.radio != null && item.radio.familiar() || feed.vote(item.id) > 0
                || exposure != null && (exposure.liked || exposure.played > 0)
                || item.recording != null && MusicRadio.recent(feed.burstFamiliar.getOrDefault(artistKey(item), 0L), now, 30);
    }

    void prune(long now) {
        variety.prune(MusicSequence.day(now));
        chances.values().removeIf(new java.util.function.Predicate<MusicListening.Chance>() {
            @Override public boolean test(MusicListening.Chance chance) { return !chance.coolingDown(now); }
        });
        rarePlays.values().removeIf(new java.util.function.Predicate<Long>() {
            @Override public boolean test(Long at) { return now - at >= 7 * DAY; }
        });
        feed.burstFamiliar.values().removeIf(new java.util.function.Predicate<Long>() {
            @Override public boolean test(Long at) { return !MusicRadio.recent(at, now, 30); }
        });
        Iterator<Long> tracks = mixHeard.values().iterator();
        while (tracks.hasNext()) if (!within(tracks.next(), now, DAY)) tracks.remove();
        Iterator<Long> times = parentLast.values().iterator();
        while (times.hasNext()) if (now - times.next() > 30 * DAY) times.remove();
        while (parentLast.size() > PARENT_LIMIT) parentLast.remove(parentLast.keySet().iterator().next());
    }

    /** A playback attempt and its callbacks are process-local. Keep their flags outside persistent history. */
    private boolean first(String attempt, int event) {
        int previous = attempts.getOrDefault(attempt, 0);
        if ((previous & event) != 0) return false;
        attempts.put(attempt, previous | event);
        return true;
    }

    boolean hasAttempt(String attempt) { return (attempts.getOrDefault(attempt, 0) & SHOWN) != 0; }

    boolean replayed(String attempt) { return first(attempt, SHOWN); }

    boolean shown(ForYou.Item item, String attempt, long now) {
        if (!first(attempt, SHOWN)) return false;
        expireMusic(now);
        if (item.recording != null && !familiarMusic(item, null, now)) first(attempt, DISCOVERY_SONG);
        active(now);
        sessionIds.add(item.id);
        rememberPick(item);
        ForYou.Seen seen = feed.seen(item.id);
        seen.fullShown++;
        seen.lastFull = Math.max(seen.lastFull, now);
        songStarted(item);
        rememberParent(item.parent, now);
        if (trailer(item) && item.titleParent != null) {
            String namespace = TrailerParent.namespace(item.parent);
            rememberParent(alias(item.titleParent, namespace), now);
            if (!item.titleParent.endsWith("|0"))
                rememberParent(alias(titleStem(item.titleParent), namespace), now);
        }
        songShown(item, now);
        return true;
    }

    private void rememberParent(String key, long now) {
        if (key == null) return;
        long previous = parentLast.getOrDefault(key, 0L);
        parentLast.remove(key);
        parentLast.put(key, Math.max(now, previous));
    }

    private static boolean trailer(ForYou.Item item) {
        return item.parent != null && !item.nativeVideo && item.recording == null
                && ("kind:trailer".equals(item.keys[2]) || "kind:show".equals(item.keys[2]));
    }

    private static final String[] TITLE_NAMESPACES = {"", "imdb", "tmdb", "tvmaze"};

    private static String alias(String title, String namespace) { return "alias:" + namespace + ":" + title; }

    private static String titleStem(String title) {
        int separator = title.lastIndexOf('|');
        return separator < 0 ? title : title.substring(0, separator);
    }

    private boolean recentTrailerParent(ForYou.Item item, long now) {
        if (!trailer(item)) return false;
        if (within(parentLast.getOrDefault(item.parent, 0L), now, DAY)) return true;
        if (item.titleParent == null) return false;
        String own = TrailerParent.namespace(item.parent);
        for (String other : TITLE_NAMESPACES) {
            if (!own.isEmpty() && own.equals(other)) continue;
            if (within(parentLast.getOrDefault(alias(item.titleParent, other), 0L), now, DAY)) return true;
            String stem = titleStem(item.titleParent);
            String alternate = item.titleParent.endsWith("|0") ? stem : stem + "|0";
            if (within(parentLast.getOrDefault(alias(alternate, other), 0L), now, DAY)) return true;
        }
        // Older history used the normalized title directly, before catalogue IDs were resolved.
        return within(parentLast.getOrDefault(item.titleParent, 0L), now, DAY);
    }

    boolean settled(ForYou.Item item, String attempt, long now, FullPlayback.Completion completion,
                    boolean skipped, long playedMs) {
        if (!hasAttempt(attempt)) return false;
        boolean changed = false;
        boolean familiar = (attempts.get(attempt) & DISCOVERY_SONG) == 0;
        if (skipped && !item.shared && first(attempt, SKIPPED)) {
            ForYou.Seen seen = feed.seen(item.id);
            seen.skips++;
            seen.lastSkip = Math.max(seen.lastSkip, now);
            seen.skipTimes.addLast(now);
            if (item.djVisual && playedMs < 60_000) {
                skippedDjMixes.addLast(now);
                if (skippedDjMixes.size() > 2) skippedDjMixes.removeFirst();
            }
            musicFeedback(item, now, false, familiar);
            if (item.recording != null) {
                if (playedMs > 0 && playedMs < EARLY_MUSIC_SKIP_MS) recordEarlyMusicSkip(item, now);
                else clearMusicRecovery();
            }
            earlyBurstSkip(item, now);
            changed = true;
        }
        if (completion == FullPlayback.Completion.COMPLETED && first(attempt, COMPLETED)) {
            ForYou.Seen seen = feed.seen(item.id);
            seen.completes++;
            if (item.recording != null) {
                clearMusicRecovery();
                seen.previousMusicComplete = Math.max(seen.previousMusicComplete, Math.min(seen.lastComplete, now));
                seen.musicArtist = item.creatorName;
                feed.heardArtist(item.recording.artist);
                musicFeedback(item, now, true, familiar);
            }
            seen.lastComplete = Math.max(seen.lastComplete, now);
            seen.completedChannel = item.keys[0];
            seen.completedGenre = item.keys[1];
            if (item.recording != null) seen.recording = recordingId(item);
            changed = true;
        }
        if ((!item.shared || completion == FullPlayback.Completion.COMPLETED)
                && playedMs >= 30_000 && songPlayed(item, attempt, now)) changed = true;
        return changed;
    }

    private void musicMixShown(ForYou.Item item, long now) {
        expireMusic(now);
        musicAt = now;
        sessionMixes.add(item.id);
        if (music != null) music.flow.pickedMix(item.id, item.tracklist, music.thirdRelated);
    }

    void musicHeard(ForYou.Item item, MusicSequence.Window window) {
        if (item.recording != null) musicHeard(recordingId(item), window);
    }

    void musicHeard(String recording, MusicSequence.Window window) {
        variety.heard(MusicVariety.songKey(recording), window.day, window.target);
    }

    void heardInMix(String recording, long now) {
        feed.heardArtist(MusicTaste.recordingArtist(recording));
        mixHeard.remove(recording);
        mixHeard.put(recording, now);
        while (mixHeard.size() > 1500) mixHeard.remove(mixHeard.keySet().iterator().next());
    }

    void songShown(ForYou.Item item, long now) {
        if (item.mix) musicMixShown(item, now);
        if (item.recording == null) return;
        expireMusic(now);
        musicAt = now;
        songRelease(item.recording);
        if (artistPicks.isEmpty() || !recordingId(item).equals(recordingId(artistPicks.peekLast()))) {
            artistPicks.addLast(item);
            if (artistPicks.size() > 9) artistPicks.removeFirst();
        }
        if (!sessionRecordings.add(recordingId(item)) && !recentSongs.isEmpty()
                && recentSongs.peekLast().id.equals(item.id)) return;
        recentSongs.addLast(item);
        if (recentSongs.size() > 5) recentSongs.removeFirst();
    }

    boolean songRelease(MusicRules.Recording recording) {
        if (recording.key == null || recording.album == null && recording.releaseId == null) return false;
        MusicRules.Recording known = recentReleases.remove(recording.key);
        recentReleases.put(recording.key, recording);
        while (recentReleases.size() > 20) recentReleases.remove(recentReleases.keySet().iterator().next());
        return known == null || !java.util.Objects.equals(known.album, recording.album)
                || !java.util.Objects.equals(known.releaseId, recording.releaseId);
    }

    void songPlayed(ForYou.Item item, long now) {
        feed.heardArtist(item.recording.artist);
        ForYou.Seen seen = feed.seen(item.id);
        seen.recording = recordingId(item);
        seen.musicPlayedAt = Math.max(seen.musicPlayedAt, now);
    }

    void songStarted(ForYou.Item item) {
        if (item.recording == null) return;
        if (!item.shared) feed.heardArtist(artistKey(item));
        feed.seen(item.id).recording = recordingId(item);
    }

    boolean songPlayed(ForYou.Item item, String attempt, long now) {
        if (item.recording == null || !hasAttempt(attempt) || !first(attempt, MUSIC_PLAYED)) return false;
        songPlayed(item, now);
        return true;
    }

    boolean userNext(long now) {
        boolean expired = expireFull(now);
        fullAt = now;
        if (rapidPicks > 0) return false;
        while (!presses.isEmpty() && now - presses.peekFirst() > RAPID_WINDOW) presses.removeFirst();
        presses.addLast(now);
        if (presses.size() < 3) return expired;
        presses.clear();
        rapidPicks = 3;
        return true;
    }

    void picked(ForYou.Item item, long now, boolean rapid) {
        active(now);
        rememberPick(item);
        if (rapid && rapidPicks > 0) rapidPicks--;
    }

    private void rememberPick(ForYou.Item item) {
        if (!recent.isEmpty() && recent.peekLast().id.equals(item.id)) return;
        recent.addLast(item);
        if (recent.size() > 7) recent.removeFirst();
    }

    Choice pick(List<ForYou.Item> pool, ForYou.Item current, long now, Random random, boolean personalized,
                boolean dock, Runnable refill, Set<String> preferred) {
        return pick(pool, current, now, random, personalized, dock, refill, preferred, null, false, null, null);
    }

    Choice pickDiscovery(List<ForYou.Item> pool, ForYou.Item current, long now, Random random,
                         DiscoveryRanking.Pool discovery) {
        return pick(pool, current, now, random, true, false, null, null, null, false, discovery, null);
    }

    Choice pickMusic(List<ForYou.Item> pool, ForYou.Item current, long now, String scope, long salt,
                     MusicSequence.Window window, boolean personalized, boolean dock, Runnable refill) {
        return pickMusic(pool, current, now, scope, salt, window, personalized, dock, refill, null);
    }

    Choice pickMusic(List<ForYou.Item> pool, ForYou.Item current, long now, String scope, long salt,
                     MusicSequence.Window window, boolean personalized, boolean dock, Runnable refill,
                     DiscoveryRanking.Pool discovery) {
        beginMusic(scope, window.day, salt, now);
        if (current != null && current.mix) musicMixShown(current, now);
        return pick(pool, current, now, music.random, personalized, dock, refill, null, window.target,
                OwnerMusic.SCOPE.equals(scope), discovery, null);
    }

    boolean unseen(ForYou.Item item, ForYou.Item current, long now) {
        return fullEligible(item, current, now) && !sessionIds.contains(item.id)
                && (item.recording == null || !sessionRecordings.contains(recordingId(item)))
                && (!item.mix || !sessionMixes.contains(item.id));
    }

    boolean unseenCatalogueId(String id, long now) {
        ForYou.Seen seen = feed.history.get(id);
        return feed.vote(id) >= 0 && !sessionIds.contains(id) && recentSkips(seen, now) < 3
                && !within(seen == null ? 0 : seen.lastFull, now, 2 * DAY) && skipPenalty(seen, now) == 0
                && (seen == null || !within(seen.lastComplete, now, 30 * DAY));
    }

    private boolean fullEligible(ForYou.Item item, ForYou.Item current, long now) {
        ForYou.Seen seen = feed.history.get(item.id);
        if (!selectable(item, current) || !songAllowed(item, now) || recentTrailerParent(item, now) || item.recording == null && recentSkips(seen, now) >= 3
                || seen != null && within(seen.lastComplete, now, 30 * DAY)) return false;
        if (item.recording != null || item.mix || item.channel == null || current == null
                || !item.channel.equals(current.channel)) return true;
        List<ForYou.Item> last = recentWithCurrent(current, recent, 2, false);
        return last.size() < 2 || !item.channel.equals(last.get(1).channel);
    }

    int unseenCount(List<ForYou.Item> items, ForYou.Item current, long now) {
        expireFull(now);
        expireMusic(now);
        Set<String> distinct = new HashSet<>();
        List<ForYou.Item> previousSongs = recentWithCurrent(current, recentSongs, 5, true);
        List<ForYou.Item> artistWindow = recentWithCurrent(current, artistPicks, 9, true);
        for (ForYou.Item item : items) {
            ForYou.Seen seen = feed.history.get(item.id);
            if (!unseen(item, current, now) || seen != null && within(seen.lastFull, now, 2 * DAY)
                    || item.recording == null && skipPenalty(seen, now) > 0
                    || item.recording != null && (!songEligible(item, previousSongs, false) || !artistAvailable(item, artistWindow))) continue;
            distinct.add(item.recording != null ? recordingId(item) : trailer(item) ? item.parent : item.id);
        }
        return distinct.size();
    }

    Choice pickFullStage(List<ForYou.Item> pool, ForYou.Item current, long now, Random random, boolean personalized,
                         String scope, long salt, MusicSequence.Window window, DiscoveryRanking.Pool discovery,
                         Relaxed stage) {
        if (window != null) {
            beginMusic(scope, window.day, salt, now);
            random = music.random;
        }
        return pick(pool, current, now, random, personalized, false, null, null,
                window == null ? null : window.target, OwnerMusic.SCOPE.equals(scope), discovery, stage);
    }

    private Choice pick(List<ForYou.Item> pool, ForYou.Item current, long now, Random random, boolean personalized,
                        boolean dock, Runnable refill, Set<String> preferred, MusicSequence.Target target, boolean justMe,
                        DiscoveryRanking.Pool discovery, Relaxed stage) {
        expireFull(now);
        expireMusic(now);
        boolean sequence = target != null;
        boolean listeningMode = sequence && target.listeningMode();
        boolean recovering = sequence && personalized && !dock && recoveringMusic(now);
        Map<MusicGenre.Family, double[]> patterns = sequence && personalized ? listeningPatterns(now)
                : Collections.<MusicGenre.Family, double[]>emptyMap();
        if (sequence) music.familiarPercent = personalized ? feed.familiarPercent : MusicSequence.INITIAL_FAMILIAR;
        MusicGenre.Context context = sequence ? contextFor(current) : null;
        MusicSequence.Song previous = sequence ? context.last : null;
        boolean rapid = !dock && rapidPicks > 0;
        double temperature = target == MusicSequence.Target.DISCOVER ? 1.15 : rapid ? 1 : .7;
        Map<String, SongExposure> songs = hasSongs(pool) ? songHistory() : Collections.<String, SongExposure>emptyMap();
        Map<String, Double> scores = new HashMap<>();
        List<Candidate> candidates = new ArrayList<>();
        Set<String> ids = new HashSet<>(), eligibleRecordings = new HashSet<>();
        List<ForYou.Item> previousSongs = recentWithCurrent(current, recentSongs, 5, true);
        // Hard rule, survives restarts (history is persisted): a recording heard in the last 90 minutes — any upload —
        // is never picked again, and never the one playing now. No relaxation step may lift this.
        Set<String> justHeard = sequence ? recentlyHeard(current, now) : Collections.<String>emptySet();
        List<ForYou.Item> artistWindow = sequence ? recentWithCurrent(current, artistPicks, 9, true)
                : Collections.<ForYou.Item>emptyList();
        MusicRadio.Neighbourhood following = sequence && current != null && current.recording != null
                ? neighbourhoods.get(artistKey(current)) : null;
        Set<String> capped = new HashSet<>();
        if (sequence) for (ForYou.Item recent : artistWindow)
            if (favourites.contains(artistKey(recent)) && !artistAvailable(recent, artistWindow))
                capped.add(artistKey(recent));
        int genreRun = sequence ? genreRun(previous, previousSongs) : 0;
        boolean hypeAvailable = false;
        List<Candidate> continuations = new ArrayList<>();
        List<ForYou.Item> previousPicks = rapid ? recentWithCurrent(current, recent, 2, false)
                : Collections.<ForYou.Item>emptyList();
        Set<String> heardArtists = null;
        MusicVariety.Part part = sequence ? variety.part(music.day, target) : null;
        String cutoff = sequence ? java.time.LocalDate.parse(music.day).minusDays(3).toString() : null;
        Set<String> likedRecordings = sequence ? likedRecordings() : Collections.<String>emptySet();
        Map<MusicGenre.Family, Map<Integer, MusicSequence.Song>> leadSongs = new java.util.EnumMap<>(MusicGenre.Family.class);
        Set<String> seeds = sequence ? musicSeeds(personalized, now)
                : Collections.<String>emptySet();
        for (ForYou.Item item : pool) {
            if (!songAllowed(item, now)) continue;
            if (item.shared && (!sequence || !sharedCadence.allows())) continue;
            if (sequence && item.radio != null && item.radio.discoverOnly()) {
                if (heardArtists == null) heardArtists = MusicTaste.heardArtists(feed, feed.likedSongs());
                if (heardArtists.contains(MusicRules.artistKey(item.radio.artist.name))) continue;
            }
            if (sequence && item.song != null && selectable(item, current) && !item.mix
                    && MusicVariety.fits(target, item.song) && MusicGenre.score(item.song, item.song) != MusicGenre.BLOCKED
                    && (item.radio == null || !item.radio.crossGenreOnly))
                leadSongs.computeIfAbsent(item.song.genreFamily,
                        new java.util.function.Function<MusicGenre.Family, Map<Integer, MusicSequence.Song>>() {
                            @Override public Map<Integer, MusicSequence.Song> apply(MusicGenre.Family family) {
                                return new HashMap<>();
                            }
                        }).putIfAbsent(item.song.band, item.song);
            boolean secondChance = sequence && secondChance(item, current, target, music.day);
            if (stage != null && !secondChance && !unseen(item, current, now)) continue;
            if (item.recording != null && justHeard.contains(recordingId(item))) continue;
            if (!ids.add(item.id) || !selectable(item, current)
                    || !dock && !secondChance && (!sequence || discovery != null) && sessionIds.contains(item.id)) continue;
            if (sequence && (item.song == null || item.mix && sessionMixes.contains(item.id))) continue;
            if (target == MusicSequence.Target.PARTY && item.djVisual && skippedDjMixes.size() == 2
                    && within(skippedDjMixes.peekFirst(), now, 2 * 3_600_000L)) continue;
            ForYou.Seen seen = feed.history.get(item.id);
            if (!dock && item.recording == null && recentSkips(seen, now) >= 3) continue;
            double base = feed.fullScore(item, now, personalized, scores);
            long parentAt = item.parent == null ? 0 : parentLast.getOrDefault(item.parent, 0L);
            SongExposure exposure = null;
            boolean liked = false;
            if (item.recording != null) {
                exposure = songs.get(recordingId(item));
                liked = secondChance || liked(item, exposure, likedRecordings);
                double love = liked ? loveScore(item, now) : 0;
                if (liked && !secondChance && love < .5 && exposure != null && within(exposure.played, now, 7 * DAY))
                    continue;
                if (liked) base += secondChance ? 7 : love * 1.4;
                if (sequence) base += anchorScore(item, target, now);
                if (sequence && (liked && (part.lastLiked || !fitsRecall(target, item.song))
                        || !liked && variety.recent(MusicVariety.songKey(recordingId(item)), music.day, cutoff, target))) continue;
                if (!songEligible(item, previousSongs, secondChance) || sequence && !artistAvailable(item, artistWindow)) continue;
                if (exposure != null) {
                    if (within(exposure.completed, now, 7 * DAY)) {
                        if (!liked) continue;
                        base -= 1;
                    } else if (within(exposure.played, now, 7 * DAY)) base -= 3;
                }
                if (within(mixHeard.getOrDefault(recordingId(item), 0L), now, DAY)) base -= 1;
                if (personalized && item.recording.artist != null)
                    base += feed.affinity("artist:" + item.recording.artist, now);
                if (artistInLastThree(item, previousSongs)) base -= 1.5;
                if (sequence) {
                    if (skippedRecordings.contains(recordingId(item))) base -= 4;
                    if (skippedArtists.contains(item.recording.artist)) base -= 2;
                    if (recovering && (lastEarlyArtist.equals(item.recording.artist)
                            || previousEarlyArtist.equals(item.recording.artist))) base -= 3;
                    base += MusicRadio.transition(current == null ? null : current.radio, item.radio);
                    if (following != null && previous != null && item.song != null)
                        base += following.bonus(artistKey(item), previous, item.song);
                    if (relatedToCapped(item, capped)) base += 2;
                    if (item.sharedRelated) base += 2 * SharedLikes.RELATED_WEIGHT;
                }
            }
            boolean completed = item.recording == null && seen != null && within(seen.lastComplete, now, 30 * DAY);
            boolean diverse = item.recording != null || !sameParent(item, current) && ForYou.diverse(item, current, recent);
            if (sequence) {
                base += target.fit(item.song.band) + MusicSequence.transition(previous, item.song);
                if (target == MusicSequence.Target.PARTY)
                    base += MusicSequence.partyEnergyBias(item.song.band, now);
                if (current != null)
                    base += MusicSequence.coupleTransition(current.coupleSources, item.coupleSources,
                            previous, item.song, target);
                if (preferExplicitMusic && item.recording != null && item.song.explicit) base += 3;
                if (item.recording != null && !liked) base += patternScore(patterns, item.song);
                if (personalized && !dock && item.recording != null) base += sessionTaste.score(item.song, now);
                if (music.flow.slot() == MusicSequence.Flow.Slot.RELATED && music.flow.related(item.song, item.verifiedSong)) base += 2;
                if (genreRun > 2 && item.song.genre.equals(previous.genre)) base -= .85 * (genreRun - 2);
                if (feed.vote(item.id) > 0 || exposure != null && exposure.liked) base += 2;
            }
            Candidate candidate = new Candidate(item, base,
                    !secondChance && !dock && seen != null && within(seen.lastFull, now, 2 * DAY) ? 3 : 0,
                    dock || item.recording != null ? 0 : skipPenalty(seen, now), !dock && within(parentAt, now, DAY) ? 2.5 : 0,
                    completed, diverse);
            if (stage != null && (stage == Relaxed.NONE && candidate.shown > 0
                    || stage.ordinal() < Relaxed.SKIP.ordinal() && candidate.skip > 0)) continue;
            if (sequence) {
                candidate.liked = liked;
                candidate.crossGenre = MusicRadio.crossGenreTag(item.radio, item.song, target, seeds);
                if (item.radio != null && item.radio.crossGenreOnly && candidate.crossGenre == null) continue;
                candidate.familiar = liked || item.shared || familiar(item, exposure, now);
                if (listeningMode) {
                    if (target == MusicSequence.Target.DISCOVER && !candidate.familiar) candidate.score += 2;
                    if (target == MusicSequence.Target.DISCOVER && item.shared) candidate.score -= 2;
                    if (guestMusic && target == MusicSequence.Target.DISCOVER) {
                        if (item.song.band == 2 || item.song.band == 3) candidate.score += 1.5;
                        if (item.song.band == 4 && (previous == null || previous.band <= 2)) candidate.score -= 2;
                    }
                    if (target == MusicSequence.Target.PARTY && item.song.band == 4) candidate.score += .75;
                }
                continuations.add(candidate);
                boolean returningFromHype = target.limitedHype && previous != null && previous.band == 4;
                boolean starTransition = context.sacredCount == 0 && part.lead != null
                        && (item.song.genreFamily == part.lead && (part.guestRun > 0 || returningFromHype)
                        || !MusicVariety.leadDue(part) && MusicVariety.guest(part, item.song, target));
                if (!context.allows(item.song, starTransition)) continue;
                hypeAvailable |= item.song.band == 4;
                if (!music.allows(previous, item.song, target)) continue;
            }
            if (item.recording != null) eligibleRecordings.add(recordingId(item));
            candidates.add(candidate);
        }
        if (sequence && !listeningMode && target != MusicSequence.Target.ANY) {
            Set<MusicGenre.Family> availableLeads = java.util.EnumSet.noneOf(MusicGenre.Family.class);
            availableLeads.addAll(leadSongs.keySet());
            Set<MusicGenre.Family> canHostGuests = java.util.EnumSet.noneOf(MusicGenre.Family.class);
            for (MusicGenre.Family family : availableLeads) for (MusicSequence.Song star : leadSongs.get(family).values()) {
                for (MusicGenre.Family other : availableLeads) {
                    MusicSequence.Song guest = leadSongs.get(other).get(star.band);
                    if (other != family && other != MusicGenre.Family.SACRED && guest != null
                            && MusicGenre.score(star, guest) != MusicGenre.BLOCKED) canHostGuests.add(family);
                }
            }
            Set<MusicGenre.Family> anchored = java.util.EnumSet.noneOf(MusicGenre.Family.class);
            for (MusicVibe vibe : vibes)
                if (vibe.placed(target, now) && availableLeads.contains(vibe.song.genreFamily))
                    anchored.add(vibe.song.genreFamily);
            if (availableLeads.size() > 1) availableLeads.remove(MusicGenre.Family.SACRED);
            canHostGuests.remove(MusicGenre.Family.SACRED);
            if (!anchored.isEmpty()) {
                Set<MusicGenre.Family> anchoredHosts = java.util.EnumSet.copyOf(anchored);
                anchoredHosts.retainAll(canHostGuests);
                if (!anchoredHosts.isEmpty()) anchored = anchoredHosts;
            }
            variety.lead(music.scope, music.day, music.salt, target, !anchored.isEmpty() ? anchored
                    : canHostGuests.size() > 1 ? canHostGuests : availableLeads);
        }
        if (refill != null && eligibleRecordings.size() < 15) refill.run();
        if (sequence) {
            Choice burst = burstChoice(candidates, continuations, current, context, target, stage, now, temperature, random);
            boolean likeAvailable = false;
            if (MusicVariety.likeDue(part)) for (Candidate candidate : candidates) likeAvailable |= candidate.liked;
            if (burst != null && (part.lead == null || candidates.size() < 5
                    || burst.burst.first != null) && (burst.burst.first != null || !likeAvailable)) return burst;
            if (context.sacredCount == 0 || context.sacredCount >= context.sacredGoal)
                candidates = musicWithContinuation(candidates, continuations, context, target, part);
            List<Candidate> songsAndMixes = new ArrayList<>();
            for (Candidate candidate : candidates)
                if (candidate.item.radio != null || candidate.item.musicType != Discovery.MusicType.OTHER)
                    songsAndMixes.add(candidate);
            if (!songsAndMixes.isEmpty()) candidates = songsAndMixes;
            if (context.sacredCount == 0 && part.lead == null) {
                List<Candidate> likes = likedGroup(candidates, MusicVariety.likeDue(part));
                if (MusicVariety.likeDue(part) && !likes.isEmpty() && likes.get(0).liked) candidates = likes;
                else if (crossGenreGroup(candidates, part) == candidates || !MusicVariety.crossGenreDue(part))
                    candidates = musicSlot(candidates);
            }
        }
        Discovery.Decision decision = null;
        Map<ForYou.Item, Map<Discovery.Strategy, Discovery.Tag>> tags = new HashMap<>();
        if (discovery != null) {
            for (Candidate candidate : candidates) tags.put(candidate.item, discovery.tags(candidate.item));
            if (!sequence) {
                decision = discoveryDecision(candidates, tags);
                candidates = discoveryMatches(candidates, tags, decision);
            }
        }
        for (Relaxed relaxed : stage == null ? Relaxed.values() : new Relaxed[]{stage}) {
            List<Candidate> ranked = new ArrayList<>();
            for (Candidate candidate : candidates) {
                if (stage == null && !candidate.eligible(relaxed)) continue;
                candidate.score(relaxed);
                if (stage != null && !candidate.diverse) candidate.score -= 2.5;
                ranked.add(candidate);
            }
            if (ranked.isEmpty()) continue;
            if (!sequence && (relaxed == Relaxed.PARENT || stage != null)) {
                List<Candidate> otherParents = new ArrayList<>();
                for (Candidate candidate : ranked)
                    if (!sameParent(candidate.item, current)) otherParents.add(candidate);
                if (!otherParents.isEmpty()) ranked = otherParents;
            }
            int eligible = ranked.size();
            if (!sequence && preferred != null) {
                List<Candidate> daily = new ArrayList<>();
                for (Candidate candidate : ranked) if (preferred.contains(candidate.item.id)) daily.add(candidate);
                if (!daily.isEmpty()) ranked = daily;
            }
            if (rapid && !sequence) {
                List<Candidate> varied = new ArrayList<>();
                for (Candidate candidate : ranked)
                    if (rapidDiverse(candidate.item, previousPicks)) varied.add(candidate);
                if (!varied.isEmpty()) ranked = varied;
            }
            Collections.sort(ranked, new Comparator<Candidate>() {
                @Override public int compare(Candidate a, Candidate b) { return Double.compare(b.score, a.score); }
            });
            if (!eligibleRecordings.isEmpty()) {
                Set<String> rankedRecordings = new HashSet<>();
                Iterator<Candidate> entries = ranked.iterator();
                while (entries.hasNext()) {
                    ForYou.Item item = entries.next().item;
                    if (item.recording != null && !rankedRecordings.add(recordingId(item))) entries.remove();
                }
            }
            if (sequence) {
                if (context.sacredCount > 0) {
                    ranked = sacredBlock(ranked, continuations, context, stage == null);
                    if (ranked.isEmpty()) continue;
                }
                if (rapid) {
                    List<Candidate> varied = new ArrayList<>();
                    for (Candidate candidate : ranked)
                        if (rapidDiverse(candidate.item, previousPicks)) varied.add(candidate);
                    if (!varied.isEmpty()) ranked = varied;
                }
                if (context.sacredCount == 0 && music.sacredBlocks == 0
                        && (target == MusicSequence.Target.MORNING || target == MusicSequence.Target.WIND_DOWN)) {
                    ranked = sacredMood(ranked, continuations, context, target);
                }
                if (context.sacredCount == 0 && part.lead != null
                        && !(target.limitedHype && hypeAvailable && music.hypeDue(2))) {
                    ranked = leadGroup(ranked, part, target);
                    for (Candidate candidate : ranked) {
                        if (!MusicVariety.guest(part, candidate.item.song, target)) continue;
                        candidate.score += MusicSequence.transition(part.starSong, candidate.item.song)
                                + MusicRadio.transition(part.starTrack, candidate.item.radio);
                        MusicRadio.Neighbourhood area = neighbourhoods.get(part.starArtist);
                        if (area != null) candidate.score += area.bonus(artistKey(candidate.item), part.starSong, candidate.item.song);
                    }
                    Collections.sort(ranked, new Comparator<Candidate>() {
                        @Override public int compare(Candidate a, Candidate b) { return Double.compare(b.score, a.score); }
                    });
                }
                if (!listeningMode) {
                    ranked = likedGroup(ranked, MusicVariety.likeDue(part));
                    if (!ranked.get(0).liked && (part.lead == null || context.sacredCount > 0
                            || target.limitedHype && hypeAvailable && music.hypeDue(2))) {
                        if (target.limitedHype && hypeAvailable && music.hypeDue(2)) ranked = musicEnergy(ranked);
                        else {
                            ranked = crossGenreGroup(ranked, part);
                            if (justMe && target != MusicSequence.Target.MORNING) ranked = ownerGenres(ranked);
                            if (!justMe && target.limitedHype) ranked = musicGenres(ranked, previousSongs);
                            ranked = musicTarget(ranked, target);
                            if (!justMe && !target.limitedHype && part.lead == null)
                                ranked = musicGenres(ranked, previousSongs);
                        }
                    }
                    if (!ranked.get(0).liked) {
                        if (context.sacredCount == 0 && part.lead != null) ranked = crossGenreGroup(ranked, part);
                        ranked = musicGroup(ranked, music.wantsFamiliar());
                    }
                }
                if (discovery != null) {
                    decision = discoveryDecision(ranked, tags);
                    ranked = discoveryMatches(ranked, tags, decision);
                }
            }
            Candidate chosen = weighted(ranked, temperature, random);
            boolean related = sequence && music.flow.slot() == MusicSequence.Flow.Slot.RELATED
                    && music.flow.related(chosen.item.song, chosen.item.verifiedSong);
            if (decision != null) decision = decision.tagged(tags.get(chosen.item).get(decision.served));
            return new Choice(chosen.item, eligible, relaxed, temperature, chosen.familiar, related, decision,
                    null, 0, null, chosen.crossGenre);
        }
        return new Choice(null, 0, Relaxed.NONE, temperature, false, false,
                discovery == null ? null : feed.discovery.rotation.choose(Collections.<Discovery.Strategy>emptySet()));
    }

    private List<Candidate> musicWithContinuation(List<Candidate> candidates, List<Candidate> continuations,
                                                  MusicGenre.Context context, MusicSequence.Target target,
                                                  MusicVariety.Part part) {
        List<Candidate> viable = new ArrayList<>();
        for (Candidate candidate : candidates) {
            ForYou.Item first = candidate.item;
            if (sacred(candidate) && !sacredExit(candidate, continuations)) continue;
            MusicGenre.Context after = context.append(first.song, 2);
            for (Candidate continuation : continuations) {
                ForYou.Item next = continuation.item;
                if (after.sacredCount == 1 && context.last != null && !sacred(continuation)
                        || target.limitedHype && first.song.band == 4 && next.song.band == 4) continue;
                boolean returnsToStar = part.lead == next.song.genreFamily
                        && (target.limitedHype && first.song.band == 4
                        || MusicVariety.guest(part, first.song, target));
                if (!after.allows(next.song, returnsToStar) || !music.allowsAfter(context.last, first.song, next.song, target)
                        || !nextMusicItem(first, next)) continue;
                viable.add(candidate);
                break;
            }
        }
        return viable.isEmpty() ? candidates : viable;
    }

    private static boolean nextMusicItem(ForYou.Item first, ForYou.Item next) {
        if (first.id.equals(next.id) || first.shared && next.shared) return false;
        if (first.recording == null || next.recording == null) return true;
        return !sameMusicArtist(first, next) && !same(first.recording.album, next.recording.album)
                && !same(first.recording.releaseId, next.recording.releaseId);
    }

    private static boolean sacred(Candidate candidate) {
        return candidate.item.song.genreFamily == MusicGenre.Family.SACRED;
    }

    private static List<Candidate> sacredBlock(List<Candidate> candidates, List<Candidate> continuations,
                                               MusicGenre.Context context, boolean allowFallback) {
        boolean continuing = context.sacredCount < context.sacredGoal;
        List<Candidate> preferred = new ArrayList<>(), withExit = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (sacred(candidate) != continuing) continue;
            preferred.add(candidate);
            if (continuing && sacredExit(candidate, continuations)) withExit.add(candidate);
        }
        if (!withExit.isEmpty()) return withExit;
        return !preferred.isEmpty() || !allowFallback ? preferred : candidates;
    }

    private static boolean sacredExit(Candidate sacred, List<Candidate> continuations) {
        for (Candidate continuation : continuations) {
            MusicSequence.Song next = continuation.item.song;
            if (next.genreFamily == MusicGenre.Family.SOUL && !next.explicit
                    && MusicSequence.jump(sacred.item.song, next) <= 1 && nextMusicItem(sacred.item, continuation.item))
                return true;
        }
        return false;
    }

    private List<Candidate> sacredMood(List<Candidate> candidates, List<Candidate> continuations,
                                       MusicGenre.Context context, MusicSequence.Target target) {
        List<Candidate> sacred = new ArrayList<>(), bridges = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (sacred(candidate)) sacred.add(candidate);
            MusicSequence.Song song = candidate.item.song;
            if (song.genreFamily != MusicGenre.Family.SOUL || song.explicit) continue;
            MusicGenre.Context after = context.append(song, 0);
            for (Candidate continuation : continuations) {
                MusicSequence.Song next = continuation.item.song;
                if (sacred(continuation) && after.allows(next) && music.allowsAfter(context.last, song, next, target)
                        && nextMusicItem(candidate.item, continuation.item)) {
                    bridges.add(candidate);
                    break;
                }
            }
        }
        if (!sacred.isEmpty()) return sacred;
        return bridges.isEmpty() ? candidates : bridges;
    }

    private boolean relatedToCapped(ForYou.Item item, Set<String> capped) {
        for (String artist : capped) {
            MusicRadio.Neighbourhood neighbourhood = neighbourhoods.get(artist);
            if (neighbourhood != null && neighbourhood.contains(artistKey(item))) return true;
        }
        if (item.radio != null) for (MusicRadio.Artist seed : item.radio.seeds.values())
            if (capped.contains(MusicRules.artistKey(seed.name))) return true;
        return false;
    }

    private Choice burstChoice(List<Candidate> candidates, List<Candidate> continuations, ForYou.Item current,
                               MusicGenre.Context context, MusicSequence.Target target,
                               Relaxed stage, long now, double temperature, Random random) {
        MusicSequence.Burst burst = music.burst;
        if (burst == null || context.sacredCount > 0 || current == null || current.recording == null || current.song == null
                || !recordingId(current).equals(burst.first == null ? burst.recording : music.burstSong)) return null;
        MusicRadio.Neighbourhood neighbourhood = neighbourhoods.get(burst.artist);
        if (neighbourhood == null) return null;
        Set<String> known = MusicTaste.knownArtists(feed, favourites, now);
        Set<String> eligibleArtists = new HashSet<>();
        List<Candidate> eligible = new ArrayList<>();
        Relaxed relaxed = stage == null ? Relaxed.NONE : stage;
        for (Candidate candidate : continuations) {
            ForYou.Item item = candidate.item;
            if (item.recording == null || candidate.liked || sacred(candidate) || Math.abs(item.song.band - burst.band) > 1
                    || target.cap && item.song.band > target.high
                    || !neighbourhood.related.contains(artistKey(item)) || known.contains(artistKey(item))
                    || stage == null && !candidate.eligible(relaxed)) continue;
            eligible.add(candidate);
            eligibleArtists.add(artistKey(item));
        }
        Set<Candidate> playable = new HashSet<>(candidates);
        int minimum = burst.first == null ? 2 : burst.remaining;
        for (int size = Math.min(burst.remaining, eligibleArtists.size()); size >= minimum; size--) {
            List<Candidate> starts = new ArrayList<>();
            for (Candidate candidate : eligible) {
                if (!playable.contains(candidate) || MusicSequence.jump(current.song, candidate.item.song) > 1) continue;
                if (burstContinuation(eligible, Collections.singletonList(candidate.item),
                        context.append(candidate.item.song, 0), size - 1, target)) {
                    candidate.score(relaxed);
                    starts.add(candidate);
                }
            }
            if (starts.isEmpty()) continue;
            Collections.sort(starts, new Comparator<Candidate>() {
                @Override public int compare(Candidate a, Candidate b) { return Double.compare(b.score, a.score); }
            });
            Candidate chosen = weighted(starts, temperature, random);
            return new Choice(chosen.item, starts.size(), relaxed, temperature, false, false, null,
                    burst, size, neighbourhood.burstTag());
        }
        return null;
    }

    private boolean burstContinuation(List<Candidate> eligible, List<ForYou.Item> prefix,
                                      MusicGenre.Context context, int remaining, MusicSequence.Target target) {
        if (remaining == 0) return true;
        ForYou.Item last = prefix.get(prefix.size() - 1);
        for (Candidate next : eligible) {
            ForYou.Item item = next.item;
            if (!context.allows(item.song) || MusicSequence.jump(last.song, item.song) > 1
                    || target.limitedHype && item.song.band == 4 && !music.hypeDue(prefix.size() + 1)) continue;
            boolean distinct = true;
            for (ForYou.Item prior : prefix)
                if (!nextMusicItem(prior, item)
                        || target.limitedHype && item.song.band == 4 && prior.song.band == 4) distinct = false;
            if (!distinct) continue;
            List<ForYou.Item> extended = new ArrayList<>(prefix);
            extended.add(item);
            if (burstContinuation(eligible, extended, context.append(item.song, 0), remaining - 1, target)) return true;
        }
        return false;
    }

    private Discovery.Decision discoveryDecision(List<Candidate> candidates,
                                                  Map<ForYou.Item, Map<Discovery.Strategy, Discovery.Tag>> tags) {
        Set<Discovery.Strategy> available = new HashSet<>();
        for (Candidate candidate : candidates) available.addAll(tags.get(candidate.item).keySet());
        return feed.discovery.rotation.choose(available);
    }

    private static List<Candidate> discoveryMatches(List<Candidate> candidates,
                                                     Map<ForYou.Item, Map<Discovery.Strategy, Discovery.Tag>> tags,
                                                     Discovery.Decision decision) {
        if (decision.served == null) return candidates;
        List<Candidate> matched = new ArrayList<>();
        for (Candidate candidate : candidates)
            if (tags.get(candidate.item).containsKey(decision.served)) matched.add(candidate);
        return matched;
    }

    ForYou.Item replayFull(List<ForYou.Item> pool, ForYou.Item current, long now) {
        return replayFull(pool, current, now, null);
    }

    Choice replayMusic(List<ForYou.Item> pool, ForYou.Item current, long now, MusicSequence.Window window,
                       String scope, long salt) {
        beginMusic(scope, window.day, salt, now);
        ForYou.Item item = replayFull(pool, current, now, window.target);
        return new Choice(item, item == null ? 0 : 1, Relaxed.NONE, .7,
                item != null && familiarMusic(item, null, now), false);
    }

    private ForYou.Item replayFull(List<ForYou.Item> pool, ForYou.Item current, long now,
                                   MusicSequence.Target target) {
        ForYou.Item best = null;
        long oldest = Long.MAX_VALUE;
        List<ForYou.Item> lastSongs = recentWithCurrent(current, recentSongs, 2, true);
        boolean sequence = target != null;
        MusicGenre.Context context = sequence ? contextFor(current) : null;
        List<ForYou.Item> artistWindow = sequence ? recentWithCurrent(current, artistPicks, 9, true) : null;
        int bestPriority = -1;
        Set<String> likedRecordings = sequence ? likedRecordings() : Collections.<String>emptySet();
        Map<String, SongExposure> songs = sequence ? songHistory() : Collections.<String, SongExposure>emptyMap();
        MusicVariety.Part part = sequence ? variety.part(music.day, target) : null;
        String cutoff = sequence ? java.time.LocalDate.parse(music.day).minusDays(3).toString() : null;
        Set<String> seeds = sequence ? musicSeeds(true, now) : Collections.<String>emptySet();
        for (ForYou.Item item : pool) {
            if (item.shared || !fullEligible(item, current, now)) continue;
            int priority = 0;
            if (sequence) {
                if (item.song == null || !context.allows(item.song, context.sacredCount == 0
                        && part.lead == item.song.genreFamily && part.guestRun > 0)
                        || !music.allows(context.last, item.song, target)
                        || item.recording != null && !artistAvailable(item, artistWindow)) continue;
                boolean second = secondChance(item, current, target, music.day);
                boolean liked = second || liked(item, item.recording == null ? null : songs.get(recordingId(item)), likedRecordings);
                if (second) priority += 4;
                if (context.sacredCount == 0 && part.lead != null && (MusicVariety.leadDue(part) ? item.song.genreFamily == part.lead
                        : MusicVariety.guest(part, item.song, target))) priority += 8;
                if (item.radio != null && item.radio.crossGenreOnly
                        && MusicRadio.crossGenreTag(item.radio, item.song, target, seeds) == null) continue;
                if (liked && (part.lastLiked || !fitsRecall(target, item.song))
                        || !liked && item.recording != null
                        && variety.recent(MusicVariety.songKey(recordingId(item)), music.day, cutoff, target)) continue;
                if (liked == MusicVariety.likeDue(part)) priority += 2;
                MusicGenre.Family family = item.song.genreFamily;
                if (context.sacredCount > 0) {
                    boolean continuing = context.sacredCount < context.sacredGoal;
                    if ((family == MusicGenre.Family.SACRED) == continuing) priority += 1;
                } else if (family == MusicGenre.Family.SOUL || family == MusicGenre.Family.RNB) priority += 1;
            }
            if (item.recording != null && lastSongs.size() == 2 && sameArtist(item, lastSongs.get(0))
                    && sameArtist(item, lastSongs.get(1))) continue;
            if (current != null && item.recording != null && current.recording != null
                    && recordingId(item).equals(recordingId(current))) continue;
            ForYou.Seen seen = feed.history.get(item.id);
            long last = seen == null ? 0 : seen.lastFull;
            if (priority > bestPriority || priority == bestPriority
                    && (feed.vote(item.id) > feed.vote(best.id) || feed.vote(item.id) == feed.vote(best.id)
                    && (item.rating > best.rating || item.rating == best.rating && last < oldest))) {
                best = item;
                oldest = last;
                bestPriority = priority;
            }
        }
        return best;
    }

    ForYou.Item replay(List<ForYou.Item> pool, ForYou.Item current, long now) {
        ForYou.Item best = null;
        long oldest = Long.MAX_VALUE;
        for (ForYou.Item item : pool) {
            if (item.recording != null || !selectable(item, current)) continue;
            ForYou.Seen seen = feed.history.get(item.id);
            if (recentSkips(seen, now) >= 3) continue;
            long last = seen == null ? 0 : seen.lastFull;
            boolean shared = sameParent(item, current), bestShared = sameParent(best, current);
            if (best == null || bestShared && !shared || bestShared == shared
                    && (feed.vote(item.id) > feed.vote(best.id) || feed.vote(item.id) == feed.vote(best.id)
                    && (item.rating > best.rating || item.rating == best.rating && last < oldest))) {
                best = item;
                oldest = last;
            }
        }
        return best;
    }

    private boolean selectable(ForYou.Item item, ForYou.Item current) {
        if (feed.vote(item.id) < 0 || current != null && item.id.equals(current.id)) return false;
        if (!sameParent(item, current)) return true;
        if (item.recording != null || current.recording != null) return false;
        return item.nativeVideo && current.nativeVideo || item.parent != null && item.parent.startsWith("channel:");
    }

    private static boolean sameParent(ForYou.Item item, ForYou.Item current) {
        if (item == null || current == null) return false;
        if (same(item.parent, current.parent)) return true;
        if (!same(item.titleParent, current.titleParent) && (item.titleParent == null || current.titleParent == null
                || !(item.titleParent.endsWith("|0") || current.titleParent.endsWith("|0"))
                || !titleStem(item.titleParent).equals(titleStem(current.titleParent)))) return false;
        // If both items have IDs from the same catalogue, distinct IDs distinguish remakes and adaptations.
        String namespace = TrailerParent.namespace(item.parent);
        return namespace.isEmpty() || !namespace.equals(TrailerParent.namespace(current.parent));
    }

    private static boolean hasSongs(List<ForYou.Item> pool) {
        for (ForYou.Item item : pool) if (item.recording != null) return true;
        return false;
    }

    private Map<String, SongExposure> songHistory() {
        Map<String, SongExposure> songs = new HashMap<>();
        for (Map.Entry<String, ForYou.Seen> entry : feed.history.entrySet()) {
            ForYou.Seen seen = entry.getValue();
            if (seen.recording == null) continue;
            SongExposure exposure = songs.get(seen.recording);
            if (exposure == null) {
                exposure = new SongExposure();
                songs.put(seen.recording, exposure);
            }
            exposure.played = Math.max(exposure.played, seen.musicPlayedAt);
            exposure.completed = Math.max(exposure.completed, seen.lastComplete);
            exposure.liked |= feed.vote(entry.getKey()) > 0;
        }
        return songs;
    }

    private boolean songEligible(ForYou.Item item, List<ForYou.Item> previousSongs, boolean secondChance) {
        if (!secondChance && sessionRecordings.contains(recordingId(item))) return false;
        int artistCount = 0, position = 0;
        MusicRules.Recording candidate = recentReleases.getOrDefault(item.recording.key, item.recording);
        for (ForYou.Item prior : previousSongs) {
            if (sameArtist(item, prior) && (position == 0 || ++artistCount >= 2))
                return false;
            MusicRules.Recording previous = recentReleases.getOrDefault(prior.recording.key, prior.recording);
            if (same(candidate.releaseId, previous.releaseId) || same(candidate.album, previous.album)) return false;
            position++;
        }
        return true;
    }

    boolean defaultGenreChangeDue(ForYou.Item current) {
        if (current == null || current.song == null || current.song.genre.isEmpty()) return false;
        List<ForYou.Item> last = recentWithCurrent(current, recentSongs, 2, true);
        return last.size() == 2 && last.get(1).song != null
                && current.song.genre.equals(last.get(1).song.genre);
    }

    private static int genreRun(MusicSequence.Song current, List<ForYou.Item> songs) {
        if (current == null || current.genre.isEmpty()) return 0;
        int count = 0;
        for (ForYou.Item item : songs) {
            if (!current.genre.equals(item.song.genre)) break;
            count++;
        }
        return count;
    }

    private static boolean sameArtist(ForYou.Item a, ForYou.Item b) {
        if (a.artistId != null && b.artistId != null && a.artistId.startsWith("mb:") == b.artistId.startsWith("mb:"))
            return a.artistId.equals(b.artistId);
        if (a.verifiedArtistChannel != null && b.verifiedArtistChannel != null)
            return a.verifiedArtistChannel.equals(b.verifiedArtistChannel);
        return same(a.recording.artist, b.recording.artist);
    }

    private static String artistKey(ForYou.Item item) {
        return item.radio == null ? item.recording.artist : MusicRules.artistKey(item.radio.artist.name);
    }

    private static boolean sameMusicArtist(ForYou.Item a, ForYou.Item b) {
        return same(artistKey(a), artistKey(b)) || sameArtist(a, b);
    }

    private static boolean artistAvailable(ForYou.Item item, List<ForYou.Item> previous) {
        int count = 0;
        for (int i = 0; i < previous.size(); i++)
            if (sameMusicArtist(item, previous.get(i)) && (i < 4 || ++count >= 2)) return false;
        return true;
    }

    private static boolean artistInLastThree(ForYou.Item item, List<ForYou.Item> previousSongs) {
        for (int i = 0; i < Math.min(3, previousSongs.size()); i++)
            if (sameArtist(item, previousSongs.get(i))) return true;
        return false;
    }

    private static boolean rapidDiverse(ForYou.Item item, List<ForYou.Item> previousPicks) {
        String creator = item.recording == null ? item.channel : item.recording.artist;
        for (ForYou.Item prior : previousPicks) {
            String previous = prior.recording == null ? prior.channel : prior.recording.artist;
            if (item.genre == null || prior.genre == null || item.genre.equalsIgnoreCase(prior.genre)
                    || creator == null || previous == null
                    || (item.recording != null && prior.recording != null
                        ? sameArtist(item, prior) : creator.equals(previous))) return false;
        }
        return true;
    }

    private static List<ForYou.Item> recentWithCurrent(ForYou.Item current, ArrayDeque<ForYou.Item> history,
                                                       int length, boolean songsOnly) {
        List<ForYou.Item> result = new ArrayList<>(length);
        Iterator<ForYou.Item> previous = history.descendingIterator();
        if (current != null && (!songsOnly || current.recording != null)) {
            result.add(current);
            if (previous.hasNext() && (songsOnly ? recordingId(current).equals(recordingId(history.peekLast()))
                    : current.id.equals(history.peekLast().id))) previous.next();
        }
        while (result.size() < length && previous.hasNext()) result.add(previous.next());
        return result;
    }

    static final long JUST_HEARD = 90 * 60_000L;

    private Set<String> recentlyHeard(ForYou.Item current, long now) {
        Set<String> out = new HashSet<>();
        if (current != null && current.recording != null) out.add(recordingId(current));
        for (ForYou.Item item : recentSongs) if (item.recording != null) out.add(recordingId(item));
        for (ForYou.Seen seen : feed.history.values())
            if (seen.recording != null && seen.musicPlayedAt > 0 && now - seen.musicPlayedAt < JUST_HEARD) out.add(seen.recording);
        return out;
    }

    private static String recordingId(ForYou.Item item) {
        return item.recording.key == null ? item.id : item.recording.key;
    }

    private static boolean same(String a, String b) { return a != null && a.equals(b); }

    private static boolean within(long at, long now, long window) { return at > 0 && now - at < window; }

    private static int recentSkips(ForYou.Seen seen, long now) {
        if (seen == null) return 0;
        int count = 0;
        for (long at : seen.skipTimes) if (within(at, now, 14 * DAY)) count++;
        return count;
    }

    private static double skipPenalty(ForYou.Seen seen, long now) {
        double penalty = 0;
        if (seen != null) for (long at : seen.skipTimes)
            if (within(at, now, 7 * DAY)) penalty += 1.5 * (1 - Math.max(0, now - at) / (7.0 * DAY));
        return penalty;
    }

    private List<Candidate> musicSlot(List<Candidate> candidates) {
        MusicSequence.Flow.Slot slot = music.flow.slot();
        List<Candidate> preferred = new ArrayList<>(), songs = new ArrayList<>(), mixes = new ArrayList<>();
        for (Candidate candidate : candidates) {
            ForYou.Item item = candidate.item;
            if (item.mix) {
                mixes.add(candidate);
                continue;
            }
            songs.add(candidate);
            if (slot == MusicSequence.Flow.Slot.RELATED && music.flow.related(item.song, item.verifiedSong))
                preferred.add(candidate);
        }
        if (slot == MusicSequence.Flow.Slot.MIX && !mixes.isEmpty()) return mixes;
        if (slot == MusicSequence.Flow.Slot.RELATED) {
            if (!preferred.isEmpty()) return preferred;
        }
        if (slot != MusicSequence.Flow.Slot.MIX) {
            for (Candidate candidate : songs) if (!candidate.familiar) preferred.add(candidate);
            if (!preferred.isEmpty()) return preferred;
        }
        return songs.isEmpty() ? mixes : songs;
    }

    private static boolean hipHop(String genre) {
        return genre.equals("hip-hop") || genre.equals("old-school-hip-hop");
    }

    private List<Candidate> ownerGenres(List<Candidate> ranked) {
        List<Candidate> priority = new ArrayList<>();
        Map<String, Integer> available = new HashMap<>();
        boolean wantsHipHop = music.hipHopPicks < .6 * (music.songPicks + 1);
        for (Candidate candidate : ranked) {
            if (candidate.item.mix) continue;
            String genre = MusicSequence.genreKey(candidate.item.genre);
            if (OwnerMusic.GENRES.contains(genre)) available.put(genre, music.genreLast.getOrDefault(genre, 0));
            if (hipHop(genre) == wantsHipHop) priority.add(candidate);
        }
        List<Integer> deadlines = new ArrayList<>(available.values());
        Collections.sort(deadlines);
        for (int i = 0; i < deadlines.size(); i++) {
            // Reserve enough remaining slots for genres that would otherwise become overdue together.
            if (music.songPicks - deadlines.get(i) + i + 1 < 8) continue;
            List<Candidate> overdue = new ArrayList<>();
            for (Candidate candidate : ranked) {
                Integer last = available.get(MusicSequence.genreKey(candidate.item.genre));
                if (!candidate.item.mix && last != null && last.equals(deadlines.get(0))) overdue.add(candidate);
            }
            return overdue;
        }
        return priority.isEmpty() ? ranked : priority;
    }

    private static List<Candidate> musicEnergy(List<Candidate> ranked) {
        List<Candidate> hype = new ArrayList<>(), lively = new ArrayList<>();
        for (Candidate candidate : ranked) {
            if (candidate.item.song.band == 4) hype.add(candidate);
            else if (candidate.item.song.band == 3) lively.add(candidate);
        }
        if (!hype.isEmpty()) return hype;
        // A lively song gives the next pick access to hype without using a two-band jump.
        return lively.isEmpty() ? ranked : lively;
    }

    private static List<Candidate> musicGenres(List<Candidate> ranked, List<ForYou.Item> previousSongs) {
        if (previousSongs.size() < 4) return ranked;
        Set<String> recent = new HashSet<>();
        for (ForYou.Item item : previousSongs) if (!item.song.genre.isEmpty()) recent.add(item.song.genre);
        if (recent.size() >= 3) return ranked;
        List<Candidate> variety = new ArrayList<>();
        for (Candidate candidate : ranked) {
            String genre = candidate.item.song.genre;
            if (!genre.isEmpty() && !recent.contains(genre)) variety.add(candidate);
        }
        return variety.isEmpty() ? ranked : variety;
    }

    private Set<String> musicSeeds(boolean personalized, long now) {
        Set<String> seeds = new HashSet<>(favourites);
        seeds.addAll(new MusicTaste(Collections.<String>emptyList(), feed, personalized, now).seeds);
        return seeds;
    }

    private Set<String> likedRecordings() {
        Set<String> liked = new HashSet<>();
        for (ForYou.Vote vote : feed.likedSongs())
            if (vote.musicTitle != null) {
                String key = vote.musicRecordingKey;
                if (key == null) key = SongVideo.recordingKey(vote.musicArtist, vote.musicTitle);
                if (key != null) liked.add(MusicVariety.songKey(key));
            }
        return liked;
    }

    private boolean liked(ForYou.Item item, SongExposure exposure, Set<String> likedRecordings) {
        return item.recording != null && (seed(item) != null || feed.vote(item.id) > 0 || exposure != null && exposure.liked
                || likedRecordings.contains(MusicVariety.songKey(recordingId(item))));
    }

    private static List<Candidate> likedGroup(List<Candidate> ranked, boolean due) {
        List<Candidate> group = new ArrayList<>();
        for (Candidate candidate : ranked) if (candidate.liked == due) group.add(candidate);
        return group.isEmpty() ? ranked : group;
    }

    private static List<Candidate> crossGenreGroup(List<Candidate> ranked, MusicVariety.Part part) {
        List<Candidate> cross = new ArrayList<>(), ordinary = new ArrayList<>();
        for (Candidate candidate : ranked) {
            if (candidate.crossGenre != null && !candidate.familiar) cross.add(candidate);
            else ordinary.add(candidate);
        }
        if (MusicVariety.crossGenreDue(part) && !cross.isEmpty()) return cross;
        return cross.isEmpty() || ordinary.isEmpty() ? ranked : ordinary;
    }

    private static List<Candidate> leadGroup(List<Candidate> ranked, MusicVariety.Part part, MusicSequence.Target target) {
        if (part.lead == null) return ranked;
        List<Candidate> stars = new ArrayList<>(), guests = new ArrayList<>();
        for (Candidate candidate : ranked) {
            MusicSequence.Song song = candidate.item.song;
            if (candidate.item.mix || !MusicVariety.fits(target, song)) continue;
            if (song.genreFamily == part.lead) stars.add(candidate);
            else if (MusicVariety.guest(part, song, target)) guests.add(candidate);
        }
        if (!MusicVariety.leadDue(part) && !guests.isEmpty()) {
            List<Candidate> compatible = new ArrayList<>();
            for (Candidate guest : guests) {
                boolean sameAsLast = guest.item.song.genreFamily == part.lastGuest;
                if (part.guestRun > 0 ? sameAsLast : !sameAsLast) compatible.add(guest);
            }
            return compatible.isEmpty() ? guests : compatible;
        }
        if (!stars.isEmpty()) return stars;
        return part.guestRun < 2 && !guests.isEmpty() ? guests : ranked;
    }

    private static List<Candidate> musicTarget(List<Candidate> ranked, MusicSequence.Target target) {
        List<Candidate> onTarget = new ArrayList<>();
        for (Candidate candidate : ranked) {
            int band = candidate.item.song.band;
            if (band >= target.low && band <= target.high || target.limitedHype && band == 4)
                onTarget.add(candidate);
        }
        return onTarget.isEmpty() ? ranked : onTarget;
    }

    /** Keep both groups represented in the top eight when there are eligible songs in both. */
    private static List<Candidate> musicGroup(List<Candidate> ranked, boolean familiar) {
        int count = Math.min(TOP, ranked.size());
        boolean firstGroup = ranked.get(0).familiar;
        int other = 1;
        while (other < ranked.size() && ranked.get(other).familiar == firstGroup) other++;
        if (other == ranked.size()) return ranked;
        List<Candidate> group = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int index = i == TOP - 1 && other >= TOP ? other : i;
            Candidate candidate = ranked.get(index);
            if (candidate.familiar == familiar) group.add(candidate);
        }
        return group;
    }

    private static Candidate weighted(List<Candidate> ranked, double temperature, Random random) {
        int count = Math.min(TOP, ranked.size());
        double[] weights = new double[count];
        double total = 0, best = ranked.get(0).score;
        for (int i = 0; i < count; i++) {
            weights[i] = Math.exp((ranked.get(i).score - best) / temperature);
            if (ranked.get(i).item.shared) weights[i] *= SharedLikes.WEIGHT;
            total += weights[i];
        }
        double ticket = random.nextDouble() * total;
        int pick = 0;
        while (pick < count - 1 && (ticket -= weights[pick]) >= 0) pick++;
        return ranked.get(pick);
    }
}
