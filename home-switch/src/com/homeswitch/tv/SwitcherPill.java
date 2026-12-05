package com.homeswitch.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.homeswitch.motion.Motion;
import com.homeswitch.ui.Avatar;
import com.homeswitch.ui.GlassContrast;
import com.homeswitch.ui.Glyph;
import com.homeswitch.ui.MorphText;
import com.homeswitch.ui.PillGlass;
import com.homeswitch.ui.PillLink;
import com.homeswitch.ui.PillMetrics;
import com.homeswitch.ui.PillSlot;
import com.homeswitch.ui.PillSlotState;
import com.homeswitch.ui.PillView;
import com.homeswitch.ui.SleepAvatar;

final class SwitcherPill extends FrameLayout {
    private final Handler handler = new Handler();
    private final PillView pill;
    private final PillGlass glass;
    private final MorphText clock, weather;
    private final PillSlot slot;
    private String name;
    private int color, weatherGlyph;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            handler.removeCallbacks(this);
            long now = System.currentTimeMillis();
            String pattern = DateFormat.is24HourFormat(getContext()) ? "HH:mm" : "h:mm a";
            clock.setText(DateFormat.format(pattern, now));
            handler.postDelayed(this, 60_000 - Math.floorMod(now, 60_000));
        }
    };
    private final BroadcastReceiver state = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            profile(intent.getStringExtra("profile"), intent.getIntExtra("profileColor", 0xff64748b));
            String temperature = intent.getStringExtra("weather");
            long weatherFetched = intent.getLongExtra("weatherFetched", 0);
            weather.setVisibility(temperature == null || weatherFetched <= 0 ? GONE : VISIBLE);
            if (temperature == null || weatherFetched <= 0) return;
            weather.setText(temperature);
            int glyph = intent.getIntExtra("weatherGlyph", Glyph.SUN);
            if (glyph != weatherGlyph || weather.getCompoundDrawables()[0] == null) {
                weatherGlyph = glyph;
                Glyph icon = new Glyph(glyph, null).tint(Color.WHITE);
                icon.setBounds(0, 0, dp(16), dp(16));
                weather.leading(icon);
            }
        }
    };
    private final BroadcastReceiver timeChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { tick.run(); }
    };

    SwitcherPill(Context context) {
        super(context);
        int shadow = dp(24);
        setPadding(shadow, shadow, shadow, shadow);
        setClipToPadding(false);
        glass = new PillGlass(getResources().getDisplayMetrics().density);
        glass.palette(null, 0, (GlassContrast.DARK & 0xffffff) | 0xb3000000);
        pill = new PillView(context, glass);
        PillMetrics metrics = new PillMetrics(dp(26), dp(10));
        pill.setPadding(metrics.inset, metrics.inset, metrics.trailing, metrics.inset);
        pill.setBaselineAligned(false);
        pill.setClipChildren(false);
        pill.setClipToPadding(false);
        pill.setElevation(dp(10));
        addView(pill, new LayoutParams(-2, -2));

        FrameLayout leading = new FrameLayout(context);
        slot = new PillSlot(context, new SleepAvatar(context), metrics.diameter);
        leading.addView(slot, new LayoutParams(-1, -1));
        pill.leadingSlot(leading, metrics.diameter, metrics.diameter);
        ((LinearLayout.LayoutParams) leading.getLayoutParams()).rightMargin = metrics.leadingGap;
        profile("?", 0xff64748b);

        clock = new MorphText(context);
        clock.forceHasOverlappingRendering(false);
        clock.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        clock.setLetterSpacing(.01f);
        weather = new MorphText(context);
        weather.setPadding(metrics.itemGap / 2, 0, 0, 0);
        weather.setCompoundDrawablePadding(metrics.itemGap / 2);
        weather.setVisibility(GONE);
        for (MorphText label : new MorphText[]{clock, weather}) {
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            label.setTextColor(Color.WHITE);
            label.setShadowLayer(dp(3), 0, 0, 0x59000000);
            label.alignCaps();
            pill.addView(label);
        }
    }

    void enter(int duration) {
        setAlpha(0);
        slot.setAlpha(0);
        clock.setAlpha(0);
        weather.setAlpha(0);
        Motion.fade(this, 1, duration, null);
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                Motion.fade(slot, 1, duration, null);
                Motion.fade(clock, 1, duration, null);
                Motion.fade(weather, 1, duration, null);
            }
        }, Motion.reduced(getContext()) ? 0 : 50);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Context context = getContext();
        context.registerReceiver(state, new IntentFilter(PillLink.STATE), PillLink.CONTROL, null);
        IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        context.registerReceiver(timeChanges, filter);
        context.sendBroadcast(new Intent(PillLink.SYNC).setPackage("com.homeswitch.launcher"), PillLink.CONTROL);
        tick.run();
    }

    @Override protected void onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null);
        getContext().unregisterReceiver(state);
        getContext().unregisterReceiver(timeChanges);
        slot.release();
        glass.release();
        super.onDetachedFromWindow();
    }

    private void profile(String name, int color) {
        if (java.util.Objects.equals(this.name, name) && this.color == color) return;
        this.name = name;
        this.color = color;
        slot.profile(new Avatar(name, color));
        slot.show(PillSlotState.Content.PROFILE, null, name);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
