package com.homeswitch.ui;

import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

public final class Motion {
    public static final int FADE = 420, REDUCED = 150, LOAD_SAMPLE = 250, LOAD_GRACE = 800, BUFFER_GRACE = 400;
    public static final int BUFFER_WAIT = 4000, BUFFER_AHEAD = 6;
    public static final int PILL = com.homeswitch.motion.Spring.PILL, CIRCLE_LAG = 20;
    public static final float PILL_DAMPING = com.homeswitch.motion.Spring.PILL_DAMPING, CIRCLE_DAMPING = .78f;
    public static final float PILL_KICK_DP = 3f, PILL_CAP_DP = 6f;
    public static final Interpolator EASE = new PathInterpolator(.2f, 0f, 0f, 1f);
    private Motion() {}
}
