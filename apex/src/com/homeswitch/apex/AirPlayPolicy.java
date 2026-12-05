package com.homeswitch.apex;

final class AirPlayPolicy {
    static final long COOLDOWN_MS = 10 * 60_000L;
    static final int UNKNOWN = -1, IDLE = 0, ACTIVE = 1;

    static boolean healthy(boolean alive, boolean foreground, boolean http) {
        return alive && foreground && http;
    }

    static boolean restart(boolean screenOn, boolean processKnown, boolean alive, boolean foreground,
                           boolean http, int session, long now, long lastAttempt) {
        return screenOn && processKnown && !healthy(alive, foreground, http) && session == IDLE
                && (lastAttempt < 0 || now >= lastAttempt && now - lastAttempt >= COOLDOWN_MS);
    }

    static boolean foreground(String dump) {
        if (dump == null) return false;
        boolean receiver = false;
        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("* ServiceRecord{"))
                receiver = line.matches(".*\\bu0 com\\.homeswitch\\.airplay/(?:com\\.homeswitch\\.airplay)?\\.ReceiverService\\}");
            if (receiver && line.matches("isForeground=true(?:\\s.*)?")) return true;
        }
        return false;
    }

    private AirPlayPolicy() {}
}
