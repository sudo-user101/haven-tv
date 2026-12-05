package com.homeswitch.ui;

public final class GlassContrast {
    public static final int DARK = 0xff1e1e21, LIGHT = 0xfff2f2f5;
    public static final int ORANGE = 0xffff9f0a;
    public static final int PLAYER_TINT = 0xff101012, PLAYER_SHEEN = 0x09;
    public static final int INK = 0xff1c1c1e, WHITE = 0xffffffff;

    public static int blend(int under, int over, double alpha) {
        int result = 0xff000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int a = (under >>> shift) & 255, b = (over >>> shift) & 255;
            result |= (int) Math.round(a + (b - a) * alpha) << shift;
        }
        return result;
    }

    public static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
    }

    private static double luminance(int color) {
        return .2126 * linear(color >> 16) + .7152 * linear(color >> 8) + .0722 * linear(color);
    }

    private static double linear(int channel) {
        double s = (channel & 255) / 255.0;
        return s <= .04045 ? s / 12.92 : Math.pow((s + .055) / 1.055, 2.4);
    }

    // Bound each channel across the gradient, including the live backdrop during fades.
    public static int limitingBackdrop(int[] bands, int alpha, boolean light) {
        int underlying = light ? 0xff000000 : WHITE;
        int limit = 0xff000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int channel = light ? 255 : 0;
            for (int band : bands) {
                int value = (band >>> shift) & 255;
                channel = light ? Math.min(channel, value) : Math.max(channel, value);
            }
            limit |= channel << shift;
        }
        return blend(underlying, limit, alpha / 255.0);
    }

    public static int veil(int sample, boolean light) {
        return veil(sample, light, false);
    }

    public static int veil(int sample, boolean light, boolean sheen) {
        return veil(sample, light, sheen, light ? LIGHT : DARK);
    }

    public static int veil(int sample, boolean light, boolean sheen, int tint) {
        int opacity = light ? 115 : 97;
        int primary = light ? INK : WHITE;
        while (opacity < 255) {
            int glass = glass(sample, light, opacity, sheen, tint);
            if (contrast(glass, primary) >= 4.5
                    && contrast(glass, secondary(glass, light)) >= 3) break;
            opacity = Math.min(opacity < 191 ? 191 : 255, opacity + 15);
        }
        return opacity;
    }

    public static int glass(int sample, boolean light, int opacity, boolean sheen) {
        return glass(sample, light, opacity, sheen, light ? LIGHT : DARK);
    }

    public static int glass(int sample, boolean light, int opacity, boolean sheen, int tint) {
        int glass = blend(sample, tint, opacity / 255.0);
        // The white sheen only reduces contrast for white text.
        return sheen && !light ? blend(glass, WHITE, 0x38 / 255.0) : glass;
    }

    public static int playerVeil() {
        int opacity = 206;
        while (contrast(playerGlass(opacity), blend(playerGlass(opacity), WHITE, .70)) < 7 && opacity < 255)
            opacity++;
        return opacity << 24 | (PLAYER_TINT & 0xffffff);
    }

    public static int playerGlass(int opacity) {
        return blend(blend(WHITE, PLAYER_TINT, opacity / 255.0), WHITE, PLAYER_SHEEN / 255.0);
    }

    public static int secondary(int glass, boolean light) {
        return blend(glass, light ? INK : WHITE, .8);
    }
}
