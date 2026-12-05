package com.homeswitch.launcher;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Direction, genre, artist and cadence rules for borrowed music recommendations. */
final class SharedLikes {
    static final long WINDOW = 90 * ForYou.DAY;
    static final double WEIGHT = .6, RELATED_WEIGHT = .25;
    private static final Pattern FEATURE = Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(?:feat(?:uring)?|ft)\\.?\\s+");
    private static final Pattern SPLIT = Pattern.compile("\\s*(?:,|;| / | & | \\+ |(?i: and | x | with ))\\s*");
    private static final Pattern END_CREDIT = Pattern.compile("[)\\]–—]|\\s+-\\s+");
    private static final Pattern TITLE_ARTIST = Pattern.compile("\\s+[-–—]\\s+");
    private static final Pattern CHANNEL_SUFFIX = Pattern.compile("(?i)(?:\\s*[-–—]\\s*topic|\\s*vevo)$");

    static ViewingModes.Mode source(ViewingModes modes, String recipient, ModeTastes tastes) {
        return recipient.equals(tastes.shareFrom) ? null : modes.find(tastes.shareFrom);
    }

    static boolean eligible(ForYou.Vote vote, ModeTastes tastes, Artists blocked, long now) {
        return eligible(vote, tastes, blocked, new Artists(tastes.shareArtists), now);
    }

    /** {@code always}: artists whose likes are shared whatever the genre ("Except artists" still wins). */
    static boolean eligible(ForYou.Vote vote, ModeTastes tastes, Artists blocked, Artists always, long now) {
        if (vote.value <= 0 || vote.at < now - WINDOW || vote.at > now || vote.musicArtist == null
                || vote.musicArtist.trim().isEmpty() || vote.musicTitle == null
                || tastes.shareGenres.isEmpty() && always.empty()
                || !vote.id.startsWith("youtube:") || !MusicRules.videoId(vote.id.substring("youtube:".length())))
            return false;
        if (credited(vote, blocked)) return false;
        if (!always.empty() && credited(vote, always)) return true;
        if (tastes.shareGenres.isEmpty()) return false;
        MusicGenre.Family family = vote.musicFamily == null
                ? MusicGenre.infer(vote.musicGenre, null, vote.musicTitle, vote.musicUpload) : vote.musicFamily;
        for (String genre : tastes.shareGenres)
            if (MusicGenre.id(family).equals(genre) || family != MusicGenre.Family.OTHER && MusicGenre.family(genre) == family
                    || family == MusicGenre.Family.OTHER && MusicSequence.genreKey(genre).equals(MusicSequence.genreKey(vote.musicGenre)))
                return true;
        return false;
    }

    private static boolean credited(ForYou.Vote vote, Artists artists) {
        if (artists.matches(vote.musicArtistId, vote.musicArtist, vote.musicTitle, vote.musicUpload)) return true;
        if (vote.musicCredits != null) for (String credit : vote.musicCredits) {
            int split = credit.indexOf('|');
            if (split < 0) continue;
            try {
                if (artists.matches(Long.parseLong(credit.substring(0, split)), credit.substring(split + 1), null, null))
                    return true;
            } catch (NumberFormatException ignored) { }
        }
        return false;
    }

    static final class Cadence {
        private int untilShared;

        boolean allows() { return untilShared == 0; }

        void picked(boolean shared) {
            untilShared = shared ? 5 : Math.max(0, untilShared - 1);
        }
    }

    static boolean hasFeaturedCredit(String credit) { return FEATURE.matcher(credit).find(); }

    static final class Artists {
        private final Set<String> names = new HashSet<>(), unresolved = new HashSet<>(), ids = new HashSet<>();

        Artists(Iterable<String> saved) {
            for (String value : saved) {
                int bar = value.indexOf('|');
                String id = bar < 0 ? value : value.substring(0, bar);
                if (id.startsWith("deezer:artist:")) id = id.substring("deezer:artist:".length());
                String name = bar < 0 ? value : value.substring(bar + 1);
                if (id.matches("[1-9][0-9]*")) ids.add(id);
                else unresolved.add(key(name));
                if (bar >= 0 || !id.matches("[1-9][0-9]*")) names.add(key(name));
            }
            names.remove("");
            unresolved.remove("");
        }

        boolean empty() { return names.isEmpty() && ids.isEmpty(); }

        boolean matches(long id, String artist, String title, String upload) {
            if (id > 0 && ids.contains(Long.toString(id))) return true;
            if (names.isEmpty()) return false;
            if (artist != null && (id > 0 ? unresolved : names).contains(key(artist))) return true;
            return featured(artist) || featured(title) || featured(upload)
                    || (id == 0 && (credited(artist) || titleArtist(upload) || titleArtist(title)));
        }

        private boolean credited(String credit) {
            if (credit == null) return false;
            if (names.contains(key(credit))) return true;
            for (String part : SPLIT.split(credit))
                if (names.contains(key(part))) return true;
            return featured(credit);
        }

        private boolean featured(String value) {
            if (value == null) return false;
            Matcher marker = FEATURE.matcher(value);
            while (marker.find()) {
                String tail = END_CREDIT.split(value.substring(marker.end()), 2)[0];
                if (names.contains(key(tail))) return true;
                for (String part : SPLIT.split(tail))
                    if (names.contains(key(part))) return true;
            }
            return false;
        }

        private boolean titleArtist(String title) {
            if (title == null) return false;
            String[] fields = TITLE_ARTIST.split(title, 2);
            return fields.length == 2 && credited(fields[0]);
        }

        private static String key(String name) {
            return MusicRules.artistKey(CHANNEL_SUFFIX.matcher(name.trim()).replaceFirst(""));
        }
    }
}
