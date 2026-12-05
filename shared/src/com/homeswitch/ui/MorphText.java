package com.homeswitch.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.widget.TextView;

/** Measures as a TextView so the capsule can lay out its new width before the first animated draw. */
public final class MorphText extends TextView {
    private final TextPaint paint = new TextPaint();
    private final Paint rasterPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF rasterBounds = new RectF();
    private Segment outgoing, incoming;
    private int rasterColor;
    private PorterDuffColorFilter rasterFilter;
    private final float blur;
    private Line before, after;
    private int textWidth;
    private int fitWidth, fitLines = 1;
    private MorphDiff diff;
    private long started;
    private int duration = Motion.FADE;
    private int delayBeforeDraw;
    private int nextDelay;
    private boolean fastNext, fastReplace, fastRunning, capturingFast;
    private Bitmap fastOutgoing, fastIncoming;
    private long fastStart;
    private int nextFastDelay, nextFastDuration, fastDuration;

    public void fastMorph(boolean replace) {
        fastMorph(replace, 0, 170);
    }

    public void fastMorph(boolean replace, int delay, int millis) {
        fastNext = true;
        fastReplace = replace;
        nextFastDelay = delay;
        nextFastDuration = millis;
    }
    private boolean reduced, entering;
    private boolean ready, countDown;
    private Drawable leading;
    private final PillIconTransition iconTransition = new PillIconTransition();
    private final PillIconTransition.Draw drawLeading = new PillIconTransition.Draw() {
        @Override public void icon(Canvas canvas) { leading.draw(canvas); }
    };

    public MorphText(Context context) {
        super(context);
        blur = 5 * getResources().getDisplayMetrics().density;
        setSingleLine(true);
        setFontFeatureSettings("tnum");
        ready = true;
    }

    public void morphDuration(int millis) { duration = millis; }

    public void countDown() { countDown(true); }

    public void countDown(boolean on) { countDown = on; }

    public void delayNext(int delay) { nextDelay = delay; }

    public void enter() {
        start(new Line(null, getPaint()), 0);
        entering = true;
        if (leading != null) {
            iconTransition.clear();
            iconTransition.begin(reduced, 0);
        }
        started = SystemClock.uptimeMillis();
    }

