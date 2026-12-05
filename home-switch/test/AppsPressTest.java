package com.homeswitch.apps;

public final class AppsPressTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        String launcher = "com.homeswitch.launcher";
        check(AppsPress.homeBranch(launcher, launcher, false, false), "active launcher uses home");
        check(!AppsPress.homeBranch("com.homeswitch.apex", launcher, false, true), "active app beats cached home");
        check(!AppsPress.homeBranch(launcher, launcher, true, true), "translucent AppsActivity uses app");
        check(AppsPress.homeBranch(null, launcher, false, true), "missing root uses last home");
        check(!AppsPress.homeBranch(null, launcher, true, true), "missing root preserves app overlay route");

        AppsPress presses = new AppsPress();
        check(presses.gesture(null, 999, 0) == AppsPress.Gesture.IGNORE, "request ID required");
        check(presses.gesture("first", 1000, 0) == AppsPress.Gesture.SINGLE, "first press routed immediately");
        check(presses.gesture("first", 1100, 0) == AppsPress.Gesture.IGNORE, "duplicate ID ignored");
        check(presses.gesture("repeat", 1150, 1) == AppsPress.Gesture.IGNORE, "held key repeat ignored");
        check(presses.gesture("second", 1400, 0) == AppsPress.Gesture.DOUBLE, "400 ms is inclusive");
        check(presses.gesture("delayed", 1300, 0) == AppsPress.Gesture.IGNORE, "out-of-order press ignored");
        check(presses.gesture("third", 1450, 0) == AppsPress.Gesture.SINGLE, "pairs do not overlap");
        check(presses.gesture("too-late", 1851, 0) == AppsPress.Gesture.SINGLE, "401 ms starts a fresh pair");
        check(presses.gesture("inside", 2050, 0) == AppsPress.Gesture.DOUBLE, "second press inside the window");
        presses.gesture("picker", 2500, 0);
        presses.clearPair();
        check(presses.gesture("after-picker", 2600, 0) == AppsPress.Gesture.SINGLE, "picker press clears pending pair");

        check(AppsPress.action(false, -1, 1000) == AppsPress.Action.OPEN, "missing view opens");
        check(AppsPress.action(true, -1, 5000) == AppsPress.Action.IGNORE, "opening or closing view ignores press");
        check(AppsPress.action(true, 2000, 1900) == AppsPress.Action.IGNORE, "delayed request predates visible frame");
        check(AppsPress.action(true, 2000, 2599) == AppsPress.Action.IGNORE, "still inside visibility guard");
        check(AppsPress.action(true, 2000, 2600) == AppsPress.Action.CLOSE, "fresh press closes after 600 ms visible");
        System.out.println("All Apps press decisions passed.");
    }
}
