package com.homeswitch.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;
import android.widget.LinearLayout;
import com.homeswitch.motion.Spring;

/** A right-anchored shape. Children keep their natural size while the outline moves. */
public final class PillView extends LinearLayout implements Choreographer.FrameCallback {
    private static final int OUT = 120;
    // All of the shape coordinates advance on the same frame clock.
    private final Spring width = new Spring(0), height = new Spring(0), corner = new Spring(0);
    private final Spring nudge = new Spring(0), circle = new Spring(0), continuity = new Spring(0);
    private final Spring slotDiameter = new Spring(0), slotInset = new Spring(0);
    private Spring content;
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF bitmapBounds = new RectF();
    private final Canvas incomingCanvas = new Canvas();
    private final PillGlass glass;
    private Bitmap outgoing, softOutgoing, softIncoming, incomingFrame;
    private int naturalWidth, naturalHeight, shapeWidth, shapeHeight, envelopeWidth, envelopeHeight;
    private long lastFrame, shapeStart, shapeUntil, nudgeUntil, swapStart;
    private boolean changed, reduced, ticking, moving, shrinking, capsule, player;
    private int playerSwap; // 1 = opening, -1 = closing
    private boolean shapeStyleChanged;
    private int shapeLeft;
    private float shapeRadius;
    private Runnable trace;
    private View slotOverlay;
    private boolean cacheContent;

    public void trace(Runnable trace) { this.trace = trace; }
    private void markMotion() { if (trace != null) trace.run(); }
    private View slot;

    public void leadingSlot(View view, int width, int height) {
        slot = view;
        addView(view, 0, new LayoutParams(width, height));
    }

    /** The overlay shares the slot's animated geometry but draws outside this view's layer. */
    public void leadingOverlay(View view) { slotOverlay = view; }

    public void cacheContent(boolean cache) {
        if (cacheContent == cache) return;
        cacheContent = cache;
        updateLayer();
    }

    private void updateLayer() {
        int layer = cacheContent || moving || nudgeUntil != 0 || outgoing != null
                ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE;
        if (getLayerType() != layer) setLayerType(layer, null);
    }

    public float slotLeft() {
        float lag = reduced ? 0 : (float) (circle.position() - leadingEdge());
        float padding = (float) slotInset.position(), limit = padding * .35f;
        return shapeLeft + padding + Math.max(-limit, Math.min(limit, lag));
    }

    public void nudge(int direction) {
        if (direction == 0 || MorphText.reduced(getContext()) || !isShown()) return;
        long now = SystemClock.uptimeMillis();
        advance(now);
        float speed = 16f * getResources().getDisplayMetrics().density / Motion.PILL;
        nudge.target(0, Motion.PILL_DAMPING, Motion.PILL);
        nudge.kick(direction * Motion.PILL_KICK_DP * speed, Motion.PILL_CAP_DP * speed);
        nudgeUntil = now + Motion.PILL;
        tick();
    }

    public int slotWidth() { return (int) Math.round(slotDiameter.position()); }

    public void interruptSwap() {
        markMotion();
        changed = false;
        clearSnapshots();
        if (!moving && shapeWidth > 0) target();
        tick();
    }

    public PillView(Context context, PillGlass glass) {
        super(context);
        this.glass = glass;
        setBackground(glass);
        setGravity(android.view.Gravity.LEFT | android.view.Gravity.CENTER_VERTICAL);
    }

    public int shapeLeft() { return shapeLeft; }
    public int shapeWidth() { return shapeWidth; }
    public int shapeHeight() { return shapeHeight; }
    public float shapeRadius() { return shapeRadius; }

    /** Freeze the currently visible content before the caller changes child visibility or padding. */
    public void swap() { swap(0); }

    public void swapPlayer(boolean opening) { swap(opening ? 1 : -1); }

