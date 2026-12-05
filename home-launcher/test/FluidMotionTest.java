package com.homeswitch.launcher;

import com.homeswitch.ui.MorphDiff;
import com.homeswitch.ui.PillMetrics;

import com.homeswitch.motion.KeyMomentum;
import com.homeswitch.motion.Spring;

public final class FluidMotionTest {
    public static void main(String[] args) {
        criticalDoesNotOvershoot();
        underdampedSettles();
        retargetKeepsPositionAndVelocity();
        repeatAcceleratesAndResets();
        impulseAccumulatesAndCaps();
        pillWidthIncludesSpacing();
        require(MorphDiff.heldWidth(220, 80) == 220, "longer incoming text needs its final width");
        require(MorphDiff.heldWidth(80, 220) == 220, "outgoing glyphs keep their width during the morph");
        require(MorphDiff.heldWidth(80, 0) == 80, "width shrinks when the outgoing glyphs are gone");
        System.out.println("FluidMotionTest passed");
    }

    private static void criticalDoesNotOvershoot() {
        Spring spring = new Spring(0);
        spring.target(1, Spring.FOCUS_DAMPING, Spring.FOCUS);
        double previous = 0;
        for (int i = 0; i < Spring.FOCUS; i++) {
            spring.advance(1);
            double position = spring.position();
            require(position >= previous && position <= 1, "critical response must approach the target monotonically");
            previous = position;
        }
        require(previous > .99, "focus spring settles within one percent by 300 ms");
    }

    private static void underdampedSettles() {
        Spring spring = new Spring(0);
        spring.target(1, Spring.PILL_DAMPING, Spring.PILL_EXPAND);
        int peak = 220;
        spring.advance(peak);
        require(spring.position() > 1.03 && spring.position() < 1.05, "pill spring has a small overshoot");
        spring.advance(Spring.PILL_EXPAND - peak);
        require(Math.abs(spring.position() - 1) < .01, "pill expand settles by 340 ms");

        Spring collapse = new Spring(1);
        collapse.target(0, 1, Spring.PILL_COLLAPSE);
        for (int i = 0; i < Spring.PILL_COLLAPSE; i++) {
            double before = collapse.position();
            collapse.advance(1);
            require(collapse.position() >= 0 && collapse.position() < before, "pill collapse has no overshoot");
        }
        require(collapse.position() < .01, "pill collapse settles by 250 ms");
    }

    private static void retargetKeepsPositionAndVelocity() {
        Spring spring = new Spring(0);
        spring.target(1, Spring.FOCUS_DAMPING, Spring.FOCUS);
        spring.advance(70);
        double position = spring.position(), velocity = spring.velocity();
        spring.target(0, Spring.FOCUS_DAMPING, Spring.FOCUS);
        require(spring.position() == position && spring.velocity() == velocity, "retargeting keeps both state variables");
        spring.advance(.01);
        require(Math.abs((spring.position() - position) / .01 - velocity) < .0001, "velocity is the derivative after retargeting");
        spring.advance(300);
        require(Math.abs(spring.position()) < .01, "redirected spring settles at its new target");
    }

    private static void impulseAccumulatesAndCaps() {
        Spring spring = new Spring(0);
        spring.target(0, Spring.PILL_DAMPING, Spring.PILL);
        spring.kick(3, 6);
        require(spring.velocity() == 3 && spring.position() == 0, "a move kicks velocity, not position");
        spring.kick(3, 6);
        spring.kick(3, 6);
        require(spring.velocity() == 6, "same-direction moves add up to the cap");
        spring.kick(-3, 6);
        require(spring.velocity() == 3, "reversing direction subtracts from current velocity");
        spring.kick(-12, 6);
        require(spring.velocity() == -6, "the cap applies in both directions");
        spring.advance(60);
        double velocity = spring.velocity();
        spring.target(0, Spring.PILL_DAMPING, Spring.PILL);
        require(spring.velocity() == velocity, "retargeting a moving pill keeps its velocity");
    }

    private static void pillWidthIncludesSpacing() {
        PillMetrics metrics = new PillMetrics(26, 10);
        require(metrics.inset == 4 && metrics.leadingGap == 10 && metrics.trailing == 14
                && metrics.itemGap == 8, "capsule spacing scales with the circle diameter");
        require(metrics.width(MorphDiff.heldWidth(220, 80)) == 274,
                "incoming and outgoing content share the same inset, leading gap and trailing padding");
        require(new PillMetrics(20, 10).leadingGap == 10, "leading gap has a 10dp minimum");
    }

    private static void repeatAcceleratesAndResets() {
        require(KeyMomentum.settle(599, false) == 300 && KeyMomentum.steps(3, 599, false) == 1, "first repeats move one item");
        require(KeyMomentum.settle(850, false) == 240 && KeyMomentum.steps(3, 850, false) == 2, "hold accelerates");
        require(KeyMomentum.steps(2, 1100, false) == 2 && KeyMomentum.settle(5000, false) == 180, "speed has a cap");
        require(KeyMomentum.steps(2, 5000, true) == 1 && KeyMomentum.settle(5000, true) == 150, "reduced motion disables acceleration");
        require(KeyMomentum.settle(0, false) == 300, "release restores the standard spring");
    }

    private static void require(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
}
