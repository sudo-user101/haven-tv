package com.homeswitch.apex;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** Apple-like colours and the few hand-drawn pieces Apex needs (ring, bar, sparkline, dot, mark). */
final class Ui {
    static final int GREEN = 0xFF30D158, ORANGE = 0xFFFF9F0A, RED = 0xFFFF453A, BLUE = 0xFF0A84FF,
            INDIGO = 0xFF5E5CE6, TEAL = 0xFF64D2FF, PURPLE = 0xFFBF5AF2, YELLOW = 0xFFFFD60A, GRAY = 0xFF8E8E93,
            TEXT = 0xEBFFFFFF, TEXT2 = 0x8CFFFFFF, TEXT3 = 0x59FFFFFF, CARD = 0x14FFFFFF, TRACK = 0x1FFFFFFF;

    static int stateColor(int s) {
        switch (s) {
            case Watch.OK: return GREEN;
            case Watch.WARN: return ORANGE;
            case Watch.DOWN: return RED;
            default: return GRAY;
        }
    }

    /** Donut showing a fraction, with a centred value drawn by the caller's TextViews. */
    static final class Ring extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        float value; int color = GREEN;
        Ring(Context c) { super(c); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); }
        void set(float v, int c) { value = Math.max(0, Math.min(1, v)); color = c; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float w = Math.min(getWidth(), getHeight()), sw = w * 0.11f;
            r.set(sw / 2 + (getWidth() - w) / 2, sw / 2 + (getHeight() - w) / 2, (getWidth() + w) / 2 - sw / 2, (getHeight() + w) / 2 - sw / 2);
            p.setStrokeWidth(sw);
            p.setColor(TRACK);
            c.drawArc(r, 0, 360, false, p);
            p.setColor(color);
            if (value > 0.005f) c.drawArc(r, -90, 360 * value, false, p);
        }
    }

    /** A rounded bar split into coloured segments (fractions of the whole). */
    static final class SegBar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        float[] parts = {}; int[] colors = {};
        SegBar(Context c) { super(c); }
        void set(float[] parts, int[] colors) { this.parts = parts; this.colors = colors; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth(), rad = h / 2;
            Path clip = new Path();
            r.set(0, 0, w, h);
            clip.addRoundRect(r, rad, rad, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            p.setColor(TRACK);
            c.drawRect(r, p);
            float x = 0;
            for (int i = 0; i < parts.length; i++) {
                float seg = Math.max(0, parts[i]) * w;
                if (seg <= 0) continue;
                p.setColor(colors[i]);
                c.drawRect(x, 0, Math.min(w, x + seg), h, p);
                x += seg;
                if (i < parts.length - 1 && x < w) { p.setColor(0xFF141416); c.drawRect(x, 0, x + Math.max(1, h * 0.12f), h, p); x += h * 0.12f; }
            }
            c.restore();
        }
    }

    /** Sparkline of recent values with a soft fill underneath. */
    static final class Spark extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        float[] v = {}; float max = 100; int color = BLUE;
        float[] v2; int color2;                    // optional second line (e.g. upload / write)
        Spark(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE); line.setStrokeJoin(Paint.Join.ROUND); line.setStrokeCap(Paint.Cap.ROUND);
        }
        void set(float[] v, float max, int color) { this.v = v; this.max = max; this.color = color; v2 = null; invalidate(); }
        void set2(float[] a, float[] b, int ca, int cb) {
            v = a; v2 = b; color = ca; color2 = cb; max = 0;
            invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            if (v.length < 2) return;
            float w = getWidth(), h = getHeight(), pad = h * 0.08f;
            float m = max;
            if (m <= 0) for (float x : v) m = Math.max(m, x * 1.2f);
            if (m <= 0 && v2 != null) for (float x : v2) m = Math.max(m, x * 1.2f);
            if (v2 != null) for (float x : v2) m = Math.max(m, x * 1.2f);
            if (m <= 0) m = 1;
            Path p = new Path(), f = new Path();
            for (int i = 0; i < v.length; i++) {
                float x = w * i / (v.length - 1), y = h - pad - (h - 2 * pad) * Math.min(1, v[i] / m);
                if (i == 0) { p.moveTo(x, y); f.moveTo(x, h); f.lineTo(x, y); } else { p.lineTo(x, y); f.lineTo(x, y); }
            }
            f.lineTo(w, h); f.close();
            fill.setShader(new LinearGradient(0, 0, 0, h, (color & 0x00FFFFFF) | 0x55000000, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawPath(f, fill);
            line.setStrokeWidth(Math.max(2f, h * 0.045f));
            line.setColor(color);
            c.drawPath(p, line);
            if (v2 != null && v2.length >= 2) {
                Path q = new Path();
                for (int i = 0; i < v2.length; i++) {
                    float x = w * i / (v2.length - 1), y = h - pad - (h - 2 * pad) * Math.min(1, v2[i] / m);
                    if (i == 0) q.moveTo(x, y); else q.lineTo(x, y);
                }
                line.setColor(color2);
                c.drawPath(q, line);
            }
        }
    }

    /** Status dot. */
    static final class Dot extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int color = GRAY;
        Dot(Context c) { super(c); }
        void set(int c) { color = c; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float r = Math.min(getWidth(), getHeight()) / 2f;
            p.setColor((color & 0x00FFFFFF) | 0x40000000);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, r, p);
            p.setColor(color);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, r * 0.62f, p);
        }
    }
}
