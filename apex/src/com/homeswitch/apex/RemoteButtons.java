package com.homeswitch.apex;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Manages the detached shell watcher through Apex's local ADB connection. */
final class RemoteButtons {
    private static final String PREF = "remoteAppsButton";
    private static final String SCRIPT = "/data/local/tmp/haven-buttons.sh";
    private static final String PID = "/data/local/tmp/haven-buttons.pid";
    private static final String CURRENT = "grep -qF " + AdbShell.q("com.homeswitch.apex/.AppsButtonActivity -f 0x18010000 --el inputTime") + " " + SCRIPT;
    private static final String CHECK =
            "running() { read -r pid < " + PID + " || return 1; "
            + "case \"$pid\" in ''|0|1|*[!0-9]*) return 1;; esac; "
            + "kill -0 \"$pid\" && [ \"$(tr '\\000' ' ' < /proc/$pid/cmdline)\" = "
            + AdbShell.q("sh " + SCRIPT + " ") + " ]; }; ";

    private static volatile String status = "Checking…";

    static boolean enabled(Context c) { return Storage.prefs(c).getBoolean(PREF, true); }

    static void toggle(Context c) {
        Storage.prefs(c).edit().putBoolean(PREF, !enabled(c)).apply();
    }

    static String status() { return status; }

    static synchronized void sync(Context c, AdbShell sh) {
        boolean on = enabled(c);
        String result = sh.quiet(CHECK + (on
                ? "if running 2>/dev/null; then if " + CURRENT + "; then echo ok; "
                    + "else kill -TERM -- \"-$pid\" && rm -f " + PID + " && echo missing; fi; "
                    + "else echo missing; fi"
                // setsid gives the watcher its own process group, including getevent.
                : "if running 2>/dev/null; then kill -TERM -- \"-$pid\" || exit 1; fi; "
                    + "rm -f " + PID + " && echo ok"), 3000);
        if (on && "missing".equals(trim(result))) {
            try {
                result = start(c, sh);
            } catch (IOException e) {
                Log.w("Apex", "Could not read the remote button watcher", e);
                result = "";
            }
        }
        status = result == null ? "Remote button: needs network ADB"
                : "ok".equals(trim(result)) ? "" : "Remote button: watcher update failed";
    }

    private static String start(Context c, AdbShell sh) throws IOException {
        int raw = c.getResources().getIdentifier("haven_buttons", "raw", c.getPackageName());
        ByteArrayOutputStream script = new ByteArrayOutputStream();
        try (InputStream in = c.getResources().openRawResource(raw)) {
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) != -1) script.write(buf, 0, n);
        }
        // Confirm the detached process claimed its PID before releasing the Java lock.
        return sh.quiet(CHECK + "if running 2>/dev/null; then echo ok; exit; fi; "
                + "umask 077; rm -f " + PID + " && printf '%s' "
                + AdbShell.q(script.toString("UTF-8")) + " > " + SCRIPT + " || exit 1; "
                + "setsid sh " + SCRIPT + " </dev/null >/dev/null 2>&1 & "
                + "for attempt in 1 2 3 4 5; do "
                + "if running 2>/dev/null; then echo ok; exit; fi; sleep 0.2; done", 4000);
    }

    private static String trim(String result) { return result == null ? "" : result.trim(); }
}
