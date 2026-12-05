package com.homeswitch.launcher;

import com.homeswitch.ui.GlassContrast;

public final class GlassContrastTest {
    public static void main(String[] args) {
        if (GlassContrast.contrast(0xff000000, 0xffffffff) != 21) throw new AssertionError("black and white");
        if (GlassContrast.veil(0xff000000, false) != 97) throw new AssertionError("dark baseline");
        if (GlassContrast.veil(0xffffffff, true) != 115) throw new AssertionError("light baseline");
        for (int r = 0; r <= 255; r += 15) for (int g = 0; g <= 255; g += 15)
            for (int b = 0; b <= 255; b += 15) for (boolean light : new boolean[]{false, true}) {
                int sample = 0xff000000 | (r << 16) | (g << 8) | b;
                int alpha = GlassContrast.veil(sample, light);
                int glass = GlassContrast.blend(sample, light ? GlassContrast.LIGHT : GlassContrast.DARK, alpha / 255.0);
                if (alpha > 191 || GlassContrast.contrast(glass, light ? GlassContrast.INK : GlassContrast.WHITE) < 4.5
                        || GlassContrast.contrast(glass, GlassContrast.secondary(glass, light)) < 3)
                    throw new AssertionError("contrast failed for " + Integer.toHexString(sample) + ", light=" + light);
            }
        int[] bands = {0xffff0000, 0xff00ffff, 0xff1122ff};
        for (boolean light : new boolean[]{false, true}) {
            for (int alpha : new int[]{0, 128, 255}) {
                int limit = GlassContrast.limitingBackdrop(bands, alpha, light);
                int opacity = GlassContrast.veil(limit, light, true);
                int secondary = GlassContrast.secondary(GlassContrast.glass(limit, light, opacity, true), light);
                for (int i = 1; i < bands.length; i++) {
                    for (int step = 0; step <= 10; step++) {
                        int gradient = GlassContrast.blend(bands[i - 1], bands[i], step / 10.0);
                        int under = light ? 0xff000000 : GlassContrast.WHITE;
                        int backdrop = GlassContrast.blend(under, gradient, alpha / 255.0);
                        int glass = GlassContrast.glass(backdrop, light, opacity, true);
                        if (GlassContrast.contrast(glass, light ? GlassContrast.INK : GlassContrast.WHITE) < 4.5
                                || GlassContrast.contrast(glass, secondary) < 3)
                            throw new AssertionError("Gradient contrast failed at alpha " + alpha + ", light=" + light);
                    }
                }
            }
        }
        int opacity = GlassContrast.veil(0xff000000, true, true, GlassContrast.ORANGE);
        int orange = GlassContrast.glass(0xff000000, true, opacity, true, GlassContrast.ORANGE);
        if (GlassContrast.contrast(orange, GlassContrast.INK) < 4.5)
            throw new AssertionError("orange glass contrast against dark ink");
        System.out.println("Glass contrast passed.");
    }
}
