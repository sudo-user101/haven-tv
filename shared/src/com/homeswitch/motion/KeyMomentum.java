package com.homeswitch.motion;

public final class KeyMomentum {
    public static final int ACCELERATE_MS = 600;
    public static final int FAST_SETTLE_MS = 180;

    private static final int FULL_SPEED_MS = 1100;

    private KeyMomentum() {}

    public static int settle(long heldMs, boolean reduced) {
        if (reduced) return 150;
        float progress = Math.min(1f, Math.max(0f, (heldMs - ACCELERATE_MS) / (float) (FULL_SPEED_MS - ACCELERATE_MS)));
        return Math.round(Spring.FOCUS + (FAST_SETTLE_MS - Spring.FOCUS) * progress);
    }
    public static int steps(int repeat, long heldMs, boolean reduced) {
        if (reduced || repeat == 0 || heldMs < ACCELERATE_MS) return 1;
        int every = heldMs < FULL_SPEED_MS ? 3 : 2;
        return repeat % every == 0 ? 2 : 1;
    }
}
