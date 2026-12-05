package com.homeswitch.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import com.homeswitch.motion.Spring;

/** Two matching cubic contours, in fractions of the avatar diameter. */
public final class PlayPauseGlyph {
    public static final int DURATION = 320;
    private static final float[] LEFT_BAR = bar(-.165f), RIGHT_BAR = bar(.055f);
    private static final float[] LEFT_PLAY = {
        -.15f, -.158f,
        -.15f, -.204f, -.127f, -.222f, -.082f, -.197f,
        -.04f, -.174f, .01f, -.147f, .052f, -.124f,
        .052f, -.052f, .052f, .052f, .052f, .124f,
        .01f, .147f, -.04f, .174f, -.082f, .197f,
        -.127f, .222f, -.15f, .204f, -.15f, .158f,
        -.15f, .06f, -.15f, -.06f, -.15f, -.158f
    };
    private static final float[] RIGHT_PLAY = {
        .048f, -.126f,
        .048f, -.126f, .048f, -.126f, .048f, -.126f,
        .11f, -.092f, .175f, -.057f, .216f, -.034f,
        .256f, -.011f, .256f, .011f, .216f, .034f,
        .175f, .057f, .11f, .092f, .048f, .126f,
        .048f, .126f, .048f, .126f, .048f, .126f,
        .048f, .06f, .048f, -.06f, .048f, -.126f
    };

    private final Path path = new Path();
    private final Spring spring = new Spring(0);
    private long frame, end;

    private static float[] bar(float left) {
        float mid = left + .055f, right = left + .11f;
        return new float[]{
            left, -.155f,
            left, -.185f, mid - .03f, -.21f, mid, -.21f,
            mid + .03f, -.21f, right, -.185f, right, -.155f,
            right, -.05f, right, .05f, right, .155f,
            right, .185f, mid + .03f, .21f, mid, .21f,
            mid - .03f, .21f, left, .185f, left, .155f,
            left, .05f, left, -.05f, left, -.155f
        };
    }

    void retarget(boolean fromPlay, boolean toPlay, long now) {
        if (end == 0) {
            spring.target(fromPlay ? 1 : 0, .86, DURATION);
            spring.finish();
        } else {
            spring.advance(Math.max(0, now - frame));
        }
        spring.target(toPlay ? 1 : 0, .86, DURATION);
        frame = now;
        end = now + DURATION;
    }

    boolean draw(Canvas canvas, Paint paint, int size, long now) {
        if (end == 0) return false;
        if (now >= end) {
            clear();
            return false;
        }
        spring.advance(Math.max(0, now - frame));
        frame = now;
        draw(canvas, paint, size, (float) Math.max(0, Math.min(1, spring.position())));
        return true;
    }

    void clear() { end = 0; }

    void draw(Canvas canvas, Paint paint, int size, float amount) {
        path.rewind();
        contour(LEFT_BAR, LEFT_PLAY, size, amount);
        contour(RIGHT_BAR, RIGHT_PLAY, size, amount);
        canvas.drawPath(path, paint);
    }

    private void contour(float[] from, float[] to, int size, float amount) {
        path.moveTo(point(from, to, 0, size, amount), point(from, to, 1, size, amount));
        for (int i = 2; i < from.length; i += 6) {
            path.cubicTo(point(from, to, i, size, amount), point(from, to, i + 1, size, amount),
                    point(from, to, i + 2, size, amount), point(from, to, i + 3, size, amount),
                    point(from, to, i + 4, size, amount), point(from, to, i + 5, size, amount));
        }
        path.close();
    }

    private static float point(float[] from, float[] to, int i, int size, float amount) {
        return size * (.5f + from[i] + (to[i] - from[i]) * amount);
    }
}
