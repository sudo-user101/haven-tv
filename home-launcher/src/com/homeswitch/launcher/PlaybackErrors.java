package com.homeswitch.launcher;

/** One retry on the original route, then one attempt on the alternate route if available. */
final class PlaybackErrors {
    enum Step { RETRY, ALTERNATE, EXHAUSTED }

    private int failures;

    void reset() { failures = 0; }

    Step failed(boolean alternateAvailable) {
        int attempt = failures++;
        if (attempt == 0) return Step.RETRY;
        if (attempt == 1 && alternateAvailable) return Step.ALTERNATE;
        return Step.EXHAUSTED;
    }
}
