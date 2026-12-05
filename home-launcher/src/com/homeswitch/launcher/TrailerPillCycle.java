package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** The compact trailer pill advances only while visible during playback. */
final class TrailerPillCycle {
    enum Phase {
        TITLE(1, 0), EXPLANATION(16, 4_000), GENRE(2, 6_000), YEAR(4, 5_000), RATING(8, 5_000), TIME(0, 0);

        final int bit, duration;
        Phase(int bit, int duration) { this.bit = bit; this.duration = duration; }
    }

    private static final Phase[] PHASES = Phase.values();
    private final Random random;
    private Phase phase;
    private String text;
    private long remaining, lastTick = -1;
    private int shown;
    private boolean explained;

    TrailerPillCycle(Random random) { this.random = random; }

    void reset() {
        phase = null;
        text = null;
        remaining = 0;
        shown = 0;
        explained = false;
        suspend();
    }

    void suspend() { lastTick = -1; }

    Phase phase() { return phase; }

    List<String> phasesShown() {
        List<String> labels = new ArrayList<>();
        for (Phase candidate : PHASES)
            if ((shown & candidate.bit) != 0 || candidate == Phase.TIME && phase == Phase.TIME)
                labels.add(candidate.name().toLowerCase(Locale.ROOT));
        return labels;
    }

    String updateExplanation(long now, String explanation, boolean quiet) {
        if (!quiet || explanation == null) {
            if (phase == Phase.EXPLANATION) show(Phase.TIME, null, 0);
            suspend();
            return null;
        }
        if (lastTick >= 0) remaining -= Math.max(0, now - lastTick);
        lastTick = now;
        if (phase == Phase.EXPLANATION && remaining > 0) return text;
        if (explained) return show(Phase.TIME, null, 0);
        explained = true;
        return show(Phase.EXPLANATION, explanation, Phase.EXPLANATION.duration);
    }

    String update(long now, String title, String genres, int year, String rating) {
        return update(now, title, genres, year, rating, null, false);
    }

    String update(long now, String title, String genres, int year, String rating, String explanation, boolean quiet) {
        if (lastTick >= 0) remaining -= Math.max(0, now - lastTick);
        lastTick = now;
        int available = (genres == null || genres.isEmpty() ? 0 : Phase.GENRE.bit) | (year <= 0 ? 0 : Phase.YEAR.bit)
                | (rating == null || rating.isEmpty() ? 0 : Phase.RATING.bit);
        // A phase skipped earlier can make the next cycle start sooner while the trailer is still playing.
        if (phase == Phase.EXPLANATION && (!quiet || explanation == null)) remaining = 0;
        if (phase == Phase.TIME && (available & ~shown) != 0) remaining = Math.min(remaining, 2_000);
        if (phase != null && phase != Phase.TIME && phase != Phase.TITLE && phase != Phase.EXPLANATION && (available & phase.bit) == 0) remaining = 0;
        if (remaining > 0) {
            if (phase != Phase.TIME && phase != Phase.TITLE && phase != Phase.EXPLANATION) text = label(phase, genres, year, rating);
            return text;
        }

        int start = phase == null || phase == Phase.TIME ? 0 : phase.ordinal() + 1;
        if (start == 0) shown = 0;
        for (int i = start; i < Phase.TIME.ordinal(); i++) {
            Phase candidate = PHASES[i];
            if (candidate == Phase.TITLE) {
                if (title != null && !title.isEmpty())
                    return show(candidate, title, titleDuration(title.codePointCount(0, title.length())));
            } else if (candidate == Phase.EXPLANATION) {
                if (phase == Phase.TITLE && !explained && quiet && explanation != null) {
                    explained = true;
                    return show(candidate, explanation, candidate.duration);
                }
            } else if ((available & candidate.bit) != 0) {
                return show(candidate, label(candidate, genres, year, rating), candidate.duration);
            }
        }
        return show(Phase.TIME, null, (available & ~shown) != 0 ? 2_000 : 120_000 + random.nextInt(180_001));
    }

    private static String label(Phase phase, String genres, int year, String rating) {
        return phase == Phase.GENRE ? genres : phase == Phase.YEAR ? Integer.toString(year) : rating;
    }

    private String show(Phase next, String label, long duration) {
        phase = next;
        shown |= next.bit;
        text = label;
        remaining = duration;
        return text;
    }

    static long titleDuration(int characters) {
        return Math.max(8_000, Math.min(20_000, 8_000 + 350L * characters));
    }
}
