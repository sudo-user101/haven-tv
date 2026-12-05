package com.homeswitch.launcher;

public final class PlaybackInputTest {
    public static void main(String[] args) {
        PlaybackInput.PausedRefresh idle = new PlaybackInput.PausedRefresh();
        long hour = PlaybackInput.PausedRefresh.IDLE_MS;
        check(!idle.update(true, false, 10), "Pausing starts the idle clock");
        check(!idle.update(true, false, hour + 10), "No rerank while the remote is idle");
        check(idle.update(true, true, hour + 11), "First movement after an hour refreshes");
        check(!idle.update(true, true, hour + 12), "Further button presses do not trigger a refresh");
        check(idle.update(false, false, 2 * hour + 12), "External resume after a long pause refreshes once");
        check(!idle.update(false, false, 2 * hour + 13), "Playing the track does not retrigger");

        check(PlaybackInput.toggleOnKeyDown(true, 0), "OK toggles on initial key-down");
        check(PlaybackInput.toggleOnKeyDown(true, 0), "Another OK immediately toggles again");
        check(!PlaybackInput.toggleOnKeyDown(true, 1), "Held OK does not repeat");
        check(!PlaybackInput.toggleOnKeyDown(false, 0), "OK key-up does nothing");

        PlaybackBackStack<String> back = new PlaybackBackStack<>();
        for (int i = 1; i <= 4; i++) back.push("item-" + i, i * 1234);
        for (int i = 4; i >= 2; i--) {
            PlaybackBackStack.Entry<String> entry = back.pop();
            check(("item-" + i).equals(entry.item) && entry.position == i * 1234, "Previous restores item and position");
            check((i == 2 ? "No more back" : (i - 2) + " back left").equals(back.alert()), "Remaining count");
        }
        check(back.pop() == null && "No more back".equals(back.alert()), "Only three previous items");
        back.push("new session", 0);
        back.clear();
        check(back.pop() == null, "A new full-screen session starts empty");

        back.revisitFrom("interrupted song", 45_000);
        PlaybackBackStack.Entry<String> resumed = back.takeQuickReturn(10_000);
        check(resumed != null && resumed.item.equals("interrupted song") && resumed.position == 45_000,
                "A quick like and Next resumes the song that was interrupted");
        check(back.takeQuickReturn(0) == null, "Forward target is consumed");
        back.revisitFrom("original song", 45_000);
        check(back.takeQuickReturn(10_001) == null, "Longer playback returns to recommendations");
        back.revisitFrom("original song", 45_000);
        check(back.takeQuickReturn(3_000) != null, "A quick replay returns even without a like");
        check(!PlaybackBackStack.restartCurrent(3_000) && PlaybackBackStack.restartCurrent(45_000),
                "Previous steps back near the start and restarts a song already underway");

        PlaybackInput.DislikeCountdown dislike = new PlaybackInput.DislikeCountdown();
        check(dislike.start(100) == 15_100, "Dislike starts a 15-second countdown");
        check(!dislike.ready(15_099, false), "Dislike never advances early");
        check(dislike.ready(15_100, false), "Dislike advances at the deadline");
        check(dislike.ready(100, true), "OK can advance immediately");
        for (String cancellation : new String[]{"Back", "Down", "Clear vote", "Natural end"}) {
            dislike.start(16_000);
            dislike.cancel();
            check(!dislike.ready(32_000, false) && !dislike.ready(32_000, true), cancellation + " only cancels the timer");
        }

        FullPlayback early = new FullPlayback(0, 100_000);
        check(!early.skipped(FullPlayback.Reason.NEXT, true), "Dislike advance does not record a full skip");
        check(early.skipped(FullPlayback.Reason.NEXT, false), "Manual Next keeps the early skip rule");
        check(!early.skipped(FullPlayback.Reason.PREVIOUS, false), "Previous does not record a full skip");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
