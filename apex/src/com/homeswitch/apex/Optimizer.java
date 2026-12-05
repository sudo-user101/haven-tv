package com.homeswitch.apex;

import android.content.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Optimize, the TV version of the Mac app's maintenance tasks: a quick performance check plus
 * a few jobs the helper can run or queue for a quiet period.
 */
final class Optimizer {

    static final class Task {
        final String id, title, detail;
        final boolean defaultOn;
        Task(String id, String title, String detail, boolean defaultOn) { this.id = id; this.title = title; this.detail = detail; this.defaultOn = defaultOn; }
    }

    enum Outcome { APPLIED, QUEUED, SKIPPED }

    static final List<Task> ALL = new ArrayList<>();
    static {
        ALL.add(new Task("fstrim", "Schedule storage TRIM",
                "Asks Android to issue TRIM when the TV is off or Haven Home is in low-power idle.", true));
        ALL.add(new Task("logs", "Clear the system activity log",
                "Clears Android’s logcat buffers. This removes information used to diagnose problems.", false));
        ALL.add(new Task("wifi", "Reconnect Wi-Fi",
                "Restarts Wi-Fi. The TV loses its network connection for a few seconds.", false));
    }

    /** The performance check shown above the tasks: {text, "ok"|"warn"}. */
    static List<String[]> diagnose(TvStats s) {
        List<String[]> out = new ArrayList<>();
        long[] ft = Storage.freeTotal();
        float free = (float) ft[0] / ft[1];
        boolean low = ft[0] < Performance.WARN_BYTES;
        out.add(new String[]{"Storage: " + Storage.size(ft[0]) + " free (" + Math.round(free * 100) + "%)" + (low ? " — running low, try Clean" : ""), low ? "warn" : "ok"});
        if (s.memTotal > 0) {
            out.add(new String[]{"Memory: " + Storage.size(s.memAvail) + " available",
                    s.memAvail < 300L * 1024 * 1024 ? "warn" : "ok"});
        }
        if (s.temp > 0) out.add(new String[]{"Temperature: " + Math.round(s.temp) + "°C" + (s.temp > 75 ? " — give the box some air" : ""), s.temp > 75 ? "warn" : "ok"});
        long days = s.uptimeMs / 86_400_000L;
        out.add(new String[]{"On for " + (days > 0 ? days + (days == 1 ? " day" : " days") : "less than a day") + (days >= 7 ? " — a restart can help" : ""), days >= 7 ? "warn" : "ok"});
        return out;
    }

    interface Progress { void done(String id, Outcome o); }

    static Map<String, Outcome> run(List<String> ids, AdbShell sh, Context c, Progress p) {
        Map<String, Outcome> res = new LinkedHashMap<>();
        for (String id : ids) {
            Outcome o;
            if ("fstrim".equals(id)) {
                o = Performance.queueTrim(c, sh, "flash_trim", "Flash TRIM") ? Outcome.QUEUED : Outcome.SKIPPED;
            } else {
                o = Performance.probe(c, sh) ? runOne(id, sh, c) : Outcome.SKIPPED;
            }
            res.put(id, o);
            if (p != null) p.done(id, o);
        }
        return res;
    }

    private static Outcome runOne(String id, AdbShell sh, Context c) {
        String title, command;
        switch (id) {
            case "logs":
                title = "Cleared Android logcat";
                command = "logcat -c";
                break;
            case "wifi":
                title = "Requested Wi-Fi reconnect";
                command = "{ (svc wifi disable; sleep 3; svc wifi enable) >/dev/null 2>&1 & }";
                break;
            default:
                return Outcome.SKIPPED;
        }
        String output = Performance.mutate(sh, command, 10_000);
        Performance.log(c, title, Performance.outcome(output));
        return Performance.succeeded(output) ? Outcome.APPLIED : Outcome.SKIPPED;
    }
}
