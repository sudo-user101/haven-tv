package com.homeswitch.launcher;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;

final class ForYou {
    static final int HEARD_ARTIST_LIMIT = 2000;
    static final long DAY = 86_400_000L, SESSION = 30 * 60_000L;
    private static final String[] TYPES = {"channel:", "genre:", "kind:", "provider:"};
    private static final double[] WEIGHTS = {1, .7, .5, .4};
    enum Signal {
        // The dock is wallpaper: its impressions, watches and skips don't change taste (they still feed
        // DailyRotation). Full screen learns from how much was watched (FULL_PROGRESS, see tier()); a quick
        // Next there only counts for the session. FINISHED marks "watched" and is scored through FULL_PROGRESS.
        IMPRESSION(0), FULL_PLAYING(0), HOME_WATCH(0), FULLSCREEN(2), FINISHED(0), REWATCH(2), OPEN(3),
        FULL_SKIP(-1), HOME_SKIP(0), FULL_PROGRESS(0);
        final double weight;
        Signal(double weight) { this.weight = weight; }
    }

    static final class Item {
        final String id, channel, genre, parent, titleParent;
        final boolean nativeVideo;
        final MusicRules.Recording recording;
        final MusicSequence.Song song;
        final MixTracklist tracklist;
        final boolean mix, verifiedSong;
        Discovery.Identity discoveryIdentity;
        Discovery.MusicType musicType = Discovery.MusicType.UNKNOWN;
        MusicRadio.Track radio;
        boolean shared, sharedRelated, djVisual;
        int coupleSources;
        String verifiedArtistChannel, artistId, creatorName;
        final double rating;
        final String[] keys = new String[TYPES.length];
        final long views, published;
        final int musicWeight;
        final double moodWeight;

        Item(String id, String channel, String genre, String kind, String provider, long views, long published) {
            this(id, channel, genre, kind, provider, views, published, 0);
        }

        Item(String id, String channel, String genre, String kind, String provider, long views, long published,
             int musicWeight) {
            this(id, channel, genre, kind, provider, views, published, musicWeight, 1);
        }

        Item(String id, String channel, String genre, String kind, String provider, long views, long published,
             int musicWeight, double moodWeight) {
            this(id, channel, genre, kind, provider, views, published, musicWeight, moodWeight,
                    "creator".equals(kind) ? FullRotation.parent(null, 0, channel) : null, null, 0);
        }

        Item(String id, String channel, String genre, String kind, String provider, long views, long published,
             int musicWeight, double moodWeight, String parent, MusicRules.Recording recording, double rating) {
            this(id, channel, genre, kind, provider, views, published, musicWeight, moodWeight,
                    parent, recording, rating, recording == null ? null
                            : MusicSequence.infer(genre, 0, null, 0, null, recording.artist, null, null));
        }

        Item(String id, String channel, String genre, String kind, String provider, long views, long published,
             int musicWeight, double moodWeight, String parent, MusicRules.Recording recording, double rating,
             MusicSequence.Song song) {
            this(id, channel, genre, kind, provider, views, published, musicWeight, moodWeight,
                    parent, recording, rating, song, null, false);
        }

        Item(String id, String channel, String genre, String kind, String provider, long views, long published,
             int musicWeight, double moodWeight, String parent, MusicRules.Recording recording, double rating,
             MusicSequence.Song song, String titleParent, boolean nativeVideo) {
            this(id, channel, genre, kind, provider, views, published, musicWeight, moodWeight,
                    parent, recording, rating, song, titleParent, nativeVideo, null, recording != null);
        }

        Item(String id, String channel, String genre, String kind, String provider, long views, long published,
             int musicWeight, double moodWeight, String parent, MusicRules.Recording recording, double rating,
             MusicSequence.Song song, String titleParent, boolean nativeVideo,
             MixTracklist tracklist, boolean verifiedSong) {
            this.mix = MixRules.KIND.equals(kind);
            this.tracklist = tracklist;
            this.verifiedSong = verifiedSong;
            this.nativeVideo = nativeVideo;
            this.titleParent = titleParent;
            this.song = song;
            this.musicWeight = musicWeight;
            this.moodWeight = moodWeight;
            this.parent = parent;
            this.recording = recording;
            this.rating = rating;
            this.id = id;
            this.channel = channel;
            this.genre = genre;
            String[] values = {channel, genre, kind, provider};
            for (int i = 0; i < values.length; i++)
                if (values[i] != null && !values[i].isEmpty()) keys[i] = TYPES[i] + values[i];
            this.views = views;
            this.published = published;
        }
    }

