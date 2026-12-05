package com.homeswitch.launcher;

import java.io.IOException;
import java.net.URLEncoder;
import java.time.LocalDate;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Deezer listener evidence and the bounded candidate shelves assembled from it. */
final class MusicRadio {
    static final int SEED_LIMIT = 8, PREFETCH = 3;
    private static final long DAY = 86_400_000L;
    private static final int DIRECT_LIMIT = 8, RELATED_LIMIT = 12;
    private static final int LABEL_DAYS = 14, RADAR_DAYS = 30;

    enum Shelf { FAMILIAR, RADIO, DISCOVER, RELEASE }

    interface Source { Object read(String path) throws IOException; }

    static final class Artist {
        final long id;
        final String name;

        Artist(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    static final class Track {
        final Artist artist;
        final String title, key, albumTitle;
        final int seconds;
        final long album;
        String genre;
        boolean explicit;
        long releaseId, released, deezerId;
        int year;
        double gain = Double.NaN, bpm = Double.NaN;
        Boolean reportedExplicit;
        final Set<Shelf> shelves = EnumSet.noneOf(Shelf.class);
        final Map<Long, Artist> seeds = new LinkedHashMap<>(), contributors = new LinkedHashMap<>();
        boolean sharedRelated, crossGenreOnly;
        Artist fanSeed;
        final Map<Artist, MusicSequence.Song> crossGenreSeeds = new LinkedHashMap<>();
        final Map<Long, Set<Integer>> radio = new LinkedHashMap<>();

        Track(Artist artist, String title, int seconds, long album, String albumTitle) {
            this.artist = artist;
            this.title = title;
            explicit = MusicGenre.explicit(title);
            this.seconds = seconds;
            this.album = album;
            this.albumTitle = albumTitle;
            key = SongVideo.recordingKey(artist.name, title);
        }

        boolean familiar() { return shelves.contains(Shelf.FAMILIAR); }

        boolean discoverOnly() { return shelves.size() == 1 && shelves.contains(Shelf.DISCOVER); }
    }

    static final class Station {
        final List<Artist> seeds = new ArrayList<>();
        final Map<Shelf, List<Track>> shelves = new EnumMap<>(Shelf.class);
        private final Map<String, Track> tracks = new LinkedHashMap<>();

        Station() {
            for (Shelf shelf : Shelf.values()) shelves.put(shelf, new ArrayList<Track>());
        }

        Track add(Track track, Shelf shelf, Artist seed) {
            Track existing = tracks.get(track.key);
            if (existing == null) {
                existing = track;
                tracks.put(track.key, track);
            }
            if (existing.genre == null || MusicGenre.family(track.genre) == MusicGenre.Family.SACRED)
                existing.genre = track.genre;
            existing.crossGenreSeeds.putAll(track.crossGenreSeeds);
            existing.explicit |= track.explicit;
            existing.contributors.putAll(track.contributors);
            if (existing.shelves.add(shelf)) shelves.get(shelf).add(existing);
            if (seed != null) existing.seeds.putIfAbsent(seed.id, seed);
            return existing;
        }

        List<Track> interleaved() {
            List<Track> ordered = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            boolean more;
            int index = 0;
            do {
                more = false;
                for (Shelf shelf : Shelf.values()) {
                    List<Track> list = shelves.get(shelf);
                    if (index >= list.size()) continue;
                    Track track = list.get(index);
                    if (seen.add(track.key)) ordered.add(track);
                    more = true;
                }
                index++;
            } while (more);
            return ordered;
        }
    }

    static Artist matchArtist(String name, Object response) {
        String key = MusicRules.artistKey(name);
        if (key.isEmpty()) return null;
        // Several Deezer artists can share a name ("Drake": 206 fans vs 24 million) — take the most-followed exact match.
        Artist best = null;
        long bestFans = -1;
        for (Object row : data(response)) {
            Artist artist = artist(row);
            if (artist == null || !key.equals(MusicRules.artistKey(artist.name))) continue;
            Object fans = row instanceof java.util.Map ? ((java.util.Map<?, ?>) row).get("nb_fan") : null;
            long count = fans instanceof Number ? ((Number) fans).longValue() : 0;
            if (count > bestFans) { best = artist; bestFans = count; }
        }
        return best;
    }

    static Artist resolve(Source source, String name) throws IOException {
        return matchArtist(name, source.read("/search/artist?q=" + URLEncoder.encode(name, "UTF-8") + "&limit=8"));
    }

    static final class Neighbourhood {
        final Artist anchor;
        final Set<String> related = new HashSet<>(), radio = new HashSet<>();
        final List<Track> tracks = new ArrayList<>();

        Neighbourhood(Artist anchor) { this.anchor = anchor; }

        boolean contains(String artist) { return related.contains(artist) || radio.contains(artist); }

        double bonus(String artist, MusicSequence.Song previous, MusicSequence.Song next) {
            if (!contains(artist)) return 0;
            return 3.3 + (Math.abs(previous.band - next.band) <= 1 ? .8 : 0)
                    + (sameGenre(previous.genre, next.genre) ? .8 : 0);
        }

        Discovery.Tag burstTag() {
            return new Discovery.Tag(Discovery.Strategy.EXPLORE, Discovery.Reason.MUSIC_BURST,
                    "deezer:artist:" + anchor.id, anchor.name, "deezer:related", null);
        }
    }

    static Neighbourhood neighbourhood(Source source, String name, Artist known, String genre) throws IOException {
        Artist anchor = known == null ? resolve(source, name) : known;
        if (anchor == null) return null;
        Neighbourhood result = new Neighbourhood(anchor);
        Map<Long, Related> related = new LinkedHashMap<>();
        Set<Long> excluded = Collections.singleton(anchor.id);
        Set<Artist> anchors = Collections.singleton(anchor);
        addRelated(source, related, excluded, anchor, anchors, 4);
        for (Related direct : new ArrayList<>(related.values()))
            addRelated(source, related, excluded, direct.artist, anchors, 2);
        for (Related relation : related.values()) result.related.add(MusicRules.artistKey(relation.artist.name));

        Map<Long, List<String>> albumGenres = new HashMap<>();
        String anchorGenre = majorityGenre(topTracks(source, anchor, 8, albumGenres));
        List<String> preferred = genre == null ? Collections.<String>emptyList() : Collections.singletonList(genre);
        Station station = new Station();
        for (Object row : data(source.read(path(anchor, "radio?limit=24")), 24)) {
            Track track = track(row, null, null);
            if (track == null || track.artist.id == anchor.id) continue;
            result.radio.add(MusicRules.artistKey(track.artist.name));
            track.genre = genre(source, track, preferred, albumGenres);
            station.add(track, Shelf.RADIO, anchor);
        }
        for (Related relation : related.values()) {
            List<Track> top = topTracks(source, relation.artist, 4, albumGenres);
            String majority = majorityGenre(top);
            for (Track track : top) {
                String deezerGenre = sacredGenre(track.genre, majority);
                track.genre = classifiedGenre(track, majority, preferred, albumGenres);
                rememberCrossGenreSeed(track, anchor, anchorGenre, deezerGenre);
                if (!track.crossGenreSeeds.isEmpty()) station.add(track, Shelf.DISCOVER, anchor);
                station.add(track, Shelf.RADIO, anchor);
            }
        }
        result.tracks.addAll(station.interleaved());
        return result;
    }

    private static final class Related {
        final Artist artist;
        final Map<Long, Artist> seeds = new LinkedHashMap<>();

        Related(Artist artist) { this.artist = artist; }
    }

    static Station load(Source source, List<String> names, Set<String> heard, List<String> genres, long now)
            throws IOException {
        return load(source, names, heard, genres, now, Collections.<String, Long>emptyMap(),
                new SharedLikes.Artists(Collections.<String>emptySet()));
    }

    static Station load(Source source, List<String> names, Set<String> heard, List<String> genres, long now,
                        Map<String, Long> shared, SharedLikes.Artists avoid) throws IOException {
        Station station = new Station();
        Set<Long> seedIds = new HashSet<>();
        Set<String> namesSeen = new HashSet<>();
        Map<Long, List<String>> albumGenres = new HashMap<>();
        for (String name : names) {
            if (namesSeen.size() >= SEED_LIMIT || station.seeds.size() >= SEED_LIMIT) break;
            if (!namesSeen.add(MusicRules.artistKey(name))) continue;
            Artist seed = resolve(source, name);
            if (seed != null && !avoid.matches(seed.id, seed.name, null, null) && seedIds.add(seed.id)) station.seeds.add(seed);
        }

        Map<Long, Related> related = new LinkedHashMap<>();
        Map<Long, String> seedGenres = new HashMap<>();
        for (Artist seed : station.seeds) {
            List<Track> top = topTracks(source, seed, 8, albumGenres);
            String seedGenre = majorityGenre(top);
            seedGenres.put(seed.id, seedGenre);
            for (Track track : top) {
                track.genre = classifiedGenre(track, seedGenre, genres, albumGenres);
                station.add(track, Shelf.FAMILIAR, null);
            }
            int position = 0;
            for (Object row : data(source.read(path(seed, "radio?limit=24")), 24)) {
                int index = position++;
                Track track = track(row, null, null);
                if (track == null) continue;
                track.genre = genre(source, track, genres, albumGenres);
                track.genre = sacredGenre(track.genre, seedGenres.get(track.artist.id));
                Track member = station.add(track, Shelf.RADIO, seed);
                Set<Integer> positions = member.radio.get(seed.id);
                if (positions == null) {
                    positions = new HashSet<>();
                    member.radio.put(seed.id, positions);
                }
                positions.add(index);
            }
            int direct = Math.max(1, Math.min(4, DIRECT_LIMIT / station.seeds.size()));
            addRelated(source, related, seedIds, seed, Collections.singleton(seed), direct);
            releases(source, station, seed, genres, albumGenres, now);
        }
        for (Related direct : new ArrayList<>(related.values())) {
            if (related.size() >= RELATED_LIMIT) break;
            addRelated(source, related, seedIds, direct.artist, direct.seeds.values(), 2);
        }
        Map<Long, Related> sharedRelated = new LinkedHashMap<>();
        for (Map.Entry<String, Long> entry : shared.entrySet()) {
            Artist seed = entry.getValue() > 0 ? new Artist(entry.getValue(), entry.getKey()) : resolve(source, entry.getKey());
            if (seed != null && !avoid.matches(seed.id, seed.name, null, null))
                addRelated(source, sharedRelated, seedIds, seed, Collections.<Artist>emptySet(), 4);
        }
        for (Map.Entry<Long, Related> entry : sharedRelated.entrySet()) related.putIfAbsent(entry.getKey(), entry.getValue());
        for (Related relation : related.values()) {
            Artist artist = relation.artist;
            if (avoid.matches(artist.id, artist.name, null, null)) continue;
            if (!heard.contains(MusicRules.artistKey(artist.name))) {
                List<Track> top = topTracks(source, artist, 4, albumGenres);
                String majority = majorityGenre(top);
                for (Track track : top) {
                    String deezerGenre = sacredGenre(track.genre, majority);
                    track.genre = classifiedGenre(track, majority, genres, albumGenres);
                    for (Artist seed : relation.seeds.values())
                        rememberCrossGenreSeed(track, seed, seedGenres.get(seed.id), deezerGenre);
                    boolean preferred = allowed(track.genre, genres);
                    if (preferred || !track.crossGenreSeeds.isEmpty()) {
                        Track member = station.add(track, Shelf.DISCOVER, null);
                        member.crossGenreOnly = member.discoverOnly() && !preferred;
                        member.seeds.putAll(relation.seeds);
                    }
                }
            }
            releases(source, station, artist, genres, albumGenres, now);
        }
        for (Track track : station.interleaved()) {
            track.sharedRelated = sharedRelated.containsKey(track.artist.id);
            if (!track.discoverOnly()) track.crossGenreOnly = false;
        }
        return station;
    }

    static boolean avoided(Track track, SharedLikes.Artists avoid) {
        if (avoid.matches(track.artist.id, track.artist.name, track.title, null)) return true;
        for (Artist artist : track.contributors.values())
            if (avoid.matches(artist.id, artist.name, null, null)) return true;
        return false;
    }

    private static String path(Artist artist, String suffix) { return "/artist/" + artist.id + "/" + suffix; }

    private static void addRelated(Source source, Map<Long, Related> related, Set<Long> seedIds,
                                   Artist artist, Iterable<Artist> seeds, int limit) throws IOException {
        if (related.size() >= RELATED_LIMIT) return;
        for (Object row : data(source.read(path(artist, "related?limit=" + limit)), limit)) {
            Artist other = artist(row);
            if (other == null || other.id == artist.id || seedIds.contains(other.id)) continue;
            Related relation = related.get(other.id);
            if (relation == null) {
                relation = new Related(other);
                related.put(other.id, relation);
            }
            for (Artist seed : seeds) relation.seeds.putIfAbsent(seed.id, seed);
            if (related.size() >= RELATED_LIMIT) break;
        }
    }

    private static void releases(Source source, Station station, Artist artist, List<String> genres,
                                 Map<Long, List<String>> albumGenres, long now) throws IOException {
        int count = 0;
        for (Object row : data(source.read(path(artist, "albums?limit=12")), 12)) {
            String type = string(row, "record_type");
            long released = date(string(row, "release_date")), id = number(row, "id");
            if (id == 0 || !("album".equals(type) || "single".equals(type) || "ep".equals(type))
                    || !recent(released, now, RADAR_DAYS)) continue;
            Object album = source.read("/album/" + id);
            String actual = string(album, "release_date");
            if (!actual.isEmpty()) released = date(actual);
            if (!recent(released, now, RADAR_DAYS)) continue;
            albumGenres.put(id, genres(album));
            int tracks = 0;
            for (Object entry : data(field(album, "tracks"))) {
                Track track = track(entry, artist, album);
                if (track == null) continue;
                track.genre = genre(source, track, genres, albumGenres);
                Track member = station.add(track, Shelf.RELEASE, null);
                // The earliest verified release wins when this recording appears on several releases.
                if (member.released == 0 || released < member.released) {
                    member.released = released;
                    member.releaseId = id;
                }
                if (++tracks == 3) break;
            }
            if (++count == 2) break;
        }
    }

    private static List<Track> topTracks(Source source, Artist artist, int count, Map<Long, List<String>> known)
            throws IOException {
        List<Track> result = new ArrayList<>();
        for (Object row : data(source.read(path(artist, "top?limit=" + count)), count)) {
            Track track = track(row, artist, null);
            if (track == null || track.artist.id != artist.id) continue;
            track.genre = genre(source, track, Collections.<String>emptyList(), known);
            result.add(track);
        }
        return result;
    }

    static String artistGenre(Source source, Artist artist) throws IOException {
        return majorityGenre(topTracks(source, artist, 8, new HashMap<Long, List<String>>()));
    }

    static String majorityGenre(List<Track> tracks) {
        Map<MusicGenre.Family, Integer> counts = new EnumMap<>(MusicGenre.Family.class);
        Map<MusicGenre.Family, String> examples = new EnumMap<>(MusicGenre.Family.class);
        int known = 0;
        Set<String> seen = new HashSet<>();
        for (Track track : tracks) {
            if (!seen.add(track.key)) continue;
            MusicGenre.Family family = MusicGenre.family(track.genre);
            if (family == MusicGenre.Family.OTHER) continue;
            known++;
            counts.put(family, counts.getOrDefault(family, 0) + 1);
            examples.putIfAbsent(family, track.genre);
        }
        for (Map.Entry<MusicGenre.Family, Integer> entry : counts.entrySet())
            if (entry.getValue() > known / 2) return examples.get(entry.getKey());
        return null;
    }

    private static String classifiedGenre(Track track, String majority, List<String> preferred, Map<Long, List<String>> known) {
        List<String> genres = known.get(track.album);
        return sacredGenre(genres == null || genres.isEmpty() ? track.genre : preferredGenre(genres, preferred), majority);
    }

    private static String genre(Source source, Track track, List<String> preferred, Map<Long, List<String>> known)
            throws IOException {
        List<String> genres = known.get(track.album);
        if (genres == null && track.album > 0) {
            Object album = source.read("/album/" + track.album);
            genres = genres(album);
            if (track.year == 0) track.year = MusicVibeSource.year(string(album, "release_date"));
            known.put(track.album, genres);
        }
        return genres == null || genres.isEmpty() ? OwnerMusic.genre(track.artist.name) : preferredGenre(genres, preferred);
    }

    static String preferredGenre(List<String> genres, List<String> preferred) {
        for (String wanted : preferred)
            for (String genre : genres) if (sameGenre(wanted, genre)) return wanted;
        // Compilation albums often carry both Pop and Christian.
        for (String genre : genres) if (MusicGenre.family(genre) == MusicGenre.Family.SACRED) return genre;
        return genres.get(0);
    }

    static String sacredGenre(String trackGenre, String artistGenre) {
        MusicGenre.Family family = MusicGenre.family(trackGenre);
        return (family == MusicGenre.Family.POP || family == MusicGenre.Family.OTHER)
                && MusicGenre.family(artistGenre) == MusicGenre.Family.SACRED ? "Gospel" : trackGenre;
    }

    private static MusicSequence.Song song(String genre, Artist artist, String title, boolean explicit) {
        return MusicSequence.infer(genre, 0, null, 0, null, artist.name, title, null, explicit);
    }

    private static void rememberCrossGenreSeed(Track track, Artist seed, String seedGenre, String relatedGenre) {
        if (seedGenre == null || relatedGenre == null || sameGenre(seedGenre, relatedGenre)) return;
        MusicSequence.Song origin = song(seedGenre, seed, null, false);
        if (MusicGenre.score(origin, song(track.genre, track.artist, track.title, track.explicit)) != MusicGenre.BLOCKED)
            track.crossGenreSeeds.put(seed, origin);
    }

    static Discovery.Tag crossGenreTag(Track track, MusicSequence.Song next, MusicSequence.Target target, Set<String> seeds) {
        if (track == null || next == null || !MusicVariety.fits(target, next)) return null;
        for (Map.Entry<Artist, MusicSequence.Song> entry : track.crossGenreSeeds.entrySet()) {
            Artist seed = entry.getKey();
            MusicSequence.Song origin = entry.getValue();
            if (seeds.contains(MusicRules.artistKey(seed.name))
                    && MusicGenre.score(origin, next) != MusicGenre.BLOCKED)
                return new Discovery.Tag(Discovery.Strategy.EXPLORE, Discovery.Reason.MUSIC_SEED,
                        "deezer:artist:" + seed.id, seed.name, "deezer:cross-genre-related", null);
        }
        return null;
    }

    static List<String> genres(Object album) {
        List<String> names = new ArrayList<>();
        for (Object row : data(field(album, "genres"))) {
            String name = string(row, "name");
            if (!name.isEmpty()) names.add(name);
        }
        return names;
    }

    private static boolean allowed(String genre, List<String> preferred) {
        if (preferred.isEmpty()) return true;
        for (String wanted : preferred) if (sameGenre(wanted, genre)) return true;
        return false;
    }

    private static boolean sameGenre(String first, String second) {
        String a = MusicSequence.genreKey(first), b = MusicSequence.genreKey(second);
        return !a.isEmpty() && !b.isEmpty() && (a.equals(b)
                || MusicSequence.genreFamily(a).equals(MusicSequence.genreFamily(b)));
    }

    static double transition(Track previous, Track next) {
        if (previous == null || next == null) return 0;
        boolean shared = previous.artist.id != next.artist.id
                && (previous.seeds.containsKey(next.artist.id) || next.seeds.containsKey(previous.artist.id));
        for (Long seed : next.seeds.keySet()) {
            shared |= previous.seeds.containsKey(seed);
            Set<Integer> before = previous.radio.get(seed), after = next.radio.get(seed);
            if (before != null && after != null)
                for (int position : before) if (after.contains(position + 1)) return 2.5;
        }
        return shared ? .8 : 0;
    }

    static Discovery.Tag tag(Track track, long now, Discovery.Strategy strategy, Set<String> seeds) {
        if (track == null) return null;
        if (track.fanSeed != null && seeds.contains(MusicRules.artistKey(track.fanSeed.name)))
            return new Discovery.Tag(Discovery.Strategy.RELATED, Discovery.Reason.MUSIC_SEED,
                    "deezer:artist:" + track.fanSeed.id, track.fanSeed.name, "listenbrainz:artist-radio", null);
        if (track.releaseId > 0 && recent(track.released, now, LABEL_DAYS))
            return new Discovery.Tag(strategy == null ? Discovery.Strategy.EXPLORE : strategy,
                    Discovery.Reason.MUSIC_RELEASE, "deezer:album:" + track.releaseId, track.artist.name,
                    "deezer:release_date:" + track.released, null);
        for (Artist seed : track.seeds.values()) {
            if (!seeds.contains(MusicRules.artistKey(seed.name))) continue;
            return new Discovery.Tag(strategy == null ? Discovery.Strategy.RELATED : strategy,
                    Discovery.Reason.MUSIC_SEED, "deezer:artist:" + seed.id, seed.name,
                    track.radio.containsKey(seed.id) ? "deezer:radio" : "deezer:related", null);
        }
        return null;
    }

    static int feedback(int familiar, boolean known, boolean positive) {
        return known ? familiar : Math.max(40, Math.min(80, familiar + (positive ? -5 : 5)));
    }

    static boolean recent(long at, long now, int days) { return at > 0 && at <= now && now - at < days * DAY; }

    static long date(String value) {
        try { return LocalDate.parse(value).atStartOfDay(MusicSequence.ZONE).toInstant().toEpochMilli(); }
        catch (DateTimeException e) { return 0; }
    }

    static Track track(Object row, Artist fallback, Object album) {
        Artist artist = artist(field(row, "artist"));
        if (artist == null) artist = fallback;
        String title = string(row, "title");
        if (artist == null || title.isEmpty()) return null;
        if (album == null) album = field(row, "album");
        Track track = new Track(artist, title, (int) number(row, "duration"), number(album, "id"), string(album, "title"));
        Object credits = field(row, "contributors");
        if (credits instanceof List) for (Object contributor : (List<?>) credits) {
            Artist credited = artist(contributor);
            if (credited != null) track.contributors.put(credited.id, credited);
        }
        track.deezerId = number(row, "id");
        track.year = MusicVibeSource.year(string(row, "release_date"));
        track.gain = MusicVibeSource.metric(row, "gain");
        track.bpm = MusicVibeSource.metric(row, "bpm");
        Object explicit = field(row, "explicit_lyrics");
        if (explicit instanceof Boolean) track.reportedExplicit = (Boolean) explicit;
        track.explicit |= Boolean.TRUE.equals(explicit);
        return track.key == null ? null : track;
    }

    static Artist artist(Object row) {
        String name = string(row, "name");
        long id = number(row, "id");
        return id <= 0 || name.trim().isEmpty() ? null : new Artist(id, name);
    }

    static Object field(Object value, String key) { return value instanceof Map ? ((Map<?, ?>) value).get(key) : null; }

    static long number(Object value, String key) {
        Object field = field(value, key);
        return field instanceof Number ? ((Number) field).longValue() : 0;
    }

    static String string(Object value, String key) {
        Object field = field(value, key);
        return field instanceof String ? (String) field : "";
    }

    static List<?> data(Object response, int limit) {
        List<?> rows = data(response);
        return rows.subList(0, Math.min(rows.size(), limit));
    }

    static List<?> data(Object response) {
        Object value = field(response, "data");
        return value instanceof List ? (List<?>) value : Collections.emptyList();
    }
}
