package com.homeswitch.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;

import com.homeswitch.apps.AppsPress;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class AppsActivity extends Activity implements AppsOrbit.Host {
    private static AppsActivity active;
    private AppsOrbit orbit;
    private FrameDebug frameDebug;
    private String closeReason = "system finish";
    private String requestId;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestId = getIntent().getStringExtra(AppsPress.ID);
        if (!validRequest(getIntent())) {
            finish("invalid request");
            return;
        }
        if (ModePickerActivity.advanceOpenPicker()) {
            finish("mode picker");
            return;
        }
        active = this;
        AppsOrbit.buttonAction("app", getIntent(), null);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        getWindow().setFormat(PixelFormat.TRANSLUCENT);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        getWindow().setDimAmount(.60f);
        getWindow().setWindowAnimations(0);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        frameDebug = new FrameDebug(getWindow());
        frameDebug.listen(FrameDebug.enabled());
        FrameDebug.mark(FrameDebug.APPS_OPEN);
        orbit = new AppsOrbit(this, this);
        setContentView(orbit);
        orbit.open(getWindow());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (orbit == null || !validRequest(intent)) return;
        if (ModePickerActivity.advanceOpenPicker()) {
            dismissForModePicker();
        } else if (AppsOrbit.buttonAction("app", intent, orbit) == AppsPress.Action.CLOSE) {
            closeOrbit("All Apps button");
        }
    }

    static void dismissForModePicker() {
        AppsActivity activity = active;
        if (activity == null) return;
        activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        activity.getWindow().getDecorView().setVisibility(View.INVISIBLE);
        activity.orbit.release();
        activity.finish("mode picker");
    }

    private boolean validRequest(Intent intent) {
        return AppsPress.VIEW.equals(intent.getAction()) && intent.hasExtra(AppsPress.ID)
                && intent.hasExtra(AppsPress.TIME);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        Workers.keyPressed();
        if (event.getKeyCode() == KeyEvent.KEYCODE_ALL_APPS) return true;
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) onBackPressed();
            return true;
        }
        return (orbit != null && orbit.key(event)) || super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() { closeOrbit("Back button"); }

    private void closeOrbit(String reason) {
        if (orbit == null) return;
        closeReason = reason;
        orbit.close();
    }

    @Override public void load(AppsOrbit view) { loadApps(this, view); }

    static void loadApps(final Context context, final AppsOrbit view) {
        AppsOrbit.ARTWORK.execute(new Runnable() {
            @Override public void run() {
                PackageManager pm = context.getPackageManager();
                final List<AppsOrbit.App> result = new ArrayList<>();
                for (Map.Entry<String, String> entry : HomeActivity.appCatalog(context, true).entrySet()) {
                    String pkg = entry.getValue();
                    Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg);
                    if (launch == null) launch = pm.getLaunchIntentForPackage(pkg);
                    if (launch == null) continue;
                    String key = entry.getKey();
                    result.add(new AppsOrbit.App(pkg, key.substring(0, key.lastIndexOf('|')), launch));
                }
                new android.os.Handler(context.getMainLooper()).post(new Runnable() {
                    @Override public void run() { view.showApps(result); }
                });
            }
        });
    }

    @Override public boolean launch(Intent intent) {
        String pkg = Launch.packageOf(intent);
        if (MusicRules.PACKAGE.equals(pkg)
                && MusicRules.privatePlayback(ModePrefs.get(this, AppPrefs.currentId(this)).active.id)) {
            startActivity(new Intent(this, HomeActivity.class).setAction(HomeActivity.PLAY_PRIVATE_MUSIC)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            closeReason = "playing music in Haven";
            return true;
        }
        if (Launch.open(this, intent, pkg, null)) {
            closeReason = "launched " + intent.getComponent();
            return true;
        }
        orbit.notice(Launch.notice(Launch.label(this, pkg)));
        return false;
    }

    @Override public void closed(AppsOrbit view) {
        view.release();
        finish(closeReason);
    }

    @Override protected void onResume() {
        super.onResume();
        logWindow("onResume", "activity entering foreground");
    }

    @Override protected void onPause() {
        logWindow("onPause", isFinishing() ? closeReason : "foreground lost");
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        logWindow("windowFocus", Boolean.toString(focused));
    }

    @Override protected void onStop() {
        super.onStop();
        if (!isFinishing() && !isChangingConfigurations()) finish("window stopped");
    }

    private void finish(String reason) {
        closeReason = reason;
        finish();
    }

    @Override public void finish() {
        if (isFinishing()) return;
        logWindow("finish", closeReason);
        super.finish();
        overridePendingTransition(0, 0);
    }

    private void logWindow(String event, String reason) {
        Log.i("HomeLauncher", "AppsActivity " + event + " reason=" + reason
                + " id=" + requestId + " task=" + getTaskId() + " focused=" + hasWindowFocus()
                + " drawn=" + (orbit == null ? 0 : orbit.drawnIcons()));
    }

    @Override protected void onDestroy() {
        if (active == this) active = null;
        if (orbit != null) orbit.release();
        if (frameDebug != null) frameDebug.listen(false);
        super.onDestroy();
    }
}
