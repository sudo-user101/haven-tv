package com.homeswitch.launcher;

final class PlaybackInput {
    static final long DISLIKE_MS = 15_000;

    static boolean toggleOnKeyDown(boolean down, int repeats) { return down && repeats == 0; }

    static final class PausedRefresh {
        static final long IDLE_MS = 60 * 60_000L;
        private long inactiveSince = -1;

        boolean update(boolean paused, boolean input, long now) {
            boolean refresh = inactiveSince >= 0 && now - inactiveSince >= IDLE_MS && (!paused || input);
            if (!paused) reset();
            else if (inactiveSince < 0 || input) inactiveSince = now;
            return refresh;
        }

        void reset() { inactiveSince = -1; }
    }

    static final class DislikeCountdown {
        private long deadline;

        long start(long now) { return deadline = now + DISLIKE_MS; }

        boolean ready(long now, boolean confirmed) {
            return deadline != 0 && (confirmed || now >= deadline);
        }

        void cancel() { deadline = 0; }
    }
}
