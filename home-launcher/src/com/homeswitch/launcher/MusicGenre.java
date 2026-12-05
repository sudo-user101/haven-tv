package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.regex.Pattern;

final class MusicGenre {
    enum Family { SACRED, SOUL, RNB, HIPHOP_CHILL, HIPHOP, HYPE, AMAPIANO, POP, ROCK, COUNTRY, OTHER }

    static final String[] NAMES = {"Gospel & Worship", "Soul & Jazz", "R&B", "Chill Hip-Hop",
            "Hip-Hop", "Hype", "Amapiano", "Pop", "Rock", "Country", "Other"};

    static String id(Family family) { return family.name().toLowerCase(java.util.Locale.ROOT); }

    static final double BLOCKED = Double.NEGATIVE_INFINITY;
    private static final double X = BLOCKED;
    private static final double[][] COMPATIBILITY = {
        // SACRED: R&B has a slow, clean exception in score().
        { 1,  1, .3,  X,  X,  X,  X,  X,  X,  X,  X},
        // SOUL: the sacred bridge and the mellow side of R&B, hip-hop and piano.
        { 1,  1, .9, .9,  X,  X, .5, .4, .3, .3, .3},
        // RNB: bridges mellow and energetic music. The HYPE link requires upbeat R&B.
        {.3, .9,  1, .8, .7, .6, .7, .7, .3, .3, .3},
        // HIPHOP_CHILL: stays with its hip-hop, R&B and soul neighbours.
        { X, .9, .8,  1, .8,  X,  X,  X,  X,  X,  X},
        // HIPHOP: connects chill and hype, plus R&B, amapiano and pop.
        { X,  X, .7, .8,  1, .9, .7, .5,  X,  X, .2},
        // HYPE: stays with hype, mainstream hip-hop, amapiano or upbeat R&B.
        { X,  X, .6,  X, .9,  1, .9,  X,  X,  X,  X},
        // AMAPIANO: connects deep/log-drum piano to soul, R&B and club sounds.
        { X, .5, .7,  X, .7, .9,  1, .6,  X,  X, .4},
        // POP: connects melodic, guitar-led and crossover music.
        { X, .4, .7,  X, .5,  X, .6,  1, .7, .6, .5},
        // ROCK: connects to guitar-led, pop and soulful music.
        { X, .3, .3,  X,  X,  X,  X, .7,  1, .6, .4},
        // COUNTRY: connects to guitar-led, mellow and crossover music.
        { X, .3, .3,  X,  X,  X,  X, .6, .6,  1, .3},
        // OTHER: allows broad joins while keeping the specialist lanes intact.
        { X, .3, .3,  X, .2,  X, .4, .5, .4, .3,  1}
    };

    private static final Pattern EXPLICIT = Pattern.compile("\\bexplicit\\b", Pattern.CASE_INSENSITIVE);
    // Deezer files most gospel under "Christian" (seen 2026-11-20: Spirit Of Praise, Joyous Celebration, Benjamin Dube).
    private static final Pattern SACRED = cue("gospel|worship|praise(?:-and-worship)?|christian|religious|spiritual|inspirational|hymns?|choir|church"
            // Deezer files most SA gospel as Pop/Alternative; the titles say it (isiZulu/isiXhosa/Sesotho/Setswana).
            + "|jehova|jehovah|jesu|jeso|jesus|modimo|thixo|hallelujah|haleluya|ngcwele|oyingcwele|morena|nkosi\\s+yami|baba\\s+wethu|amen");
    private static final Pattern SOUL = cue("neo-?soul|slow-r(?:-?&-?b|nb)|soulful-amapiano|private-school(?:-piano)?"
            + "|smooth-jazz|soul|jazz");
    private static final Pattern HYPE = cue("trap|drill|bacardi|(?:party|club)-amapiano|amapiano-party|"
            + "(?:hyper|hype)-hip-?hop|hip-?hop-(?:hype|bangers)");
    private static final Pattern CHILL = cue("(?:chill|mellow|lo-fi|old-school)-hip-?hop|hip-?hop-chill");
    private static final Pattern PIANO = cue("amapiano|log-?drum");
    private static final Pattern HIPHOP = cue("hip-?hop|rap");
    private static final Pattern RNB = cue("r-?&-?b|rnb|r-n-b|rhythm-and-blues");
    private static final Pattern COUNTRY = cue("country");
    private static final Pattern ROCK = cue("rock|metal");
    private static final Pattern POP = cue("pop");

    private static Pattern cue(String alternatives) {
        return Pattern.compile("(?:^|[^\\p{L}\\p{N}])(?:" + alternatives + ")(?=$|[^\\p{L}\\p{N}])");
    }

    static boolean explicit(String title) { return title != null && EXPLICIT.matcher(title).find(); }

    private static Family specific(String key) {
        if (SACRED.matcher(key).find()) return Family.SACRED;
        if (HYPE.matcher(key).find()) return Family.HYPE;
        if (SOUL.matcher(key).find()) return Family.SOUL;
        if (CHILL.matcher(key).find()) return Family.HIPHOP_CHILL;
        return Family.OTHER;
    }

