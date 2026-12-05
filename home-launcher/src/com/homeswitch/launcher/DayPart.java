package com.homeswitch.launcher;

import java.util.Calendar;
import java.util.Locale;

/** Local clock and visit phases. Weights are ordering priors and leave eligibility to callers. */
enum DayPart {
    NEUTRAL, MORNING, AFTERNOON, EVENING, NIGHT, WEEKEND_NIGHT, LATE, VISIT_SOCIAL, WIND_DOWN;

    static final int MINUTES_PER_DAY = 24 * 60;
    static final int UNKNOWN_START = Integer.MIN_VALUE;

    static DayPart clock(int dayOfWeek, int minute) {
        if (minute < 120 || minute >= 1260) {
            int evening = minute >= 1260 ? dayOfWeek : dayOfWeek == Calendar.SUNDAY
                    ? Calendar.SATURDAY : dayOfWeek - 1;
            return evening == Calendar.FRIDAY || evening == Calendar.SATURDAY ? WEEKEND_NIGHT : NIGHT;
        }
        if (minute < 360) return LATE;
        if (minute < 660) return MORNING;
        if (minute < 1020) return AFTERNOON;
        return EVENING;
    }

    /** Minutes relative to midnight on the day of departure. A preceding evening is negative. */
    static DayPart visit(int minute, int start, int leavesAt) {
        if (minute >= leavesAt) return NEUTRAL;
        if (start == UNKNOWN_START) start = leavesAt - 360;
        if (minute >= Math.max(start, leavesAt - 60)) return WIND_DOWN;
        if (minute < start || (minute - start) * 4 < leavesAt - start) return MORNING;
        return VISIT_SOCIAL;
    }

    // Park et al., Nature Human Behaviour 3 (2019), doi:10.1038/s41562-018-0508-z.
    // Lower energy overnight/early, higher energy later in the day and on weekend nights.
    private static final double[][] MUSIC = {
            {1, 1, 1}, {1.35, 1.1, .8}, {.9, 1.1, 1.25}, {.8, 1.1, 1.4},
            {1.1, 1, .95}, {.8, 1.1, 1.5}, {1.45, .95, .6}, {.85, 1.2, 1.4}, {1.4, 1.2, .65}
    };

    double music(String genre) {
        switch (key(genre)) {
            case "worship": case "gospel": case "soul": case "jazz": case "classical":
            case "private-school-piano": case "r&b": case "rnb":
                return MUSIC[ordinal()][0];
            case "pop": case "afro-pop": case "country": case "reggae":
                return MUSIC[ordinal()][1];
            case "hip-hop": case "old-school-hip-hop": case "afrobeats": case "amapiano":
            case "house": case "kwaito": case "rock":
                return MUSIC[ordinal()][2];
            default: return 1;
        }
    }

    // Film and interest timing are product assumptions. The mode's learned preferences still apply.
    // Golder & Macy, Science 333 (2011), doi:10.1126/science.1202775, found positive affect
    // higher in the morning, lower in the afternoon, and recovering in the evening.
    double film(String genres) {
        if (genres == null) return 1;
        double weight = 1;
        for (String genre : genres.split(" · ")) {
            switch (key(genre)) {
                case "horror": case "thriller": case "mystery":
                    if (this == LATE || this == MORNING || this == WIND_DOWN) return .6;
                    if (this == NIGHT || this == WEEKEND_NIGHT || this == VISIT_SOCIAL) weight = 1.4;
                    break;
                case "comedy": case "reality": case "family": case "animation":
                    if (this == MORNING || this == AFTERNOON || this == VISIT_SOCIAL || this == WIND_DOWN)
                        weight = Math.max(weight, 1.25);
                    break;
                case "drama": case "romance":
                    if (this == EVENING || this == VISIT_SOCIAL) weight = Math.max(weight, 1.25);
                    break;
                default: break;
            }
        }
        return weight;
    }

    double interest(String card) {
        switch (key(card)) {
            case "news": case "congo-news": case "faith": case "student-life": case "money-wealth":
            case "health-body": case "wellness":
                return this == MORNING ? 1.3 : 1;
            case "cooking": case "restaurants": case "fashion-beauty":
                return this == EVENING || this == VISIT_SOCIAL ? 1.3 : 1;
            case "gaming": case "cars":
                return this == AFTERNOON || this == EVENING || this == NIGHT || this == WEEKEND_NIGHT
                        || this == VISIT_SOCIAL ? 1.25 : 1;
            case "comedy": case "reality-tv": case "kids-family":
                return this == MORNING || this == VISIT_SOCIAL || this == WIND_DOWN ? 1.25 : 1;
            default: return 1;
        }
    }

    double withRuntime(double weight, int minutes) {
        return this == WIND_DOWN && minutes > 0 && minutes <= 45 && weight >= 1
                ? Math.min(1.5, weight * 1.15) : weight;
    }

    private static String key(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replace(' ', '-');
    }
}
