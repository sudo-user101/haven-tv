package com.homeswitch.launcher;

/** Startup estimate and fade timing for full-screen Up Next. */
final class FullNextTiming {
    static final int FADE_OUT_MS = 400;
    static final long MAX_EARLY_MS = 4000;
    static final long DEFAULT_STARTUP_MS = 2300;

    static long clampStartup(long startupMs) {
        return Math.max(600, Math.min(MAX_EARLY_MS, startupMs));
    }

    static long updateStartup(long estimateMs, long gapMs) {
        return clampStartup(Math.round(0.75 * clampStartup(estimateMs) + 0.25 * gapMs));
    }

    static long fadeDelay(long remainingMs, long countdownMs, long estimateMs) {
        long untilFade = remainingMs - clampStartup(estimateMs) - FADE_OUT_MS;
        return Math.min(countdownMs, Math.max(Math.max(0, countdownMs - MAX_EARLY_MS), untilFade));
    }
}
