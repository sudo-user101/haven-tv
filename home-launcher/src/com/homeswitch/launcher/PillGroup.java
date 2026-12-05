package com.homeswitch.launcher;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

/** The group keeps fixed outer bounds while its right-anchored capsule changes size. */
final class PillGroup extends FrameLayout {
    private boolean pending;
    private final Runnable relayout = new Runnable() {
        @Override public void run() {
            pending = false;
            if (!isAttachedToWindow() || !isLaidOut()) return;
            forceLayout();
            measure(View.MeasureSpec.makeMeasureSpec(getWidth(), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(getHeight(), View.MeasureSpec.EXACTLY));
            layout(getLeft(), getTop(), getRight(), getBottom());
        }
    };

    PillGroup(Context context) { super(context); }

    @Override public void requestLayout() {
        if (!isLaidOut() || !isAttachedToWindow()) {
            super.requestLayout();
        } else if (!pending) {
            pending = true;
            // Coalesce child changes, including requests made during drawing or layout.
            postOnAnimation(relayout);
        }
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(relayout);
        pending = false;
        super.onDetachedFromWindow();
    }
}
