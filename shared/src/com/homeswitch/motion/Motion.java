package com.homeswitch.motion;

import android.animation.ValueAnimator;
import android.content.Context;
import android.provider.Settings;
import android.view.View;
import android.view.KeyEvent;
import android.view.Choreographer;

public final class Motion {
    public static final int PRESS = 90, REDUCED = 150;
    public static final float PRESS_SCALE = .96f;
    private static final int FOCUS_TAG = 0x7f0f00f1, TRANSFORM_TAG = 0x7f0f00f2, FADE_TAG = 0x7f0f00f3;

    private Motion() {}

    private static final java.util.WeakHashMap<android.animation.Animator, Boolean> propertyAnimations =
            new java.util.WeakHashMap<>();
    private static final android.animation.AnimatorListenerAdapter propertyListener =
            new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationStart(android.animation.Animator animator) {
                    propertyAnimations.put(animator, Boolean.TRUE);
                }
                @Override public void onAnimationEnd(android.animation.Animator animator) {
                    propertyAnimations.remove(animator);
                }
            };

    public static android.view.ViewPropertyAnimator propertyAnimator(View view) {
        return view.animate().setListener(propertyListener);
    }

    public static int livePropertyAnimations() { return propertyAnimations.size(); }

    public static int liveDrivers(View view) {
        int active = view.getTag(FADE_TAG) == null ? 0 : 1;
        Focus focus = (Focus) view.getTag(FOCUS_TAG);
        Transform transform = (Transform) view.getTag(TRANSFORM_TAG);
        if (focus != null) active += focus.scale.active() + focus.lift.active();
        if (transform != null) active += transform.x.active() + transform.y.active() + transform.scale.active();
        return active;
    }

    public static boolean reduced(Context context) {
        return !ValueAnimator.areAnimatorsEnabled() || Settings.Global.getInt(context.getContentResolver(),
                "homeswitch_reduce_motion", 0) != 0;
    }

    public static void fade(View view, float alpha, int duration, Runnable end) {
        fade(view, alpha, duration, end, true);
    }

    public static void fadeDirect(View view, float alpha, int duration, Runnable end) {
        fade(view, alpha, duration, end, false);
    }

    private static void fade(View view, float alpha, int duration, Runnable end, boolean layer) {
        cancelFade(view);
        if (ValueAnimator.areAnimatorsEnabled()) {
            android.view.ViewPropertyAnimator animator = propertyAnimator(view).alpha(alpha).setStartDelay(0)
                    .setDuration(duration).withEndAction(end);
            if (layer) animator.withLayer();
            animator.start();
        } else {
            Fade fade = new Fade(view, alpha, duration, end);
            view.setTag(FADE_TAG, fade);
            Choreographer.getInstance().postFrameCallback(fade);
        }
    }

    public static void cancelFade(View view) {
        view.animate().cancel();
        Fade fade = (Fade) view.getTag(FADE_TAG);
        if (fade != null) {
            Choreographer.getInstance().removeFrameCallback(fade);
            view.setTag(FADE_TAG, null);
        }
    }

    // Explicit opacity-only feedback when the Android property animator scale is zero.
    private static final class Fade implements Choreographer.FrameCallback {
        final View view;
        final float from, to;
        final long duration;
        final Runnable end;
        final long start = System.nanoTime();

        Fade(View view, float to, int duration, Runnable end) {
            this.view = view;
            from = view.getAlpha();
            this.to = to;
            this.duration = duration * 1_000_000L;
            this.end = end;
        }

        @Override public void doFrame(long time) {
            float fraction = Math.max(0f, Math.min(1f, (time - start) / (float) duration));
            view.setAlpha(from + (to - from) * fraction);
            if (fraction < 1) Choreographer.getInstance().postFrameCallback(this);
            else {
                view.setTag(FADE_TAG, null);
                if (end != null) end.run();
            }
        }
    }

    public abstract static class Driver implements ValueAnimator.AnimatorUpdateListener {
        private final Spring spring;
        private final ValueAnimator clock = ValueAnimator.ofFloat(0, 1);
        private final float ratio;
        private long lastFrame, end;

        public Driver(float initial, float ratio) {
            spring = new Spring(initial);
            this.ratio = ratio;
            clock.setDuration(Integer.MAX_VALUE);
            clock.addUpdateListener(this);
        }

        public void to(float value, int settleMs) {
            spring.target(value, ratio, settleMs);
            if (!clock.isRunning()) {
                end = settleMs;
                lastFrame = 0;
                clock.start();
            } else {
                end = lastFrame + settleMs;
            }
        }

        public void stop() { clock.cancel(); }

        public void snap(float value) {
            stop();
            spring.target(value, ratio, Spring.FOCUS);
            spring.finish();
            apply(value);
        }

        @Override public void onAnimationUpdate(ValueAnimator animation) {
            long frame = animation.getCurrentPlayTime();
            if (frame >= end) {
                spring.finish();
                clock.cancel();
            } else {
                spring.advance(frame - lastFrame);
            }
            lastFrame = frame;
            apply((float) spring.position());
        }

        private int active() { return clock.isStarted() ? 1 : 0; }

        protected abstract void apply(float value);
    }

    public static final class Input {
        private View pressed;
        private long held;
        private long nudged;

        public void key(KeyEvent event, View focus) {
            int key = event.getKeyCode();
            if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    clear();
                    pressed = focus != null && focus.isClickable() ? focus : null;
                    press(pressed, true);
                } else if (event.getAction() == KeyEvent.ACTION_UP) {
                    clear();
                }
            } else if (key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_RIGHT) {
                releasePress();
                if (event.getAction() == KeyEvent.ACTION_UP && fast() && focus != null
                        && !reduced(focus.getContext())) {
                    Focus motion = state(focus);
                    motion.scale.to(motion.size, Spring.FOCUS);
                    motion.lift.to(motion.targetLift, Spring.FOCUS);
                }
                held = event.getAction() == KeyEvent.ACTION_DOWN ? event.getEventTime() - event.getDownTime() : 0;
            }
        }

        public void afterDirection(KeyEvent event, View previous, View current) {
            if (current == null || current.onCheckIsTextEditor() || event.getAction() != KeyEvent.ACTION_DOWN) return;
            int direction;
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT: direction = View.FOCUS_LEFT; break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: direction = View.FOCUS_RIGHT; break;
                case KeyEvent.KEYCODE_DPAD_UP: direction = View.FOCUS_UP; break;
                case KeyEvent.KEYCODE_DPAD_DOWN: direction = View.FOCUS_DOWN; break;
                default: return;
            }
            boolean reduced = reduced(current.getContext());
            if (current != previous) {
                if (KeyMomentum.steps(event.getRepeatCount(), held, reduced) == 2) {
                    View next = current.focusSearch(direction);
                    if (next != null && next != previous) next.requestFocus(direction);
                }
                return;
            }
            if (event.getRepeatCount() > 0 && event.getEventTime() - nudged < 180) return;
            nudged = event.getEventTime();
            Focus motion = state(current);
            if (reduced) {
                fade(current, .84f, 60, motion.releaseEdge);
            } else {
                motion.scale.to(motion.size * .985f, 90);
                current.removeCallbacks(motion.releaseEdge);
                current.postDelayed(motion.releaseEdge, 70);
            }
        }

        public int settle(View view) { return KeyMomentum.settle(held, reduced(view.getContext())); }
        public boolean fast() { return held >= KeyMomentum.ACCELERATE_MS; }

        public void clear() {
            releasePress();
            held = nudged = 0;
        }

        private void releasePress() {
            press(pressed, false);
            pressed = null;
        }
    }

    private static final class Transform {
        final Driver x, y, scale;

        Transform(final View view) {
            x = new Driver(view.getTranslationX(), Spring.SHEET_DAMPING) {
                @Override protected void apply(float value) { view.setTranslationX(value); }
            };
            y = new Driver(view.getTranslationY(), Spring.SHEET_DAMPING) {
                @Override protected void apply(float value) { view.setTranslationY(value); }
            };
            scale = new Driver(view.getScaleX(), Spring.SHEET_DAMPING) {
                @Override protected void apply(float value) { view.setScaleX(value); view.setScaleY(value); }
            };
        }
    }

    private static Transform transformState(View view) {
        Transform motion = (Transform) view.getTag(TRANSFORM_TAG);
        if (motion == null) {
            motion = new Transform(view);
            view.setTag(TRANSFORM_TAG, motion);
        }
        return motion;
    }

    public static void place(View view, float x, float y, float scale) {
        Transform motion = transformState(view);
        motion.x.snap(x);
        motion.y.snap(y);
        motion.scale.snap(scale);
    }

    public static void transform(View view, float x, float y, float scale, int settle, boolean snap) {
        if (reduced(view.getContext())) {
            place(view, 0, 0, 1);
        } else if (snap) {
            place(view, x, y, scale);
        } else {
            Transform motion = transformState(view);
            motion.x.to(x, settle);
            motion.y.to(y, settle);
            motion.scale.to(scale, settle);
        }
    }

    private static final class Focus {
        final Driver scale, lift;
        float size = 1, targetLift;
        final Runnable releaseEdge;
        boolean pressed;

        Focus(final View view) {
            scale = new Driver(view.getScaleX(), Spring.FOCUS_DAMPING) {
                @Override protected void apply(float value) {
                    view.setScaleX(value);
                    view.setScaleY(value);
                }
            };
            lift = new Driver(view.getTranslationY(), Spring.FOCUS_DAMPING) {
                @Override protected void apply(float value) { view.setTranslationY(value); }
            };
            releaseEdge = new Runnable() {
                @Override public void run() {
                    if (reduced(view.getContext())) fade(view, 1f, 90, null);
                    else scale.to(pressed ? size * PRESS_SCALE : size, 180);
                }
            };
        }
    }

    private static Focus state(View view) {
        Focus state = (Focus) view.getTag(FOCUS_TAG);
        if (state == null) {
            state = new Focus(view);
            view.setTag(FOCUS_TAG, state);
        }
        return state;
    }

    public static void focus(View view, float scale, float lift, int settle, boolean snap) {
        Focus state = state(view);
        state.size = scale;
        state.targetLift = lift;
        view.removeCallbacks(state.releaseEdge);
        float target = state.pressed ? scale * PRESS_SCALE : scale;
        if (reduced(view.getContext())) {
            state.scale.snap(1);
            state.lift.snap(0);
        } else if (snap) {
            state.scale.snap(target);
            state.lift.snap(lift);
        } else {
            state.scale.to(target, settle);
            state.lift.to(lift, settle);
        }
    }

    public static void press(View view, boolean pressed) {
        if (view == null) return;
        Focus state = state(view);
        if (state.pressed == pressed) return;
        state.pressed = pressed;
        view.removeCallbacks(state.releaseEdge);
        if (reduced(view.getContext())) {
            fade(view, pressed ? .82f : 1f, REDUCED, null);
        } else {
            state.scale.to(pressed ? state.size * PRESS_SCALE : state.size, pressed ? PRESS : Spring.FOCUS);
        }
    }
}
