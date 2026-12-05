package com.homeswitch.launcher;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.FrameMetrics;
import android.view.Window;

/** Measures slow frames in the home and All Apps windows. */
final class FrameDebug implements Window.OnFrameMetricsAvailableListener {
    static final String ACTION = "com.homeswitch.launcher.DEBUG_FRAMES";
    private static final int[] METRICS = {
        FrameMetrics.INPUT_HANDLING_DURATION, FrameMetrics.ANIMATION_DURATION,
        FrameMetrics.LAYOUT_MEASURE_DURATION, FrameMetrics.DRAW_DURATION, FrameMetrics.SYNC_DURATION,
        FrameMetrics.COMMAND_ISSUE_DURATION, FrameMetrics.SWAP_BUFFERS_DURATION, FrameMetrics.TOTAL_DURATION
    };
    private static final String[] NAMES = {
        " INPUT_HANDLING=", " ANIMATION=", " LAYOUT_MEASURE=", " DRAW=", " SYNC=",
        " COMMAND_ISSUE=", " SWAP_BUFFERS=", " TOTAL="
    };
    private static final String[] EVENTS = {
        "focus change", "backdrop swap", "preview load", "preview warm-up", "pill morph", "island change", "apps open", "apps close", "preview reveal", "dock focus", "full enter", "full exit"
    };
    static final int FOCUS = 0, BACKDROP = 1, PREVIEW = 2, WARM = 3, PILL = 4, ISLAND = 5;
    static final int APPS_OPEN = 6, APPS_CLOSE = 7, REVEAL = 8, DOCK = 9, FULL_ENTER = 10, FULL_EXIT = 11;
    private static final long[] eventTimes = new long[EVENTS.length];
    private static boolean enabled;
    private static FrameDebug owner;
    private static final long PREVIEW_NS = 10_000_000_000L;
    private static final long FOCUS_NS = 1_000_000_000L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Phase ring = new Phase();
    private String ringVariant;
    private long ringStart;
    private long previewStart, warmStart, revealStart, focusStart, focusEnd;
    private boolean lowPower;
    private long idleMeasureFrom, idleClockUntil;
    private int idleFrames, idleClockFrames;
    private final Runnable idleReport = new Runnable() {
        @Override public void run() {
            long now = System.nanoTime();
            double seconds = (now - idleMeasureFrom) / 1_000_000_000.0;
            if (seconds > 0) Log.i("HomeLauncher", String.format(java.util.Locale.US,
                    "DEBUG_FRAMES low-power quiet=%.2f frames/s clockFrames=%d sample=%.1fs",
                    idleFrames / seconds, idleClockFrames, seconds));
            idleMeasureFrom = now;
            idleFrames = idleClockFrames = 0;
            handler.postDelayed(this, 60_000);
        }
    };

    void lowPower(boolean active) {
        lowPower = active;
        startIdleReport();
    }

    void idleClockTick() {
        if (lowPower && attached) idleClockUntil = System.nanoTime() + 750_000_000L;
    }

    private void startIdleReport() {
        handler.removeCallbacks(idleReport);
        idleMeasureFrom = idleClockUntil = 0;
        idleFrames = idleClockFrames = 0;
        if (!lowPower || !attached) return;
        idleMeasureFrom = System.nanoTime() + 1_000_000_000L; // allow the entry fade to settle
        handler.postDelayed(idleReport, 61_000);
    }

    private final Phase loading = new Phase(), warm = new Phase(), playing = new Phase(), dock = new Phase();
    private final Phase fullscreen = new Phase();
    private long fullStart, fullEnd;
    private int fullEvent;
    private final Runnable fullReport = new Runnable() {
        @Override public void run() {
            fullscreen.report(EVENTS[fullEvent]);
            fullStart = 0;
        }
    };

    private final Runnable previewReport = new Runnable() {
        @Override public void run() { reportPreview(); }
    };
    private final Runnable dockReport = new Runnable() {
        @Override public void run() {
            dock.report("dock focus");
            focusStart = 0;
        }
    };

    private static final class Phase {
        private final long[] sums = new long[METRICS.length];
        private int frames, slow, missed, over50;
        private long max;

        void add(FrameMetrics frame, int dropped) {
            frames++;
            missed += dropped;
            long total = frame.getMetric(FrameMetrics.TOTAL_DURATION);
            if (total > 16_700_000) slow++;
            if (total > 50_000_000) over50++;
            max = Math.max(max, total);
            for (int i = 0; i < METRICS.length; i++) sums[i] += Math.max(0, frame.getMetric(METRICS[i]));
        }

        void report(String name) {
            StringBuilder out = new StringBuilder("DEBUG_FRAMES ").append(name).append(" frames=")
                    .append(frames).append(" slow=").append(slow).append(" dropped=").append(missed)
                    .append(" maxMs=").append(max / 1_000_000.0).append(" over50ms=").append(over50);
            if (frames > 0) {
                out.append(" averages(ms)");
                for (int i = 0; i < METRICS.length; i++) {
                    long tenths = Math.round(sums[i] / (frames * 100_000.0));
                    out.append(NAMES[i]).append(tenths / 10).append('.').append(tenths % 10);
                }
            }
            Log.i("HomeLauncher", out.toString());
            java.util.Arrays.fill(sums, 0);
            frames = slow = missed = over50 = 0;
            max = 0;
        }
    }

