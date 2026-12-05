package com.homeswitch.launcher;

/** Estimate the remaining warm-up and buffer wait from real playback samples. */
final class PreviewEta {
    private double eta, previousAhead, rate;
    private long previousAt, startedAt, expectedMs;
    private boolean playRequested;

    void reset(long now, long expectedMs) {
        startedAt = now;
        this.expectedMs = expectedMs;
        eta = Double.NaN;
        resetSamples();
        playRequested = false;
    }

    void resetSamples() {
        previousAt = -1;
        rate = Double.NaN;
    }

    boolean sample(long now, double warmupMs, double aheadSeconds, double requiredSeconds) {
        if (playRequested) return false;
        if (Double.isFinite(aheadSeconds)) {
            if (now == previousAt) return false;
            if (previousAt >= 0) {
                double observed = (aheadSeconds - previousAhead) * 1000 / (now - previousAt);
                rate = Double.isNaN(rate) ? observed : .7 * rate + .3 * observed;
            }
            previousAt = now;
            previousAhead = aheadSeconds;
        }
        double missing = requiredSeconds - aheadSeconds;
        double bufferMs = Double.NaN;
        if (missing <= 0) bufferMs = 0;
        else if (rate > 0) bufferMs = 1000 * missing / rate;
        else if (Double.isFinite(aheadSeconds) && expectedMs > 0) {
            bufferMs = Math.max(0, expectedMs - (now - startedAt));
        }
        double estimate = Math.max(warmupMs, bufferMs);
        if (Double.isFinite(estimate)) {
            eta = smooth(eta, estimate);
        } else {
            // PLAYING has begun, but a measured ETA is not yet available.
            playRequested = true;
            return true;
        }
        playRequested = ready(eta);
        return playRequested;
    }

    static double smooth(double previous, double next) {
        if (!Double.isFinite(previous)) return next;
        return Math.min(previous + 500, .65 * previous + .35 * next);
    }

    static boolean ready(double eta) { return eta <= 3000; }
}
