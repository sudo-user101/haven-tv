package com.homeswitch.launcher;

public final class IdleTimerTest {
    public static void main(String[] args) {
        IdleTimer timer = new IdleTimer();
        long limit = 32 * 60_000L;
        check(!timer.expired(limit), "hidden time does not count");
        timer.visible(true, 100);
        timer.visible(true, 200);
        check(!timer.expired(limit + 99), "one millisecond early");
        check(timer.expired(limit + 100), "expires at 32 minutes");
        timer.activity(limit + 100);
        check(!timer.expired(2 * limit + 99), "activity resets deadline");
        check(timer.expired(2 * limit + 100), "new deadline is exact");
        timer.visible(false, 2 * limit + 100);
        check(!timer.expired(3 * limit), "hiding clears the deadline");
        timer.visible(true, 3 * limit);
        check(!timer.expired(4 * limit - 1), "return gets a full interval");
        check(timer.expired(4 * limit), "return deadline");
        System.out.println("IdleTimerTest passed");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
