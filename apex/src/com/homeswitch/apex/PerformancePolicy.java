package com.homeswitch.apex;

/** Negative readings indicate unavailable data. Cooldowns apply independently to each app. */
final class PerformancePolicy {
    static final long INTERVAL_MS = 5 * 60_000L;
    static final long COOLDOWN_MS = 30 * 60_000L;
    static final int HOME_TRIM = 1, SWITCH_TRIM = 2;
    private static final long RENDERER_LIMIT_KB = 220 * 1024L, MEMORY_FLOOR_KB = 450 * 1024L;
    static final long LARGE_RENDERER_KB = 100L * 1024;
    private static final long WEB_TRIM_AT_KB = 500L * 1024;
    private static final double JANK_LIMIT = 25;
    private int highJankSamples;
    private long lastSampleAt = -1;

    int sample(long elapsed, long wall, boolean screenOn, boolean fullScreen, boolean idle,
               long rendererKb, long availableKb, double switchJank, long lastHomeTrim, long lastSwitchTrim) {
        if (!screenOn || fullScreen || !idle) {
            breakSequence();
            return 0;
        }
        if (lastSampleAt < 0 || elapsed <= lastSampleAt || elapsed - lastSampleAt >= 2 * INTERVAL_MS)
            highJankSamples = 0;
        lastSampleAt = elapsed;
        highJankSamples = highJank(switchJank) ? Math.min(2, highJankSamples + 1) : 0;
        int actions = 0;
        if (memoryPressure(rendererKb, availableKb) && due(wall, lastHomeTrim)) actions |= HOME_TRIM;
        if (highJankSamples >= 2 && due(wall, lastSwitchTrim)) actions |= SWITCH_TRIM;
        return actions;
    }

    void breakSequence() {
        highJankSamples = 0;
        lastSampleAt = -1;
    }

    static boolean webTrimPressure(long available, boolean screenOn) {
        return screenOn && available >= 0 && available < WEB_TRIM_AT_KB;
    }

    static boolean highJank(double percent) { return percent > JANK_LIMIT; }

    static boolean memoryPressure(long rendererKb, long availableKb) {
        return rendererKb > RENDERER_LIMIT_KB || availableKb >= 0 && availableKb < MEMORY_FLOOR_KB;
    }

    private static boolean due(long now, long previous) {
        return previous < 0 || now >= previous && now - previous >= COOLDOWN_MS;
    }
}
