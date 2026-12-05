package com.homeswitch.launcher;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import static com.homeswitch.launcher.SongDetails.ReleaseType;
import static com.homeswitch.launcher.SongDetails.Source;

/** Source lookups and parsers kept independent of Android for offline tests and the catalogue checker. */
final class SongDetailsSources {
    static final String MUSICBRAINZ = "https://musicbrainz.org/ws/2/";
    static final String USER_AGENT = "Haven/1.0 ( personal TV launcher )";
    private static final String DEEZER = "https://api.deezer.com/";

    /** MusicBrainz asks for ≤ 1 request/s and answers 503 when busy: space calls and retry once. */
    private static long lastBrainz;
    static String brainz(Http http, String url) throws IOException {
        for (int attempt = 0; ; attempt++) {
            synchronized (SongDetailsSources.class) {
                long wait = lastBrainz + 1_100 - System.currentTimeMillis();
                if (wait > 0) try { SongDetailsSources.class.wait(wait); } catch (InterruptedException e) { throw new IOException(e); }
                lastBrainz = System.currentTimeMillis();
            }
            try { return http.get(url); }
            catch (IOException e) {
                if (attempt >= 1 || !String.valueOf(e.getMessage()).contains("503")) throw e;
            }
        }
    }

    interface Http {
        String get(String url) throws IOException;
    }

    static final class Result {
        final SongDetails details;
        int durationSeconds;
        long deezerArtistId;
        boolean explicit;
        List<String> artistIds = Collections.emptyList();
        final Map<Source, SongDetails> evidence = new EnumMap<>(Source.class);
        final Map<Source, String> failures = new EnumMap<>(Source.class);

        Result(String artist, String title, Http http) {
            try {
                Object track = deezerTrack(json(http.get(DEEZER + "search?q="
                        // Plain search: Deezer's advanced `artist:"…" track:"…"` syntax returns 0 hits from here (2026-11-19);
                        // the artist/title match below keeps only the right recording.
                        + encode(artist + " " + title))), artist, title);
                String artistId = positiveId(field(track, "artist"), "id");
                if (artistId != null) deezerArtistId = Long.parseLong(artistId);
                explicit = Boolean.TRUE.equals(field(track, "explicit_lyrics"));
                String id = positiveId(field(track, "album"), "id");
                if (id != null) evidence.put(Source.DEEZER, deezer(json(http.get(DEEZER + "album/" + id)), artist, title));
            } catch (IOException | IllegalArgumentException e) {
                failures.put(Source.DEEZER, e.toString());
            }
            try {
                Apple match = apple(http.get(appleUrl(artist, title)), artist, title);
                if (match != null) {
                    evidence.put(Source.ITUNES, match.details);
                    durationSeconds = match.durationSeconds;
                }
            } catch (IOException | IllegalArgumentException e) {
                failures.put(Source.ITUNES, e.toString());
            }
            try {
                String recordings = brainz(http, recordingUrl(artist, title));
                artistIds = artistCredits(recordings, artist, title);
                BrainzMatch match = musicBrainz(recordings, artist, title, evidence);
                if (match != null) {
                    evidence.put(Source.MUSICBRAINZ, match.details);
                    if (match.releaseId != null) {
                        String release = brainz(http, MUSICBRAINZ + "release/" + match.releaseId
                                + "?fmt=json&inc=labels+release-groups");
                        evidence.put(Source.MUSICBRAINZ, brainzRelease(release, match.details));
                    }
                }
            } catch (IOException | IllegalArgumentException e) {
                failures.put(Source.MUSICBRAINZ, e.toString());
            }
            details = SongDetails.merge(artist, title, evidence);
        }
    }

    static String appleUrl(String artist, String title) {
        return "https://itunes.apple.com/search?media=music&entity=song&limit=5&term=" + encode(artist + " " + title);
    }

    private static String recordingUrl(String artist, String title) {
        String query = "recording:" + quoted(title) + " AND artist:" + quoted(artist);
        return MUSICBRAINZ + "recording?fmt=json&limit=10&inc=releases+release-groups&query=" + encode(query);
    }

    static final class Apple {
        final SongDetails details;
        final String artwork, collectionId, collectionTitle;
        final int durationSeconds;

        Apple(SongDetails details, String artwork, String collectionId, String collectionTitle, int durationSeconds) {
            this.durationSeconds = durationSeconds;
            this.details = details;
            this.artwork = artwork;
            this.collectionId = collectionId;
            this.collectionTitle = collectionTitle;
        }
    }

