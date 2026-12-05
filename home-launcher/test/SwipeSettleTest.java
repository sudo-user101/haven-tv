package com.homeswitch.launcher;

public final class SwipeSettleTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        SwipeSettle swipe = new SwipeSettle();
        check(swipe.move(100) == 3400 && swipe.pending(), "every move starts a time hold");
        check(swipe.move(220) == 3520, "a new move replaces the deadline");
        check(swipe.move(510) == 3810, "continued swiping restarts the whole hold");
        check(!swipe.settle(3400), "the first move's deadline was replaced");
        check(!swipe.settle(3809), "time stays visible for the full 3.3 seconds");
        check(swipe.settle(3810) && !swipe.pending(), "the sequence resumes at the deadline");
        check(!swipe.settle(3811), "settle runs only once");
        swipe.move(4000);
        swipe.cancel();
        check(!swipe.pending() && !swipe.settle(7300), "cancellation drops pending work");
        check(swipe.move(9000) == 12300, "an isolated move also gets the full hold");

        System.out.println("Swipe checks passed");
    }
}
