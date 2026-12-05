package com.homeswitch.launcher;

import java.util.Collections;
import java.util.Locale;
import java.util.Set;

final class MusicVibe {
    final VibeSeed seed;
    final MusicSequence.Song song;
    final Set<String> neighbours;
    final int year;
    final double bpm, gain;
    final Boolean explicit;

    MusicVibe(VibeSeed seed, MusicSequence.Song song, Set<String> neighbours, int year,
              double bpm, double gain, Boolean explicit) {
        this.seed = seed;
        this.song = song;
        this.neighbours = neighbours;
        this.year = year;
        this.bpm = Double.isFinite(bpm) && bpm > 0 ? bpm : Double.NaN;
        this.gain = Double.isFinite(gain) ? gain : Double.NaN;
        this.explicit = explicit;
    }

    static MusicVibe youtube(VibeSeed seed, String genre, String channel, String title, Set<String> neighbours) {
        return new MusicVibe(seed, infer(seed, genre, title, channel), neighbours, 0,
                Double.NaN, Double.NaN, null);
    }

    static MusicSequence.Song infer(VibeSeed seed, String genre, String title, String channel) {
        return infer(seed, genre, title, channel, false);
    }

    static MusicSequence.Song infer(VibeSeed seed, String genre, String title, String channel, boolean explicit) {
        MusicGenre.Family family = MusicGenre.family(genre);
        if (family == MusicGenre.Family.HIPHOP && seed.energy > 0 && seed.energy <= 2) genre = "Chill Hip-Hop";
        if (family == MusicGenre.Family.HIPHOP && seed.energy == 4) genre = "Hype Hip-Hop";
        return MusicSequence.band(MusicSequence.infer(genre, 0, null, 0, null,
                MusicRules.artistKey(seed.artist), title == null ? seed.title : title, channel, explicit), seed.energy);
    }

    boolean placed(MusicSequence.Target target) { return placed(target, 0); }

    boolean placed(MusicSequence.Target target, long now) {
        DayPart clock = now == 0 ? null : MusicListening.part(now);
        if (!seed.dayParts.isEmpty()) {
            for (String part : seed.dayParts) {
                String key = part.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
                if (target.name().equals(key)
                        || "AFTERNOON".equals(key) && (clock == DayPart.AFTERNOON
                            || clock == null && (target == MusicSequence.Target.EARLY_AFTERNOON
                            || target == MusicSequence.Target.LATE_AFTERNOON))
                        || "EVENING".equals(key) && (clock == DayPart.EVENING
                            || clock == null && target == MusicSequence.Target.LATE_AFTERNOON)) return true;
            }
            return false;
        }
        switch (target) {
            case DISCOVER: return true;
            case CHILL: return song.band <= 2;
            case PARTY: return song.band >= 3;
            case MORNING: return song.band <= 2;
            case EARLY_AFTERNOON: return song.band == 2 || song.band == 3;
            case LATE_AFTERNOON: return song.band >= 3;
            default: return target == MusicSequence.Target.ANY;
        }
    }

    double similarity(MusicSequence.Song candidate, String artist, int releaseYear,
                      double candidateGain, Boolean candidateExplicit) {
        double score = song.genreFamily == candidate.genreFamily && song.genreFamily != MusicGenre.Family.OTHER
                ? 2 : MusicGenre.score(song, candidate) == MusicGenre.BLOCKED ? -2 : .25;
        int distance = Math.abs(song.band - candidate.band);
        score += distance == 0 ? 1.5 : distance == 1 ? .75 : -1;
        if (neighbours.contains(artist)) score += 2;
        if (year > 0 && releaseYear > 0 && Math.abs(year - releaseYear) <= 5) score += .5;
        if (explicit != null && explicit.equals(candidateExplicit)) score += .35;
        if (Math.abs(gain - candidateGain) <= 4) score += .5;
        return score;
    }

    String reasons(MusicSequence.Song candidate, String artist, int releaseYear, double candidateGain,
                   Boolean candidateExplicit) {
        java.util.List<String> reasons = new java.util.ArrayList<>();
        if (song.genreFamily == candidate.genreFamily && song.genreFamily != MusicGenre.Family.OTHER)
            reasons.add("same family");
        else if (MusicGenre.score(song, candidate) != MusicGenre.BLOCKED) reasons.add("compatible family");
        if (song.band == candidate.band) reasons.add("same energy band (inferred)");
        else if (Math.abs(song.band - candidate.band) == 1) reasons.add("adjacent energy band (inferred)");
        if (neighbours.contains(artist)) reasons.add("artist radio or related");
        if (year > 0 && releaseYear > 0 && Math.abs(year - releaseYear) <= 5) reasons.add("within 5 release years");
        if (explicit != null && explicit.equals(candidateExplicit)) reasons.add("same explicit flag");
        if (Math.abs(gain - candidateGain) <= 4) reasons.add("within 4 dB");
        return reasons.isEmpty() ? "limited profile overlap" : String.join(", ", reasons);
    }

    static String seedGenre(VibeSeed seed) {
        String artist = MusicRules.artistKey(seed.artist);
        if ("aka".equals(artist) || "baby keem".equals(artist)) return "Hip-Hop";
        String genre = OwnerMusic.genre(seed.artist);
        if (genre == null) for (String credit : seed.artist.split("[,&]")) {
            genre = OwnerMusic.genre(credit.trim());
            if (genre != null) break;
        }
        return genre;
    }

    static MusicVibe fallback(VibeSeed seed) {
        return youtube(seed, seedGenre(seed), null, seed.title, Collections.<String>emptySet());
    }
}
