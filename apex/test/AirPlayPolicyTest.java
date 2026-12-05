package com.homeswitch.apex;

final class AirPlayPolicyTest {
    private static final long NOW = 1_000_000;

    public static void main(String[] args) {
        check(AirPlayPolicy.healthy(true, true, true), "all checks pass");
        check(!AirPlayPolicy.healthy(false, true, true), "requires receiver PID");
        check(!AirPlayPolicy.healthy(true, false, true), "requires foreground service");
        check(!AirPlayPolicy.healthy(true, true, false), "requires /info");
        check(restart(true, true, false, false, false, AirPlayPolicy.IDLE, -1), "known dead receiver");
        check(restart(true, true, true, false, true, AirPlayPolicy.IDLE, -1), "idle service lost foreground");
        check(restart(true, true, true, true, false, AirPlayPolicy.IDLE, -1), "unreachable idle receiver");
        check(!restart(true, true, true, true, true, AirPlayPolicy.IDLE, -1), "already healthy");
        check(!restart(false, true, false, false, false, AirPlayPolicy.IDLE, -1), "screen off");
        check(!restart(true, false, false, false, false, AirPlayPolicy.IDLE, -1), "inconclusive process check");
        check(!restart(true, true, true, false, false, AirPlayPolicy.ACTIVE, -1), "active session");
        check(!restart(true, true, true, false, false, AirPlayPolicy.UNKNOWN, -1), "inconclusive session check");
        check(!restart(true, true, false, false, false, AirPlayPolicy.IDLE,
                NOW - AirPlayPolicy.COOLDOWN_MS + 1), "cooldown");
        check(restart(true, true, false, false, false, AirPlayPolicy.IDLE,
                NOW - AirPlayPolicy.COOLDOWN_MS), "cooldown boundary");
        check(!restart(true, true, false, false, false, AirPlayPolicy.IDLE, NOW + 1), "wall clock rollback");

        String receiver = "  * ServiceRecord{44 u0 com.homeswitch.airplay/.ReceiverService}\n";
        String foreground = "    isForeground=true foregroundId=1 foregroundNoti=Notification\n";
        check(AirPlayPolicy.foreground(receiver + foreground), "foreground service dump");
        check(!AirPlayPolicy.foreground(receiver + "    startRequested=true"), "background service");
        check(!AirPlayPolicy.foreground(receiver + "  * ServiceRecord{45 u0 other/.Service}\n" + foreground),
                "other foreground service");
        System.out.println("AirPlay health and restart policy passed");
    }

    private static boolean restart(boolean screenOn, boolean processKnown, boolean alive,
                                   boolean foreground, boolean http, int session, long last) {
        return AirPlayPolicy.restart(screenOn, processKnown, alive, foreground, http, session, NOW, last);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
