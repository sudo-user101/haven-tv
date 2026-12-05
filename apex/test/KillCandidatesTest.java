package com.homeswitch.apex;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class KillCandidatesTest {
    public static void main(String[] args) {
        String dump = "ACTIVITY MANAGER RUNNING PROCESSES (dumpsys activity processes)\n  All known processes:\n"
                + process("APP", 10001, "app.clean", "app.clean", "", 925, 930, 16, 16)
                + process("APP", 10001, "app.clean:remote", "app.clean", "", 999, 999, 19, 19)
                + process("APP", 10002, "app.current", "app.current", "", 920, 920, 16, 16)
                + process("APP", 10003, "app.media", "app.media", "", 920, 920, 16, 16)
                + process("APP", 10004, "app.audio", "app.audio", "", 920, 920, 16, 16)
                + process("APP", 10005, "app.recent1", "app.recent1", "", 920, 920, 16, 16)
                + process("APP", 10006, "app.recent2", "app.recent2", "", 920, 920, 16, 16)
                + process("APP", 10007, "com.homeswitch.airplay", "com.homeswitch.airplay", "", 920, 920, 16, 16)
                + process("PERS", 10008, "app.persistent", "app.persistent", "", 920, 920, 16, 16)
                + process("APP", 10009, "app.mixed", "app.mixed", "", 920, 920, 16, 16)
                + process("APP", 10009, "app.mixed:service", "app.mixed", "", 500, 920, 10, 16)
                + process("APP", 10010, "app.shared", "app.shared, app.other", "", 920, 920, 16, 16)
                + process("APP", 10011, "app.depended", "app.depended", "", 920, 920, 16, 16)
                + process("APP", 10012, "app.service", "app.service", "app.depended", 500, 500, 10, 10)
                + process("APP", 10013, "app.pending", "app.pending", "", 920, 920, 10, 16)
                + process("APP", 10014, "app.remote:worker", "app.remote", "", 920, 920, 16, 16)
                + process("APP", 1000, "app.system", "app.system", "", 920, 920, 16, 16)
                + process("APP", 10016, "app.preinstalled", "app.preinstalled", "", 920, 920, 16, 16)
                + process("APP", 10017, "app.collision", "app.collision", "", 920, 920, 16, 16)
                + process("APP", 10018, "app.collision", "app.different", "", 500, 500, 10, 10);
        List<KillCandidates.Process> procs = KillCandidates.processes(dump + "\n  OOM levels:\n");
        check(procs != null, "complete Android process dump");
        Set<String> ordinary = new HashSet<>(Arrays.asList("app.clean", "app.current", "app.media", "app.audio",
                "app.recent1", "app.recent2", "com.homeswitch.airplay", "app.persistent", "app.mixed",
                "app.shared", "app.depended", "app.service", "app.pending", "app.remote", "app.system",
                "app.collision", "app.different"));
        Set<String> protectedApps = new HashSet<>(Arrays.asList("app.media", "app.recent1", "app.recent2"));
        Set<Integer> audio = new HashSet<>(Arrays.asList(10004));
        check(KillCandidates.eligible(procs, ordinary, protectedApps, audio, "app.current", false)
                .equals(new HashSet<>(Arrays.asList("app.clean", "app.remote", "app.collision"))), "cached-only kill exclusions");
        check(KillCandidates.eligible(procs, ordinary, protectedApps, audio, "app.current", true)
                .equals(new HashSet<>(Arrays.asList("app.clean"))), "trim requires an unambiguous main process");
        check(KillCandidates.eligible(procs, ordinary, protectedApps, audio, null, false).isEmpty(), "unknown focus");
        check(KillCandidates.processes(dump) == null, "incomplete dump");
        check(KillCandidates.processes(dump + "  *APP* unexpected format\n  OOM levels:\n") == null, "unfamiliar dump");
        System.out.println("Kill candidate filter passed.");
    }

    private static String process(String type, int uid, String name, String packages, String dependency,
                                  int adj, int setAdj, int state, int setState) {
        return "  *" + type + "* UID " + uid + " ProcessRecord{34af2 " + uid + ":" + name + "/u0a8}\n"
                + "    packageList={" + packages + "}\n"
                + (dependency.isEmpty() ? "" : "    packageDependencies={" + dependency + "}\n")
                + "    thread=android.app.IApplicationThread$Stub$Proxy@86e21\n"
                + "    oom adj: max=1001 curRaw=" + adj + " setRaw=" + setAdj + " cur=" + adj + " set=" + setAdj + "\n"
                + "    curProcState=" + state + " mRepProcState=" + state + " pssProcState=" + state + " setProcState=" + setState + "\n";
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
