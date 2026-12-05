package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.Random;

public final class ForYouTest {
    private static final long NOW = 20 * ForYou.DAY;
    private static final ForYou.Item A = item("a", "a", "drama");
    private static final ForYou.Item B = item("b", "b", "comedy");

    public static void main(String[] args) {
        ForYou feed = new ForYou();
        // The dock is wallpaper: showing, half-watching or skipping there teaches nothing.
        feed.record(A, ForYou.Signal.IMPRESSION, 1, NOW);
        feed.record(A, ForYou.Signal.IMPRESSION, 1, NOW);
        feed.record(A, ForYou.Signal.HOME_WATCH, .5, NOW);
        feed.record(A, ForYou.Signal.HOME_SKIP, 1, NOW);
        equal(feed.affinity("channel:a", NOW), 0);
        // Full screen learns by how much was watched: 60 % = "mostly" (+2, plus a half-weight session boost).
        feed.record(A, ForYou.Signal.FULL_PROGRESS, .6, NOW);
        equal(feed.affinity("channel:a", NOW), 3);
        equal(feed.affinity("genre:drama", NOW), 2.1);
        equal(feed.affinity("kind:creator", NOW), 1.5);
        equal(feed.affinity("provider:tile", NOW), 1.2);
        feed.record(A, ForYou.Signal.FULL_PROGRESS, .05, NOW);
        equal(feed.affinity("channel:a", NOW), 3);                       // a glance counts for nothing
        feed.record(A, ForYou.Signal.OPEN, 1, NOW);
        equal(feed.affinity("genre:drama", NOW), 2.1);
        equal(feed.affinity("channel:a", NOW), 7.5);
        // A quick Next only dents this session, never the long-term taste.
        feed.record(A, ForYou.Signal.FULL_SKIP, 1, NOW);
        equal(feed.affinity("channel:a", NOW), 7);
        equal(feed.affinity("channel:a", NOW + 14 * ForYou.DAY), 2.5);
        equal(ForYou.tier(.95), 3);
        equal(ForYou.tier(.3), .5);

        feed.reset();
        feed.record(B, ForYou.Signal.FULL_PLAYING, 1, NOW);
        feed.record(B, ForYou.Signal.FULL_PLAYING, 1, NOW);
        equal(feed.affinity("channel:b", NOW), 3);                       // a full-screen replay (+2)

        feed.reset();
        feed.record(A, ForYou.Signal.FULL_PROGRESS, 1, NOW);
        if (feed.pick(Collections.singletonList(A), null, NOW + 6 * ForYou.DAY, new Random(1)) != null)
            throw new AssertionError("Watched item repeated");
        if (feed.pick(Collections.singletonList(A), null, NOW + 7 * ForYou.DAY, new Random(1)) != A)
            throw new AssertionError("Watched exclusion failed to expire");
        Random random = new Random(293);
        int explored = 0;
        for (int i = 0; i < 1000; i++)
            if (feed.pick(Arrays.asList(A, B), null, NOW + 7 * ForYou.DAY, random) == B) explored++;
        if (explored < 150 || explored > 250) throw new AssertionError("Exploration count " + explored);

        feed.reset();
        ForYou.Item sameChannel = item("another", "a", "other");
        ForYou.Item sameGenre = item("genre", "c", "drama");
        feed.record(A, ForYou.Signal.IMPRESSION, 1, NOW);
        if (feed.pick(Collections.singletonList(sameChannel), A, NOW, random) != null)
            throw new AssertionError("Consecutive channel");
        feed.record(item("second", "b", "drama"), ForYou.Signal.IMPRESSION, 1, NOW);
        if (feed.pick(Collections.singletonList(sameGenre), null, NOW, random) != null)
            throw new AssertionError("Third consecutive genre");
        feed.record(sameChannel, ForYou.Signal.IMPRESSION, 1, NOW);
        feed.record(B, ForYou.Signal.IMPRESSION, 1, NOW);
        if (feed.pick(Collections.singletonList(A), B, NOW, random) != null)
            throw new AssertionError("Third channel in the last eight");
        feed.reset();
        if (!feed.affinities.isEmpty() || !feed.history.isEmpty()
                || feed.pick(Collections.singletonList(A), null, NOW, random) != A)
            throw new AssertionError("Reset did not clear all state");
        System.out.println("For You ranking passed (" + explored + " explorations in 1,000 picks).");
    }

    private static ForYou.Item item(String id, String channel, String genre) {
        return new ForYou.Item(id, channel, genre, "creator", "tile", 100, NOW);
    }

    private static void equal(double actual, double expected) {
        if (Math.abs(actual - expected) > 0.00001) throw new AssertionError(actual + " != " + expected);
    }
}
