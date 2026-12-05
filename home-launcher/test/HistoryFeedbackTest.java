package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class HistoryFeedbackTest {
    private static final long NOW = 200 * ForYou.DAY;
    private static final ForYou.Item ITEM = new ForYou.Item("youtube:video", "channel", "drama", "creator",
            "tile", 0, 0);

    public static void main(String[] args) {
        playback();
        votes();
        retention();
        System.out.println("Full-screen playback, feedback and retention passed.");
    }

    private static void playback() {
        FullPlayback playback = new FullPlayback(40_000, 100_000);
        playback.sample(40_900, 100_000);
        playback.sample(90_000, 100_000);
        playback.sample(91_100, 100_000);
        playback.sample(12_000, 100_000);
        playback.sample(15_000, 100_000);
        playback.discontinuity();
        playback.sample(16_000, 100_000);
        check(playback.startMs == 40_000 && playback.playedMs == 2_000,
                "Only forward deltas below three seconds count, starting at the first frame");
        outcome(playback, FullPlayback.Reason.NEXT, false, null, true);
        outcome(playback, FullPlayback.Reason.NEXT, true, FullPlayback.Completion.OPENED, false);
        outcome(playback, FullPlayback.Reason.EXIT, false, null, false);
        outcome(playback, FullPlayback.Reason.ERROR, false, null, false);
        outcome(playback, FullPlayback.Reason.ENDED, false, FullPlayback.Completion.COMPLETED, false);
        outcome(watched(10_000, 100_000), FullPlayback.Reason.EXIT, false, FullPlayback.Completion.PARTIAL, false);
        outcome(watched(14_999, 20_000), FullPlayback.Reason.NEXT, false, null, true);
        outcome(watched(15_000, 200_000), FullPlayback.Reason.NEXT, false, FullPlayback.Completion.OPENED, false);
        outcome(watched(15_000, 100_000), FullPlayback.Reason.NEXT, false, FullPlayback.Completion.PARTIAL, false);
        outcome(watched(50_000, 100_000), FullPlayback.Reason.ERROR, false, FullPlayback.Completion.MOSTLY, false);
        outcome(watched(90_000, 100_000), FullPlayback.Reason.EXIT, false, FullPlayback.Completion.COMPLETED, false);
    }

    private static FullPlayback watched(long played, long duration) {
        FullPlayback playback = new FullPlayback(0, 0);
        for (long at = 1_000; at < played; at += 1_000) playback.sample(at, duration);
        playback.sample(played, duration);
        return playback;
    }

    private static void outcome(FullPlayback playback, FullPlayback.Reason reason, boolean disliked,
                                FullPlayback.Completion completion, boolean skipped) {
        check(playback.completion(reason, disliked) == completion && playback.skipped(reason, disliked) == skipped,
                reason + " at " + playback.playedMs + " ms");
    }

    private static void votes() {
        Map<String, ForYou> scopes = new HashMap<>();
        ForYou first = new ForYou(), second = new ForYou(), otherMode = new ForYou();
        scopes.put(ModeTastes.scope("first", "wife"), first);
        scopes.put(ModeTastes.scope("second", "wife"), second);
        scopes.put(ModeTastes.scope("first", "guest"), otherMode);
        check(scopes.size() == 3, "Same-named modes in different profiles are separate");
        String key = ITEM.keys[0];
        ForYou.Vote like = first.toggleVote(ITEM, 1, NOW);
        equal(like.deltas.get(key).affinity, 5);
        equal(like.deltas.get(key).session, 2);
        first.applyVote(like);
        equal(first.affinity(key, NOW), 7);

        ForYou.Vote dislike = first.toggleVote(ITEM, -1, NOW);
        equal(dislike.deltas.get(key).affinity, -6);
        equal(dislike.deltas.get(key).session, -3);
        first.applyVote(dislike);
        check(first.vote(ITEM.id) == -1, "Dislike replaces Like");
        check(first.pick(Collections.singletonList(ITEM), null, NOW, new Random(1)) == null,
                "Disliked item is excluded");
        check(first.pickNextVideo(Collections.singletonList(ITEM), null, NOW, new Random(1)) == null,
                "Up Next fallbacks also exclude the item");
        ForYou.Item sameChannel = new ForYou.Item("youtube:other", ITEM.channel, ITEM.genre, "creator", "tile", 0, 0);
        check(first.pick(Collections.singletonList(sameChannel), null, NOW, new Random(1)) == sameChannel,
                "Other videos from the same channel are eligible");
        check(second.pick(Collections.singletonList(ITEM), null, NOW, new Random(1)) == ITEM
                && otherMode.vote(ITEM.id) == 0, "Feedback is isolated by profile and mode");
        PlaybackInput.DislikeCountdown countdown = new PlaybackInput.DislikeCountdown();
        countdown.start(100);
        check(!countdown.ready(15_099, false), "Feedback alone never advances playback early");
        countdown.cancel();
        check(first.vote(ITEM.id) == -1, "Cancelling Up Next preserves the recorded dislike");
        ForYou.Vote clear = first.toggleVote(ITEM, -1, NOW);
        first.applyVote(clear);
        first.applyVote(clear);
        equal(first.affinity(key, NOW), 0);
        check(first.vote(ITEM.id) == 0, "Pressing the same vote clears it once");

        ForYou expected = new ForYou();
        first.affinities.put(key, new ForYou.Affinity(11, NOW));
        expected.affinities.put(key, new ForYou.Affinity(11, NOW));
        like = first.toggleVote(ITEM, 1, NOW);
        equal(like.deltas.get(key).affinity, 1);
        first.applyVote(like);
        long later = NOW + ForYou.DAY;
        first.record(ITEM, ForYou.Signal.FULL_PROGRESS, .5, later);
        expected.record(ITEM, ForYou.Signal.FULL_PROGRESS, .5, later);
        first.applyVote(first.toggleVote(ITEM, 1, later));
        equal(first.affinity(key, later + ForYou.SESSION), expected.affinity(key, later + ForYou.SESSION));
    }

    private static void retention() {
        List<HistoryRetention.Row> rows = new ArrayList<>();
        long cutoff = NOW - HistoryRetention.MAX_AGE;
        rows.add(new HistoryRetention.Row("recent", cutoff + 1));
        rows.add(new HistoryRetention.Row("boundary", cutoff));
        rows.add(new HistoryRetention.Row("old", cutoff - 1));
        check(HistoryRetention.expired(rows, NOW).equals(Arrays.asList("old")), "Rows older than 180 days expire on age alone");
        rows.clear();
        for (int i = 0; i <= HistoryRetention.KEEP; i++)
            rows.add(new HistoryRetention.Row(String.format("r%05d", i), NOW - i));
        Collections.shuffle(rows, new Random(1));
        check(HistoryRetention.expired(rows, NOW).equals(Arrays.asList("r20000")), "Recent rows beyond 20,000 expire on count alone (oldest first)");
    }

    private static void equal(double actual, double expected) {
        check(Math.abs(actual - expected) < .00001, actual + " != " + expected);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
