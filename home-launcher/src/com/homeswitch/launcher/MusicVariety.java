package com.homeswitch.launcher;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** Daily state belongs to the same profile and mode as the rotation history. */
final class MusicVariety {
    static final class Part {
        MusicGenre.Family lead;
        int picks, leadPicks, likes, discoveries, crossGenre;
        boolean lastLiked;
        int starPicks, guestRun, guestGoal = 1, band;
        long starAt;
        MusicGenre.Family lastGuest;
        MusicSequence.Song starSong;
        MusicRadio.Track starTrack;
        String starArtist;
    }

    final Map<String, Map<MusicSequence.Target, Part>> days = new LinkedHashMap<>();
    final Map<MusicSequence.Target, Map<String, String>> heard = new EnumMap<>(MusicSequence.Target.class);

    Part part(String day, MusicSequence.Target target) {
        return days.computeIfAbsent(day, new java.util.function.Function<String, Map<MusicSequence.Target, Part>>() {
            @Override public Map<MusicSequence.Target, Part> apply(String key) {
                return new EnumMap<>(MusicSequence.Target.class);
            }
        }).computeIfAbsent(target, new java.util.function.Function<MusicSequence.Target, Part>() {
            @Override public Part apply(MusicSequence.Target key) { return new Part(); }
        });
    }

    MusicGenre.Family lead(String scope, String day, long salt, MusicSequence.Target target,
                           Set<MusicGenre.Family> available) {
        Part today = part(day, target);
        if (today.lead != null || available.isEmpty()) return today.lead;
        LocalDate date = LocalDate.parse(day);
        int[] weights = new int[MusicGenre.Family.values().length];
        StringBuilder history = new StringBuilder(target.name());
        for (MusicGenre.Family family : available) weights[family.ordinal()] = 128;
        for (int ago = 1; ago <= 7; ago++) {
            Map<MusicSequence.Target, Part> previous = days.get(date.minusDays(ago).toString());
            Part part = previous == null ? null : previous.get(target);
            MusicGenre.Family family = part == null ? null : part.lead;
            history.append('|').append(family == null ? "" : family.name());
            if (family != null) {
                int index = family.ordinal();
                weights[index] = ago <= 2 ? 0 : weights[index] / 2;
            }
        }
        int total = 0;
        for (int weight : weights) total += weight;
        if (total == 0) {
            if (available.size() == 1) return today.lead = available.iterator().next();
            return null;
        }
        UUID seed = MusicSequence.hash(scope, day + "|" + history, salt);
        int ticket = new Random(seed.getMostSignificantBits() ^ seed.getLeastSignificantBits()).nextInt(total);
        for (MusicGenre.Family family : MusicGenre.Family.values())
            if ((ticket -= weights[family.ordinal()]) < 0) return today.lead = family;
        throw new AssertionError();
    }

    static String songKey(String recording) {
        int artistEnd = recording.indexOf('|');
        int titleEnd = artistEnd < 0 ? -1 : recording.indexOf('|', artistEnd + 1);
        return titleEnd < 0 ? recording : recording.substring(0, titleEnd);
    }

    static boolean fits(MusicSequence.Target target, MusicSequence.Song song) {
        return target.low <= song.band && song.band <= target.high;
    }

    static boolean likeDue(Part part) {
        return !part.lastLiked && part.likes < (part.picks + 1) / 6;
    }

    static boolean leadDue(Part part) {
        return part.starPicks < 4 || part.guestRun >= part.guestGoal;
    }

    static boolean guest(Part part, MusicSequence.Song song, MusicSequence.Target target) {
        return part.starSong != null && song.genreFamily != part.lead && song.band == part.band
                && (target != MusicSequence.Target.MORNING || song.band < 4)
                && MusicGenre.score(part.starSong, song) != MusicGenre.BLOCKED;
    }

    void starPicked(Part part, MusicSequence.Song song, MusicRadio.Track track, String artist, long now) {
        if (song.genreFamily == part.lead) {
            if (part.starAt == 0) part.starAt = now;
            if (part.guestRun > 0) {
                part.starPicks = 0;
                part.guestGoal = 3 - part.guestGoal;
            }
            part.guestRun = 0;
            part.starPicks++;
            part.band = song.band;
            part.starSong = song;
            part.starTrack = track;
            part.starArtist = artist;
        } else if (guest(part, song, MusicSequence.Target.ANY)) {
            MusicGenre.Family previousGuest = part.lastGuest;
            part.lastGuest = song.genreFamily;
            part.guestRun = Math.min(2, part.guestRun + 1);
            if (now - part.starAt < 45 * 60_000L) return;
            // Two guest tracks from the same family ease into the new star.
            if (part.guestRun == 1) {
                part.guestGoal = 2;
            } else if (previousGuest == song.genreFamily) {
                part.lead = song.genreFamily;
                part.starAt = now;
                part.starPicks = part.guestRun;
                part.guestRun = 0;
                part.guestGoal = 1;
                part.starSong = song;
                part.starTrack = track;
                part.starArtist = artist;
            }
        }
    }

    static boolean crossGenreDue(Part part) { return part.crossGenre < (part.discoveries + 1) / 3; }

    void picked(Part part, MusicGenre.Family family, boolean liked, boolean discover, boolean crossGenre) {
        part.picks++;
        if (family == part.lead) part.leadPicks++;
        if (liked) part.likes++;
        part.lastLiked = liked;
        if (discover) part.discoveries++;
        if (crossGenre) part.crossGenre++;
    }

    void heard(String recording, String day, MusicSequence.Target target) {
        if (recording == null) return;
        Map<String, String> songs = heard.get(target);
        if (songs == null) {
            songs = new LinkedHashMap<>();
            heard.put(target, songs);
        }
        String previous = songs.get(recording);
        if (previous == null || day.compareTo(previous) >= 0) songs.put(recording, day);
    }

    boolean recent(String recording, String day, String cutoff, MusicSequence.Target target) {
        Map<String, String> songs = heard.get(target);
        String heardDay = songs == null ? null : songs.get(recording);
        return heardDay != null && heardDay.compareTo(day) <= 0 && heardDay.compareTo(cutoff) >= 0;
    }

    void prune(String day) {
        LocalDate date = LocalDate.parse(day);
        String leadCutoff = date.minusDays(7).toString(), songCutoff = date.minusDays(3).toString();
        days.keySet().removeIf(new java.util.function.Predicate<String>() {
            @Override public boolean test(String key) { return key.compareTo(leadCutoff) < 0; }
        });
        for (Map<String, String> songs : heard.values()) songs.values().removeIf(new java.util.function.Predicate<String>() {
            @Override public boolean test(String value) { return value.compareTo(songCutoff) < 0; }
        });
    }

    void clear() {
        days.clear();
        heard.clear();
    }
}
