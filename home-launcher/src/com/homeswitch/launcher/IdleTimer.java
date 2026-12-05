package com.homeswitch.launcher;

/** Monotonic deadline for an uninterrupted, visible home session. */
final class IdleTimer {
    static final long IDLE_LOW_POWER_MS = 32 * 60_000L;
    private long deadline = Long.MAX_VALUE;

    void visible(boolean visible, long now) {
        if (!visible) deadline = Long.MAX_VALUE;
        else if (deadline == Long.MAX_VALUE) activity(now);
    }

    void activity(long now) { deadline = now + IDLE_LOW_POWER_MS; }
    long deadline() { return deadline; }
    boolean idleFor(long now, long duration) {
        return deadline != Long.MAX_VALUE && now >= deadline - IDLE_LOW_POWER_MS + duration;
    }
    boolean expired(long now) { return now >= deadline; }
}
