package com.homeswitch.launcher;

/** Samples absolute media position from the moment the full-screen frame is shown. */
final class FullPlayback {
    enum Reason { ENDED, NEXT, PREVIOUS, EXIT, ERROR }
    enum Completion { OPENED, PARTIAL, MOSTLY, COMPLETED }

    final long startMs;
    private long previousMs;
    long playedMs, durationMs;

    FullPlayback(long positionMs, long durationMs) {
        startMs = previousMs = positionMs;
        this.durationMs = durationMs;
    }

    void sample(long positionMs, long durationMs) {
        if (durationMs > 0) this.durationMs = durationMs;
        if (previousMs >= 0) {
            long delta = positionMs - previousMs;
            if (delta > 0 && delta < 3_000) playedMs += delta;
        }
        previousMs = positionMs;
    }

    void discontinuity() { previousMs = -1; }

    double fraction() { return durationMs > 0 ? Math.min(1, playedMs / (double) durationMs) : 0; }

    static boolean nativeAudioReady(boolean hasFrame, boolean buffering, boolean playing) {
        return hasFrame && !buffering && playing;
    }

    static boolean retryNativeAudio(int attempt) { return attempt == 0; }

    boolean skipped(Reason reason, boolean disliked) {
        return reason == Reason.NEXT && playedMs < 15_000 && !disliked;
    }

    Completion completion(Reason reason, boolean disliked) {
        return completion(reason, disliked, false);
    }

    Completion completion(Reason reason, boolean disliked, boolean mix) {
        if (!mix && reason == Reason.ENDED) return Completion.COMPLETED;
        if (skipped(reason, disliked)) return null;
        double fraction = fraction();
        if (fraction >= (mix ? .8 : .9)) return Completion.COMPLETED;
        if (mix ? playedMs >= 20 * 60_000L : fraction >= .5) return Completion.MOSTLY;
        if (fraction >= .1) return Completion.PARTIAL;
        return reason == Reason.NEXT ? Completion.OPENED : null;
    }
}