    static Apple apple(String body, String artist, String title) {
        return apple(body, artist, title, false);
    }

    static Apple apple(String body, String artist, String title, boolean findCover) {
        for (Object hit : list(json(body), "results")) {
            String name = text(hit, "artistName"), track = text(hit, "trackName");
            if (!matches(artist, title, name, track))
                continue;
            String artwork = text(hit, "artworkUrl100");
            if (findCover && (artwork == null || !(artwork.startsWith("https://") || artwork.startsWith("http://"))))
                continue;
            String collection = text(hit, "collectionName");
            String release = collection == null ? null : collection.replaceFirst("(?i) - (Single|EP)$", "");
            SongDetails details = candidate(Source.ITUNES, name, track, ReleaseType.UNKNOWN,
                    release, null, year(text(hit, "releaseDate")), null);
            Object length = field(hit, "trackTimeMillis");
            int seconds = length instanceof Number ? (int) Math.round(((Number) length).longValue() / 1000.0) : 0;
            return new Apple(details, artwork, positiveId(hit, "collectionId"), collection, seconds);
        }
        return null;
    }

    static Object deezerTrack(Object response, String artist, String title) {
        checkDeezer(response);
        for (Object hit : list(response, "data")) {
            String name = text(field(hit, "artist"), "name");
            if (!matches(artist, title, name, text(hit, "title"))) continue;
            String id = positiveId(field(hit, "album"), "id");
            if (id != null || Boolean.TRUE.equals(field(hit, "explicit_lyrics"))) return hit;
        }
        return null;
    }

    static SongDetails deezer(Object album, String artist, String title) {
        checkDeezer(album);
        String genre = null;
        for (Object entry : list(field(album, "genres"), "data")) {
            genre = text(entry, "name");
            if (genre != null) break;
        }
        return candidate(Source.DEEZER, artist, title, type(text(album, "record_type"), Collections.emptyList()),
                text(album, "title"), label(text(album, "label")), year(text(album, "release_date")), genre);
    }

    private static void checkDeezer(Object response) {
        Object error = field(response, "error");
        if (error != null) throw new IllegalArgumentException("Deezer API error: " + text(error, "message"));
    }

    static final class BrainzMatch {
        final String releaseId;
        final SongDetails details;

        BrainzMatch(String releaseId, SongDetails details) {
            this.releaseId = releaseId;
            this.details = details;
        }
    }

