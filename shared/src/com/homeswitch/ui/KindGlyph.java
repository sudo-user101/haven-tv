package com.homeswitch.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/** Paths in the avatar's optical grid. Rasterized by the leading slot on demand. */
public final class KindGlyph {
    public static final String MOVIE = "movie", TV = "tv", PODCAST = "podcast", VIDEO = "video";

    private static final Path FILM_STRIP = new Path(), TELEVISION = new Path();
    static {
        FILM_STRIP.setFillType(Path.FillType.EVEN_ODD);
        roundRect(FILM_STRIP, -.275f, -.203f, .275f, .203f, .042f);
        roundRect(FILM_STRIP, -.139f, -.135f, .139f, .135f, .018f);
        for (int side = -1; side <= 1; side += 2) {
            for (int row = -1; row <= 1; row++) {
                float x = side * .204f, y = row * .111f;
                roundRect(FILM_STRIP, x - .026f, y - .026f, x + .026f, y + .026f, .008f);
            }
        }
        TELEVISION.setFillType(Path.FillType.EVEN_ODD);
        roundRect(TELEVISION, -.275f, -.23f, .275f, .126f, .05f);
        roundRect(TELEVISION, -.219f, -.174f, .219f, .07f, .016f);
        roundRect(TELEVISION, -.031f, .126f, .031f, .177f, 0);
        roundRect(TELEVISION, -.133f, .177f, .133f, .225f, .024f);
    }

    static void draw(String kind, Canvas canvas, Paint paint, int size) {
        Path path;
        int save = canvas.save();
        canvas.translate(size * .5f, size * .5f);
        canvas.scale(size, size);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        switch (kind) {
            case MOVIE:
                path = FILM_STRIP;
                break;
            case TV:
                path = TELEVISION;
                break;
            case PODCAST:
                path = new Path();
                roundRect(path, -.088f, -.245f, .088f, .068f, .088f);
                roundRect(path, -.038f, .12f, .038f, .244f, .03f);
                roundRect(path, -.109f, .19f, .109f, .244f, .027f);
                canvas.drawPath(path, paint);
                path.rewind();
                path.arcTo(new RectF(-.151f, -.16f, .151f, .127f), 0, 180, true);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(.071f);
                break;
            default:
                path = new Path();
                path.setFillType(Path.FillType.EVEN_ODD);
                roundRect(path, -.25f, -.175f, .25f, .175f, .085f);
                path.moveTo(-.043f, -.086f);
                path.quadTo(-.065f, -.097f, -.065f, -.072f);
                path.lineTo(-.065f, .072f);
                path.quadTo(-.065f, .097f, -.043f, .086f);
                path.lineTo(.099f, .013f);
                path.quadTo(.121f, 0, .099f, -.013f);
                path.close();
        }
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restoreToCount(save);
    }

    private static void roundRect(Path path, float left, float top, float right, float bottom, float radius) {
        path.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW);
    }
}
