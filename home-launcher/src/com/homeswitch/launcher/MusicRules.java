package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.Set;
import java.util.function.Function;

final class MusicRules {
    static final String PACKAGE = "com.google.android.youtube.tvmusic";

    static boolean privatePlayback(String mode) { return !ViewingModes.DEFAULT.equals(mode); }

    static List<String> migrateDock(List<String> dock, String settings, boolean installed, boolean migrated) {
        int slot = dock.indexOf(settings);
        if (!installed || migrated || slot < 0) return dock;
        List<String> updated = new ArrayList<>(dock);
        updated.remove(slot);
        updated.remove(PACKAGE);
        updated.add(Math.min(slot, updated.size()), PACKAGE);
        return updated;
    }

    static boolean appsRowStartsWithSettings(List<String> dock, String settings) { return !dock.contains(settings); }

    static boolean videoId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{11}"); }

    static boolean accountCookies(String header) {
        if (header == null) return false;
        for (String field : header.split(";")) {
            int equals = field.indexOf('=');
            if (equals < 0) continue;
            String name = field.substring(0, equals).trim();
            if (name.matches("SID|HSID|SSID|APISID|SAPISID|SIDCC|LOGIN_INFO|__Secure-[A-Za-z0-9_-]*PSID[A-Za-z0-9_-]*"
                    + "|__Secure-[A-Za-z0-9_-]*PAPISID")) return true;
        }
        return false;
    }

    private static final Pattern PERFORMANCE = Pattern.compile(
            "\\b(?:official (?:music )?video|music video|live (?:at|from|in|performance|session)|"
                    + "performed live|concert|dj set|live set|live stream)\\b|[\\[(]live[\\])]", Pattern.CASE_INSENSITIVE);
    private static final Pattern OTHER_UPLOAD = Pattern.compile(
            "\\b(?:trailer|teaser|interview|behind the scenes|behind-the-scenes|vlog|reaction|"
                    + "documentary|lyric video|out now|music video premiere|shorts|announcement|tour dates|rehearsal)\\b",
            Pattern.CASE_INSENSITIVE);

    static boolean musicUpload(String title, String description) {
        if (!SongVideo.trackTitle(title) || OTHER_UPLOAD.matcher(title).find()) return false;
        if (SongVideo.officialTier(title) == SongVideo.Tier.AUDIO) return true;
        String details = description == null ? "" : description.substring(0, Math.min(400, description.length()));
        return PERFORMANCE.matcher(title).find() || PERFORMANCE.matcher(details).find();
    }

    private static String stripArtist(String title, String artist) {
        if (!artist.isEmpty() && title.toLowerCase(Locale.ROOT).startsWith(artist.toLowerCase(Locale.ROOT))) {
            String rest = title.substring(artist.length());
            if (rest.matches("^\\s*[-–—]\\s*.+")) return rest.replaceFirst("^\\s*[-–—]\\s*", "");
        }
        return title;
    }

    static String songTitle(String title, String artist) {
        return stripArtist(title, artist).replaceFirst(
                "(?i)\\s*[\\[(](?:official (?:music )?video|music video|live)[\\])]\\s*$", "").trim();
    }

    private static final Pattern LIVE = Pattern.compile(
            "(?i)[\\[({]\\s*live\\b|\\s+(?:[-–—]\\s*)?live(?:\\s+(?:at|from|in|on|session|performance)\\b.*|\\s*)$");
    private static final Pattern REMIX = Pattern.compile(
            "(?i)[\\[({][^\\])}]*\\bremix\\b|\\s+(?:[-–—]\\s*)?remix\\s*$");
    private static final String UPLOAD_LABEL = "(?:official\\s+(?:(?:music|lyric)\\s+)?(?:video|audio)|"
            + "music video|lyric video|lyrics?|hd|4k)";
    private static final Pattern DELIMITER = Pattern.compile("\\s+[-–—]\\s+");
    private static final Pattern BRACKETS = Pattern.compile("\\([^)]*\\)|\\[[^\\]]*\\]|\\{[^}]*\\}");
    private static final Pattern FEATURED = Pattern.compile("(?i)\\s+[-–—]?\\s*\\b(?:ft\\.?|feat\\.?|featuring)\\s+.*$");
    private static final Pattern LABEL_SUFFIX = Pattern.compile("(?i)(?:\\s+[-–—])?(?:\\s+" + UPLOAD_LABEL + ")+\\s*$");
    private static final Pattern VERSION = Pattern.compile("(?i)(?:live|acoustic|instrumental|remix|cover|"
            + UPLOAD_LABEL + ")(?:\\s.*)?");

