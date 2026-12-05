package com.homeswitch.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.util.Log;
import android.view.KeyEvent;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class VolumeKeys {
    private static final int MUSIC = AudioManager.STREAM_MUSIC;
    private static final String VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION";
    private static final String STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final Pattern MAC = Pattern.compile(
            "(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}|(?<![0-9a-f])[0-9a-f]{12}(?![0-9a-f])");

    static final int SPEAKER = 0, HEADPHONES = 1, TV = 2, BLUETOOTH_GLYPH = 3;
    private static final int BLUETOOTH = 0, USB = 1, WIRED = 2, AUX = 3, HDMI = 4, BUILTIN = 5;
    private static final AudioAttributes MEDIA = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).build();

    private final Context context;
    private final AudioManager audio;
    private final VolumeHud hud;

    boolean hudShowing() { return hud.isShowing(); }
    private int lastIndex;
    private boolean lastMuted;
    private boolean registered;

    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { updateRoute(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { updateRoute(); }
    };

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (!VOLUME_CHANGED.equals(intent.getAction()) && !MUTE_CHANGED.equals(intent.getAction())) return;
            if (intent.getIntExtra(STREAM_TYPE, -1) == MUSIC) update(false);
        }
    };

    VolumeKeys(Context context, Handler handler) {
        this.context = context;
        audio = context.getSystemService(AudioManager.class);
        hud = new VolumeHud(context, handler);
        lastIndex = audio.getStreamVolume(MUSIC);
        lastMuted = audio.isStreamMute(MUSIC);
        IntentFilter filter = new IntentFilter(VOLUME_CHANGED);
        filter.addAction(MUTE_CHANGED);
        try {
            context.registerReceiver(changes, filter);
            registered = true;
        } catch (SecurityException e) {
            Log.w("HomeSwitch", "Could not observe media volume changes", e);
        }
        audio.registerAudioDeviceCallback(devices, handler);
    }

    boolean handle(KeyEvent event) {
        try {
            // Public audio APIs cannot reliably tell us whether HDMI keys go through CEC.
            if (audio.isVolumeFixed() || route().kind == HDMI) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                int direction;
                switch (event.getKeyCode()) {
                    case KeyEvent.KEYCODE_VOLUME_UP: direction = AudioManager.ADJUST_RAISE; break;
                    case KeyEvent.KEYCODE_VOLUME_DOWN: direction = AudioManager.ADJUST_LOWER; break;
                    case KeyEvent.KEYCODE_VOLUME_MUTE: direction = AudioManager.ADJUST_TOGGLE_MUTE; break;
                    default: return false;
                }
                audio.adjustStreamVolume(MUSIC, direction, 0);
            }
        } catch (RuntimeException e) {
            Log.w("HomeSwitch", "Could not handle media volume key", e);
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) update(true);
        return true;
    }

    private void update(boolean force) {
        try {
            showCurrentVolume(force, null);
            hud.deferHide();
        } catch (RuntimeException e) {
            Log.w("HomeSwitch", "Could not display media volume", e);
        }
    }

    void onVolumeDialog() {
        update(true);
    }

    private void updateRoute() {
        if (!hud.isShowing()) return;
        try {
            Route route = route();
            if (hud.outputChanged(route)) showCurrentVolume(true, route);
        } catch (RuntimeException e) {
            Log.w("HomeSwitch", "Could not display audio output change", e);
        }
    }

    private void showCurrentVolume(boolean force, Route output) {
        int index = audio.getStreamVolume(MUSIC);
        boolean muted = audio.isStreamMute(MUSIC);
        if (!force && index == lastIndex && muted == lastMuted) return;

        int max = audio.getStreamMaxVolume(MUSIC);
        float previousLevel = fraction(lastIndex, max);
        boolean previouslySilent = lastMuted || lastIndex == 0;
        lastIndex = index;
        lastMuted = muted;
        hud.show(output == null ? route() : output, fraction(index, max), muted || index == 0,
                previousLevel, previouslySilent);
    }

    private static float fraction(int index, int max) {
        return max > 0 ? Math.max(0f, Math.min(1f, index / (float) max)) : 0f;
    }

    void close() {
        if (registered) context.unregisterReceiver(changes);
        audio.unregisterAudioDeviceCallback(devices);
        hud.close();
    }

    private Route route() {
        AudioDeviceInfo[] outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        AudioDeviceInfo best = null;
        int kind = BUILTIN;
        List<?> routed = mediaDevices();
        if (routed != null) {
            for (Object item : routed) {
                AudioDeviceInfo device = (AudioDeviceInfo) item;
                int candidate = kind(device.getType());
                if (candidate < kind) {
                    best = device;
                    kind = candidate;
                }
            }
            return new Route(kind, best);
        }
        for (AudioDeviceInfo device : outputs) {
            int candidate = kind(device.getType());
            if (candidate < kind) {
                best = device;
                kind = candidate;
            }
        }
        return new Route(kind, best);
    }

    private List<?> mediaDevices() {
        if (Build.VERSION.SDK_INT < 33) return null;
        try {
            // Public API from Android 13. Home Switch builds against the Android 11 SDK.
            List<?> devices = (List<?>) AudioManager.class
                    .getMethod("getAudioDevicesForAttributes", AudioAttributes.class)
                    .invoke(audio, MEDIA);
            return devices == null || devices.isEmpty() ? null : devices;
        } catch (ReflectiveOperationException | SecurityException e) {
            return null;
        }
    }

    private static int kind(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case 26: // TYPE_BLE_HEADSET, API 31
            case 27: // TYPE_BLE_SPEAKER, API 31
            case 30: // TYPE_BLE_BROADCAST, API 33
            case 33: // TYPE_BLE_HEARING_AID, API 37
            case 34: // TYPE_BLE_CENTRAL, API 37
            case 35: // TYPE_BLE_CENTRAL_BROADCAST, API 37
                return BLUETOOTH;
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
                return USB;
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                return WIRED;
            case AudioDeviceInfo.TYPE_LINE_ANALOG:
            case AudioDeviceInfo.TYPE_LINE_DIGITAL:
            case AudioDeviceInfo.TYPE_AUX_LINE:
                return AUX;
            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC:
            case 29: // TYPE_HDMI_EARC, API 31
                return HDMI;
            default:
                return BUILTIN;
        }
    }

    static final class Route {
        final int kind;
        final String title, subtitle;
        final int glyph;

        int hudGlyph() {
            return kind == BLUETOOTH ? BLUETOOTH_GLYPH : glyph;
        }

        Route(int kind, AudioDeviceInfo device) {
            this.kind = kind;
            switch (kind) {
                case BLUETOOTH:
                    title = product(device, "Bluetooth Device");
                    subtitle = "Bluetooth";
                    String name = title.toLowerCase(Locale.ROOT);
                    glyph = name.contains("bud") || name.contains("pod") || name.contains("ear")
                            || name.contains("head") ? HEADPHONES : SPEAKER;
                    break;
                case USB:
                    title = product(device, "USB Audio");
                    subtitle = "USB";
                    glyph = SPEAKER;
                    break;
                case WIRED:
                    title = "Headphones";
                    subtitle = "AUX";
                    glyph = HEADPHONES;
                    break;
                case AUX:
                    title = "Speaker";
                    subtitle = "AUX";
                    glyph = SPEAKER;
                    break;
                case HDMI:
                    title = "TV";
                    subtitle = "HDMI";
                    glyph = TV;
                    break;
                default:
                    title = "TV Speakers";
                    subtitle = "";
                    glyph = TV;
                    break;
            }
        }

        private static String product(AudioDeviceInfo device, String fallback) {
            CharSequence product = device.getProductName();
            String name = product == null ? "" : product.toString().trim();
            return name.isEmpty() || MAC.matcher(name).find() ? fallback : name;
        }
    }
}
