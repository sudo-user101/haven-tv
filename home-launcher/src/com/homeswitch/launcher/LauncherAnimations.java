package com.homeswitch.launcher;

import android.animation.Animator;
import android.animation.ValueAnimator;
import java.util.WeakHashMap;

/** UI-thread accounting for the launcher's explicit animators. */
final class LauncherAnimations {
    private static final WeakHashMap<Animator, Boolean> tracked = new WeakHashMap<>();

    private LauncherAnimations() {}

    static <T extends Animator> T track(T animator) {
        tracked.put(animator, Boolean.TRUE);
        return animator;
    }

    static ValueAnimator ofFloat(float... values) { return track(ValueAnimator.ofFloat(values)); }

    static int live() {
        int count = 0;
        for (Animator animator : tracked.keySet()) if (animator.isStarted()) count++;
        return count;
    }
}