    private void swap(int playerTransition) {
        markMotion();
        if (!isShown() || shapeWidth <= 0 || shapeHeight <= 0 || changed && playerTransition == 0) return;
        reduced = MorphText.reduced(getContext());
        Bitmap snapshot = Bitmap.createBitmap(shapeWidth, shapeHeight, Bitmap.Config.ARGB_8888);
        Canvas capture = new Canvas(snapshot);
        capture.translate(-shapeLeft, 0);
        drawContent(capture, false);
        playerSwap = playerTransition;
        outgoing = snapshot;
        softOutgoing = softIncoming = null;
        if (!reduced && playerSwap == 0) softOutgoing = Bitmap.createScaledBitmap(snapshot,
                Math.max(1, shapeWidth / 4), Math.max(1, shapeHeight / 4), true);
        changed = true;
        shrinking = false;
        swapStart = SystemClock.uptimeMillis();
        advance(swapStart);
        content = null;
        if (!reduced && playerSwap == 0) {
            content = new Spring(0);
            content.target(1, Motion.PILL_DAMPING, Motion.PILL);
        }
        requestLayout();
        tick();
    }

    public void playerStyle(boolean capsule, boolean player) {
        if (this.capsule == capsule && this.player == player) return;
        this.capsule = capsule;
        this.player = player;
        glass.player(player);
        shapeStyleChanged = true;
        requestLayout();
    }

    public boolean swappingContent() { return changed; }

