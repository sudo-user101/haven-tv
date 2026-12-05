package com.homeswitch.apex;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.SystemClock;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class MemoryGuard {
    private static final Pattern MEMORY = Pattern.compile("(?m)^MemAvailable:\\s+(\\d+) kB");
    private static final Pattern SESSION_PACKAGE = Pattern.compile("package=([A-Za-z0-9_.]+)");
    private static final Pattern OPEN_SESSIONS = Pattern.compile("Sessions Stack - have (\\d+) sessions:");
    private static final Pattern PLAYER = Pattern.compile(
            "AudioPlaybackConfiguration piid:\\d+ .* u/pid:(-?\\d+)/-?\\d+ state:([a-z]+) .*");
    private static final long TRIM_AT_KB = 300L * 1024, KILL_AT_KB = 220L * 1024;

    private final Context ctx;
    private final AdbShell sh;

    MemoryGuard(Context ctx, AdbShell sh) { this.ctx = ctx; this.sh = sh; }

    static long available(AdbShell sh) {
        return Performance.readLong(MEMORY, Performance.dump(sh, "cat /proc/meminfo"));
    }

    void check() {
        long memory = available(sh);
        if (memory < 0 || memory >= TRIM_AT_KB || !TelevisionPerformance.quietDock(ctx)) return;
        long deadline = SystemClock.elapsedRealtime() + 55_000;
        boolean trimmed = act(true, deadline - 18_000);
        SystemClock.sleep(10_000);
        long afterTrim = available(sh);
        if (trimmed) Performance.log(ctx, "Memory trim follow-up",
                "MemAvailable after 10 seconds · " + Performance.change(memory, afterTrim, 1024));
        if (afterTrim >= 0 && afterTrim < KILL_AT_KB) act(false, deadline);
    }

    private boolean act(boolean trim, long deadline) {
        Set<String> attempted = new HashSet<>();
        boolean requested = false;
        long threshold = trim ? TRIM_AT_KB : KILL_AT_KB;
        while (SystemClock.elapsedRealtime() < deadline) {
            long before = available(sh);
            if (before < 0 || before >= threshold || Performance.screenOff(ctx)) return requested;
            Map<String, Integer> candidates = candidates(trim, null);
            candidates.keySet().removeAll(attempted);
            if (candidates.isEmpty()) return requested;
            Map.Entry<String, Integer> candidate = candidates.entrySet().iterator().next();
            String pkg = candidate.getKey();
            attempted.add(pkg);
            // Snapshot the pressure again just before asking ActivityManager to act.
            before = available(sh);
            if (before < 0 || before >= threshold || Performance.screenOff(ctx)
                    || !Performance.guardWindow(Performance.focus(sh))
                    || !TelevisionPerformance.quietDock(ctx)) return requested;
            String output = request(pkg, candidate.getValue(), trim ? "RUNNING_LOW" : null);
            boolean accepted = Performance.succeeded(output);
            requested |= accepted;
            if (!trim && accepted) SystemClock.sleep(400);
            long after = available(sh);
            Performance.log(ctx, (trim ? "Requested RUNNING_LOW for " : "Requested cached kill for ") + pkg,
                    Performance.outcome(output) + " · MemAvailable " + Performance.change(before, after, 1024));
        }
        return requested;
    }

    void trimWebRenderers(long available) {
        if (!PerformancePolicy.webTrimPressure(available, !Performance.screenOff(ctx))
                || !Performance.guardWindow(Performance.focus(sh))) return;
        List<KillCandidates.Process> processes = KillCandidates.processes(
                Performance.dump(sh, "dumpsys -t 3 activity -a processes"));
        if (processes == null) return;
        Map<String, Integer> eligible = candidates(true, processes);
        if (eligible.isEmpty()) return;
        Map<Integer, String> owners = new LinkedHashMap<>();
        for (KillCandidates.Process p : processes) {
            if (p.packages.size() != 1) continue;
            String pkg = p.packages.iterator().next();
            if (p.cached() && eligible.containsKey(pkg) && eligible.get(pkg) == p.uid) owners.put(p.pid, pkg);
        }
        Map<Integer, Integer> renderers = PerformanceStats.rendererClients(
                Performance.dump(sh, "dumpsys -t 3 activity -a services"));
        long largest = PerformancePolicy.LARGE_RENDERER_KB - 1;
        String target = null;
        int rendererPid = -1;
        long deadline = SystemClock.elapsedRealtime() + 12_000;
        for (Map.Entry<Integer, Integer> renderer : renderers.entrySet()) {
            if (SystemClock.elapsedRealtime() >= deadline) break;
            String owner = owners.get(renderer.getValue());
            if (owner == null || Performance.screenOff(ctx)) continue;
            int pid = renderer.getKey();
            long pss = PerformanceStats.rendererPss(Performance.dump(sh, "dumpsys -t 3 meminfo -s " + pid), pid);
            if (pss > largest) {
                target = owner;
                rendererPid = pid;
                largest = pss;
            }
        }
        if (target == null) return;
        Integer uid = candidates(true, null).get(target);
        long before = available(sh);
        if (!eligible.get(target).equals(uid) || !PerformancePolicy.webTrimPressure(before, !Performance.screenOff(ctx))) return;
        String output = request(target, uid, "COMPLETE");
        Performance.log(ctx, "Requested WebView trim for " + target,
                Performance.outcome(output) + " · renderer PID " + rendererPid + " · PSS "
                        + Storage.size(largest * 1024) + " · MemAvailable " + Storage.size(before * 1024));
    }

    private String request(String pkg, int uid, String level) {
        String command = (level != null ? "am send-trim-memory --user 0 " : "am kill --user 0 ") + AdbShell.q(pkg)
                + (level != null ? " " + level : "");
        // Recheck the whole UID just before the package-scoped ActivityManager command.
        String guarded = "apex_uid_state=$(am get-uid-state " + uid
                + "); case ${apex_uid_state%% *} in 16|17|18|19) " + command
                + ";; *) echo 'UID is no longer cached'; false;; esac";
        return Performance.mutate(sh, guarded, 5_000);
    }

    private Map<String, Integer> candidates(boolean trim, List<KillCandidates.Process> processes) {
        String focus = Performance.focus(sh);
        if (!Performance.guardWindow(focus)) return new LinkedHashMap<>();
        String recents = Performance.ask(ctx, new Intent("com.homeswitch.tv.APEX_RECENTS")
                .setClassName("com.homeswitch.tv", "com.homeswitch.tv.ConfigReceiver"), 1500);
        if (recents == null || !recents.matches("(?:[A-Za-z0-9_.]+(?:,[A-Za-z0-9_.]+)?)?")) return new LinkedHashMap<>();
        Set<String> sessions = sessions(Performance.dump(sh, "dumpsys -t 3 media_session"));
        Set<Integer> audio = audioUids(Performance.dump(sh, "dumpsys -t 3 audio"));
        List<KillCandidates.Process> procs = processes == null ? KillCandidates.processes(
                Performance.dump(sh, "dumpsys -t 3 activity -a processes")) : processes;
        AudioManager manager = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (procs == null || sessions == null || audio == null || manager == null
                || (audio.isEmpty() && manager.isMusicActive()) || !focus.equals(Performance.focus(sh))) return new LinkedHashMap<>();
        sessions.addAll(Arrays.asList(recents.split(",")));
        Map<String, Integer> ordinary = new LinkedHashMap<>();
        Set<String> excluded = new HashSet<>();
        PackageManager pm = ctx.getPackageManager();
        for (KillCandidates.Process proc : procs) {
            if (proc.packages.size() != 1) continue;
            String pkg = proc.packages.iterator().next();
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                String[] uidPackages = pm.getPackagesForUid(proc.uid);
                if (info.uid == proc.uid && uidPackages != null && uidPackages.length == 1
                        && pkg.equals(uidPackages[0]) && (info.flags & (ApplicationInfo.FLAG_SYSTEM
                        | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP | ApplicationInfo.FLAG_PERSISTENT)) == 0) ordinary.put(pkg, proc.uid);
                else excluded.add(pkg);
            } catch (PackageManager.NameNotFoundException e) {
                excluded.add(pkg);
            }
        }
        ordinary.keySet().removeAll(excluded);
        Set<String> eligible = KillCandidates.eligible(procs, ordinary.keySet(), sessions, audio, focus.split("/")[0], trim);
        ordinary.keySet().retainAll(eligible);
        return ordinary;
    }

    /** Returns all active sessions, including paused but published sessions. */
    static Set<String> sessions(String dump) {
        if (dump == null) return null;
        Set<String> packages = new HashSet<>();
        int expected = 0, found = 0;
        boolean stack = false;
        String pkg = null;
        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            Matcher header = OPEN_SESSIONS.matcher(line);
            Matcher owner = SESSION_PACKAGE.matcher(line);
            if (header.matches()) {
                stack = true;
                expected += Integer.parseInt(header.group(1));
            } else if (line.startsWith("Global priority session is ") && !line.endsWith(" is null")) {
                expected++;
            } else if (owner.matches()) {
                pkg = owner.group(1);
            } else if (line.startsWith("active=")) {
                if (pkg == null || !line.matches("active=(true|false)")) return null;
                if ("active=true".equals(line)) packages.add(pkg);
                pkg = null;
                found++;
            }
        }
        return stack && found == expected ? packages : null;
    }

    static Set<Integer> audioUids(String dump) {
        if (dump == null) return null;
        Set<Integer> uids = new HashSet<>();
        boolean players = false;
        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            if (line.equals("players:")) players = true;
            else if (players && line.startsWith("ducked players")) return uids;
            else if (players && !line.isEmpty()) {
                Matcher player = PLAYER.matcher(line);
                if (!player.matches()) return null;
                if ("started".equals(player.group(2))) {
                    int uid = Integer.parseInt(player.group(1));
                    if (uid < 0) return null;
                    uids.add(uid);
                }
            }
        }
        return null;
    }
}
