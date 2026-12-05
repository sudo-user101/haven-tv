package com.homeswitch.airplay;

import java.util.ArrayDeque;

/**
 * Require Code: limits how fast anyone can guess the 4-digit code. No Android dependencies
 * (tested by test/CodeGuardTest.java).
 *
 * <p>Each code shown allows one attempt, so the guessing rate is the rate at which new codes are issued.
 * Before this guard only "6 codes per minute" applied: ~8,600 guesses a day, a ~58% chance of breaking a
 * 4-digit code within 24 hours. Now:
 * <ul>
 *   <li>at most {@link #MAX_CODES_PER_MINUTE} codes per minute (unchanged, stops screen flooding);</li>
 *   <li>{@link #FREE_FAILURES} wrong attempts are free (typos happen); every further wrong attempt locks
 *       code issuing for 1 min, then 2, 4, … up to {@link #MAX_LOCK_MS} (1 hour);</li>
 *   <li>a correct code resets the count.</li>
 * </ul>
 * Sustained guessing is then about one guess an hour (~0.24% a day), and each attempt puts a code on the TV.
 * The state survives receiver restarts (see {@link #state()} / {@link #restore}).
 */
final class CodeGuard {

    static final int MAX_CODES_PER_MINUTE = 6;
    static final int FREE_FAILURES = 3;
    static final long FIRST_LOCK_MS = 60_000L;
    static final long MAX_LOCK_MS = 60 * 60_000L;

    private final ArrayDeque<Long> issued = new ArrayDeque<>();
    private int failures;
    private long lockedUntil;

    /** May a new code be shown now? Records the issue if so. */
    synchronized boolean allowCode(long now) {
        if (now < lockedUntil) return false;
        while (!issued.isEmpty() && (now - issued.peekFirst() > 60_000L || now < issued.peekFirst())) issued.pollFirst();
        if (issued.size() >= MAX_CODES_PER_MINUTE) return false;
        issued.addLast(now);
        return true;
    }

    /** A wrong code (or a broken attempt) was submitted. */
    synchronized void failed(long now) {
        failures++;
        int over = failures - FREE_FAILURES;
        if (over > 0) lockedUntil = now + lockFor(over);
    }

    /** The code was right: the sender is remembered, start counting again. */
    synchronized void succeeded() {
        failures = 0;
        lockedUntil = 0;
    }

    /** Milliseconds left until a code may be issued again (0 = not locked). */
    synchronized long lockRemaining(long now) { return Math.max(0, lockedUntil - now); }

    synchronized int failures() { return failures; }

    static long lockFor(int over) {
        if (over <= 0) return 0;
        long ms = FIRST_LOCK_MS;
        for (int i = 1; i < over && ms < MAX_LOCK_MS; i++) ms *= 2;
        return Math.min(ms, MAX_LOCK_MS);
    }

    /** {failures, lockedUntil} for persisting. */
    synchronized long[] state() { return new long[]{failures, lockedUntil}; }

    /** Restores persisted state; a lock further away than the maximum (clock change) is clamped. */
    synchronized void restore(long savedFailures, long savedLockedUntil, long now) {
        failures = (int) Math.max(0, Math.min(savedFailures, 10_000));
        lockedUntil = Math.min(Math.max(0, savedLockedUntil), now + MAX_LOCK_MS);
    }
}
