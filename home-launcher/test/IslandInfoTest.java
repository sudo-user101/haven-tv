package com.homeswitch.launcher;

import com.homeswitch.ui.MorphDiff;

import static com.homeswitch.launcher.IslandInfoRules.HOUR;
import static com.homeswitch.launcher.IslandInfoRules.MINUTE;

public final class IslandInfoTest {
    public static void main(String[] args) {
        diff("9:41", "9:42", 3, 0, 1);
        diff("9:59", "10:00", 0, 0, 1);
        diff("45 min", "44 min", 1, 4, -1);
        diff("18°", "19°", 1, 1, 1);
        diff("-18°", "-19°", 2, 1, -1);
        diff("Cafe\u0301", "Cafe\u0301!", 4, 0, 0);
        diff("New Show · 9 min", "New Show · 10 min", 11, 4, 1);
        diff("⚡ Stage", "⚡ Storm", 4, 0, 0);
        diff("same", "same", 4, 0, 0);
        diff("", "new", 0, 0, 0);
        diff("rain", "train", 0, 4, 0);
        diff("12:00", "11:59", 1, 0, -1);
        diff("Stage 2", "Off until 20:30", 0, 0, 0);

        long start = 2 * HOUR, end = start + HOUR;
        equal(null, IslandInfoRules.loadShedding(start - HOUR - 1, start, end, 2, "20:30"));
        equal("Stage 2 in 60 min", IslandInfoRules.loadShedding(start - HOUR, start, end, 2, "20:30"));
        equal("Stage 2 in 45 min", IslandInfoRules.loadShedding(start - 45 * MINUTE + 1, start, end, 2, "20:30"));
        equal("Stage 2 in 1 min", IslandInfoRules.loadShedding(start - 1, start, end, 2, "20:30"));
        equal("Off until 20:30", IslandInfoRules.loadShedding(start, start, end, 2, "20:30"));
        equal(null, IslandInfoRules.loadShedding(end, start, end, 2, "20:30"));

        long interval = 15 * MINUTE, now = 100 * MINUTE;
        long[] ends = {105 * MINUTE, 120 * MINUTE, 135 * MINUTE, 150 * MINUTE, 165 * MINUTE, 180 * MINUTE};
        double[] dryToWet = {.1, .29, .3, .4, 0, .4};
        equal(120 * MINUTE, IslandInfoRules.rainOnset(now, false, interval, ends, dryToWet));
        equal(150 * MINUTE, IslandInfoRules.rainEnd(120 * MINUTE, interval, ends, dryToWet));
        equal(-1L, IslandInfoRules.rainOnset(now, true, interval, ends, dryToWet));
        equal(-1L, IslandInfoRules.rainOnset(now, false, interval, ends, new double[]{.3, .3}));
        equal(-1L, IslandInfoRules.rainOnset(now, false, interval, ends, new double[]{0, 0, 0, 0, 0, .3}));
        equal(160 * MINUTE, IslandInfoRules.rainOnset(now, false, interval, new long[]{175 * MINUTE}, new double[]{.3}));
        equal(-1L, IslandInfoRules.rainOnset(now, false, interval, ends, new double[]{Double.NaN}));
        System.out.println("Island text morph and forecast rules passed");
    }

    private static void diff(String before, String after, int prefix, int suffix, int direction) {
        MorphDiff diff = new MorphDiff(before, after);
        equal(prefix, diff.prefix);
        equal(suffix, diff.suffix);
        equal(direction, diff.direction);
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual))
            throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
