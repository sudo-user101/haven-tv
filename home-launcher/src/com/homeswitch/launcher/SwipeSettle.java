package com.homeswitch.launcher;

/** A focus move replaces any earlier pending settle. Times use the monotonic UI clock. */
final class SwipeSettle {
    static final long TIME_AFTER_MOVE_MS = 3300;
    private long due = Long.MAX_VALUE;

    long move(long now) {
        due = now + TIME_AFTER_MOVE_MS;
        return due;
    }

    boolean pending() { return due != Long.MAX_VALUE; }

    boolean settle(long now) {
        if (!pending() || now < due) return false;
        due = Long.MAX_VALUE;
        return true;
    }

    void cancel() {
        due = Long.MAX_VALUE;
    }
}
