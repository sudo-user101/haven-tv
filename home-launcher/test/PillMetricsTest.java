package com.homeswitch.launcher;

import com.homeswitch.ui.GlassContrast;
import com.homeswitch.ui.PillMetrics;

public final class PillMetricsTest {
    public static void main(String[] args) {
        check(PillMetrics.playerTextWidth(50, 1920, 1) == 328, "Short titles use the 420dp pill");
        check(PillMetrics.playerTextWidth(500, 1920, 1) == 500, "Wider titles grow the pill");
        check(PillMetrics.playerTextWidth(900, 1920, 1) == 900, "Long titles widen the pill to fit");
        check(PillMetrics.playerTextWidth(1200, 1920, 1) == 1022, "Very long titles hit the 58% cap");
        check(PillMetrics.playerTextWidth(0, 720, 1) == 326, "The cap takes precedence on narrow screens");
        check(PillMetrics.playerTextWidth(50, 1920, 1.5f) == 492, "Insets and minimum scale by density");

        PillMetrics paused = new PillMetrics(26, 10);
        check(paused.width(paused.pausedTextWidth(1920)) == 1114, "Paused text fits inside the 58% cap");

        int glass = GlassContrast.playerGlass(GlassContrast.playerVeil() >>> 24);
        check(GlassContrast.contrast(glass, GlassContrast.WHITE) >= 7, "The primary line meets 7:1 on white video");
        check(GlassContrast.contrast(glass, GlassContrast.blend(glass, GlassContrast.WHITE, .70)) >= 7,
                "The genre suffix meets 7:1 under the brightest sheen");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