    private void tick() {
        if (!isAttachedToWindow() || ticking || !moving && nudgeUntil == 0 && outgoing == null) return;
        updateLayer();
        ticking = true;
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override protected void onMeasure(int w, int h) {
        super.onMeasure(w, h);
        naturalWidth = getMeasuredWidth();
        naturalHeight = getMeasuredHeight();
        reduced = MorphText.reduced(getContext());
        boolean resize = naturalWidth != envelopeWidth || naturalHeight != envelopeHeight;
        if (resize && shapeWidth > 0) {
            markMotion();
            int holdWidth = Math.max(envelopeWidth, Math.max(shapeWidth, naturalWidth));
            int holdHeight = Math.max(envelopeHeight, Math.max(shapeHeight, naturalHeight));
            int extraWidth = (int) Math.ceil(Math.abs(naturalWidth - width.position()) * .045);
            int extraHeight = (int) Math.ceil(Math.abs(naturalHeight - height.position()) * .03);
            setMeasuredDimension(resolveSize(holdWidth + extraWidth, w), resolveSize(holdHeight + extraHeight, h));
        } else if (moving) {
            setMeasuredDimension(resolveSize(Math.max(naturalWidth, getWidth()), w),
                    resolveSize(Math.max(naturalHeight, getHeight()), h));
        }
    }

    @Override protected void onLayout(boolean layoutChanged, int l, int t, int r, int b) {
        super.onLayout(layoutChanged, l, t, l + naturalWidth, t + naturalHeight);
        boolean resize = envelopeWidth != naturalWidth || envelopeHeight != naturalHeight || shapeStyleChanged;
        if (resize) {
            shapeStyleChanged = false;
            envelopeWidth = naturalWidth;
            envelopeHeight = naturalHeight;
            if (shapeWidth == 0 || !isShown()) {
                target();
                finishShape();
            } else {
                shrinking = (naturalHeight < height.position() - 1 || naturalWidth < width.position() - 1)
                        && naturalHeight <= height.position() + 1 && naturalWidth <= width.position() + 1;
                target();
                tick();
            }
        }
        changed = false;
        if (layoutChanged || resize) geometry();
    }

    private void target() {
        long now = SystemClock.uptimeMillis();
        advance(now);
        int duration = shrinking ? Spring.PILL_COLLAPSE : Spring.PILL_EXPAND;
        float damping = reduced || shrinking ? 1f : Motion.PILL_DAMPING;
        width.target(naturalWidth, damping, duration);
        height.target(naturalHeight, damping, duration);
        corner.target(glass.radius(naturalHeight, capsule), damping, duration);
        continuity.target(player ? 1 : 0, damping, duration);
        slotInset.target(getPaddingLeft(), damping, duration);
        slotDiameter.target(slot == null ? 0 : slot.getMeasuredWidth(), damping, duration);
        shapeStart = playerSwap == -1 && !reduced ? Math.max(now, swapStart + 80) : now;
        shapeUntil = shapeStart + duration;
        moving = true;
    }

    private void finishShape() {
        width.finish();
        height.finish();
        corner.finish();
        continuity.finish();
        slotInset.finish();
        slotDiameter.finish();
        moving = false;
        if (nudgeUntil == 0) alignCircle();
    }

    private double leadingEdge() { return nudge.position() - width.position(); }

    private void alignCircle() {
        circle.target(leadingEdge(), Motion.CIRCLE_DAMPING, Motion.CIRCLE_LAG * 3);
        circle.finish();
    }

    private void geometry() {
        double stretch = reduced ? 1 : 1 + Math.min(.015, Math.max(0, width.velocity() + height.velocity()) * .018);
        shapeWidth = Math.max(0, Math.min(getWidth(), (int) Math.round(width.position())));
        shapeHeight = Math.max(0, Math.min(getHeight(), (int) Math.round(height.position() * stretch)));
        shapeLeft = getWidth() - shapeWidth;
        shapeRadius = Math.max(0, Math.min((float) corner.position(), Math.min(shapeWidth, shapeHeight) * .5f));
        glass.shape(shapeLeft, 0, getWidth(), shapeHeight, shapeRadius, Math.max(0, Math.min(1, (float) continuity.position())), moving);
        setTranslationX(reduced ? 0 : (float) nudge.position());
        invalidateOutline();
        invalidate();
        if (slotOverlay != null) slotOverlay.invalidate();
    }

    private void advance(long now) {
        if (now <= lastFrame) return;
        long step = now - lastFrame;
        if (moving && now > shapeStart) {
            long shapeStep = now - Math.max(lastFrame, shapeStart);
            width.advance(shapeStep);
            height.advance(shapeStep);
            corner.advance(shapeStep);
            continuity.advance(shapeStep);
            slotInset.advance(shapeStep);
            slotDiameter.advance(shapeStep);
        }
        if (content != null) content.advance(step);
        if (nudgeUntil != 0) nudge.advance(step);
        if (!reduced && (moving || nudgeUntil != 0)) {
            // Follow the pill's leading edge with roughly one frame of lag.
            circle.target(leadingEdge(), Motion.CIRCLE_DAMPING, Motion.CIRCLE_LAG * 3);
            circle.advance(step);
        }
        lastFrame = now;
    }

    @Override public void doFrame(long frameTime) {
        long now = frameTime / 1_000_000;
        boolean updateShape = moving || nudgeUntil != 0;
        advance(now);
        if (moving && now >= shapeUntil) {
            finishShape();
            requestLayout();
        }
        if (nudgeUntil != 0 && (reduced || now >= nudgeUntil + Motion.CIRCLE_LAG)) {
            nudge.finish();
            nudgeUntil = 0;
            if (!moving) alignCircle();
        }
        if (updateShape) geometry();
        if (outgoing != null && now >= swapStart + swapDuration()) {
            clearSnapshots();
            invalidate();
        }
        if (outgoing != null) invalidate();
        if (moving || nudgeUntil != 0 || outgoing != null) {
            Choreographer.getInstance().postFrameCallback(this);
        } else stopFrames();
    }

    public boolean animating() { return ticking; }

    private void stopFrames() {
        Choreographer.getInstance().removeFrameCallback(this);
        ticking = false;
        updateLayer();
    }

    @Override protected void onDetachedFromWindow() {
        finishShape();
        nudge.finish();
        nudgeUntil = 0;
        alignCircle();
        clearSnapshots();
        stopFrames();
        super.onDetachedFromWindow();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        drawContent(canvas, true);
        // Keep the slot at the moving leading edge while the trailing content crossfades.
        int save = canvas.save();
        if (positionLeadingSlot(canvas)) {
            canvas.translate(-slot.getLeft(), -slot.getTop());
            super.drawChild(canvas, slot, getDrawingTime());
        }
        canvas.restoreToCount(save);
    }

    private float leadingSlotCenter = -1f;

    public void leadingSlotCenter(float center) {
        if (leadingSlotCenter == center) return;
        leadingSlotCenter = center;
        invalidate();
    }

    public boolean positionLeadingSlot(Canvas canvas) {
        if (slot == null || slot.getWidth() <= 0 || shapeWidth <= 0 || shapeHeight <= 0) return false;
        glass.clip(canvas);
        float scale = (float) slotDiameter.position() / slot.getWidth();
        float radius = slot.getHeight() * scale * .5f;
        float center = leadingSlotCenter < 0 ? shapeHeight * .5f
                : Math.max(radius, Math.min(shapeHeight - radius,
                        (shapeHeight - naturalHeight) * .5f + leadingSlotCenter));
        canvas.translate(slotLeft(), center - radius);
        canvas.scale(scale, scale);
        return true;
    }

    @Override protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        return child != slot && super.drawChild(canvas, child, drawingTime);
    }