    public void setTextAndSize(String text, float sp) {
        if (TextUtils.equals(getText(), text) && getTextSize() ==
                android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp,
                        getResources().getDisplayMetrics())) return;
        Line previous = capture();
        setTextSize(sp);
        updateText(text, BufferType.NORMAL, previous, 0);
    }

    public void fitWithin(int width, int lines) {
        if (fitWidth == width && fitLines == lines) return;
        fitWidth = width;
        fitLines = lines;
        setSingleLine(lines == 1);
        setMaxLines(lines);
        setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        measureTextWidth(getText());
        requestLayout();
    }

    private void measureTextWidth(CharSequence text) {
        CharSequence value = text == null ? "" : text;
        if (getTransformationMethod() != null)
            value = getTransformationMethod().getTransformation(value, this);
        TextPaint target = new TextPaint(getPaint());
        target.setTextScaleX(1f);
        float desired = Layout.getDesiredWidth(value, target);
        float scale = 1f;
        if (fitWidth > 0 && desired > fitWidth) {
            float low = Math.max(1, fitWidth - 1) / desired;
            if (fitLines > 1) {
                float high = 1f;
                for (int i = 0; i < 10; i++) {
                    float candidate = (low + high) / 2;
                    target.setTextScaleX(candidate);
                    StaticLayout layout = StaticLayout.Builder.obtain(value, 0, value.length(), target, fitWidth).build();
                    if (layout.getLineCount() <= fitLines) low = candidate;
                    else high = candidate;
                }
            }
            scale = low;
        }
        setTextScaleX(scale);
        textWidth = (int) Math.ceil(Layout.getDesiredWidth(value, getPaint()));
        if (fitWidth > 0) textWidth = Math.min(fitWidth, textWidth);
    }

    private void updateText(CharSequence text, BufferType type, Line previous, int delay) {
        // Alert wrapping is determined by the available width, including for multiline source text.
        if (fitWidth > 0 && text != null && (TextUtils.indexOf(text, '\n') >= 0 || TextUtils.indexOf(text, '\r') >= 0))
            text = text.toString().replace('\n', ' ').replace('\r', ' ');
        super.setText(text, type);
        measureTextWidth(getText());
        requestLayout();
        start(previous, delay);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MorphDiff.heldWidth(textWidth, before == null ? 0 : before.width)
                + getCompoundPaddingLeft() + getCompoundPaddingRight();
        if (fastOutgoing != null) width = Math.max(width, fastOutgoing.getWidth());
        if (MeasureSpec.getMode(widthSpec) != MeasureSpec.EXACTLY) {
            super.onMeasure(MeasureSpec.makeMeasureSpec(resolveSize(width, widthSpec), MeasureSpec.EXACTLY), heightSpec);
        } else super.onMeasure(widthSpec, heightSpec);
    }

    private Line capture() {
        Layout layout = getLayout();
        PillView pill = pill();
        return !ready || !isShown() || layout == null || layout.getLineCount() > 1
                || pill != null && pill.swappingContent() ? null : new Line(layout, getPaint());
    }

    private void start(Line previous, int delay) {
        outgoing = incoming = null;
        entering = false;
        before = previous;
        after = null;
        if (before == null) return;
        reduced = reduced(getContext());
        started = -1;
        delayBeforeDraw = delay;
        invalidate();
    }

    @Override public void setText(CharSequence text, BufferType type) {
        if (!ready) { super.setText(text, type); return; }
        boolean fast = fastNext;
        fastNext = false;
        boolean same = TextUtils.equals(getText(), text == null ? "" : text);
        if (same && (!fast || fastReplace)) { nextDelay = 0; return; }
        if (fast) {
            Bitmap snapshot = null;
            if (fastReplace && isShown() && getWidth() > 0 && getHeight() > 0) {
                snapshot = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
                capturingFast = true;
                onDraw(new Canvas(snapshot));
                capturingFast = false;
            }
            fastOutgoing = snapshot;
            fastIncoming = null;
            fastRunning = true;
            fastStart = SystemClock.uptimeMillis() + nextFastDelay;
            fastDuration = nextFastDuration;
            updateText(text, type, null, 0);
            return;
        }
        fastRunning = false;
        fastOutgoing = fastIncoming = null;
        int delay = nextDelay;
        nextDelay = 0;
        boolean styled = text instanceof android.text.Spanned || getText() instanceof android.text.Spanned;
        Line previous = styled ? null : capture();
        if (!styled && previous == null && ready && isShown() && delay > 0) previous = new Line(null, getPaint());
        updateText(text, type, previous, delay);
    }

    private PillView pill() {
        android.view.ViewParent parent = getParent();
        while (parent != null && !(parent instanceof PillView)) parent = parent.getParent();
        return (PillView) parent;
    }

    public static boolean reduced(Context context) {
        return com.homeswitch.motion.Motion.reduced(context);
    }

    public void alignCaps() {
        android.graphics.Rect caps = new android.graphics.Rect();
        getPaint().getTextBounds("H", 0, 1, caps);
        android.graphics.Paint.FontMetrics font = getPaint().getFontMetrics();
        setTranslationY((font.ascent + font.descent + caps.height()) / 2f);
    }

    public void leading(Drawable icon) {
        if (leading == icon) return;
        boolean animate = isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE;
        if (leading != null && animate)
            iconTransition.capture(leading.getBounds().width(), leading.getBounds().height(), drawLeading);
        leading = icon;
        setCompoundDrawables(icon, null, null, null);
        if (animate && icon != null) iconTransition.begin(reduced(getContext()), 0);
        else iconTransition.clear();
    }

    @Override protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        if (fastRunning) {
            float fraction = progress(now - fastStart, fastDuration);
            if (fraction < 1f) {
                if (fastIncoming == null && getWidth() > 0 && getHeight() > 0) {
                    fastIncoming = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
                    super.onDraw(new Canvas(fastIncoming));
                }
                rasterPaint.setColorFilter(null);
                if (fastIncoming != null) {
                    rasterPaint.setAlpha(Math.round(fraction * 255));
                    canvas.drawBitmap(fastIncoming, 0, 0, rasterPaint);
                }
                if (fastOutgoing != null) {
                    rasterPaint.setAlpha(Math.round((1 - fraction) * 255));
                    canvas.drawBitmap(fastOutgoing, 0, (getHeight() - fastOutgoing.getHeight()) / 2f, rasterPaint);
                }
                rasterPaint.setColorFilter(rasterFilter);
                nextMorphFrame();
                return;
            }
            if (fastOutgoing != null) requestLayout();
            fastRunning = false;
            fastOutgoing = fastIncoming = null;
        }
        if (before != null && started < 0 && getLayout() != null) started = now + delayBeforeDraw;
        long elapsed = now - started;
        boolean animating = before != null && elapsed < (reduced ? Motion.REDUCED : duration) && getLayout() != null && getLayout().getLineCount() == 1;
        boolean iconAnimating = false;
        if (leading != null) {
            int save = canvas.save();
            canvas.translate(getPaddingLeft(), (getHeight() - leading.getBounds().height()) * .5f);
            iconAnimating = iconTransition.draw(canvas, leading.getBounds().width(), leading.getBounds().height(), drawLeading);
            if (animating && !iconAnimating && !entering) leading.draw(canvas);
            canvas.restoreToCount(save);
        }
        if (!animating) {
            if (before != null && before.width > textWidth) requestLayout();
            before = after = null;
            diff = null;
            outgoing = incoming = null;
            entering = false;
            if (iconAnimating) {
                int save = canvas.save();
                canvas.clipRect(getCompoundPaddingLeft(), 0, getWidth(), getHeight());
                super.onDraw(canvas);
                canvas.restoreToCount(save);
            } else super.onDraw(canvas);
            if (iconAnimating) nextMorphFrame();
            return;
        }
        if (after == null) {
            after = new Line(getLayout(), getPaint());
            diff = new MorphDiff(before.text, before.offsets, after.text, after.offsets);
            if (!reduced) {
                boolean soften = direction() == 0;
                outgoing = rasterize(before, soften);
                incoming = rasterize(after, soften);
            }
        }
        int save = canvas.save();
        if (!reduced && direction() != 0) canvas.clipRect(0, 0, getWidth(), getHeight());
        if (entering && !reduced) {
            float scale = .86f + .14f * progress(elapsed, duration);
            canvas.scale(scale, scale, getWidth() * .5f, getHeight() * .5f);
        }
        canvas.translate(getCompoundPaddingLeft(), getBaseline());
        if (reduced) {
            float fraction = progress(elapsed, Motion.REDUCED);
            drawRange(canvas, before, 0, before.count(), 1 - fraction);
            drawRange(canvas, after, 0, after.count(), fraction);
        } else {
            drawRange(canvas, after, 0, diff.prefix, 1);
            drawRange(canvas, after, after.count() - diff.suffix, after.count(), 1);
            drawMiddle(canvas, before, elapsed, false);
            drawMiddle(canvas, after, elapsed, true);
        }
        canvas.restoreToCount(save);
        nextMorphFrame();
    }

    private void nextMorphFrame() {
        if (!capturingFast && isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE)
            postInvalidateOnAnimation();
    }

    private void drawRange(Canvas canvas, Line line, int start, int end, float alpha) {
        if (start >= end || alpha <= 0) return;
        paint.set(line.paint);
        paint.setColor(getCurrentTextColor());
        paint.setAlpha(Math.round(paint.getAlpha() * alpha));
        canvas.drawText(line.text, line.offsets[start], line.offsets[end], line.x[start], 0, paint);
    }

    public boolean animating() { return fastRunning || before != null || iconTransition.animating(); }

    @Override protected void onVisibilityChanged(android.view.View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (visibility != VISIBLE) releaseMorph();
    }

    @Override protected void onDetachedFromWindow() {
        releaseMorph();
        super.onDetachedFromWindow();
    }

    private void releaseMorph() {
        before = after = null;
        diff = null;
        outgoing = incoming = null;
        fastOutgoing = fastIncoming = null;
        fastRunning = entering = false;
        if (iconTransition != null) iconTransition.clear();
    }

    @Override public void setTextColor(int color) {
        super.setTextColor(color);
        if (rasterPaint == null) return;
        fastIncoming = null;
        color |= 0xff000000;
        if (rasterColor != color) {
            rasterColor = color;
            rasterFilter = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
            rasterPaint.setColorFilter(rasterFilter);
        }
    }

    private int direction() { return countDown ? -1 : diff.direction; }

    private Segment rasterize(Line line, boolean soften) {
        int end = line.count() - diff.suffix;
        if (diff.prefix >= end) return null;
        int padding = (int) Math.ceil(blur);
        int left = (int) Math.floor(Math.min(line.x[diff.prefix], line.x[end])) - padding;
        int top = (int) Math.floor(line.paint.ascent()) - padding;
        int width = Math.max(1, (int) Math.ceil(Math.abs(line.x[end] - line.x[diff.prefix])) + padding * 2);
        int height = Math.max(1, (int) Math.ceil(line.paint.descent()) - top + padding);
        Bitmap sharp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas raster = new Canvas(sharp);
        paint.set(line.paint);
        paint.clearShadowLayer();
        paint.setColor(0xffffffff);
        raster.drawText(line.text, line.offsets[diff.prefix], line.offsets[end], line.x[diff.prefix] - left, -top, paint);
        Bitmap soft = soften ? Bitmap.createScaledBitmap(sharp, Math.max(1, width / 4), Math.max(1, height / 4), true) : null;
        return new Segment(sharp, soft, left, top);
    }

    private void drawMiddle(Canvas canvas, Line line, long elapsed, boolean enters) {
        Segment segment = enters ? incoming : outgoing;
        if (segment == null) return;
        float fraction = progress(elapsed, duration);
        float opacity = enters ? fraction : 1 - fraction;
        if (opacity <= 0) return;
        int direction = direction();
        float travel = line.paint.getTextSize() * (direction == 0 ? .22f : direction);
        float y = segment.top + (enters ? travel * (1 - fraction) : -travel * fraction);
        rasterBounds.set(segment.left, y, segment.left + segment.sharp.getWidth(), y + segment.sharp.getHeight());
        float softness = segment.soft == null ? 0 : enters ? 1 - fraction : fraction;
        float alpha = (getCurrentTextColor() >>> 24) * opacity;
        rasterPaint.setAlpha(Math.round(alpha * (1 - softness)));
        canvas.drawBitmap(segment.sharp, null, rasterBounds, rasterPaint);
        if (softness > 0) {
            rasterPaint.setAlpha(Math.round(alpha * softness));
            canvas.drawBitmap(segment.soft, null, rasterBounds, rasterPaint);
        }
    }

    private static final class Segment {
        final Bitmap sharp, soft;
        final int left, top;

        Segment(Bitmap sharp, Bitmap soft, int left, int top) {
            this.sharp = sharp;
            this.soft = soft;
            this.left = left;
            this.top = top;
        }
    }

    private static float progress(long elapsed, int duration) {
        return Motion.EASE.getInterpolation(Math.max(0, Math.min(1, elapsed / (float) duration)));
    }

    private static final class Line {
        final String text;
        final TextPaint paint;
        final int[] offsets;
        final float[] x;
        final int width;

        Line(Layout layout, TextPaint source) {
            paint = new TextPaint(source);
            width = layout == null ? 0 : (int) Math.ceil(layout.getLineWidth(0));
            if (layout == null) {
                text = "";
                offsets = new int[1];
                x = new float[1];
                return;
            }
            String visible = layout.getText().subSequence(0, layout.getLineEnd(0)).toString();
            int ellipsis = layout.getEllipsisStart(0);
            text = layout.getEllipsisCount(0) == 0 ? visible : visible.substring(0, ellipsis) + "…";
            offsets = MorphDiff.boundaries(text);
            x = new float[offsets.length];
            for (int i = 0; i < offsets.length; i++) x[i] = layout.getPrimaryHorizontal(offsets[i]);
        }

        int count() { return offsets.length - 1; }
    }
}
