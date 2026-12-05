package com.homeswitch.launcher;

public final class IslandTest {
    public static void main(String[] args) {
        Island island = new Island();
        island.put(activity("clock", Island.Kind.AMBIENT, 20, 0, Long.MAX_VALUE, 0));
        check(island, 0, "clock", false);
        island.put(activity("context", Island.Kind.CONTEXT, 8, 0, Long.MAX_VALUE, 1000));
        long morph = Island.MORPH_MS;
        if (morph != 350) throw new AssertionError("The pill state gate must be 350 ms");
        check(island, morph - 1, "clock", false);
        check(island, morph, "context", false);
        long live = morph + 1000;
        island.put(activity("live", Island.Kind.LIVE, 4, morph + 1, Long.MAX_VALUE, 0));
        check(island, live - 1, "context", false);
        check(island, live, "live", true);
        long collapsed = live + Island.EXPAND_MS;
        check(island, collapsed - 1, "live", true);
        check(island, collapsed, "live", false);
        long alert = collapsed + morph;
        island.put(activity("alert", Island.Kind.ALERT, 2, collapsed + 1, 9000, 0));
        check(island, alert - 1, "live", false);
        check(island, alert, "alert", true);
        island.put(activity("queued", Island.Kind.ALERT, 1, alert + 1, 30000, 0));
        check(island, 9000, "alert", true);
        check(island, alert + Island.EXPAND_MS, "queued", true);
        long restored = alert + 2 * Island.EXPAND_MS;
        check(island, restored, "live", false);
        island.remove("live");
        check(island, restored + morph, "context", false);
        island.remove("context");
        check(island, restored + morph + 999, "context", false);
        check(island, restored + morph + 1000, "clock", false);
        liveUpdates();
        doorbellPreempts();
        cameraPreview();
        timeAfterMove();
        briefAlert();
        System.out.println("Island scheduling passed.");
    }

    private static void briefAlert() {
        Island island = new Island();
        island.put(activity("live", Island.Kind.LIVE, 0, 0, 30_000, 0));
        check(island, 0, "live", true);
        island.put(Island.briefAlert("mode", null, "Guest Mode", 1, 3_000));
        check(island, 1, "mode", true);
        check(island, 3_000, "mode", true);
        check(island, 3_001, "live", false);
        island.put(Island.briefAlert("mode", null, "Wife Mode", 3_002, 3_000));
        check(island, 3_002, "mode", true);
        island.put(Island.briefAlert("mode", null, "Person 1", 4_000, 3_000));
        if (!"Person 1".equals(island.update(4_000).title))
            throw new AssertionError("A new mode replaces the previous announcement");
        island.remove("mode");
        check(island, 4_001, "live", false);
    }

    private static void timeAfterMove() {
        Island island = new Island();
        Island.Activity clock = activity("clock", Island.Kind.AMBIENT, 0, 0, Long.MAX_VALUE, 0);
        Island.Activity context = activity("genre", Island.Kind.CONTEXT, 0, 0, Long.MAX_VALUE, 10_000);
        island.put(clock);
        island.put(context);
        check(island, 0, "genre", false);
        if (island.update(1, true) != clock) throw new AssertionError("Time must replace the context immediately");
        check(island, 3301, "genre", false);

        Island.Activity music = activity("nowplaying", Island.Kind.LIVE, 0, 3302, Long.MAX_VALUE, 0);
        island.putLive(music, true);
        if (island.update(3302, true) != music) throw new AssertionError("Now Playing keeps priority");
        Island.Activity alert = activity("alert", Island.Kind.ALERT, 0, 3303, 30_000, 0);
        island.put(alert);
        if (island.update(3303, true) != alert || !island.expanded())
            throw new AssertionError("An alert must interrupt the hold immediately");
    }

    private static void liveUpdates() {
        Island island = new Island();
        island.put(activity("clock", Island.Kind.AMBIENT, 0, 0, Long.MAX_VALUE, 0));
        island.putLive(activity("nowplaying", Island.Kind.LIVE, 1, 0, Long.MAX_VALUE, 0), true);
        check(island, 0, "nowplaying", true);

        Island.Activity paused = new Island.Activity("nowplaying", Island.Kind.LIVE, 1, null,
                "paused", "First track", "Artist", 1000, 121000, 0);
        island.putLive(paused, false);
        if (island.update(1000) != paused) throw new AssertionError("The expanded item must receive updates");
        check(island, 5000, "nowplaying", false);
        island.putLive(activity("nowplaying", Island.Kind.LIVE, 1, 5800, Long.MAX_VALUE, 0), false);
        check(island, 5800, "nowplaying", false);

        Island.Activity nextTrack = new Island.Activity("nowplaying", Island.Kind.LIVE, 1, null,
                "playing", "Second track", "Artist", 6000, Long.MAX_VALUE, 0);
        island.putLive(nextTrack, true);
        check(island, 6000, "nowplaying", true);
        check(island, 10999, "nowplaying", true);
        check(island, 11000, "nowplaying", false);

        check(island, 60700, "nowplaying", false);
        island.putLive(paused, false);
        check(island, 120999, "nowplaying", false);
        check(island, 121000, "clock", false);
    }

    private static void doorbellPreempts() {
        Island island = new Island();
        island.put(activity("alert", Island.Kind.ALERT, 1, 0, 30_000, 0));
        check(island, 0, "alert", true);
        island.put(activity("doorbell", Island.Kind.ALERT, Island.DOORBELL_PRIORITY, 1, 30_000, 0));
        check(island, 1, "doorbell", true);
        check(island, 8_000, "doorbell", true);
        island.put(activity("clock", Island.Kind.AMBIENT, 0, 0, Long.MAX_VALUE, 0));
        check(island, 8_001, "clock", false);
    }

    private static void cameraPreview() {
        Island island = new Island();
        island.put(activity("clock", Island.Kind.AMBIENT, 0, 0, Long.MAX_VALUE, 0));
        island.put(activity("other", Island.Kind.ALERT, 0, 0, 60_000, 0));
        check(island, 0, "other", true);
        island.putCamera(camera(1, 10_001));
        check(island, 1, "camera", true);
        island.putCamera(camera(8000, 20_001));
        check(island, 10_001, "camera", true);
        check(island, 20_001, "camera", false);
        island.put(activity("washer", Island.Kind.ALERT, 0, 20_002, 50_000, 0));
        check(island, 20_701, "washer", true);
        check(island, 25_701, "camera", false);
        island.putCamera(camera(26_000, 30_001));
        check(island, 26_000, "camera", true);
        island.remove("camera");
        check(island, 27_000, "clock", false);
        island.putCamera(camera(28_000, 38_000));
        check(island, 38_000, "camera", false);
        check(island, 60_001, "clock", false);
    }

    private static Island.Activity camera(long start, long collapse) {
        return new Island.Activity("camera", Island.Kind.ALERT, Island.DOORBELL_PRIORITY, null,
                "Person at Front Door", "CAMERA ALERT", null, start, 60_001, 0, collapse);
    }

    private static Island.Activity activity(String id, Island.Kind kind, int priority, long start, long expiry, long minimum) {
        return new Island.Activity(id, kind, priority, null, id, id, "detail", start, expiry, minimum);
    }

    private static void check(Island island, long now, String id, boolean expanded) {
        Island.Activity activity = island.update(now);
        if (activity == null || !id.equals(activity.id) || island.expanded() != expanded)
            throw new AssertionError("Unexpected Island state at " + now);
    }
}
