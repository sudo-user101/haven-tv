package com.homeswitch.apex;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PerformanceStats {
    private static final Pattern MEM_BLOCK = Pattern.compile("(?m)^\\*\\* MEMINFO in pid (\\d+) \\[([^\\]]+)\\] \\*\\*");
    private static final Pattern TOTAL = Pattern.compile("(?m)^\\s*(?:TOTAL PSS:|TOTAL)\\s+([\\d,]+)");
    private static final Pattern SERVICE_PID = Pattern.compile("(?m)^\\s*app=ProcessRecord\\{\\S+ (\\d+):[^/\\n]*:sandboxed_process[^/\\n]*/");
    private static final Pattern CLIENT = Pattern.compile(
            "\\* Client AppBindRecord\\{\\S+ ProcessRecord\\{\\S+ (\\d+):[^/]+/u0a\\d+\\}\\}");
    private static final Pattern GFX_PID = Pattern.compile("(?m)^\\*\\* Graphics info for pid (\\d+) \\[([^\\]]+)\\]");
    private static final Pattern SINCE = Pattern.compile("(?m)^Stats since: (\\d+)ns");
    private static final Pattern FRAMES = Pattern.compile("(?m)^Total frames rendered: (\\d+)");
    private static final Pattern JANK = Pattern.compile("(?m)^Janky frames: (\\d+)");

    static final class Gfx {
        final long pid, since, frames, janky;

        Gfx(long pid, long since, long frames, long janky) {
            this.pid = pid;
            this.since = since;
            this.frames = frames;
            this.janky = janky;
        }

        double percent() { return frames > 0 && janky >= 0 && janky <= frames ? 100.0 * janky / frames : -1; }

        double intervalPercent(Gfx previous) {
            if (previous == null || pid <= 0 || since < 0 || pid != previous.pid || since != previous.since
                    || previous.percent() < 0 || percent() < 0) return -1;
            long newFrames = frames - previous.frames, newJank = janky - previous.janky;
            return newFrames > 0 && newJank >= 0 && newJank <= newFrames ? 100.0 * newJank / newFrames : -1;
        }

        boolean hasNewFrames(long oldPid, long oldSince, long oldFrames) {
            return frames > 0 && (pid != oldPid || since != oldSince || frames != oldFrames);
        }
    }

    static Gfx gfx(String dump, String process) {
        if (dump != null) {
            Matcher header = GFX_PID.matcher(dump);
            boolean found = header.find();
            while (found) {
                long pid = Long.parseLong(header.group(1));
                String name = header.group(2);
                int from = header.end();
                found = header.find();
                if (name.equals(process)) {
                    String block = dump.substring(from, found ? header.start() : dump.length());
                    return new Gfx(pid, number(SINCE, block), number(FRAMES, block), number(JANK, block));
                }
            }
        }
        return new Gfx(-1, -1, -1, -1);
    }

    static long pss(String dump, String process) {
        if (dump == null) return -1;
        Matcher header = MEM_BLOCK.matcher(dump);
        boolean found = header.find();
        while (found) {
            String name = header.group(2);
            int from = header.end();
            found = header.find();
            if (name.equals(process)) return number(TOTAL, dump.substring(from, found ? header.start() : dump.length()));
        }
        return -1;
    }

    static Set<Integer> rendererPids(String meminfo, String services) {
        Set<Integer> result = new LinkedHashSet<>();
        if (meminfo != null) {
            Matcher header = MEM_BLOCK.matcher(meminfo);
            // This dump was scoped to the host package.
            while (header.find()) if (header.group(2).contains(":sandboxed_process"))
                result.add(Integer.parseInt(header.group(1)));
        }
        if (services != null) {
            Matcher service = SERVICE_PID.matcher(services);
            while (service.find()) result.add(Integer.parseInt(service.group(1)));
        }
        return result;
    }

    /** Associates a renderer with one unambiguous Android user-0 client PID. */
    static Map<Integer, Integer> rendererClients(String services) {
        Map<Integer, Integer> result = new LinkedHashMap<>();
        if (services == null) return result;
        Set<Integer> ambiguous = new LinkedHashSet<>();
        int renderer = -1, client = -1;
        boolean uncertain = false;
        for (String raw : (services + "\n* ServiceRecord{").split("\n")) {
            String line = raw.trim();
            if (line.startsWith("* ServiceRecord{")) {
                if (renderer > 0) {
                    Integer existing = result.get(renderer);
                    if (uncertain || client < 1 || existing != null && existing != client) ambiguous.add(renderer);
                    else result.put(renderer, client);
                }
                renderer = client = -1;
                uncertain = false;
            } else if (line.startsWith("app=ProcessRecord{")) {
                Matcher m = SERVICE_PID.matcher(line);
                if (m.find()) renderer = Integer.parseInt(m.group(1));
            } else if (line.startsWith("* Client AppBindRecord{")) {
                Matcher m = CLIENT.matcher(line);
                int next = m.matches() ? Integer.parseInt(m.group(1)) : -1;
                if (next < 1 || client > 0 && client != next) uncertain = true;
                client = next;
            }
        }
        result.keySet().removeAll(ambiguous);
        return result;
    }

    static long rendererPss(String dump, int pid) {
        if (dump == null) return -1;
        Matcher header = MEM_BLOCK.matcher(dump);
        boolean found = header.find();
        while (found) {
            boolean matches = header.group(1).equals(Integer.toString(pid))
                    && header.group(2).contains(":sandboxed_process");
            int from = header.end();
            found = header.find();
            if (matches) return number(TOTAL, dump.substring(from, found ? header.start() : dump.length()));
        }
        return -1;
    }

    private static long number(Pattern pattern, String input) {
        Matcher m = pattern.matcher(input);
        return m.find() ? Long.parseLong(m.group(1).replace(",", "")) : -1;
    }

    private PerformanceStats() {}
}
