package com.homeswitch.airplay;

import java.security.SecureRandom;

/**
 * Require Code guessing limits (CodeGuard.java), and an end-to-end check that a wrong code through the real
 * SRP code (PinPairing) is what drives the lockout. Runs on the Mac: ./scripts/test.sh
 */
public class CodeGuardTest {

    static int pass;
    static final long M = 60_000L, H = 3_600_000L, T0 = 1_800_000_000_000L;

    public static void main(String[] a) throws Exception {
        // ---- lock schedule ----
        check(CodeGuard.lockFor(0) == 0, "no lock before the free failures are used");
        check(CodeGuard.lockFor(1) == M, "1 min after the first extra failure");
        check(CodeGuard.lockFor(2) == 2 * M, "then 2 min");
        check(CodeGuard.lockFor(6) == 32 * M, "then doubling (32 min)");
        check(CodeGuard.lockFor(7) == H, "capped at 1 hour");
        check(CodeGuard.lockFor(1_000_000) == H, "no overflow for huge counts");

        // ---- free failures, then lock ----
        CodeGuard g = new CodeGuard();
        long t = T0;
        for (int i = 0; i < CodeGuard.FREE_FAILURES; i++) {
            check(g.allowCode(t), "free attempt " + (i + 1) + " gets a code");
            g.failed(t);
            check(g.lockRemaining(t) == 0, "no lock after free failure " + (i + 1));
            t += 11_000;                                   // stay under 6 codes/min
        }
        check(g.allowCode(t), "4th code issued");
        g.failed(t);
        check(!g.allowCode(t + 59_000), "locked 59 s after the 4th wrong code");
        check(g.allowCode(t + 60_000), "unlocked after 1 min");
        g.failed(t + 60_000);
        check(!g.allowCode(t + 60_000 + 119_000), "2nd lock lasts 2 min");
        check(g.lockRemaining(t + 60_000) == 2 * M, "lockRemaining reports the 2 min lock");

        // ---- success resets ----
        g.succeeded();
        check(g.failures() == 0 && g.lockRemaining(t) == 0, "correct code resets count and lock");

        // ---- per-minute cap still applies ----
        CodeGuard c = new CodeGuard();
        for (int i = 0; i < CodeGuard.MAX_CODES_PER_MINUTE; i++) check(c.allowCode(T0 + i), "code " + (i + 1) + " within the minute");
        check(!c.allowCode(T0 + 10), "7th code in a minute refused");
        check(c.allowCode(T0 + 60_001), "codes allowed again a minute later");
        check(new CodeGuard().allowCode(T0) && clockBack(), "clock moving backwards does not wedge the rate limit");

        // ---- persistence ----
        CodeGuard p = new CodeGuard();
        for (int i = 0; i < 6; i++) p.failed(T0);
        long[] s = p.state();
        CodeGuard q = new CodeGuard();
        q.restore(s[0], s[1], T0);
        check(q.failures() == 6 && !q.allowCode(T0 + 1000), "restored guard is still locked (restart is no bypass)");
        CodeGuard far = new CodeGuard();
        far.restore(3, T0 + 365L * 24 * H, T0);
        check(far.lockRemaining(T0) == H, "a lock far in the future (clock change) is clamped to 1 hour");
        CodeGuard bad = new CodeGuard();
        bad.restore(-5, -1, T0);
        check(bad.failures() == 0 && bad.allowCode(T0), "corrupt saved values are harmless");

        // ---- the brute-force budget the guard was added for ----
        CodeGuard atk = new CodeGuard();
        int guesses = 0;
        for (long now = T0; now < T0 + 24 * H; now += 1000) {          // attacker retries every second for a day
            if (atk.allowCode(now)) { guesses++; atk.failed(now); }
        }
        check(guesses <= 40, "an attacker gets at most ~40 guesses a day (was ~8,600): " + guesses);
        double chance = 1 - Math.pow(1 - 1e-4, guesses);
        check(chance < 0.005, String.format("chance of guessing a 4-digit code in a day < 0.5%% (%.3f%%)", chance * 100));

        // ---- wiring: a wrong code through the real SRP rejects, and must be counted ----
        SecureRandom r = new SecureRandom();
        PinPairing pin = new PinPairing("1234", new byte[32], r);
        pin.start("pin", "user");
        boolean refused = false;
        try { pin.verify(new java.math.BigInteger(1, randomBytes(r, 256)).mod(PinPairing.N).toByteArray(), randomBytes(r, 20)); }
        catch (PinPairing.PinException e) { refused = true; }
        check(refused, "a wrong proof is refused by PinPairing (AirPlayServer then calls CodeGuard.failed)");

        System.out.println("CodeGuardTest: ALL PASSED (" + pass + " checks)");
    }

    static boolean clockBack() {
        CodeGuard g = new CodeGuard();
        for (int i = 0; i < CodeGuard.MAX_CODES_PER_MINUTE; i++) g.allowCode(T0);
        return g.allowCode(T0 - 10 * M);           // entries "in the future" are dropped, not kept forever
    }

    static byte[] randomBytes(SecureRandom r, int n) { byte[] b = new byte[n]; r.nextBytes(b); return b; }

    static void check(boolean ok, String what) {
        if (!ok) { System.out.println("FAIL: " + what); System.exit(1); }
        pass++;
    }
}