    static Family family(String value) {
        String key = MusicSequence.genreKey(value);
        return family(key, specific(key));
    }

    private static Family family(String key, Family specific) {
        if (specific != Family.OTHER) return specific;
        if (PIANO.matcher(key).find()) return Family.AMAPIANO;
        if (RNB.matcher(key).find()) return Family.RNB;
        if (HIPHOP.matcher(key).find()) return Family.HIPHOP;
        if (COUNTRY.matcher(key).find()) return Family.COUNTRY;
        if (ROCK.matcher(key).find()) return Family.ROCK;
        if (POP.matcher(key).find()) return Family.POP;
        return Family.OTHER;
    }

    static Family infer(String catalogue, String details, String title, String upload) {
        String catalogueKey = MusicSequence.genreKey(catalogue), detailsKey = MusicSequence.genreKey(details);
        String titleKey = MusicSequence.genreKey(title), uploadKey = MusicSequence.genreKey(upload);
        Family fromCatalogue = specific(catalogueKey), fromDetails = specific(detailsKey);
        Family fromTitle = specific(titleKey), fromUpload = specific(uploadKey);
        if (fromTitle == Family.SACRED || fromUpload == Family.SACRED
                || fromCatalogue == Family.SACRED || fromDetails == Family.SACRED) return Family.SACRED;
        if (fromUpload != Family.OTHER) return fromUpload;
        if (fromTitle != Family.OTHER) return fromTitle;
        // Deezer's broad names often omit a subgenre supplied by the catalogue.
        if (fromDetails != Family.OTHER) return fromDetails;
        if (fromCatalogue != Family.OTHER) return fromCatalogue;
        fromDetails = family(detailsKey, fromDetails);
        if (fromDetails != Family.OTHER) return fromDetails;
        fromCatalogue = family(catalogueKey, fromCatalogue);
        if (fromCatalogue != Family.OTHER) return fromCatalogue;
        fromTitle = family(titleKey, fromTitle);
        return fromTitle == Family.OTHER ? family(uploadKey, fromUpload) : fromTitle;
    }

    static double score(MusicSequence.Song previous, MusicSequence.Song next) {
        Family a = previous.genreFamily, b = next.genreFamily;
        if ((a == Family.SACRED || b == Family.SACRED) && (previous.explicit || next.explicit)) return BLOCKED;
        if (a == Family.RNB && (b == Family.SACRED && previous.band > 2 || b == Family.HYPE && previous.band < 3)
                || b == Family.RNB && (a == Family.SACRED && next.band > 2 || a == Family.HYPE && next.band < 3))
            return BLOCKED;
        return COMPATIBILITY[a.ordinal()][b.ordinal()];
    }

    /** A snapshot of the current playback lane, also used for hypothetical burst continuations. */
    static final class Context {
        final MusicSequence.Song last;
        final int sacredCount, sacredGoal;
        private final Family[] recent;

        Context() { this(null, new Family[0], 0, 0); }

        private Context(MusicSequence.Song last, Family[] recent, int sacredCount, int sacredGoal) {
            this.last = last;
            this.recent = recent;
            this.sacredCount = sacredCount;
            this.sacredGoal = sacredGoal;
        }

        Context withLast(MusicSequence.Song song) {
            if (song == last) return this;
            if (song.genreFamily == last.genreFamily) return new Context(song, recent, sacredCount, sacredGoal);
            Family[] updated = recent.clone();
            updated[updated.length - 1] = song.genreFamily;
            int sacred = 0;
            for (int i = updated.length - 1; i >= 0 && updated[i] == Family.SACRED; i--) sacred++;
            return new Context(song, updated, sacred, sacred == 0 ? 0 : 2);
        }

        boolean allows(MusicSequence.Song next) { return allows(next, false); }

        boolean allows(MusicSequence.Song next, boolean starTransition) {
            Family family = next.genreFamily;
            if (last == null) return family != Family.SACRED || !next.explicit;
            Family previous = last.genreFamily;
            if (score(last, next) == BLOCKED) return false;
            if (family == Family.SACRED && (sacredCount >= 4 || previous != Family.SACRED && previous != Family.SOUL)
                    || previous == Family.SACRED && family != Family.SACRED && family != Family.SOUL) return false;
            if (previous == family) return true;
            if (!starTransition && recent.length >= 2 && recent[recent.length - 2] == family) return false;
            int changes = 1;
            for (int i = 1; i < recent.length; i++) if (recent[i] != recent[i - 1]) changes++;
            return changes <= 2;
        }

        Context append(MusicSequence.Song next, int goal) {
            Family[] window = recent.length < 4 ? Arrays.copyOf(recent, recent.length + 1)
                    : Arrays.copyOfRange(recent, 1, 5);
            window[window.length - 1] = next.genreFamily;
            if (next.genreFamily == Family.SACRED)
                return new Context(next, window, sacredCount + 1, sacredCount == 0 ? goal : sacredGoal);
            return new Context(next, window, 0, 0);
        }
    }
}