    static boolean liveRecording(String title) { return title != null && LIVE.matcher(title).find(); }

    static final class Recording {
        final String key, artist, album, releaseId;
        Recording(String key, String artist, String album, String releaseId) {
            this.key = key;
            this.artist = artist;
            this.album = album;
            this.releaseId = releaseId;
        }
    }

    static Recording recording(String title, String channel, String release) {
        return recording(title, channel, release, null);
    }

    static Recording recording(String title, String channel, String release, String releaseId) {
        String artist = channel == null ? "" : channel.trim().replaceFirst("(?i)(?:\\s*[-–—]\\s*topic|\\s*vevo)$", "");
        // Reuploads often credit the performer in the title instead of using their artist channel.
        String raw = title == null ? "" : title;
        String[] parts = DELIMITER.split(raw, 2);
        if (parts.length == 2) {
            String right = SongMatch.normalize(LABEL_SUFFIX.matcher(BRACKETS.matcher(parts[1]).replaceAll(" ")).replaceFirst(""));
            if (!right.isEmpty() && right.equals(SongMatch.normalize(artist))) raw = parts[0];
            else if (!VERSION.matcher(parts[1]).matches()) artist = parts[0].trim();
        }
        return knownRecording(songTitle(raw, artist), artist, release, releaseId, liveRecording(raw), REMIX.matcher(raw).find());
    }

    static String artistKey(String artist) {
        return SongMatch.normalize(FEATURED.matcher(BRACKETS.matcher(artist).replaceAll(" ")).replaceFirst(""));
    }

    static Recording knownRecording(String title, String artist, String release, String releaseId) {
        return knownRecording(title, artist, release, releaseId, false, false);
    }

    private static Recording knownRecording(String title, String artist, String release, String releaseId,
                                            boolean live, boolean remix) {
        String song = LABEL_SUFFIX.matcher(BRACKETS.matcher(title).replaceAll(" ")).replaceFirst("");
        live |= liveRecording(title) || liveRecording(song);
        remix |= REMIX.matcher(title).find() || REMIX.matcher(song).find();
        song = REMIX.matcher(LIVE.matcher(FEATURED.matcher(song).replaceFirst("")).replaceFirst("")).replaceFirst("");
        String owner = artistKey(artist);
        String name = SongMatch.normalize(song);
        String album = SongMatch.normalize(release);
        return new Recording(owner.isEmpty() || name.isEmpty() ? null : owner + "|" + name + (live ? "|live" : "") + (remix ? "|remix" : ""),
                owner.isEmpty() ? null : owner, album.isEmpty() ? null : owner + "|" + album, releaseId);
    }

    static <T> List<T> pool(List<T> favourites, List<T> genres, List<T> similar, List<T> played,
                             List<T> normal, Function<T, String> id, int limit) {
        Set<String> seen = new HashSet<>();
        List<T> out = new ArrayList<>();
        for (int a = 0, g = 0; out.size() < limit && (a < favourites.size() || g < genres.size()); ) {
            for (int weight = 0; weight < 2 && a < favourites.size(); weight++)
                add(out, seen, favourites.get(a++), id, limit);
            if (g < genres.size()) add(out, seen, genres.get(g++), id, limit);
        }
        for (T item : similar) add(out, seen, item, id, limit);
        for (T item : played) add(out, seen, item, id, limit);
        if (out.isEmpty()) for (T item : normal) add(out, seen, item, id, limit);
        return out;
    }

    private static <T> void add(List<T> out, Set<String> seen, T item, Function<T, String> id, int limit) {
        if (out.size() < limit && seen.add(id.apply(item))) out.add(item);
    }
}
