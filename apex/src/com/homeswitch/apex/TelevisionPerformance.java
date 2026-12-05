package com.homeswitch.apex;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;

import com.homeswitch.performance.PerformanceLink;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class TelevisionPerformance {
    private static final int CAPACITY = 24 * 60 / 5;
    private static final long WINDOW_MS = CAPACITY * PerformancePolicy.INTERVAL_MS;
    private static final String HISTORY = "live_samples";
    private static final String HOME_TRIM = "live_home_trim", SWITCH_TRIM = "live_switch_trim";
    private final Context context;
    private final AdbShell shell;
    private final SharedPreferences prefs;
    private final PerformancePolicy policy = new PerformancePolicy();
    private long nextSample;
    private PerformanceStats.Gfx previousHomeGfx, previousSwitchGfx;

    enum Metric {
        HOME("Launcher PSS"), SWITCH("Home Switch PSS"), RENDERER("WebView renderer PSS"),
        AVAILABLE("MemAvailable"), HOME_JANK("Launcher janky frames"), SWITCH_JANK("Home Switch janky frames"),
        HOME_INTERVAL_JANK("Launcher interval jank"), SWITCH_INTERVAL_JANK("Home Switch interval jank");

        final String title;
        Metric(String title) { this.title = title; }

        String format(double value) {
            if (value < 0) return "Unavailable";
            return ordinal() < HOME_JANK.ordinal() ? Storage.size(Math.round(value) * 1024)
                    : String.format(Locale.US, "%.1f%%", value);
        }

        String trend(double first, double last) {
            double change = last - first;
            return ordinal() < HOME_JANK.ordinal() ? String.format(Locale.US, "%+.1f MB", change / 1024)
                    : String.format(Locale.US, "%+.1f pts", change);
        }
    }

    static final class Sample {
        final long time;
        private final JSONArray values;

        Sample(long time, double... readings) {
            this.time = time;
            values = new JSONArray().put(time);
            for (double reading : readings) {
                try { values.put(reading); }
                catch (JSONException e) { throw new IllegalArgumentException(e); }
            }
        }

        private Sample(JSONArray values) {
            this.values = values;
            time = values.optLong(0);
        }

        double value(Metric metric) { return values.optDouble(metric.ordinal() + 1, -1); }
    }

    TelevisionPerformance(Context context, AdbShell shell) {
        this.context = context;
        this.shell = shell;
        prefs = Performance.prefs(context);
    }

    void screenOff() {
        policy.breakSequence();
        previousHomeGfx = previousSwitchGfx = null;
    }

    long untilNextSample() { return Math.max(0, nextSample - SystemClock.elapsedRealtime()); }

    void sampleIfDue() {
        long elapsed = SystemClock.elapsedRealtime();
        if (elapsed < nextSample || Performance.screenOff(context)) return;
        nextSample = elapsed + PerformancePolicy.INTERVAL_MS;
        String home = Performance.dump(shell, "dumpsys -t 3 meminfo -s " + Performance.HOME);
        String sw = Performance.dump(shell, "dumpsys -t 3 meminfo -s " + Performance.SWITCH);
        long available = MemoryGuard.available(shell);
        long renderer = rendererPss(home);
        PerformanceStats.Gfx homeGfx = frames(Performance.HOME);
        PerformanceStats.Gfx switchGfx = frames(Performance.SWITCH);
        if (Performance.screenOff(context)) {
            screenOff();
            return;
        }
        long now = System.currentTimeMillis();
        double homeInterval = homeGfx.intervalPercent(previousHomeGfx);
        double switchInterval = switchGfx.intervalPercent(previousSwitchGfx);
        previousHomeGfx = homeGfx;
        previousSwitchGfx = switchGfx;
        Sample sample = new Sample(now, PerformanceStats.pss(home, Performance.HOME),
                PerformanceStats.pss(sw, Performance.SWITCH), renderer, available,
                homeGfx.percent(), switchGfx.percent(), homeInterval, switchInterval);
        save(sample);
        android.util.Log.i("Apex", "interval jank: launcher=" + Metric.HOME_INTERVAL_JANK.format(homeInterval)
                + " switcher=" + Metric.SWITCH_INTERVAL_JANK.format(switchInterval)
                + " rendererPssKb=" + renderer + " availableKb=" + available);
        new MemoryGuard(context, shell).trimWebRenderers(available);
        followUp(HOME_TRIM, "Launcher trim", sample, Metric.RENDERER, Metric.AVAILABLE, Metric.HOME);
        followUp(SWITCH_TRIM, "Home Switch trim", sample, Metric.SWITCH_JANK, Metric.SWITCH);
        // A stale cumulative report can trigger once. After a trim, wait for new Switcher frames.
        double switchJank = switchGfx.hasNewFrames(prefs.getLong("switch_trim_pid", -1),
                prefs.getLong("switch_trim_since", -1), prefs.getLong("switch_trim_frames", -1)) ? switchGfx.percent() : -1;
        boolean inputIdle = (PerformancePolicy.memoryPressure(renderer, available) || PerformancePolicy.highJank(switchJank))
                && switchIdle(context);
        boolean dockIdle = inputIdle && homeIdle(context);
        int actions = policy.sample(elapsed, now, !Performance.screenOff(context), !dockIdle, inputIdle,
                renderer, available, switchJank, prefs.getLong(HOME_TRIM, -1), prefs.getLong(SWITCH_TRIM, -1));
        if ((actions & PerformancePolicy.HOME_TRIM) != 0)
            trim(HOME_TRIM, homeRequest(PerformanceLink.HOME_TRIM), "Launcher trim", sample,
                    Metric.RENDERER, Metric.AVAILABLE, Metric.HOME);
        if ((actions & PerformancePolicy.SWITCH_TRIM) != 0 && quietDock(context)
                && trim(SWITCH_TRIM, switchRequest(PerformanceLink.SWITCH_TRIM), "Home Switch trim", sample,
                        Metric.SWITCH_JANK, Metric.SWITCH)) {
            prefs.edit().putLong("switch_trim_pid", switchGfx.pid).putLong("switch_trim_since", switchGfx.since)
                    .putLong("switch_trim_frames", switchGfx.frames).apply();
        }
    }

    static boolean quietDock(Context c) { return switchIdle(c) && homeIdle(c); }

    private static boolean switchIdle(Context c) {
        return !Performance.screenOff(c) && Performance.ask(c, switchRequest(PerformanceLink.SWITCH_IDLE), 1500) != null;
    }

    private static boolean homeIdle(Context c) {
        return !Performance.screenOff(c) && Performance.ask(c, homeRequest(PerformanceLink.HOME_IDLE), 1500) != null;
    }

    private static Intent homeRequest(String action) {
        return new Intent(action).setClassName(Performance.HOME, Performance.HOME + ".ApexReceiver");
    }

    private static Intent switchRequest(String action) {
        return new Intent(action).setClassName(Performance.SWITCH, Performance.SWITCH + ".ConfigReceiver");
    }

    private long rendererPss(String home) {
        String services = Performance.dump(shell, "dumpsys -t 3 activity -a services " + Performance.HOME);
        Set<Integer> pids = PerformanceStats.rendererPids(home, services);
        if (pids.isEmpty()) return services != null && home != null ? 0 : -1;
        long total = 0;
        for (int pid : pids) {
            long pss = PerformanceStats.rendererPss(home, pid);
            if (pss < 0) pss = PerformanceStats.rendererPss(Performance.dump(shell, "dumpsys -t 3 meminfo -s " + pid), pid);
            if (pss < 0) return -1;
            total += pss;
        }
        return total;
    }

    void logRendererEvent(String event, long at) {
        String home = Performance.dump(shell, "dumpsys -t 3 meminfo -s " + Performance.HOME);
        String services = Performance.dump(shell, "dumpsys -t 3 activity -a services " + Performance.HOME);
        Set<Integer> pids = PerformanceStats.rendererPids(home, services);
        StringBuilder readings = new StringBuilder();
        for (int pid : pids) {
            long pss = PerformanceStats.rendererPss(home, pid);
            if (pss < 0) pss = PerformanceStats.rendererPss(
                    Performance.dump(shell, "dumpsys -t 3 meminfo -s " + pid), pid);
            readings.append(" pid=").append(pid).append(" pssKb=").append(pss < 0 ? "unknown" : Long.toString(pss));
        }
        if (pids.isEmpty()) readings.append(home == null || services == null
                ? " pid=unknown pssKb=unknown" : " pid=none pssKb=0");
        android.util.Log.i("Apex", "renderer event=" + event + " atMs=" + at + " sampledMs="
                + SystemClock.elapsedRealtime() + readings);
    }

    private PerformanceStats.Gfx frames(String pkg) {
        return PerformanceStats.gfx(Performance.dump(shell, "dumpsys -t 3 gfxinfo " + pkg), pkg);
    }

    private void save(Sample latest) {
        List<Sample> history = history(context);
        JSONArray values = new JSONArray();
        for (int i = Math.max(0, history.size() - CAPACITY + 1); i < history.size(); i++) values.put(history.get(i).values);
        values.put(latest.values);
        prefs.edit().putString(HISTORY, values.toString()).apply();
    }

    static String historyData(Context c) { return Performance.prefs(c).getString(HISTORY, "[]"); }

    static List<Sample> history(Context c) { return history(historyData(c)); }

    static List<Sample> history(String data) {
        JSONArray raw = array(data);
        long now = System.currentTimeMillis();
        List<Sample> history = new ArrayList<>();
        for (int i = Math.max(0, raw.length() - CAPACITY); i < raw.length(); i++) {
            JSONArray row = raw.optJSONArray(i);
            if (row == null || row.length() != Metric.values().length + 1) continue;
            Sample sample = new Sample(row);
            if (sample.time > now - WINDOW_MS && sample.time <= now) history.add(sample);
        }
        return history;
    }

    private boolean trim(String key, Intent request, String title, Sample before, Metric... metrics) {
        if (Performance.screenOff(context)) return false;
        String result = Performance.ask(context, request, 1500);
        if (result == null) return false;
        prefs.edit().putLong(key, System.currentTimeMillis()).putString(key + "_before", before.values.toString()).apply();
        Performance.log(context, title, result + " · before " + readings(before, metrics));
        return true;
    }

    private void followUp(String key, String title, Sample after, Metric... metrics) {
        JSONArray raw = array(prefs.getString(key + "_before", "[]"));
        if (raw.length() != Metric.values().length + 1) return;
        Sample before = new Sample(raw);
        prefs.edit().remove(key + "_before").apply();
        Performance.log(context, title + " follow-up",
                "Before " + readings(before, metrics) + " · next sample " + readings(after, metrics));
    }

    private static String readings(Sample sample, Metric... metrics) {
        List<String> results = new ArrayList<>(metrics.length);
        for (Metric m : metrics) results.add(m.title + " " + m.format(sample.value(m)));
        return String.join(" · ", results);
    }

    private static JSONArray array(String json) {
        try { return new JSONArray(json); }
        catch (JSONException e) { return new JSONArray(); }
    }
}
