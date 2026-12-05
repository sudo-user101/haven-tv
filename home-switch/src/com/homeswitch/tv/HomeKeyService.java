package com.homeswitch.tv;

import com.homeswitch.performance.SwitchFrames;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.IntentFilter;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.HardwareBuffer;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.PowerManager;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import com.homeswitch.apps.AppsPress;
import com.homeswitch.performance.PerformanceLink;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Home button: one press = home, two quick presses = recent-apps switcher.
 * Also remembers which apps were opened and keeps a screenshot thumbnail of each.
 */
public class HomeKeyService extends AccessibilityService {

    static final String PREFS = "recents";
    static final String KEY = "list";
    static final String EXTRA_CURRENT = "current";
    static final int MAX_RECENTS = 12;
    /** Window for a second press to count as a double press. */
    static final long DOUBLE_PRESS_MS = 350;
    /** How often to refresh the thumbnail of the app on screen. */
    static final long PERIODIC_CAPTURE_MS = 20_000;

    private static final String LAUNCHER = "com.homeswitch.launcher";
    private static final String APPS_ACTIVITY = LAUNCHER + ".AppsActivity";
    private static final String MODE_PICKER = LAUNCHER + ".ModePickerActivity";
    private int modePickerWindow = -1;
    private long modePickerOpeningUntil;
    private static final String APPS_BUTTON = "com.homeswitch.apex.AppsButtonActivity";
    private final AppsPress appsPress = new AppsPress();
    private final Set<Integer> seenOtherKeys = new HashSet<>();
    private static long lastInputAt = SystemClock.uptimeMillis();
    private boolean debugRegistered;
    private final BroadcastReceiver debugFrames = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            SwitchFrames.enabled = intent.getBooleanExtra("on", false);
        }
    };

    static void noteInput() { lastInputAt = SystemClock.uptimeMillis(); }

    static boolean quiet(Context c) {
        PowerManager power = c.getSystemService(PowerManager.class);
        return power != null && power.isInteractive()
                && SystemClock.uptimeMillis() - lastInputAt >= PerformanceLink.IDLE_MS
                && (instance == null || !instance.waitingForSecondPress && instance.capturesPending == 0
                && (instance.volumeKeys == null || !instance.volumeKeys.hudShowing()));
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Handler screenshotHandler = new Handler(Looper.getMainLooper());
    private final Executor mainExec = new Executor() {
        @Override public void execute(Runnable r) { screenshotHandler.post(r); }
    };
    private final Set<String> ignored = new HashSet<>();
    private final Set<String> homes = new HashSet<>();

    private boolean waitingForSecondPress = false;
    private int capturesPending;
    private final Set<ThumbnailRequest> thumbnails = new HashSet<>();
    private boolean destroyed;
    private VolumeKeys volumeKeys;
    private boolean openWhenCaptured = false;
    /** The real app on screen right now, or null when on the home screen. */
    private String foreground;
    private boolean launcherInFront;
    private int appsWindow = -1;
    private String switcherFrom;

    private final Runnable singlePress = new Runnable() {
        @Override public void run() {
            waitingForSecondPress = false;
            performGlobalAction(GLOBAL_ACTION_HOME);
        }
    };

    private final Runnable periodic = new Runnable() {
        @Override public void run() {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (foreground != null && pm.isInteractive() && capturesPending == 0) capture(foreground, null);
            handler.postDelayed(this, PERIODIC_CAPTURE_MS);
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        refreshIgnored();
        if (volumeKeys == null) volumeKeys = new VolumeKeys(this, handler);
        if (!debugRegistered) {
            registerReceiver(debugFrames, new IntentFilter(SwitchFrames.ACTION), "android.permission.DUMP", null);
            debugRegistered = true;
        }
        handler.removeCallbacks(periodic);
        handler.postDelayed(periodic, PERIODIC_CAPTURE_MS);
    }

    @Override
    public void onDestroy() {
        instance = null;
        destroyed = true;
        if (debugRegistered) unregisterReceiver(debugFrames);
        if (volumeKeys != null) volumeKeys.close();
        volumeKeys = null;
        handler.removeCallbacksAndMessages(null);
        for (ThumbnailRequest request : new ArrayList<>(thumbnails)) request.finish();
        super.onDestroy();
    }

    /** Launchers, system UI and this app never appear in the switcher. */
    private void refreshIgnored() {
        ignored.clear();
        homes.clear();
        ignored.add(getPackageName());
        ignored.add("com.android.systemui");
        ignored.add("android");
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo ri : getPackageManager().queryIntentActivities(home, PackageManager.MATCH_ALL)) {
            homes.add(ri.activityInfo.packageName);
        }
        ignored.addAll(homes);
    }

    // ---- Back: short press = normal Back; hold = Control Center -------------------------

    private static volatile HomeKeyService instance;
    private boolean backHeld = false;

    private final Runnable backHold = new Runnable() {
        @Override public void run() {
            backHeld = true;
            Intent i = new Intent(HomeKeyService.this, ControlCenterActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            OverlaySignal.open(HomeKeyService.this, i, "cc");
            startActivity(i);
        }
    };

    /** Puts the TV to sleep (screen off) from Control Center. */
    static void sleep() {
        HomeKeyService s = instance;
        if (s != null) s.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    private boolean handleBack(KeyEvent event) {
        SharedPreferences cc = getSharedPreferences("cc", MODE_PRIVATE);
        if (!cc.getBoolean("enabled", true)) return false;          // leave Back completely alone
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                backHeld = false;
                handler.postDelayed(backHold, cc.getInt("holdMs", 2000));
            }
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP) {
            handler.removeCallbacks(backHold);
            if (!backHeld) performGlobalAction(GLOBAL_ACTION_BACK);  // a normal, short Back
            backHeld = false;
            return true;
        }
        return true;
    }

    static void requestApps(Intent request) {
        HomeKeyService service = instance;
        String source = request.getStringExtra(AppsPress.SOURCE);
        String id = request.getStringExtra(AppsPress.ID);
        if (service == null) {
            Log.w("HomeSwitch", "All Apps source=" + source + " id=" + id
                    + " branch=unknown action=unavailable (accessibility service disconnected)");
            return;
        }
        try {
            long time = request.getLongExtra(AppsPress.INPUT_TIME, request.getLongExtra(AppsPress.TIME, -1));
            AppsPress.Gesture gesture = service.appsPress.gesture(id, time, 0);
            if (gesture == AppsPress.Gesture.IGNORE) return;
            long now = android.os.SystemClock.elapsedRealtime();
            boolean pickerOpen = now < service.modePickerOpeningUntil || service.isModePickerInFront();
            if (pickerOpen || gesture == AppsPress.Gesture.DOUBLE) {
                service.appsPress.clearPair();
                Intent picker = new Intent().setClassName(LAUNCHER, MODE_PICKER)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                if (!pickerOpen) {
                    OverlaySignal.open(service, picker, "modes");
                    service.modePickerOpeningUntil = now + 500;
                }
                service.startActivity(picker);
                return;
            }
            boolean home = service.isLauncherInFront();
            String log = "All Apps source=" + source + " id=" + id + " branch=" + (home ? "home" : "app");
            Intent command = new Intent(AppsPress.VIEW).setPackage(LAUNCHER);
            command.putExtras(request);
            Log.i("HomeSwitch", log);
            if (home) {
                service.sendBroadcast(command, AppsPress.CONTROL);
            } else {
                service.startActivity(command.setClassName(LAUNCHER, APPS_ACTIVITY)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            }
        } catch (RuntimeException e) {
            service.modePickerOpeningUntil = 0;
            Log.w("HomeSwitch", "Could not route All Apps source=" + source + " id=" + id, e);
        }
    }

    private boolean isModePickerInFront() {
        AccessibilityNodeInfo window = getRootInActiveWindow();
        if (window == null) return false;
        try {
            return window.getWindowId() == modePickerWindow
                    || MODE_PICKER.contentEquals(window.getClassName() == null ? "" : window.getClassName());
        } finally {
            window.recycle();
        }
    }

    private boolean isLauncherInFront() {
        AccessibilityNodeInfo window = getRootInActiveWindow();
        if (window == null) return AppsPress.homeBranch(null, LAUNCHER, appsWindow != -1, launcherInFront);
        try {
            CharSequence pkg = window.getPackageName();
            CharSequence windowClass = window.getClassName();
            if (windowClass != null && APPS_BUTTON.contentEquals(windowClass)) {
                return AppsPress.homeBranch(null, LAUNCHER, appsWindow != -1, launcherInFront);
            }
            return AppsPress.homeBranch(pkg == null ? null : pkg.toString(), LAUNCHER,
                    appsWindow != -1 && window.getWindowId() == appsWindow, launcherInFront);
        } finally {
            window.recycle();
        }
    }

    /** The launcher will not see a key consumed by the accessibility service. */
    private boolean handledKey(KeyEvent event, boolean handled) {
        if (handled && launcherInFront && event.getAction() == KeyEvent.ACTION_DOWN)
            sendBroadcast(new Intent(LAUNCHER + ".REMOTE_INPUT").setPackage(LAUNCHER), AppsPress.CONTROL);
        return handled;
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        noteInput();
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_ALL_APPS) return handledKey(event, true);
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
                return handledKey(event, volumeKeys != null && volumeKeys.handle(event));
        }
        if (key == KeyEvent.KEYCODE_BACK) return handledKey(event, handleBack(event));
        if (key != KeyEvent.KEYCODE_HOME) {
            if (seenOtherKeys.add(key)) Log.d("HomeSwitch", "unhandled keycode " + key);
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_UP && event.getRepeatCount() == 0) {
            if (waitingForSecondPress) {
                handler.removeCallbacks(singlePress);
                waitingForSecondPress = false;
                if (capturesPending > 0) {
                    // Wait briefly for the fresh thumbnail, but never longer than 500 ms.
                    openWhenCaptured = true;
                    handler.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (openWhenCaptured) { openWhenCaptured = false; openSwitcher(); }
                        }
                    }, 500);
                } else {
                    openSwitcher();
                }
            } else {
                waitingForSecondPress = true;
                switcherFrom = foreground;
                handler.postDelayed(singlePress, DOUBLE_PRESS_MS);
                // Snapshot the app we're leaving, right now, before anything moves.
                if (foreground != null) {
                    capture(foreground, new Runnable() {
                        @Override public void run() {
                            if (openWhenCaptured) { openWhenCaptured = false; openSwitcher(); }
                        }
                    });
                }
            }
        }
        return handledKey(event, true); // we handle Home ourselves
    }

    private void openSwitcher() {
        Intent i = new Intent(this, SwitcherActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        if (switcherFrom != null) i.putExtra(EXTRA_CURRENT, switcherFrom);
        OverlaySignal.open(this, i, "switcher");
        startActivity(i);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence cs = event.getPackageName();
        if (cs == null) return;
        String pkg = cs.toString();
        CharSequence className = event.getClassName();
        if ("com.android.systemui".equals(pkg) && className != null
                && className.toString().toLowerCase(Locale.ROOT).contains("volum")) {
            if (volumeKeys != null) volumeKeys.onVolumeDialog();
            return;
        }
        if (className != null && APPS_BUTTON.contentEquals(className)) return;
        if (className != null && MODE_PICKER.contentEquals(className)) {
            modePickerWindow = event.getWindowId();
            modePickerOpeningUntil = 0;
            return;
        }
        if (className != null && APPS_ACTIVITY.contentEquals(className)) {
            appsWindow = event.getWindowId();
            return;
        }
        if (homes.contains(pkg)) {
            foreground = null;
            appsWindow = -1;
            launcherInFront = LAUNCHER.equals(pkg);
            return;
        }
        if (ignored.contains(pkg)) return;               // overlays, our switcher: no change
        if (launchIntent(getPackageManager(), pkg) == null) return; // not a real app
        launcherInFront = false;
        appsWindow = -1;
        foreground = pkg;
        remember(getSharedPreferences(PREFS, MODE_PRIVATE), pkg);
    }

    // ---- Thumbnails -------------------------------------------------------------------

    static File thumbFile(Context c, String pkg) {
        File dir = new File(c.getFilesDir(), "thumbs");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, pkg + ".jpg");
    }

    /** Takes a screenshot and saves it as pkg's thumbnail unless it came back blank. */
    private void capture(final String pkg, final Runnable after) {
        capturesPending++;
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExec, new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult result) {
                    HardwareBuffer buffer = result.getHardwareBuffer();
                    if (destroyed) {
                        buffer.close();
                        return;
                    }
                    ThumbnailRequest request = new ThumbnailRequest(buffer, pkg,
                            result.getColorSpace().getId(), after);
                    thumbnails.add(request);
                    try {
                        boolean connected = bindService(new Intent(HomeKeyService.this,
                                ThumbnailService.class), request, BIND_AUTO_CREATE);
                        request.bound = true;
                        if (connected) handler.postDelayed(request.timeout, 5_000);
                        else request.finish();
                    } catch (RuntimeException e) {
                        Log.d("HomeSwitch", "Could not bind thumbnail service", e);
                        request.finish();
                    }
                }

                @Override public void onFailure(int errorCode) {
                    Log.i("HomeSwitch", "screenshot failed " + errorCode);
                    done(after);
                }
            });
        } catch (Throwable t) {
            Log.w("HomeSwitch", "Could not request screenshot", t);
            done(after);
        }
    }

    private final class ThumbnailRequest implements ServiceConnection {
        private HardwareBuffer buffer;
        private final String pkg;
        private final int colorSpace;
        private final Runnable after;
        private boolean bound;
        private final Runnable timeout = new Runnable() {
            @Override public void run() { finish(); }
        };

        ThumbnailRequest(HardwareBuffer buffer, String pkg, int colorSpace, Runnable after) {
            this.buffer = buffer;
            this.pkg = pkg;
            this.colorSpace = colorSpace;
            this.after = after;
        }

        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            if (!thumbnails.contains(this)) return;
            try {
                Bundle data = new Bundle();
                data.putParcelable("buffer", buffer);
                data.putString("package", pkg);
                data.putInt("colorSpace", colorSpace);
                data.putParcelable("result", new ResultReceiver(handler) {
                    @Override protected void onReceiveResult(int code, Bundle result) { finish(); }
                });
                Message message = Message.obtain();
                message.setData(data);
                new Messenger(service).send(message);
            } catch (Exception e) {
                Log.d("HomeSwitch", "Could not send screenshot", e);
                finish();
            } finally {
                closeBuffer();
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) { finish(); }
        @Override public void onBindingDied(ComponentName name) { finish(); }
        @Override public void onNullBinding(ComponentName name) { finish(); }

        private void closeBuffer() {
            if (buffer != null) {
                buffer.close();
                buffer = null;
            }
        }

        private void finish() {
            if (!thumbnails.remove(this)) return;
            handler.removeCallbacks(timeout);
            closeBuffer();
            if (bound) unbindService(this);
            done(after);
        }
    }

    private void done(Runnable after) {
        capturesPending--;
        if (!destroyed && after != null) after.run();
    }

    // ---- Recents list -----------------------------------------------------------------

    static Intent launchIntent(PackageManager pm, String pkg) {
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        return i;
    }

    static List<String> load(SharedPreferences p) {
        String s = p.getString(KEY, "");
        List<String> out = new ArrayList<>();
        if (!s.isEmpty()) out.addAll(Arrays.asList(s.split(",")));
        return out;
    }

    static void save(SharedPreferences p, List<String> list) {
        p.edit().putString(KEY, String.join(",", list)).apply();
    }

    static void remember(SharedPreferences p, String pkg) {
        List<String> list = load(p);
        if (!list.isEmpty() && list.get(0).equals(pkg)) return;
        list.remove(pkg);
        list.add(0, pkg);
        while (list.size() > MAX_RECENTS) list.remove(list.size() - 1);
        save(p, list);
    }

    @Override
    public void onInterrupt() { }
}
