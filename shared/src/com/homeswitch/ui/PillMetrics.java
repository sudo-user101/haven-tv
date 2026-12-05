package com.homeswitch.ui;

public final class PillMetrics {
    public static final int TOP_DP = 30, RIGHT_DP = 86;
    public static final int PLAYER_CIRCLE_DP = 40, PLAYER_GAP_DP = 16;
    public static final int PLAYER_PAD_X_DP = 18, PLAYER_PAD_Y_DP = 14;
    public static final int PLAYER_BAR_GAP_DP = 8, PLAYER_TIMES_GAP_DP = 6, PLAYER_BUTTONS_GAP_DP = 12;
    public static final int PLAYER_BUTTON_DP = 32, PLAYER_BUTTON_GAP_DP = 14;
    public static final int PLAYER_CORNER_DP = 28;

    /** Text column width, with the minimum and cap applied to the whole pill. */
    /** How much of the screen width the pill may take so long titles fit (was 46%). */
    public static final float MAX_SHARE = .58f;

    public static int playerTextWidth(int measuredText, int screenWidth, float density) {
        int chrome = 2 * Math.round(PLAYER_PAD_X_DP * density)
                + Math.round(PLAYER_CIRCLE_DP * density) + Math.round(PLAYER_GAP_DP * density);
        int width = Math.min(Math.round(screenWidth * MAX_SHARE),
                Math.max(Math.round(420 * density), measuredText + chrome));
        return Math.max(1, width - chrome);
    }

    public final int diameter, inset, leadingGap, itemGap, trailing;

    public PillMetrics(int diameter, int minimumGap) {
        this.diameter = diameter;
        inset = Math.round(.14f * diameter);
        leadingGap = Math.max(minimumGap, Math.round(.38f * diameter));
        itemGap = Math.round(.30f * diameter);
        trailing = Math.round(.55f * diameter);
    }

    public int pausedTextWidth(int screenWidth) {
        return Math.max(1, Math.round(screenWidth * MAX_SHARE) - width(0));
    }

    public int width(int textWidth) { return inset + diameter + leadingGap + textWidth + trailing; }
}
