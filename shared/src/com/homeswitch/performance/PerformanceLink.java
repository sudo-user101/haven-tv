package com.homeswitch.performance;

/** Signature-protected requests between the three Haven apps. */
public final class PerformanceLink {
    public static final long IDLE_MS = 20_000;
    public static final String HOME_IDLE = "com.homeswitch.launcher.APEX_DOCK_IDLE";
    public static final String HOME_TRIM = "com.homeswitch.launcher.TRIM";
    public static final String SWITCH_IDLE = "com.homeswitch.tv.APEX_IDLE";
    public static final String SWITCH_TRIM = "com.homeswitch.tv.TRIM";

    public static final String RENDERER_EVENT = "com.homeswitch.apex.RENDERER_EVENT";

    private PerformanceLink() {}
}
