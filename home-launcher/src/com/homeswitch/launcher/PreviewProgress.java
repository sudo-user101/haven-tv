package com.homeswitch.launcher;

/** Both inputs are bounded below completion, which belongs to the first visible frame. */
final class PreviewProgress {
    private float target;

    void reset() { target = 0; }

    float update(long elapsedMs, long expectedMs, float loaded) {
        float elapsed = Math.max(0, elapsedMs) / (float) Math.max(1, expectedMs);
        float estimate = elapsed <= 1 ? .85f * elapsed : .85f + .12f * (1 - 1 / elapsed);
        float measured = Float.isNaN(loaded) ? 0 : .99f * Math.max(0, Math.min(1, loaded));
        target = Math.max(target, Math.max(estimate, measured));
        return target;
    }
}
