package com.homeswitch.apex;

import java.util.Arrays;
import java.util.LinkedHashSet;

public final class PerformancePolicyTest {
    private static final long STEP = PerformancePolicy.INTERVAL_MS;
    private static final long START = 10 * STEP;
    private static final long COOLDOWN = PerformancePolicy.COOLDOWN_MS;
    private static final long RENDERER = 220 * 1024, MEMORY = 450 * 1024;
    private static final int HOME = PerformancePolicy.HOME_TRIM, SWITCH = PerformancePolicy.SWITCH_TRIM;
    private static int checks;

    public static void main(String[] args) {
        PerformancePolicy policy = new PerformancePolicy();
        check(at(policy, 0, RENDERER, MEMORY, 25, -1, -1) == 0, "strict threshold boundaries");
        check(at(policy, 1, RENDERER + 1, -1, -1, -1, -1) == HOME, "large renderer");
        check(at(policy, 2, -1, MEMORY - 1, -1, -1, -1) == HOME, "low available memory");
        check(at(policy, 3, -1, -1, -1, -1, -1) == 0, "missing metrics cannot trigger trim");
        check(at(policy, 4, RENDERER + 1, MEMORY, 29, START + 4 * STEP - COOLDOWN + 1, -1) == 0,
                "wait full cooldown and for second jank sample");
        check(at(policy, 5, RENDERER + 1, MEMORY, 30, START + 5 * STEP - COOLDOWN, -1) == (HOME | SWITCH),
                "cooldown boundary and two fresh jank samples");
        check(at(policy, 6, RENDERER + 1, MEMORY, 30, START + 5 * STEP, START + 5 * STEP) == 0,
                "cooldowns for both targets");
        check(at(policy, 7, RENDERER + 1, MEMORY, 30, START + 8 * STEP, START + 8 * STEP) == 0,
                "wall clock rollback cannot defeat a cooldown");
        check(policy.sample(8 * STEP, START, true, true, true, RENDERER + 1, MEMORY - 1, 50, -1, -1) == 0,
                "fullscreen blocks both actions");
        check(at(policy, 9, -1, MEMORY, 32, -1, -1) == 0, "fullscreen breaks jank streak");
        check(policy.sample(10 * STEP, START, true, false, false, RENDERER + 1, MEMORY - 1, 50, -1, -1) == 0,
                "active input blocks both actions");
        check(at(policy, 11, -1, MEMORY, 32, -1, -1) == 0, "input breaks jank streak");
        check(policy.sample(12 * STEP, START, false, false, true, RENDERER + 1, MEMORY - 1, 50, -1, -1) == 0,
                "screen off blocks both actions");
        check(at(policy, 13, -1, MEMORY, 31, -1, -1) == 0, "starts a fresh streak");
        check(at(policy, 15, -1, MEMORY, 31, -1, -1) == 0, "skipped sample breaks streak");
        check(PerformancePolicy.webTrimPressure(500 * 1024 - 1, true), "WebView trim below 500 MiB");
        check(!PerformancePolicy.webTrimPressure(500 * 1024, true), "no WebView trim at the threshold");
        check(!PerformancePolicy.webTrimPressure(499 * 1024, false), "no WebView trim with screen off");
        check(!PerformancePolicy.webTrimPressure(-1, true), "no WebView trim on unknown pressure");
        parserChecks();
        System.out.println("Performance policy and telemetry: " + checks + " checks passed");
    }

    private static int at(PerformancePolicy p, long step, long renderer, long memory, double jank,
                          long homeTrim, long switchTrim) {
        return p.sample(step * STEP, START + step * STEP, true, false, true, renderer, memory, jank, homeTrim, switchTrim);
    }

    private static void parserChecks() {
        String home = "** MEMINFO in pid 42 [com.homeswitch.launcher] **\n  TOTAL PSS: 205,000\n"
                + "** MEMINFO in pid 84 [com.google.android.webview:sandboxed_process0:org.chromium.Service] **\n"
                + "  TOTAL  243000  122\n";
        String services = "* ServiceRecord{abcd u0 com.homeswitch.launcher/org.chromium.SandboxedProcessService0:1}\n"
                + "    app=ProcessRecord{abcdef 84:com.google.android.webview:sandboxed_process0/u0i1}\n"
                + "    app=ProcessRecord{abcd 12:com.homeswitch.launcher/u0a32}\n"
                + "    app=ProcessRecord{abcd 85:com.google.android.webview:sandboxed_process1/u0i2}\n";
        check(PerformanceStats.pss(home, "com.homeswitch.launcher") == 205_000, "summary PSS");
        check(PerformanceStats.rendererPids(home, services).equals(new LinkedHashSet<>(Arrays.asList(84, 85))),
                "renderer PIDs from scoped dumps, deduplicated");
        check(PerformanceStats.rendererPss(home.substring(home.indexOf("** MEMINFO in pid 84")), 84) == 243_000,
                "older TOTAL format for renderer");
        check(PerformanceStats.rendererPss(home, 84) == 243_000
                && PerformanceStats.rendererPss(home, 42) == -1, "PID response must identify the renderer");
        String receiver = "* ServiceRecord{abc u0 tv.app/org.chromium.SandboxedProcessService0:1}\n"
                + "  app=ProcessRecord{abcdef 84:com.google.android.webview:sandboxed_process0/u0i1}\n";
        String client = "    * Client AppBindRecord{123 ProcessRecord{456 7:tv.app/u0a134}}\n";
        check(Integer.valueOf(7).equals(PerformanceStats.rendererClients(receiver + client).get(84)),
                "WebView binding attributes the isolated PID to the client");
        check(PerformanceStats.rendererClients(receiver + client + client).size() == 1,
                "multiple bindings from the same process are allowed");
        check(PerformanceStats.rendererClients(receiver + client + client.replace("7:tv.app", "8:other.app")).isEmpty(),
                "ambiguous renderer ownership is excluded");
        check(PerformanceStats.rendererClients(receiver + client.replace("u0a134", "u10a134")).isEmpty(),
                "clients outside user zero are excluded");
        PerformanceStats.Gfx older = PerformanceStats.gfx(gfx(41, 100, 40), "com.homeswitch.tv");
        PerformanceStats.Gfx newer = PerformanceStats.gfx(gfx(41, 120, 45), "com.homeswitch.tv");
        check(older.percent() == 40 && newer.percent() == 37.5, "cumulative jank");
        check(!older.hasNewFrames(41, 0, 100), "unchanged frames after trim");
        check(newer.hasNewFrames(41, 0, 100), "new frames after trim");
        check(newer.intervalPercent(older) == 25.0, "interval jank compares added frames only");
        check(older.intervalPercent(older) < 0, "idle interval has no jank rate");
        check(newer.intervalPercent(new PerformanceStats.Gfx(42, 0, 100, 40)) < 0,
                "a process restart invalidates the interval");
        check(newer.hasNewFrames(42, 0, 120), "new PID after trim");
        check(newer.hasNewFrames(41, 1, 120), "new gfxinfo epoch after trim");
    }

    private static String gfx(int pid, int frames, int jank) {
        return "** Graphics info for pid 4 [com.homeswitch.tv:thumb] **\nTotal frames rendered: 99\nJanky frames: 1\n"
                + "** Graphics info for pid " + pid + " [com.homeswitch.tv] **\nStats since: 0ns\n"
                + "Total frames rendered: " + frames + "\nJanky frames: " + jank + " (40.00%)\n";
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
        ++checks;
    }
}