    private int swapDuration() {
        return playerSwap == -1 ? 140 : playerSwap == 1 ? 120 : reduced ? Motion.REDUCED : Motion.PILL;
    }

    private void drawContent(Canvas canvas, boolean prepareBlur) {
        if (shapeWidth == 0 || shapeHeight == 0) return;
        int save = canvas.save();
        glass.clip(canvas);
        if (slot != null) canvas.clipRect(slotLeft() + slotWidth(), 0, getWidth(), shapeHeight);
        float incoming = 1f;
        if (outgoing != null) {
            long now = SystemClock.uptimeMillis();
            incoming = content == null ? eased(now - swapStart, Motion.REDUCED)
                    : (float) Math.max(0, Math.min(1, content.position()));
            float fade = content == null ? eased(now - swapStart, Motion.REDUCED)
                    : Math.min(1f, incoming * Motion.PILL / OUT);
            if (!shrinking) fade = Math.min(fade, .65f + incoming * .35f);
            if (playerSwap != 0) {
                fade = eased(now - swapStart, swapDuration());
                incoming = playerSwap == 1 ? 1f : fade;
            }
            float softness = reduced || playerSwap != 0 ? 0f : Math.min(1f, fade * 2);
            float top = (shapeHeight - outgoing.getHeight()) * .5f;
            bitmapBounds.set(shapeLeft, top, shapeLeft + outgoing.getWidth(), top + outgoing.getHeight());
            drawSnapshot(canvas, outgoing, (1 - fade) * (1 - softness));
            if (softOutgoing != null) drawSnapshot(canvas, softOutgoing, (1 - fade) * softness);
        }
        if (incoming > 0) {
            float x = shapeLeft;
            float y = (shapeHeight - naturalHeight) * .5f;
            if (!reduced && playerSwap == 0 && incoming < 1f && naturalWidth > 0 && naturalHeight > 0) {
                if (softIncoming == null && prepareBlur) {
                    int w = Math.max(1, naturalWidth / 4), h = Math.max(1, naturalHeight / 4);
                    softIncoming = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    Canvas sample = new Canvas(softIncoming);
                    sample.scale(w / (float) naturalWidth, h / (float) naturalHeight);
                    super.dispatchDraw(sample);
                }
                if (softIncoming != null) {
                    bitmapBounds.set(x, y, x + naturalWidth, y + naturalHeight);
                    drawSnapshot(canvas, softIncoming, incoming * (1 - incoming));
                }
                incoming *= incoming;
            }
            if (incoming < 1f && naturalWidth > 0 && naturalHeight > 0) {
                // Composite the children before applying one alpha, including where they overlap.
                if (!prepareBlur) {
                    if (incomingFrame != null) {
                        bitmapBounds.set(x, y, x + naturalWidth, y + naturalHeight);
                        drawSnapshot(canvas, incomingFrame, incoming);
                    }
                } else {
                    if (incomingFrame == null || incomingFrame.getWidth() != naturalWidth
                            || incomingFrame.getHeight() != naturalHeight) {
                        incomingFrame = Bitmap.createBitmap(naturalWidth, naturalHeight, Bitmap.Config.ARGB_8888);
                        incomingCanvas.setBitmap(incomingFrame);
                    } else incomingFrame.eraseColor(0);
                    super.dispatchDraw(incomingCanvas);
                    bitmapBounds.set(x, y, x + naturalWidth, y + naturalHeight);
                    drawSnapshot(canvas, incomingFrame, incoming);
                }
            } else {
                canvas.translate(x, y);
                super.dispatchDraw(canvas);
            }
        }
        canvas.restoreToCount(save);
    }

    private void clearSnapshots() {
        content = null;
        playerSwap = 0;
        incomingCanvas.setBitmap(null);
        outgoing = softOutgoing = softIncoming = incomingFrame = null;
    }

    private void drawSnapshot(Canvas canvas, Bitmap bitmap, float alpha) {
        if (alpha <= 0) return;
        bitmapPaint.setAlpha(Math.round(255 * alpha));
        canvas.drawBitmap(bitmap, null, bitmapBounds, bitmapPaint);
    }

    private static float eased(long elapsed, int duration) {
        return Motion.EASE.getInterpolation(Math.max(0f, Math.min(1f, elapsed / (float) duration)));
    }
}
