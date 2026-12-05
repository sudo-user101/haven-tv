package com.homeswitch.apex;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Android 11 ActivityManager process dump and package-level kill policy. */
final class KillCandidates {
    private static final Pattern RECORD = Pattern.compile(
            "^\\*(APP|PERS)\\* UID (\\d+) ProcessRecord\\{\\S+ (\\d+):([^/]+)/[^}]+\\}$");
    private static final Pattern ADJ = Pattern.compile("oom adj: .* cur=(-?\\d+) set=(-?\\d+)");
    private static final Pattern STATE = Pattern.compile("curProcState=(-?\\d+) .* setProcState=(-?\\d+)");

    static final class Process {
        final int uid, pid;
        final String name;
        final boolean persistent;
        Set<String> packages, dependencies = Collections.emptySet();
        boolean cachedAdj, cachedState, live;

        Process(int uid, int pid, String name, boolean persistent) {
            this.uid = uid;
            this.pid = pid;
            this.name = name;
            this.persistent = persistent;
        }

        boolean cached() { return pid > 0 && live && cachedAdj && cachedState && !persistent; }
    }

    /** Returns null for an incomplete or unfamiliar dump. */
    static List<Process> processes(String dump) {
        if (dump == null) return null;
        List<Process> result = new ArrayList<>();
        Process process = null;
        boolean complete = false;
        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("OOM levels:")) { complete = true; break; }
            if (line.startsWith("*APP*") || line.startsWith("*PERS*")) {
                Matcher header = RECORD.matcher(line);
                if (!header.matches()) return null;
                process = new Process(Integer.parseInt(header.group(2)), Integer.parseInt(header.group(3)),
                        header.group(4), "PERS".equals(header.group(1)));
                result.add(process);
            } else if (!raw.startsWith("    ")) {
                process = null;
            } else if (process != null && !raw.startsWith("     ")) {
                if (line.startsWith("packageList=")) process.packages = packages(line);
                else if (line.startsWith("packageDependencies=")) {
                    process.dependencies = packages(line);
                    if (process.dependencies == null) return null;
                } else if (line.startsWith("thread=")) process.live = !line.equals("thread=null");
                else if (line.startsWith("oom adj:")) process.cachedAdj = bothIn(ADJ, line, 900, 999);
                else if (line.startsWith("curProcState=")) process.cachedState = bothIn(STATE, line, 16, 19);
            }
        }
        if (!complete || result.isEmpty()) return null;
        for (Process p : result) if (p.packages == null) return null;
        return result;
    }

    private static Set<String> packages(String line) {
        int brace = line.indexOf('{');
        if (brace < 0 || !line.endsWith("}")) return null;
        String value = line.substring(brace + 1, line.length() - 1);
        return value.isEmpty() ? Collections.<String>emptySet() : new HashSet<>(Arrays.asList(value.split(", ")));
    }

    private static boolean bothIn(Pattern pattern, String line, int min, int max) {
        Matcher matcher = pattern.matcher(line);
        if (!matcher.matches()) return false;
        int current = Integer.parseInt(matcher.group(1)), set = Integer.parseInt(matcher.group(2));
        return current >= min && current <= max && set >= min && set <= max;
    }

    static Set<String> eligible(List<Process> processes, Set<String> ordinary, Set<String> protectedApps,
                                Set<Integer> audioUids, String foreground, boolean trim) {
        Set<String> result = new LinkedHashSet<>();
        if (processes == null || foreground == null) return result;
        Set<String> excluded = new HashSet<>(protectedApps);
        excluded.add(foreground);
        Set<String> names = new HashSet<>(), ambiguousNames = new HashSet<>();
        for (Process p : processes) {
            if (trim && p.uid < 100_000 && !names.add(p.name)) ambiguousNames.add(p.name);
            if (!p.cached() || audioUids.contains(p.uid) || p.packages.size() != 1) excluded.addAll(p.packages);
            // Android's package kill can also include processes with a dependency on the package.
            excluded.addAll(p.dependencies);
        }
        for (Process p : processes) {
            if (!p.cached() || p.uid < 10_000 || p.uid > 19_999 || p.packages.size() != 1) continue;
            String pkg = p.packages.iterator().next();
            if (ordinary.contains(pkg) && !excluded.contains(pkg) && !pkg.startsWith("com.homeswitch.")
                    && (!trim || (pkg.equals(p.name) && !ambiguousNames.contains(p.name)))) result.add(pkg);
        }
        return result;
    }
}
