package com.homeswitch.launcher;

public final class HomeReturnTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        HomeReturn lifecycle = new HomeReturn();
        check(!lifecycle.resume(), "cold start has no return animation");
        lifecycle.pause(true);
        check(lifecycle.soft() && !lifecycle.resume(), "overlay preserves the session");
        lifecycle.pause(false);
        lifecycle.overlayOpened();
        check(lifecycle.soft() && !lifecycle.resume(), "overlay can arrive during the pause grace period");

        lifecycle.pause(true);
        lifecycle.stop();
        lifecycle.overlayOpened();
        check(!lifecycle.soft(), "stop supersedes overlay hints");
        check(lifecycle.resume(), "first resume after stop animates");
        check(!lifecycle.resume(), "return animates once");

        lifecycle.pause(false);
        check(!lifecycle.soft(), "app pause requires teardown");
        lifecycle.stop();
        check(lifecycle.resume(), "app return animates");

        check(HomeReturn.remaining(0f, false) == 1f, "entrance starts at full offset");
        check(HomeReturn.remaining(.25f, false) == .75f, "entrance approaches rest");
        check(HomeReturn.remaining(.25f, true) == 0f, "cancellation snaps to rest");
        check(HomeReturn.remaining(1f, true) == 0f, "completion leaves the same state");
    }
}