    private void reportPreview() {
        handler.removeCallbacks(previewReport);
        loading.report("preview loading");
        warm.report("preview warm-up");
        playing.report("preview playback (including reveal)");
        previewStart = 0;
    }

    private void measure(int event, long now) {
        if (event == PREVIEW) {
            if (previewStart != 0) reportPreview();
            previewStart = now;
            warmStart = revealStart = Long.MAX_VALUE;
            handler.postDelayed(previewReport, PREVIEW_NS / 1_000_000);
        } else if (event == WARM && previewStart != 0 && warmStart == Long.MAX_VALUE) {
            warmStart = now;
        } else if (event == REVEAL && previewStart != 0 && revealStart == Long.MAX_VALUE) {
            revealStart = now;
        } else if (event == FULL_ENTER || event == FULL_EXIT) {
            handler.removeCallbacks(fullReport);
            if (fullStart != 0) fullReport.run();
            fullEvent = event;
            fullStart = now;
            fullEnd = now + Backdrop.FULL_MOTION_MS * 1_000_000L;
            handler.postDelayed(fullReport, Backdrop.FULL_MOTION_MS + 100);
        } else if (event == DOCK) {
            if (focusStart == 0) focusStart = now;
            focusEnd = now + FOCUS_NS;
            handler.removeCallbacks(dockReport);
            handler.postDelayed(dockReport, FOCUS_NS / 1_000_000);
        }
    }
    private final Window window;
    private final StringBuilder line = new StringBuilder(320);
    private boolean attached;

    FrameDebug(Window window) { this.window = window; }

    static boolean enabled() { return enabled; }

    void measureRing(String glow, boolean freeze, boolean redraw) {
        ringVariant = "pill ring glow=" + glow + " freezePulse=" + freeze + " redraw=" + redraw;
        ringStart = System.nanoTime();
    }

    void setEnabled(boolean on) {
        if (ringVariant != null) {
            ring.report(ringVariant);
            ringVariant = null;
        }
        if (enabled != on && on) java.util.Arrays.fill(eventTimes, Long.MIN_VALUE / 2);
        enabled = on;
        com.homeswitch.performance.SwitchFrames.enabled = on;
        owner = on ? this : null;
        if (!on) {
            if (previewStart != 0) reportPreview();
            if (focusStart != 0) dockReport.run();
            handler.removeCallbacks(dockReport);
            handler.removeCallbacks(fullReport);
            if (fullStart != 0) fullReport.run();
        }
        listen(on);
    }

    void listen(boolean on) {
        if (attached == on) return;
        attached = on;
        startIdleReport();
        if (on) {
            window.addOnFrameMetricsAvailableListener(this, handler);
        } else {
            window.removeOnFrameMetricsAvailableListener(this);
        }
    }

    static void mark(int event) {
        if (!enabled) return;
        long now = System.nanoTime();
        eventTimes[event] = now;
        if (owner != null) owner.measure(event, now);
    }

    @Override public void onFrameMetricsAvailable(Window w, FrameMetrics frame, int dropped) {
        if (!attached) return;
        long vsync = frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP);
        if (ringVariant != null && vsync >= ringStart) ring.add(frame, dropped);
        if (idleMeasureFrom != 0 && vsync >= idleMeasureFrom) {
            if (vsync <= idleClockUntil) idleClockFrames++;
            else idleFrames++;
        }
        if (previewStart != 0 && vsync >= previewStart && vsync < previewStart + PREVIEW_NS) {
            Phase phase = vsync >= revealStart ? playing : vsync >= warmStart ? warm : loading;
            phase.add(frame, dropped);
        }
        long total = frame.getMetric(FrameMetrics.TOTAL_DURATION);
        long end = vsync + total;
        if (fullStart != 0 && end >= fullStart && vsync < fullEnd) fullscreen.add(frame, dropped);
        if (focusStart != 0 && vsync >= focusStart && vsync < focusEnd) dock.add(frame, dropped);
        if (total <= 16_700_000) return;
        line.setLength(0);
        line.append("slowframe");
        for (int i = 0; i < METRICS.length; i++) {
            long tenths = (Math.max(0, frame.getMetric(METRICS[i])) + 50_000) / 100_000;
            line.append(NAMES[i]).append(tenths / 10).append('.').append(tenths % 10);
        }
        for (int i = 0; i < EVENTS.length; i++) {
            if (end >= eventTimes[i] && end - eventTimes[i] <= 100_000_000) line.append(" [").append(EVENTS[i]).append(']');
        }
        if (dropped != 0) line.append(" dropped=").append(dropped);
        Log.d("HomeLauncher", line.toString());
    }
}
