package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Search rotation, channel checks and bounded insertion for music discovery. */
final class MusicDiscovery {
    static final int BATCH_SIZE = 5;
    static final long RECENT_MS = 14 * 24 * 60 * 60_000L;

    static final class Query {
        final String text, artist, channelId, genre;
        final boolean mix, unreleased;

        Query(String text, String artist, String channelId, String genre) {
            this(text, artist, channelId, genre, false);
        }

        Query(String text, String artist, String channelId, String genre, boolean mix) {
            this(text, artist, channelId, genre, mix, false);
        }

        Query(String text, String artist, String channelId, String genre, boolean mix, boolean unreleased) {
            this.mix = mix;
            this.unreleased = unreleased;
            this.text = text;
            this.artist = artist;
            this.channelId = channelId;
            this.genre = genre;
        }

        boolean accepts(AreaFinder.Video video, Set<String> knownMusicChannels) {
            if (!SongVideo.track(video.title, video.duration) || video.duration < 90 || video.ageRestricted
                    || !MusicRules.videoId(video.id)
                    || !video.channelId.matches("UC[A-Za-z0-9_-]{22}")) return false;
            if (unreleased) return SongVideo.unreleasedTitle(video, artist) != null;
            String channel = video.channel.trim();
            boolean topic = channel.toLowerCase(Locale.ROOT).endsWith(" - topic");
            boolean vevo = channel.toLowerCase(Locale.ROOT).endsWith("vevo");
            if (artist == null) return video.artist || topic || vevo || knownMusicChannels.contains(video.channelId);
            if (channelId != null && channelId.equals(video.channelId)) return true;
            if (topic) channel = channel.substring(0, channel.length() - " - topic".length());
            else if (vevo) channel = channel.substring(0, channel.length() - "vevo".length());
            return (topic || vevo || video.verified || video.artist) && name(channel).equals(name(artist));
        }
    }

    private int nextSong, nextMix, advances, pending;
    private boolean mixTurn = true;

    void advanced() {
        if (++advances < 2) return;
        advances = 0;
        pending++;
    }

    boolean due() { return pending > 0; }

    // Song-only pools keep the existing immediate, coalesced shortage request.
    void request() { pending = Math.max(1, pending); }

    Query take(List<Query> songs, List<Query> mixes) {
        return take(songs, mixes, false);
    }

    Query take(List<Query> songs, List<Query> mixes, boolean related) {
        if (!due() || songs.isEmpty() && mixes.isEmpty()) return null;
        pending--;
        if (!mixes.isEmpty() && (mixTurn || songs.isEmpty())) {
            mixTurn = false;
            nextMix %= mixes.size();
            return mixes.get(nextMix++);
        }
        mixTurn = true;
        if (related) return songs.get(0);
        nextSong %= songs.size();
        return songs.get(nextSong++);
    }

    static List<Query> queries(List<String[]> artists, List<String> genres, int year) {
        return queries(artists, genres, year, MusicSequence.Target.ANY, false);
    }

    static List<Query> queries(List<String[]> artists, List<String> genres, int year,
                               MusicSequence.Target target, boolean shortage) {
        List<Query> queries = new ArrayList<>();
        boolean chill = target == MusicSequence.Target.CHILL || target == MusicSequence.Target.WIND_DOWN;
        boolean party = target == MusicSequence.Target.PARTY;
        if (party && shortage) {
            Set<String> partyGenres = new java.util.LinkedHashSet<>();
            for (String genre : genres) partyGenres.add(partyGenre(genre));
            for (String genre : partyGenres)
                queries.add(new Query("upbeat dance " + genre + " official music videos", null, null, genre));
            if (!queries.isEmpty()) return queries;
        }
        for (int i = 0; i < Math.max(artists.size(), genres.size()); i++) {
            if (i < artists.size()) {
                String[] artist = artists.get(i);
                queries.add(new Query(artist[1] + " official music video", artist[1], artist[0], artist[2]));
                if (!shortage && !chill && !party)
                    queries.add(new Query(artist[1] + " live performance", artist[1], artist[0], artist[2]));
            }
            if (i < genres.size()) {
                String genre = genres.get(i);
                String search = "2010s Pop".equals(genre) ? "2010s pop throwback hits official music video"
                        : "Congolese Music".equals(genre) ? "Congolese rumba ndombolo soukous official music video"
                        : genre + " new songs " + year;
                if (chill) search = "mellow " + genre + " official music videos";
                else if (party) search = "upbeat dance " + genre + " official music videos";
                queries.add(new Query(search, null, null, genre));
            }
            if (!shortage && !chill && !party && i < artists.size()) {
                String[] artist = artists.get(i);
                queries.add(new Query(artist[1] + " unreleased", artist[1], artist[0], artist[2], false, true));
                queries.add(new Query(artist[1] + " unreleased song", artist[1], artist[0], artist[2], false, true));
            }
        }
        return queries;
    }

    private static String partyGenre(String genre) {
        String key = MusicSequence.genreKey(genre);
        switch (MusicSequence.genreFamily(key)) {
            case "hip-hop": return "Club Hip-Hop";
            case "amapiano": return "Party Amapiano";
            case "r&b": return "Upbeat R&B";
            default: return genre;
        }
    }

    static List<AreaFinder.Video> select(Query query, List<AreaFinder.Video> results, Set<String> excluded,
                                         Set<String> channels, int limit) {
        List<AreaFinder.Video> fresh = new ArrayList<>();
        Set<String> seen = new HashSet<>(excluded);
        for (AreaFinder.Video video : results) {
            if (fresh.size() >= limit) break;
            if (query.accepts(video, channels) && seen.add(video.id)) fresh.add(video);
        }
        return fresh;
    }

    /** Lists are oldest first. Keep new entries and evict the oldest unseen, then oldest seen. */
    static <T> List<T> append(List<T> pool, List<T> added, Set<String> recent, int cap, Function<T, String> id) {
        Map<String, T> items = new LinkedHashMap<>();
        for (T item : pool) items.putIfAbsent(id.apply(item), item);
        Set<String> incoming = new HashSet<>();
        for (T item : added) {
            String key = id.apply(item);
            if (items.putIfAbsent(key, item) == null) incoming.add(key);
        }
        for (String key : new ArrayList<>(items.keySet())) {
            if (items.size() <= cap) break;
            if (!incoming.contains(key) && !recent.contains(key)) items.remove(key);
        }
        for (String key : new ArrayList<>(items.keySet())) {
            if (items.size() <= cap) break;
            if (!incoming.contains(key)) items.remove(key);
        }
        List<T> capped = new ArrayList<>(items.values());
        return capped.size() <= cap ? capped : new ArrayList<>(capped.subList(capped.size() - cap, capped.size()));
    }

    private static String name(String channel) {
        return channel.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
