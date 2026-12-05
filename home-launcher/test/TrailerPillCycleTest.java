package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Objects;
import java.util.Random;

final class TrailerPillCycleTest {
    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }

    public static void main(String[] args) {
        explanations();
        songExplanation();
        equal(8_000L, TrailerPillCycle.titleDuration(0));
        equal(8_350L, TrailerPillCycle.titleDuration(1));
        equal(19_900L, TrailerPillCycle.titleDuration(34));
        equal(20_000L, TrailerPillCycle.titleDuration(35));

        TrailerPillCycle cycle = cycle(false);
        equal("X", cycle.update(0, "X", null, 0, null));
        equal(Arrays.asList("title"), cycle.phasesShown());
        equal("X", cycle.update(8_349, "X", "Drama", 2024, "IMDb 7.8"));
        equal("Drama", cycle.update(8_350, "X", "Drama", 2024, "IMDb 7.8"));
        equal("Drama", cycle.update(14_349, "X", "Drama", 2024, "IMDb 7.8"));
        equal("2024", cycle.update(14_350, "X", "Drama", 2024, "IMDb 7.8"));
        equal("IMDb 7.8", cycle.update(19_350, "X", "Drama", 2024, "IMDb 7.8"));
        equal(null, cycle.update(24_350, "X", "Drama", 2024, "IMDb 7.8"));
        equal(Arrays.asList("title", "genre", "year", "rating", "time"), cycle.phasesShown());
        equal(null, cycle.update(144_349, "X", "Drama", 2024, "IMDb 7.8"));
        equal("X", cycle.update(144_350, "X", "Drama", 2024, "IMDb 7.8"));

        cycle.reset();
        equal("X", cycle.update(0, "X", null, 0, "IMDb 7.8"));
        equal("IMDb 7.8", cycle.update(8_350, "X", null, 0, "IMDb 7.8"));
        equal(null, cycle.update(13_350, "X", "Drama", 2024, "IMDb 7.8"));
        equal(Arrays.asList("title", "rating", "time"), cycle.phasesShown());
        equal("X", cycle.update(15_350, "X", "Drama", 2024, "IMDb 7.8"));
        equal("Drama", cycle.update(23_700, "X", "Drama", 2024, "IMDb 7.8"));
        equal("2024", cycle.update(29_700, "X", "Drama", 2024, "IMDb 7.8"));
        equal("2025", cycle.update(30_000, "X", "Drama", 2025, "IMDb 7.8"));
        equal("IMDb 7.8", cycle.update(34_700, "X", "Drama", 2025, "IMDb 7.8"));

        cycle.reset();
        equal("X", cycle.update(0, "X", null, 0, null));
        equal(null, cycle.update(8_350, "X", null, 0, null));
        equal(null, cycle.update(9_000, "X", null, 2024, null));
        equal("X", cycle.update(11_000, "X", null, 2024, null));
        equal("2024", cycle.update(19_350, "X", null, 2024, null));
        equal(null, cycle.update(19_450, "X", null, 0, null));

        cycle = cycle(true);
        equal("🍿", cycle.update(0, "🍿", null, 0, null));
        equal("🍿", cycle.update(8_349, "🍿", null, 0, null));
        cycle.suspend();
        equal("🍿", cycle.update(10_000, "🍿", null, 0, null));
        equal(null, cycle.update(10_001, "🍿", null, 0, null));
        equal(null, cycle.update(310_000, "🍿", null, 0, null));
        equal("🍿", cycle.update(310_001, "🍿", null, 0, null));
    }

    static void explanations() {
        String reason = "Because you liked X";
        TrailerPillCycle cycle = cycle(false);
        equal("X", cycle.update(0, "X", "Comedy", 0, null, reason, false));
        equal("Comedy", cycle.update(8_350, "X", "Comedy", 0, null, reason, false));

        cycle.reset();
        equal("X", cycle.update(0, "X", "Comedy", 0, null, reason, true));
        equal(reason, cycle.update(8_350, "X", "Comedy", 0, null, reason, true));
        equal(reason, cycle.update(10_350, "X", "Comedy", 0, null, reason, true));
        cycle.suspend();
        equal(reason, cycle.update(50_000, "X", "Comedy", 0, null, reason, true));
        equal("Comedy", cycle.update(52_000, "X", "Comedy", 0, null, reason, true));
        equal(null, cycle.update(58_000, "X", "Comedy", 0, null, reason, true));
        equal("X", cycle.update(178_000, "X", "Comedy", 0, null, reason, true));
        equal("Comedy", cycle.update(186_350, "X", "Comedy", 0, null, reason, true));

        cycle.reset();
        cycle.update(0, "X", "Comedy", 0, null, reason, true);
        equal(reason, cycle.update(8_350, "X", "Comedy", 0, null, reason, true));
        equal("Comedy", cycle.update(8_600, "X", "Comedy", 0, null, reason, false));
    }

    private static void songExplanation() {
        String reason = "Because you like X";
        TrailerPillCycle cycle = cycle(false);
        equal(null, cycle.updateExplanation(29_999, reason, false));
        equal(reason, cycle.updateExplanation(30_000, reason, true));
        equal(reason, cycle.updateExplanation(33_999, reason, true));
        equal(null, cycle.updateExplanation(34_000, reason, true));
        equal(null, cycle.updateExplanation(60_000, reason, true));
        cycle.reset();
        equal(reason, cycle.updateExplanation(30_000, reason, true));
        equal(null, cycle.updateExplanation(30_010, reason, false));
        equal(null, cycle.updateExplanation(60_010, reason, true));
    }

    private static TrailerPillCycle cycle(final boolean longest) {
        return new TrailerPillCycle(new Random() {
            @Override public int nextInt(int bound) {
                equal(180_001, bound);
                return longest ? bound - 1 : 0;
            }
        });
    }
}