    static final class Affinity {
        double score;
        long at;
        final ArrayDeque<Boost> boosts = new ArrayDeque<>();

        Affinity(double score, long at) { this.score = score; this.at = at; }
    }

    private static final class Boost {
        final double score;
        final long at;
        Boost(double score, long at) { this.score = score; this.at = at; }
    }

    static final class Vote {
        final String id;
        final int value;
        final long at;
        String musicArtist, musicTitle, musicGenre, musicUpload, musicRecordingKey;
        long musicArtistId;
        List<String> musicCredits;
        MusicGenre.Family musicFamily;
        final Map<String, VoteDelta> deltas = new HashMap<>();

        Vote(String id, int value, long at) {
            this.id = id;
            this.value = value;
            this.at = at;
        }
    }

    static final class VoteDelta {
        final double affinity, session;

        VoteDelta(double affinity, double session) {
            this.affinity = affinity;
            this.session = session;
        }
    }

    static final class Seen {
        long impressed, watched, played;
        int impressions;
        String show;
        long showAt;
        int fullShown, skips, completes;
        long lastFull, lastSkip, lastComplete, musicPlayedAt;
        String recording, completedChannel, completedGenre, musicArtist;
        long previousMusicComplete;
        final ArrayDeque<Long> skipTimes = new ArrayDeque<>();
    }

    final Map<String, Affinity> affinities = new HashMap<>();
    final Map<String, Seen> history = new LinkedHashMap<>();
    final DiscoveryRanking discovery = new DiscoveryRanking();
    final FullRotation full = new FullRotation(this);
    final LinkedHashSet<String> heardArtists = new LinkedHashSet<>();
    final Map<String, Long> burstFamiliar = new LinkedHashMap<>();
    int familiarPercent = MusicSequence.INITIAL_FAMILIAR;
    // Only songs actually started from the Music tile are eligible for replay.
    final Map<String, String> music = new LinkedHashMap<>();
    final ArrayDeque<Item> recent = new ArrayDeque<>();
    /** The active mode's Liked Genres (lower case): a steady prior, never stored as learning. */
    final java.util.Set<String> liked = new java.util.HashSet<>();
    private final Map<String, Vote> votes = new HashMap<>();
    private final Map<String, Map<String, Vote>> votesByKey = new HashMap<>();

    void clearSessionBoosts() {
        for (Affinity affinity : affinities.values()) affinity.boosts.clear();
    }

    void reset() {
        resetImplicit();
        votes.clear();
        votesByKey.clear();
    }

    void resetImplicit() {
        discovery.reset();
        affinities.clear();
        history.clear();
        recent.clear();
        music.clear();
        full.reset();
        heardArtists.clear();
        burstFamiliar.clear();
        familiarPercent = MusicSequence.INITIAL_FAMILIAR;
    }

    void heardArtist(String artist) {
        if (artist == null || artist.isEmpty()) return;
        heardArtists.remove(artist);
        heardArtists.add(artist);
        if (heardArtists.size() > HEARD_ARTIST_LIMIT) heardArtists.remove(heardArtists.iterator().next());
    }

    void rememberMusic(String id, String item) {
        music.remove(id);
        music.put(id, item);
        while (music.size() > 40) music.remove(music.keySet().iterator().next());
    }

    private static double clamp(double value) { return Math.max(-6, Math.min(12, value)); }

    private static double decay(double score, long elapsed) {
        return score * Math.pow(.5, Math.max(0, elapsed) / (14.0 * DAY));
    }

    double affinity(String key, long now) {
        Affinity a = affinities.get(key);
        double score = longAffinity(key, now, null);
        if (a != null) {
            while (!a.boosts.isEmpty() && now - a.boosts.peekFirst().at >= SESSION) a.boosts.removeFirst();
            for (Boost b : a.boosts) score += .5 * decay(b.score, now - b.at);
        }
        Map<String, Vote> matching = votesByKey.get(key);
        if (matching != null) for (Vote vote : matching.values()) {
            if (now - vote.at < SESSION && full.currentMusicDay(vote.at)) score += decay(vote.deltas.get(key).session, now - vote.at);
        }
        return clamp(score);
    }

