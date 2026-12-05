package com.homeswitch.launcher;

/**
 * Retry spacing for background refreshes that failed: 5 min, 10, 20, 40 … capped at 6 hours.
 * Pure Java (no Android), tested on the Mac by home-launcher/test/FeedRulesTest.java.
 */
final class Backoff {

    private Backoff() { }

    static final long BASE_MS = 5 * 60_000L;
    static final long MAX_MS = 6 * 3600_000L;

    /** How long to wait after the given number of consecutive failures (0 = no wait). */
    static long delayAfter(int failures) {
        return delayAfter(failures, BASE_MS, MAX_MS);
    }

    static long delayAfter(int failures, long base, long max) {
        if (failures <= 0) return 0;
        int shift = Math.min(failures - 1, 16);
        return Math.min(base << shift, max);
    }

    /** True when a retry is allowed now. A clock that jumped backwards also allows a retry. */
    static boolean mayRetry(long lastFailureAt, int failures, long now) {
        if (failures <= 0 || lastFailureAt <= 0) return true;
        if (now < lastFailureAt) return true;
        return now - lastFailureAt >= delayAfter(failures);
    }
}