    static BrainzMatch musicBrainz(String body, String artist, String title, Map<Source, SongDetails> evidence) {
        BrainzMatch best = null;
        int bestRank = -1, bestYear = Integer.MAX_VALUE;
        for (Object hit : list(json(body), "recordings")) {
            String track = text(hit, "title");
            if (!matchesCredit(hit, artist, title, track)) continue;
            int firstYear = year(text(hit, "first-release-date"));
            if (best == null) best = new BrainzMatch(null,
                    candidate(Source.MUSICBRAINZ, artist, track, ReleaseType.UNKNOWN, null, null, firstYear, null));
            for (Object release : list(hit, "releases")) {
                Object group = field(release, "release-group");
                ReleaseType type = groupType(group);
                String status = text(release, "status");
                if (status != null && !"Official".equals(status)
                        && !(type == ReleaseType.MIXTAPE && "Bootleg".equals(status))) continue;
                String name = text(group, "title");
                if (name == null) name = text(release, "title");
                if (name == null) continue;
                // Corroborated releases win. Otherwise prefer the artist's release and the earliest edition.
                int rank = type != ReleaseType.UNKNOWN && type != ReleaseType.COMPILATION ? 2 : 0;
                if (matchesCredit(release, artist, title, track)) rank++;
                for (SongDetails other : evidence.values()) if (SongDetails.same(name, other.releaseTitle)) rank += 4;
                int date = year(text(release, "date"));
                int orderYear = date == 0 ? Integer.MAX_VALUE : date;
                if (rank < bestRank || rank == bestRank && orderYear >= bestYear) continue;
                bestRank = rank;
                bestYear = orderYear;
                String id = text(release, "id");
                if (id != null && !id.matches("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) id = null;
                best = new BrainzMatch(id, candidate(Source.MUSICBRAINZ, artist, track, type, name,
                        null, firstYear == 0 ? date : firstYear, null));
            }
        }
        return best;
    }

    static SongDetails brainzRelease(String body, SongDetails recording) {
        Object release = json(body);
        String label = null;
        for (Object entry : list(release, "label-info")) {
            label = label(text(field(entry, "label"), "name"));
            if (label != null) break;
        }
        ReleaseType type = groupType(field(release, "release-group"));
        int year = recording.year == 0 ? year(text(release, "date")) : recording.year;
        return candidate(Source.MUSICBRAINZ, recording.artist, recording.title,
                type == ReleaseType.UNKNOWN ? recording.releaseType : type, recording.releaseTitle, label, year, null);
    }

    static List<String> artistCredits(String body, String artist, String title) {
        List<String> matched = null;
        for (Object hit : list(json(body), "recordings")) {
            if (!matchesCredit(hit, artist, title, text(hit, "title"))) continue;
            List<String> ids = new java.util.ArrayList<>();
            for (Object credit : list(hit, "artist-credit")) {
                String id = text(field(credit, "artist"), "id");
                if (id == null || !id.matches("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))
                    return Collections.emptyList();
                ids.add("mb:artist:" + id.toLowerCase(java.util.Locale.ROOT));
                if (ids.size() == 10) break;
            }
            if (matched != null && !matched.equals(ids)) return Collections.emptyList();
            matched = ids;
        }
        return matched == null ? Collections.<String>emptyList() : matched;
    }

    private static boolean matchesCredit(Object object, String artist, String title, String track) {
        StringBuilder full = new StringBuilder();
        List<?> credits = list(object, "artist-credit");
        for (Object credit : credits) {
            String canonical = text(field(credit, "artist"), "name");
            String credited = text(credit, "name");
            if (credit == credits.get(0) && (matches(artist, title, credited, track)
                    || matches(artist, title, canonical, track))) return true;
            if (credited == null) credited = canonical;
            if (credited != null) full.append(credited);
            Object join = field(credit, "joinphrase");
            if (join instanceof String) full.append(join);
        }
        return matches(artist, title, full.toString(), track);
    }

    private static boolean matches(String artist, String title, String foundArtist, String foundTitle) {
        return MusicRules.liveRecording(title) == MusicRules.liveRecording(foundTitle)
                && SongMatch.matches(artist, title, foundArtist, foundTitle);
    }

    private static ReleaseType groupType(Object group) {
        return type(text(group, "primary-type"), list(group, "secondary-types"));
    }

    private static ReleaseType type(String primary, List<?> secondary) {
        for (Object value : secondary) if ("Mixtape/Street".equalsIgnoreCase(String.valueOf(value))) return ReleaseType.MIXTAPE;
        for (Object value : secondary) if ("Compilation".equalsIgnoreCase(String.valueOf(value))) return ReleaseType.COMPILATION;
        if ("album".equalsIgnoreCase(primary)) return ReleaseType.ALBUM;
        if ("single".equalsIgnoreCase(primary)) return ReleaseType.SINGLE;
        if ("ep".equalsIgnoreCase(primary)) return ReleaseType.EP;
        if ("compile".equalsIgnoreCase(primary)) return ReleaseType.COMPILATION;
        return ReleaseType.UNKNOWN;
    }

    private static SongDetails candidate(Source source, String artist, String title, ReleaseType type,
                                         String release, String label, int year, String genre) {
        return new SongDetails(artist, title, type, release, label, year, genre, EnumSet.of(source));
    }

    private static String label(String name) {
        return "[no label]".equalsIgnoreCase(name) ? null : name;
    }

    private static int year(String date) {
        return date != null && date.matches("[12][0-9]{3}(?:-.*)?") ? Integer.parseInt(date.substring(0, 4)) : 0;
    }

    static Object json(String body) {
        Object object = new JsonValue(body, 0).value(0);
        if (!(object instanceof Map)) throw new IllegalArgumentException("Expected a JSON object");
        return object;
    }

    private static Object field(Object object, String key) {
        return object instanceof Map ? ((Map<?, ?>) object).get(key) : null;
    }

    private static String text(Object object, String key) {
        Object field = field(object, key);
        return field instanceof String ? SongDetails.clean((String) field) : null;
    }

    private static List<?> list(Object object, String key) {
        Object value = field(object, key);
        return value instanceof List ? (List<?>) value : Collections.emptyList();
    }

    private static String positiveId(Object object, String key) {
        Object id = field(object, key);
        return id instanceof Long && (Long) id > 0 ? id.toString() : null;
    }

    private static String encode(String value) {
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (UnsupportedEncodingException e) { throw new AssertionError(e); }
    }

    static String quoted(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
