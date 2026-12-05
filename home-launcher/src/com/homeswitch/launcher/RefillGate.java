package com.homeswitch.launcher;

/** Coalesces requests from full-screen rotation and the regular feed refresh timer. */
final class RefillGate {
    private boolean running;
    private int failures;
    private long retryAt;

    synchronized boolean start(long now) {
        if (running || now < retryAt) return false;
        running = true;
        return true;
    }

    synchronized void finish(long now, boolean added) {
        failures = added ? 0 : Math.min(failures + 1, 17);
        retryAt = now + Backoff.delayAfter(Math.max(1, failures));
        running = false;
    }
}