    private double longAffinity(String key, long now, String withoutItem) {
        Affinity a = affinities.get(key);
        double score = a == null ? 0 : decay(a.score, now - a.at);
        Map<String, Vote> matching = votesByKey.get(key);
        if (matching != null) for (Vote vote : matching.values()) {
            if (!vote.id.equals(withoutItem)) score += decay(vote.deltas.get(key).affinity, now - vote.at);
        }
        return score;
    }

    int vote(String id) {
        Vote vote = votes.get(id);
        return vote == null ? 0 : vote.value;
    }

    Vote toggleVote(Item item, int pressed, long now) {
        int value = vote(item.id) == pressed ? 0 : pressed;
        Vote vote = new Vote(item.id, value, now);
        if (value == 0) return vote;
        if (item.mix && value > 0) {
            addVoteDelta(vote, item.keys[0], 1);
            if (item.tracklist != null) for (String artist : item.tracklist.artists())
                addVoteDelta(vote, "artist:" + artist, .25);
            return vote;
        }
        for (int i = 0; i < item.keys.length; i++) {
            String key = item.keys[i];
            addVoteDelta(vote, key, WEIGHTS[i]);
        }
        return vote;
    }

    /** A Settings action applies to the vote that was shown when its detail sheet opened. */
    Vote changeVote(String id, int expected, long at, int value, Item entry, long now) {
        Vote previous = votes.get(id);
        if (previous == null || previous.value != expected || previous.at != at) return null;
        Vote replacement = value > 0 && entry != null && entry.mix ? toggleVote(entry, value, now)
                : new Vote(id, value, now);
        if (value == 0) return replacement;
        replacement.musicArtist = previous.musicArtist;
        replacement.musicTitle = previous.musicTitle;
        replacement.musicGenre = previous.musicGenre;
        replacement.musicFamily = previous.musicFamily;
        replacement.musicArtistId = previous.musicArtistId;
        replacement.musicUpload = previous.musicUpload;
        replacement.musicCredits = previous.musicCredits;
        if (entry != null && entry.mix) return replacement;
        // Use the same features as the original vote, even if its source or metadata changed.
        for (String key : previous.deltas.keySet()) {
            for (int i = 0; i < TYPES.length; i++)
                if (key.startsWith(TYPES[i])) addVoteDelta(replacement, key, WEIGHTS[i]);
        }
        return replacement;
    }

    private void addVoteDelta(Vote vote, String key, double weight) {
        if (key == null) return;
        double score = clamp(longAffinity(key, vote.at, vote.id));
        double change = (vote.value > 0 ? 5 : -6) * weight;
        vote.deltas.put(key, new VoteDelta(clamp(score + change) - score, (vote.value > 0 ? 2 : -3) * weight));
    }

    List<Vote> likedSongs() {
        List<Vote> songs = new ArrayList<>();
        for (Vote vote : votes.values())
            if (vote.value > 0 && vote.musicArtist != null && !vote.musicArtist.isEmpty()) songs.add(vote);
        Collections.sort(songs, new Comparator<Vote>() {
            @Override public int compare(Vote a, Vote b) {
                int order = Long.compare(b.at, a.at);
                return order == 0 ? a.id.compareTo(b.id) : order;
            }
        });
        return songs;
    }

