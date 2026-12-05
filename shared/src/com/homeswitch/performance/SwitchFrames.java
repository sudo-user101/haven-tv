package com.homeswitch.performance;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.FrameMetrics;
import android.view.Window;

/** Opt-in frame timings for the switcher and draw timings for the accessibility volume overlay. */
public final class SwitchFrames implements Window.OnFrameMetricsAvailableListener {
    public static final String ACTION = "com.homeswitch.tv.DEBUG_FRAMES";
    public static boolean enabled;
    private final Window window;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Timings timings = new Timings();
    private String phase, slowestPhase;
    private long slowestFrame, phaseStarted;
    private final Runnable report = new Runnable() {
        @Override public void run() { stop(); }
    };

    public SwitchFrames(Window window) { this.window = window; }

    public void mark(String next) {
        if (!enabled) return;
        if (phase == null) window.addOnFrameMetricsAvailableListener(this, handler);
        else if (!phase.equals(next)) reportPhase();
        if (!next.equals(phase)) phaseStarted = System.nanoTime();
        phase = next;
        handler.removeCallbacks(report);
        handler.postDelayed(report, 1_000);
    }

    public void stop() {
        if (phase == null) return;
        handler.removeCallbacks(report);
        window.removeOnFrameMetricsAvailableListener(this);
        reportPhase();
        if (slowestPhase != null) logSlowest(slowestPhase, slowestFrame);
        slowestPhase = phase = null;
        slowestFrame = 0;
    }

    private void reportPhase() {
        if (timings.max > slowestFrame) {
            slowestFrame = timings.max;
            slowestPhase = phase;
        }
        timings.report(phase);
    }

    @Override public void onFrameMetricsAvailable(Window w, FrameMetrics frame, int dropped) {
        if (phase == null) return;
        if (!enabled) { stop(); return; }
        long total = frame.getMetric(FrameMetrics.TOTAL_DURATION);
        if (frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP) + total < phaseStarted) return;
        timings.add(total, frame.getMetric(FrameMetrics.ANIMATION_DURATION),
                frame.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION), frame.getMetric(FrameMetrics.DRAW_DURATION),
                frame.getMetric(FrameMetrics.SYNC_DURATION), frame.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION),
                frame.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION), dropped);
    }

    public static void logSlowest(String phase, long durationNs) {
        Log.i("HomeSwitch", "DEBUG_FRAMES slowestPhase=" + phase + " maxMs=" + durationNs / 1_000_000.0);
    }

    public static final class Timings {
        private int frames, slow, dropped;
        private static final String[] STAGES = {"animation", "layout", "draw", "sync", "issue", "swap"};
        private final long[] worstFrame = new long[STAGES.length];
        private int worstStage;
        private long max;

        public long maxNs() { return max; }

        public void draw(long duration) { add(duration, 0, 0, duration, 0, 0, 0, 0); }

        void add(long total, long animation, long layout, long draw, long sync, long issue, long swap, int dropped) {
            if (total < 0) return;
            frames++;
            if (total > 16_700_000) slow++;
            if (total > max) {
                max = total;
                worstFrame[0] = animation;
                worstFrame[1] = layout;
                worstFrame[2] = draw;
                worstFrame[3] = sync;
                worstFrame[4] = issue;
                worstFrame[5] = swap;
                worstStage = 0;
                for (int i = 1; i < worstFrame.length; i++) {
                    if (worstFrame[i] > worstFrame[worstStage]) worstStage = i;
                }
            }
            this.dropped += dropped;
        }

        public void report(String phase) {
            if (frames > 0) Log.i("HomeSwitch", "DEBUG_FRAMES " + phase + " frames=" + frames + " slow=" + slow
                    + " dropped=" + dropped + " maxMs=" + max / 1_000_000.0
                    + " slowestStage=" + STAGES[worstStage]
                    + " stageMs=" + Math.max(0, worstFrame[worstStage]) / 1_000_000.0);
            frames = slow = dropped = 0;
            max = 0;
        }
    }
}
