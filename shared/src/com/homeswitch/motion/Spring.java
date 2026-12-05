package com.homeswitch.motion;

/** Analytic unit-mass spring. Retargeting preserves both position and velocity. */
public final class Spring {
    public static final float FOCUS_DAMPING = 1f, PILL_DAMPING = .72f, SHEET_DAMPING = 1f;
    public static final int FOCUS = 300, PILL = 420, SHEET = 380;
    public static final int PILL_EXPAND = 340, PILL_COLLAPSE = 250;
    private double position, velocity, target, frequency, damping, oscillation;

    public Spring(double position) { this.position = position; }

    public void target(double target, double ratio, int settleMs) {
        this.target = target;
        frequency = 7.0 / settleMs;
        damping = ratio * frequency;
        oscillation = frequency * Math.sqrt(Math.max(0, 1 - ratio * ratio));
    }

    public void advance(double ms) {
        double offset = position - target;
        double decay = Math.exp(-damping * ms);
        double a = velocity + damping * offset;
        double cosine = oscillation == 0 ? 1 : Math.cos(oscillation * ms);
        double sine = oscillation == 0 ? ms : Math.sin(oscillation * ms) / oscillation;
        double shape = offset * cosine + a * sine;
        position = target + decay * shape;
        velocity = decay * (a * cosine - offset * oscillation * oscillation * sine - damping * shape);
    }

    /** Add an impulse in units per millisecond while bounding repeated kicks. */
    public void kick(double impulse, double limit) {
        velocity = Math.max(-limit, Math.min(limit, velocity + impulse));
    }

    public void finish() { position = target; velocity = 0; }
    public double position() { return position; }
    public double velocity() { return velocity; }
}
