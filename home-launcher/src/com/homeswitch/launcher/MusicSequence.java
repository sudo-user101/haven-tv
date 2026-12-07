package com.homeswitch.launcher;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.function.Function;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class MusicSequence {
    static final ZoneId ZONE = ZoneId.of("Africa/Johannesburg");
    static final int INITIAL_FAMILIAR = 60;
    static final long BURST_INTERVAL = 15 * 60_000L;
    private static final int RESET_HOUR = 6;
    private static final int HYPE_INTERVAL = 5, JUMP_INTERVAL = 8;
    private static final Pattern GENRE_SEPARATOR = Pattern.compile("[\\s_–—-]+");
    private static final Pattern LOWER = Pattern.compile("\\b(?:slowed|acoustic)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern HIGHER = Pattern.compile("\\b(?:remix|club|hype)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FEATURE = Pattern.compile(
            "\\b(?:feat\\.?|ft\\.?|featuring)\\s+([^()\\[\\]{}]+)", Pattern.CASE_INSENSITIVE);

    enum Channel {
        DEFAULT("Auto", ""), HIP_HOP("Hip-Hop", "hip-hop"), RNB("R&B", "rnb"),
        ROCK("Rock", "rock"), HOUSE("House", "house"), AMAPIANO("Amapiano", "amapiano");

        final String label, catalogueId;

        Channel(String label, String catalogueId) {
            this.label = label;
            this.catalogueId = catalogueId;
        }

        boolean accepts(String genre, boolean mix) {
            return (!mix || this == DEFAULT || this == AMAPIANO) && accepts(genre);
        }

        boolean accepts(String genre) {
            if (this == DEFAULT) return true;
            String key = genreKey(genre);
            String family = genreFamily(key);
            if ("amapiano".equals(family)) return this == AMAPIANO;
            switch (this) {
                case HIP_HOP: return "hip-hop".equals(family) || key.equals("hiphop") || key.equals("drill") || key.endsWith("-rap");
                case RNB: return "r&b".equals(family) || key.equals("rhythm-&-blues");
                case ROCK: return key.equals("rock") || key.endsWith("-rock") || key.equals("metal") || key.endsWith("-metal");
                case HOUSE: return key.equals("house") || key.endsWith("-house") || key.startsWith("house-");
                default: return false;
            }
        }
    }

    enum Target {
        ANY(1, 4, false, false),
        MORNING(1, 2, false, false),
        EARLY_AFTERNOON(2, 3, false, false),
        LATE_AFTERNOON(2, 3, true, false),
        NIGHT(1, 2, false, false),
        WIND_DOWN(1, 2, false, true),
        DISCOVER(1, 4, false, false),
        CHILL(1, 2, false, false),
        PARTY(3, 4, false, false);

        final int low, high;
        final boolean limitedHype, cap;

        Target(int low, int high, boolean limitedHype, boolean cap) {
            this.low = low;
            this.high = high;
            this.limitedHype = limitedHype;
            this.cap = cap;
        }

        boolean accepts(Song song) {
            return !requiresEnergyMatch() || song != null && song.band >= low && song.band <= high
                    && (this != PARTY || song.partyEvidence);
        }

        boolean requiresEnergyMatch() { return this == CHILL || this == PARTY || this == WIND_DOWN; }

        boolean listeningMode() { return this == DISCOVER || this == CHILL || this == PARTY; }

        double fit(int band) {
            if (limitedHype && band == 4) return -.8;
            return -3 * Math.max(0, Math.max(low - band, band - high));
        }
    }

    static final class Window {
        final String day;
        final Target target;

        final boolean partyDj;

        Window(String day, Target target) {
            this(day, target, false);
        }

        Window(String day, Target target, boolean partyDj) {
            this.day = day;
            this.target = target;
            this.partyDj = partyDj;
        }

        boolean matches(Window other) {
            return other != null && day.equals(other.day) && target == other.target && partyDj == other.partyDj;
        }
    }

    static Window partyWindow(long now, long selectedAt) {
        // A brief late-night selection should start with singles.
        boolean dj = selectedAt > 0 && now - selectedAt >= 3 * 3_600_000L && partyNight(now);
        return new Window(day(now), Target.PARTY, dj);
    }

    static boolean partyNight(long now) {
        int hour = local(now).getHour();
        return hour >= 21 || hour < 6;
    }

    static double partyEnergyBias(int band, long now) {
        if (band == 3) return partyNight(now) || local(now).getHour() < 17 ? 1.5 : .55;
        return 0;
    }

    static String day(long now) {
        return local(now).minusHours(RESET_HOUR).toLocalDate().toString();
    }

    static Window window(long now, boolean clockMood, boolean windDown) {
        ZonedDateTime local = local(now);
        int hour = local.getHour();
        Target target = Target.ANY;
        if (clockMood) {
            if (windDown) target = Target.WIND_DOWN;
            else if (hour < 6 || hour >= 21) target = Target.NIGHT;
            else if (hour < 11) target = Target.MORNING;
            else if (hour < 15) target = Target.EARLY_AFTERNOON;
            else target = Target.LATE_AFTERNOON;
        }
        return new Window(local.minusHours(RESET_HOUR).toLocalDate().toString(), target);
    }

    private static ZonedDateTime local(long now) { return Instant.ofEpochMilli(now).atZone(ZONE); }

    static UUID hash(String scope, String day, long salt) {
        String key = scope + "|" + day + "|" + salt;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    static final class Song {
        final int band;
        final String genre, family;
        final MusicGenre.Family genreFamily;
        final boolean explicit, partyEvidence;
        final Set<String> artists = new HashSet<>();

        Song(int band, String genre, String family, String artist, String title) {
            this(band, genre, family, artist, title, MusicGenre.infer(genre, null, title, null),
                    MusicGenre.explicit(title));
        }

        private Song(int band, String genre, String family, String artist, String title,
                     MusicGenre.Family genreFamily, boolean explicit) {
            this(band, genre, family, artist, title, genreFamily, explicit, true);
        }

        private Song(int band, String genre, String family, String artist, String title,
                     MusicGenre.Family genreFamily, boolean explicit, boolean partyEvidence) {
            this.genreFamily = genreFamily;
            this.partyEvidence = partyEvidence;
            this.explicit = explicit;
            this.band = band;
            this.genre = genre;
            this.family = family;
            if (artist != null) artists.add(artist);
            if (title == null) return;
            Matcher featured = FEATURE.matcher(title);
            while (featured.find()) {
                String names = featured.group(1).split("\\s+[-–—]\\s+", 2)[0];
                for (String name : names.split("(?i)\\s*(?:,|&|\\+|\\band\\b|\\bx\\b)\\s*")) {
                    String key = SongMatch.normalize(name);
                    if (!key.isEmpty()) artists.add(key);
                }
            }
        }
    }

    static Song band(Song original, int band) {
        if (band < 1 || band > 4 || original.band == band && original.partyEvidence) return original;
        Song adjusted = new Song(band, original.genre, original.family, null, null,
                original.genreFamily, original.explicit);
        adjusted.artists.addAll(original.artists);
        return adjusted;
    }

    static Song mix(int band, String genre, String title, MixTracklist tracklist,
                    Function<MixTracklist.Track, Song> metadata) {
        MusicGenre.Family fallback = MusicGenre.family(title);
        if (fallback == MusicGenre.Family.OTHER) fallback = MusicGenre.family(genre);
        int[] counts = new int[MusicGenre.Family.values().length];
        boolean explicit = MusicGenre.explicit(title);
        if (tracklist != null) for (MixTracklist.Track track : tracklist.tracks) {
            Song song = metadata.apply(track);
            MusicGenre.Family family = song.genreFamily;
            if (family != MusicGenre.Family.OTHER) counts[family.ordinal()]++;
            explicit |= song.explicit;
        }
        MusicGenre.Family dominant = fallback;
        int highest = 0;
        for (MusicGenre.Family family : MusicGenre.Family.values()) {
            int count = counts[family.ordinal()];
            if (count > highest) {
                dominant = family;
                highest = count;
            } else if (count == highest && count > 0) dominant = fallback;
        }
        return new Song(band, genreFamily(genreKey(genre)), null, null, null, dominant, explicit);
    }

    static Song mix(int band, String genre) {
        return mix(band, genre, null, null, null);
    }

    static Song infer(String genre, int catalogueBand, String detailsGenre, int channelBand, String family,
                      String artist, String title, String upload) {
        return infer(genre, catalogueBand, detailsGenre, channelBand, family, artist, title, upload, false);
    }

    private static final java.util.regex.Pattern MELLOW_TAKE = java.util.regex.Pattern.compile(
            "(?i)\\b(?:ballad|acoustic(?: version| performance| session)?|slow jam[s]?|stripped(?: down)? version|"
                    + "unplugged(?: version| performance)?|piano version)\\b");

    static Song infer(String genre, int catalogueBand, String detailsGenre, int channelBand, String family,
                      String artist, String title, String upload, boolean explicit) {
        String catalogue = genreKey(genre), details = genreKey(detailsGenre);
        int specificDetails = subgenre(details), specificCatalogue = subgenre(catalogue);
        int band = specificDetails;
        if (band == 0) band = specificCatalogue;
        if (band == 0) band = channelBand;
        if (band == 0) band = broadBand(details);
        if (band == 0) band = catalogueBand;
        if (band == 0) band = broadBand(catalogue);
        MusicGenre.Family genreFamily = MusicGenre.infer(genre, detailsGenre, title, upload);
        if (band == 0) band = 2;
        if (genreFamily == MusicGenre.Family.HYPE) band = 4;
        String cues = title == null ? "" : title;
        if (upload != null) cues += " " + upload;
        if (LOWER.matcher(cues).find()) band--;
        boolean higher = HIGHER.matcher(cues).find();
        if (higher) band++;
        boolean knownMellow = artist != null && "juicewrld".equals(MusicRules.artistKey(artist).replace(" ", ""))
                && "luciddreams".equals(SongMatch.normalize(title).replace(" ", ""));
        boolean mellowTake = knownMellow || MELLOW_TAKE.matcher(cues).find();
        if (mellowTake) band = Math.min(band, 2);
        boolean partyEvidence = !mellowTake && (band >= 4 || higher
                || specificDetails >= 3 || specificCatalogue >= 3);
        String transitionGenre = specificDetails > 0 ? details : catalogue.isEmpty() ? details : catalogue;
        return new Song(Math.max(1, Math.min(4, band)), genreFamily(transitionGenre), family, artist,
                upload == null ? title : upload, genreFamily,
                explicit || MusicGenre.explicit(title) || MusicGenre.explicit(upload), partyEvidence);
    }

    static String genreKey(String value) {
        return value == null ? "" : GENRE_SEPARATOR.matcher(value.toLowerCase(Locale.ROOT).trim()).replaceAll("-");
    }

    private static int subgenre(String genre) {
        if (genre.contains("trap") || genre.contains("party-amapiano") || genre.contains("bacardi")) return 4;
        if (genre.contains("praise") || genre.contains("log-drum") || genre.contains("mainstream-hip-hop") || genre.contains("club-hip-hop")
                || genre.contains("upbeat-r&b")) return 3;
        if (genre.contains("chill-hip-hop") || genre.contains("deep-amapiano")) return 2;
        if (genre.contains("worship") || genre.contains("neo-soul") || genre.contains("private-school")
                || genre.contains("soulful-amapiano") || genre.contains("slow-r&b")) return 1;
        return 0;
    }

    private static int broadBand(String genre) {
        if (genre.contains("gospel")) return 1;
        switch (genre) {
            case "jazz": case "classical": case "soul": return 1;
            case "r&b": case "rnb": case "rhythm-and-blues": case "reggae": case "country": return 2;
            case "hip-hop": case "hip-hop/rap": case "hip-hop/rap-music": case "rap": case "amapiano":
            case "rock": case "afrobeats": case "pop": case "house": case "kwaito": return 3;
            default: return 0;
        }
    }

    static String genreFamily(String genre) {
        if (genre.contains("hip-hop") || genre.contains("trap") || genre.equals("rap")) return "hip-hop";
        if (genre.contains("gospel") || genre.contains("worship") || genre.contains("praise")) return "gospel";
        if (genre.contains("amapiano") || genre.contains("private-school") || genre.contains("bacardi"))
            return "amapiano";
        if (genre.contains("r&b") || genre.equals("rnb") || genre.equals("rhythm-and-blues") || genre.equals("neo-soul"))
            return "r&b";
        return genre;
    }

    static int jump(Song previous, Song next) { return previous == null ? 0 : Math.abs(previous.band - next.band); }

    static double transition(Song previous, Song next) {
        if (previous == null) return 0;
        int jump = jump(previous, next);
        double score = MusicGenre.score(previous, next) + (jump == 0 ? .7 : jump == 1 ? .3 : -2.5);
        if (!previous.genre.isEmpty() && previous.genre.equals(next.genre)) score += .8;
        if (next.family != null && next.family.equals(previous.family)) return score + .7;
        for (String artist : next.artists) if (previous.artists.contains(artist)) return score + .7;
        return score;
    }

    static double coupleTransition(int from, int to, Song previous, Song next, Target target) {
        if (from == 0 || to == 0 || from == to || previous == null || next == null
                || !target.accepts(next) || jump(previous, next) > 1
                || MusicGenre.score(previous, next) == MusicGenre.BLOCKED) return 0;
        if ((from & to) != 0) return .6;
        boolean crossover = africanDance(previous) && danceCrossover(next)
                || africanDance(next) && danceCrossover(previous);
        return crossover ? 2.5 : 1.4;
    }

    private static boolean africanDance(Song song) {
        String genre = genreKey(song.genre);
        return genre.contains("afrobeat") || genre.contains("highlife") || genre.contains("amapiano")
                || genre.contains("congolese") || genre.contains("ndombolo") || genre.contains("soukous");
    }

    private static boolean danceCrossover(Song song) {
        return song.genreFamily == MusicGenre.Family.RNB || song.genreFamily == MusicGenre.Family.POP
                || africanDance(song);
    }

    static final class Flow {
        enum Slot { MIX, RELATED, NEW }

        private Slot slot = Slot.MIX;
        private int remaining;
        private String anchor;
        private Set<String> artists = java.util.Collections.emptySet();

        Slot slot() { return slot; }
        boolean related(Song song, boolean verified) {
            if (!verified || song == null) return false;
            for (String artist : song.artists) if (artists.contains(artist)) return true;
            return false;
        }

        void pickedMix(String id, MixTracklist tracklist, boolean third) {
            if (id.equals(anchor)) return;
            anchor = id;
            artists = tracklist == null ? java.util.Collections.<String>emptySet() : tracklist.artists();
            remaining = third ? 3 : 2;
            slot = artists.isEmpty() ? Slot.NEW : Slot.RELATED;
        }

        void pickedSong(Song song, boolean verified) {
            if (slot == Slot.RELATED && related(song, verified)) {
                if (--remaining <= 0) slot = Slot.NEW;
            } else if (slot == Slot.NEW || slot == Slot.RELATED) {
                reset();
            }
        }

        void skipped() {
            if (slot == Slot.RELATED) {
                if (--remaining <= 0) slot = Slot.NEW;
            }
        }

        void reset() {
            slot = Slot.MIX;
            anchor = null;
            artists = java.util.Collections.emptySet();
        }
    }

    static final class Session {
        final String scope, day, id;
        final long salt;
        final int breakNumber;
        final long startsAt;
        final Random random, burstRandom;
        final Flow flow = new Flow();
        final boolean thirdRelated;
        final java.util.Map<String, Integer> genreLast = new java.util.LinkedHashMap<>();
        int songPicks, hipHopPicks, sacredBlocks;
        int picks, familiar, transitions, jumps, latePicks, hype;
        int familiarPercent = INITIAL_FAMILIAR;
        String lastPick;
        boolean lastFamiliar;
        Burst burst;
        String feedbackSong, burstSong, crossGenreSong;
        Discovery.Tag burstTag, crossGenreTag;
        long lastBurstAt;
        int bursts;
        boolean shorterOdds;

        Session(String scope, String day, long salt) {
            this(scope, day, salt, 0);
        }

        Session(String scope, String day, long salt, int breakNumber) {
            this.scope = scope;
            this.day = day;
            this.salt = salt;
            this.breakNumber = breakNumber;
            UUID hash = MusicSequence.hash(scope, day, salt + breakNumber);
            id = hash.toString();
            startsAt = LocalDate.parse(day).atTime(RESET_HOUR, 0).atZone(ZONE).toInstant().toEpochMilli();
            long seed = hash.getMostSignificantBits() ^ hash.getLeastSignificantBits();
            random = new Random(seed);
            UUID burstHash = MusicSequence.hash("", day, salt + breakNumber);
            burstRandom = new Random(burstHash.getMostSignificantBits() ^ burstHash.getLeastSignificantBits());
            thirdRelated = (seed & 1) == 0;
        }

        void discoveryOpportunity(String recording, String artist, int band, long now) {
            if (recording.equals(feedbackSong)) return;
            feedbackSong = recording;
            if (burst != null || bursts >= 4 || bursts > 0 && now - lastBurstAt < BURST_INTERVAL) return;
            double chance = bursts == 0 ? 1 : .7;
            if (burstRandom.nextDouble() < (shorterOdds ? chance / 2 : chance))
                burst = new Burst(recording, artist, band, 2 + burstRandom.nextInt(2));
        }

        void burstPick(Burst plan, int size, String recording, Discovery.Tag tag, long now) {
            burstSong = null;
            burstTag = null;
            if (plan == null || plan != burst) {
                burst = null;
                return;
            }
            if (burst.first == null) {
                burst.first = recording;
                burst.remaining = size;
                lastBurstAt = now;
                bursts++;
            }
            burstSong = recording;
            burstTag = tag;
            if (--burst.remaining == 0) burst = null;
        }

        boolean earlyBurstSkip(String recording) {
            if (burst == null || !recording.equals(burst.first)) return false;
            shorterOdds = true;
            burst = null;
            return true;
        }

        boolean allows(Song previous, Song next, Target target) {
            return allows(jump(previous, next), next, target, transitions, jumps, latePicks, hype);
        }

        boolean allowsAfter(Song previous, Song first, Song next, Target target) {
            return allows(jump(first, next), next, target, transitions + (previous == null ? 0 : 1),
                    jumps + (jump(previous, first) == 2 ? 1 : 0), latePicks + 1, hype + (first.band == 4 ? 1 : 0));
        }

        private static boolean allows(int jump, Song next, Target target, int transitions, int jumps,
                                      int latePicks, int hype) {
            return jump <= 2 && (jump < 2 || (jumps + 1L) * JUMP_INTERVAL <= transitions + 1L)
                    && (target != Target.MORNING || next.band < 4)
                    && (!target.cap || next.band <= target.high)
                    && (!target.limitedHype || next.band < 4 || (hype + 1L) * HYPE_INTERVAL <= latePicks + 1L);
        }

        boolean hypeDue(int picksAhead) {
            return (hype + 1L) * HYPE_INTERVAL <= latePicks + (long) picksAhead;
        }

        boolean wantsFamiliar() {
            return familiar < Math.round((songPicks + 1L) * familiarPercent / 100.0);
        }

        void picked(String id, Song previous, Song next, Target target, boolean known) {
            lastPick = id;
            lastFamiliar = known;
            picks++;
            if (known) familiar++;
            if (previous != null) {
                transitions++;
                if (jump(previous, next) == 2) jumps++;
            }
            if (target.limitedHype) {
                latePicks++;
                if (next.band == 4) hype++;
            }
        }

    }

    static final class Burst {
        final String recording, artist;
        final int band;
        String first;
        int remaining;

        Burst(String recording, String artist, int band, int size) {
            this.recording = recording;
            this.artist = artist;
            this.band = band;
            remaining = size;
        }
    }
}