    java.util.Set<String> dislikedVideos() {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Vote vote : votes.values())
            if (vote.value < 0 && vote.id.startsWith("youtube:")) ids.add(vote.id.substring("youtube:".length()));
        return ids;
    }

    /** Keep applied votes separate from implicit signals so replacing one removes its exact decayed delta. */
    void applyVote(Vote vote) {
        Vote previous = votes.remove(vote.id);
        if (previous != null) for (String key : previous.deltas.keySet()) {
            Map<String, Vote> matching = votesByKey.get(key);
            matching.remove(vote.id);
            if (matching.isEmpty()) votesByKey.remove(key);
        }
        if (vote.value == 0) return;
        if (vote.musicArtist != null) heardArtist(MusicRules.recording(vote.musicTitle, vote.musicArtist, null).artist);
        votes.put(vote.id, vote);
        for (String key : vote.deltas.keySet()) {
            Map<String, Vote> matching = votesByKey.get(key);
            if (matching == null) {
                matching = new HashMap<>();
                votesByKey.put(key, matching);
            }
            matching.put(vote.id, vote);
        }
    }

    void record(Item item, Signal signal, double fraction, long now) {
        record(item, signal, fraction, now, null);
    }

    void recordShow(String id, Signal signal, long now, String show) {
        if (show != null && (signal == Signal.FULLSCREEN || signal == Signal.FULL_PLAYING || signal == Signal.OPEN)) {
            Seen seen = seen(id);
            seen.show = show;
            seen.showAt = now;
        }
    }

    void record(Item item, Signal signal, double fraction, long now, String show) {
        recordShow(item.id, signal, now, show);
        if (signal == Signal.IMPRESSION || signal == Signal.FULL_PLAYING) {
            Seen seen = seen(item.id);
            append(item);
            if (signal == Signal.FULL_PLAYING) {
                // Playing it again in full screen is a replay; showing it again on the dock is not.
                if (seen.played > 0) record(item, Signal.REWATCH, 1, now);
                seen.played = now;
            } else {
                seen.impressions++;
                seen.impressed = now;
            }
            return;
        }
        if (signal == Signal.FINISHED || signal == Signal.HOME_WATCH && fraction >= .8
                || signal == Signal.FULL_PROGRESS && fraction >= .9) seen(item.id).watched = now;
        double weight = signal == Signal.FULL_PROGRESS ? tier(fraction) : signal.weight;
        if (weight == 0) return;
        boolean sessionOnly = signal == Signal.FULL_SKIP;
        for (int i = 0; i < item.keys.length; i++) {
            if (item.keys[i] == null || signal == Signal.OPEN && i != 0 && i != 3) continue;
            Affinity a = affinities.get(item.keys[i]);
            if (a == null) {
                a = new Affinity(0, now);
                affinities.put(item.keys[i], a);
            }
            double delta = weight * WEIGHTS[i];
            if (!sessionOnly) {
                a.score = clamp(decay(a.score, now - a.at) + delta);
                a.at = now;
            }
            while (!a.boosts.isEmpty() && now - a.boosts.peekFirst().at >= SESSION) a.boosts.removeFirst();
            a.boosts.addLast(new Boost(delta, now));
        }
    }

    /** Full-screen watch → taste: opened (< 10 %) 0, partial 0.5, mostly (≥ 50 %) 2, completed (≥ 90 %) 3. */
    static double tier(double fraction) {
        return fraction >= .9 ? 3 : fraction >= .5 ? 2 : fraction >= .1 ? .5 : 0;
    }

    Seen seen(String id) {
        Seen s = history.remove(id);
        if (s == null) s = new Seen();
        history.put(id, s);
        return s;
    }

    void append(Item item) {
        recent.addLast(item);
        while (recent.size() > 7) recent.removeFirst();
    }

    void prune(final long now) {
        if (affinities.size() > 2000) {
            List<String> keys = new ArrayList<>(affinities.keySet());
            Collections.sort(keys, new Comparator<String>() {
                @Override public int compare(String a, String b) {
                    return Double.compare(Math.abs(affinity(b, now)), Math.abs(affinity(a, now)));
                }
            });
            for (int i = 2000; i < keys.size(); i++) affinities.remove(keys.get(i));
        }
        Iterator<Map.Entry<String, Seen>> entries = history.entrySet().iterator();
        while (entries.hasNext()) {
            Seen entry = entries.next().getValue();
            long exposure = Math.max(Math.max(entry.lastFull, entry.lastSkip),
                    Math.max(entry.lastComplete, entry.musicPlayedAt));
            if (now - Math.max(exposure, Math.max(entry.showAt, Math.max(entry.played, entry.watched))) > 30 * DAY)
                entries.remove();
            else while (!entry.skipTimes.isEmpty() && now - entry.skipTimes.peekFirst() >= 14 * DAY)
                entry.skipTimes.removeFirst();
        }
        while (history.size() > 2000) history.remove(history.keySet().iterator().next());
        full.prune(now);
    }

    Item pick(List<Item> candidates, Item current, long now, Random random) {
        return pick(candidates, current, now, random, true, true, true);
    }

    Item pickForDay(List<Item> candidates, long now, Random random) {
        return pick(candidates, null, now, random, true, true, false);
    }

    Item pickNextVideo(List<Item> candidates, Item current, long now, Random random) {
        return pickNextVideo(candidates, current, now, random, true, null).item;
    }

    FullRotation.Choice pickNextVideo(List<Item> candidates, Item current, long now, Random random,
                                      boolean personalized, Runnable refill) {
        return full.pick(candidates, current, now, random, personalized, false, refill, null);
    }

    double fullScore(Item item, long now, boolean personalized, Map<String, Double> scores) {
        double sum = 0;
        if (personalized && (affinities.size() >= 3 || !votes.isEmpty()))
            for (String key : item.keys) sum += affinity(key, now, scores);
        double prior = item.genre != null && liked.contains(item.genre.toLowerCase(java.util.Locale.ROOT)) ? 1 : 0;
        double freshness = item.published <= 0 ? 0 : Math.exp(-Math.max(0, now - item.published) / (10.0 * DAY));
        return 1.2 * sum + prior + Math.log(item.moodWeight) + .4 * popularity(item) + freshness
                + (item.musicWeight > 0 ? Math.log(item.musicWeight) : 0);
    }

    private Item pick(List<Item> candidates, Item current, long now, Random random,
                      boolean diverseOnly, boolean newOnly, boolean useMood) {
        List<Item> explore = new ArrayList<>();
        Item best = null;
        double bestScore = Double.NEGATIVE_INFINITY, total = 0;
        boolean cold = affinities.size() < 3 && votes.isEmpty();
        Map<String, Double> scores = new HashMap<>();
        for (Item item : candidates) {
            if (vote(item.id) < 0) continue;
            if (current != null && current.id.equals(item.id)) continue;
            if (diverseOnly && !diverse(item, current)) continue;
            Seen seen = history.get(item.id);
            if (newOnly && seen != null && seen.watched > 0 && now - seen.watched < 7 * DAY) continue;
            double popularity = popularity(item);
            double freshness = item.published <= 0 ? 0 : Math.exp(-Math.max(0, now - item.published) / (10.0 * DAY));
            double penalty = seen != null && seen.impressed > 0 && now - seen.impressed < 2 * 3_600_000L ? 2 : 0;
            double sum = 0;
            if (!cold) for (String key : item.keys) sum += affinity(key, now, scores);
            double prior = item.genre != null && liked.contains(item.genre.toLowerCase(java.util.Locale.ROOT)) ? 1 : 0;
            double weight = useMood ? item.moodWeight : 1;
            double score = 1.2 * sum + prior + Math.log(weight) + .4 * popularity + freshness + random.nextDouble() * .3 - penalty;
            if (item.musicWeight > 0) score += Math.log(item.musicWeight);
            if (score > bestScore) { bestScore = score; best = item; }
            boolean newChannel = item.channel != null && Math.abs(affinity(item.keys[0], now, scores)) < .5;
            boolean newGenre = item.genre != null && Math.abs(affinity(item.keys[1], now, scores)) < .5;
            if (newChannel || newGenre) {
                explore.add(item);
                total += popularity * weight / (1 + penalty);
            }
        }
        if (!cold && total > 0 && random.nextDouble() < .2) {
            double ticket = random.nextDouble() * total;
            for (Item item : explore) {
                Seen seen = history.get(item.id);
                double penalty = seen != null && seen.impressed > 0 && now - seen.impressed < 2 * 3_600_000L ? 2 : 0;
                ticket -= popularity(item) * (useMood ? item.moodWeight : 1) / (1 + penalty);
                if (ticket <= 0) return item;
            }
        }
        return best;
    }

    private double affinity(String key, long now, Map<String, Double> scores) {
        if (key == null) return 0;
        Double score = scores.get(key);
        if (score == null) {
            score = affinity(key, now);
            scores.put(key, score);
        }
        return score;
    }

    private static double popularity(Item item) { return Math.log10(Math.max(0, item.views) + 10.0); }

    private boolean diverse(Item candidate, Item current) {
        return diverse(candidate, current, recent);
    }

    static boolean diverse(Item candidate, Item current, ArrayDeque<Item> recent) {
        int sameChannel = 0, matchingGenres = 0, compared = 0;
        Iterator<Item> previous = recent.descendingIterator();
        Item last = recent.peekLast();
        boolean includeCurrent = current != null && (last == null || !last.id.equals(current.id));
        while (compared < 7 && (includeCurrent || previous.hasNext())) {
            Item prior;
            if (includeCurrent) { prior = current; includeCurrent = false; }
            else prior = previous.next();
            if (candidate.channel != null && candidate.channel.equals(prior.channel)) {
                if (compared == 0 || ++sameChannel >= 2) return false;
            }
            if (compared < 2 && candidate.genre != null && candidate.genre.equals(prior.genre)) matchingGenres++;
            compared++;
        }
        return matchingGenres < 2;
    }
}
