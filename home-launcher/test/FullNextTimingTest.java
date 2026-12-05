package com.homeswitch.launcher;

public final class FullNextTimingTest {
    public static void main(String[] args) {
        long estimate = FullNextTiming.DEFAULT_STARTUP_MS;
        check(2300, estimate, "default startup");
        check(2500, FullNextTiming.updateStartup(estimate, 3100), "EMA gives the sample one-quarter weight");
        check(2075, FullNextTiming.updateStartup(estimate, 1400), "EMA tracks faster starts");
        check(600, FullNextTiming.updateStartup(600, 0), "minimum estimate");
        check(4000, FullNextTiming.updateStartup(3900, 6000), "maximum estimate");
        check(600, FullNextTiming.clampStartup(500), "persisted estimate below minimum");
        check(4000, FullNextTiming.clampStartup(4200), "persisted estimate above maximum");
        check(9300, FullNextTiming.fadeDelay(12000, 10000, estimate), "reserve startup plus fade");
        check(10000, FullNextTiming.fadeDelay(12000, 10000, 600), "keep the original deadline when earlier");
        check(9600, FullNextTiming.fadeDelay(12000, 10000, 2000), "fade counts toward the lead");
        check(0, FullNextTiming.fadeDelay(2700, 2700, estimate), "fade at the threshold");
        check(0, FullNextTiming.fadeDelay(1000, 1000, estimate), "fade now when already inside the threshold");
        check(6000, FullNextTiming.fadeDelay(1000, 10000, estimate), "start at most four seconds before countdown ends");
        check(6000, FullNextTiming.fadeDelay(2000, 10000, 9037), "cap early switch with a stale estimate");
        System.out.println("FullNextTimingTest passed");
    }

    private static void check(long expected, long actual, String message) {
        if (expected != actual) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
    }
}
