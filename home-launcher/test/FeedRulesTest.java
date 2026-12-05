package com.homeswitch.launcher;

/** Refresh retry rules (Backoff.java). Runs on the Mac: ./scripts/test.sh */
public class FeedRulesTest {

    static int pass;

    public static void main(String[] a) {
        long m = 60_000L;
        check(Backoff.delayAfter(0) == 0, "no wait before any failure");
        check(Backoff.delayAfter(1) == 5 * m, "5 min after one failure");
        check(Backoff.delayAfter(2) == 10 * m, "10 min after two");
        check(Backoff.delayAfter(3) == 20 * m, "20 min after three");
        check(Backoff.delayAfter(7) == 320 * m, "320 min after seven");
        check(Backoff.delayAfter(8) == 360 * m, "capped at 6 h");
        check(Backoff.delayAfter(1000) == 360 * m, "no overflow for huge counts");
        check(Backoff.delayAfter(-3) == 0, "negative count = no wait");

        long t = 1_800_000_000_000L;
        check(Backoff.mayRetry(0, 0, t), "never failed: retry");
        check(!Backoff.mayRetry(t, 1, t + 4 * m), "one failure: not after 4 min");
        check(Backoff.mayRetry(t, 1, t + 5 * m), "one failure: yes after 5 min");
        check(!Backoff.mayRetry(t, 3, t + 19 * m), "three failures: not after 19 min");
        check(Backoff.mayRetry(t, 3, t + 20 * m), "three failures: yes after 20 min");
        check(!Backoff.mayRetry(t, 50, t + 5 * 3600_000L), "many failures: not before 6 h");
        check(Backoff.mayRetry(t, 50, t + 6 * 3600_000L), "many failures: yes at 6 h");
        check(Backoff.mayRetry(t, 4, t - 1000), "clock moved backwards: retry");
        check(Backoff.mayRetry(0, 4, t), "missing timestamp: retry");

        // Retrying in a tight loop (what the network callback used to cause) only gets through once per window.
        int allowed = 0, fails = 0;
        long last = 0;
        for (long now = t; now < t + 24 * 3600_000L; now += 10_000L) {      // every 10 s for a day
            if (Backoff.mayRetry(last, fails, now)) { allowed++; fails++; last = now; }
        }
        check(allowed <= 10, "a failing refresh runs at most ~10 times a day (was every few seconds): " + allowed);
        System.out.println("FeedRulesTest: ALL PASSED (" + pass + " checks)");
    }

    static void check(boolean ok, String what) {
        if (!ok) { System.out.println("FAILED: " + what); System.exit(1); }
        pass++;
    }
}
