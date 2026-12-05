package com.homeswitch.launcher;

final class PreviewSyncTest {
    public static void main(String[] args) {
        PreviewProgress progress = new PreviewProgress();
        check(progress.update(0, 4000, Float.NaN) == 0, "missing buffer");
        float estimate = progress.update(2000, 4000, .1f);
        check(estimate > .4f && estimate < .5f, "estimate leads");
        float measured = progress.update(2000, 4000, .8f);
        check(measured > estimate, "measured buffer leads");
        check(progress.update(1000, 4000, .2f) == measured, "regressing samples");
        float full = progress.update(10_000, 4000, 1f);
        check(full > measured && full < 1f, "reserve completion for first frame");
        progress.reset();
        check(progress.update(0, 4000, 0) == 0, "new preview");

        StillVisibility stills = new StillVisibility();
        check(!stills.hideLayers(false, true), "warm-up keeps the still visible");
        check(!stills.hideLayers(true, true), "reveal fade keeps the still visible");
        stills.revealed();
        check(stills.hideLayers(true, true), "completed wide reveal covers the still");
        check(!stills.hideLayers(true, false), "portrait reveal keeps the still visible");
        check(!stills.needsGuard(true, true, false), "guard leaves a revealed preview alone");
        check(stills.restore() && !stills.hideLayers(false, true), "stall restores the still");
        stills.revealed();
        check(stills.hideLayers(true, true), "recovery completes another reveal");
        check(!stills.hideLayers(false, true), "hidden video cannot hide the still during retirement");
        check(stills.restore(), "hide clears the completed reveal");
        check(!stills.restore() && !stills.hideLayers(false, true), "focus change keeps the still visible");
        check(stills.needsGuard(false, true, false), "Home return repairs a hidden or faded still");
        check(!stills.needsGuard(false, true, true), "Home return preserves a visible still");
        check(!stills.needsGuard(false, false, false), "guard leaves empty artwork alone");

        check(PreviewEta.smooth(2000, 9000) == 2500, "ETA rises by at most 500 ms");
        check(PreviewEta.smooth(4000, 2000) == 3300, "ETA smooths falling samples");
        check(!PreviewEta.ready(3001) && PreviewEta.ready(3000), "play cue starts at three seconds");
        PreviewEta eta = new PreviewEta();
        eta.reset(0, 3500);
        check(!eta.sample(0, 3500, 8, 6), "warm-up keeps pause visible");
        check(eta.sample(1000, 2000, 8, 6), "warm-up ETA triggers play");
        check(!eta.sample(1250, 1750, 8, 6), "play triggers only once");
        eta.reset(0, 5000);
        check(!eta.sample(0, 3500, 0, 6), "learned timing covers the first buffer sample");
        check(!eta.sample(1000, 2500, 1, 6), "slow buffering keeps pause visible");
        check(!eta.sample(2000, 1500, 6, 6), "one fast sample is smoothed");
        check(eta.sample(2250, 1250, 6, 6), "buffer catch-up triggers play");
        eta.reset(0, 0);
        check(eta.sample(0, 3500, Double.NaN, 6), "unavailable ETA uses confirmed playing");
    }

    private static void check(boolean passed, String description) {
        if (!passed) throw new AssertionError(description);
    }
}
