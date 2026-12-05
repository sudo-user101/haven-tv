package com.homeswitch.launcher;

import android.content.SharedPreferences;
import android.os.Handler;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One foreground session. Closing it cancels polling and discards in-flight results. */
final class SmartHomeSession implements Runnable {
    interface Listener { void update(List<SmartHome.Item> items, Set<String> observed); }

    private final Handler handler;
    private final Listener listener;
    private final SmartHome rules = new SmartHome();
    private final SmartHome.Demo demo;
    private final HomeAssistant server;
    private final Set<String> selected;
    private final SharedPreferences prefs;
    private final String address, token;
    private List<SmartHome.Device> catalog;
    private long retryCatalog;
    private final java.util.Map<String, String> areas = new java.util.HashMap<>();
    private int failures;
    private volatile boolean closed;

    SmartHomeSession(Handler handler, SharedPreferences prefs, Listener listener) {
        this.handler = handler;
        this.listener = listener;
        this.prefs = prefs;
        address = prefs.getString(SmartHome.SERVER, "");
        token = prefs.getString(SmartHome.TOKEN, "");
        String mode = SmartHome.mode(prefs.getString(SmartHome.MODE, "off"));
        demo = "demo".equals(mode) ? new SmartHome.Demo() : null;
        server = "assistant".equals(mode)
                ? new HomeAssistant(address, token) : null;
        selected = new java.util.TreeSet<>(prefs.getStringSet(SmartHome.DEVICES, java.util.Collections.<String>emptySet()));
    }

    @Override public void run() {
        if (closed) return;
        if (demo != null) {
            listener.update(demo.next(System.currentTimeMillis()), null);
            handler.postDelayed(this, SmartHome.DEMO_INTERVAL);
        } else if (server != null && !selected.isEmpty()) {
            Workers.NETWORK.execute(new Runnable() { @Override public void run() { poll(); } });
        }
    }

    private void poll() {
        final long started = android.os.SystemClock.uptimeMillis();
        final List<SmartHome.Device> devices = new ArrayList<>();
        final Set<String> observed = new HashSet<>(), missing = new HashSet<>();
        boolean error = false;
        for (String id : selected) {
            if (closed) return;
            try {
                SmartHome.Device device = server.state(id);
                if (device != null) {
                    if (SmartHome.cameraTrigger(device.type)) {
                        String key = SmartHome.cameraKey(address, id);
                        String camera = prefs.getString(key, null);
                        if (camera == null) {
                            if (catalog == null && started >= retryCatalog) {
                                try { catalog = server.devices(); }
                                catch (java.io.IOException | org.json.JSONException ignored) { retryCatalog = started + 60_000; }
                            }
                            camera = catalog == null ? "" : SmartHome.matchCamera(device, catalog);
                        }
                        device.camera = camera;
                    }
                    if (device.type == SmartHome.Type.APPLIANCE && device.area.isEmpty()) {
                        if (!areas.containsKey(id)) {
                            try { areas.put(id, server.area(id)); }
                            catch (java.io.IOException ignored) { areas.put(id, ""); }
                        }
                        device.area = areas.get(id);
                    }
                    devices.add(device);
                } else missing.add(id);
                observed.add(id);
            } catch (HomeAssistant.MissingEntity e) {
                observed.add(id);
                missing.add(id);
            } catch (java.io.IOException e) {
                error = true;
                break;
            } catch (org.json.JSONException e) {
                error = true;
            }
        }
        final boolean failed = error;
        handler.post(new Runnable() { @Override public void run() {
            if (closed) return;
            List<SmartHome.Item> items = rules.update(devices, System.currentTimeMillis());
            for (String id : missing) {
                SmartHome.Device removed = rules.forget(id);
                if (removed != null && !removed.camera.isEmpty())
                    items.add(new SmartHome.Item(removed, SmartHome.Display.CLEARED, null, null));
            }
            listener.update(items, observed);
            failures = failed ? Math.min(17, failures + 1) : 0;
            long delay = failed ? Backoff.delayAfter(failures, 5_000, Backoff.BASE_MS)
                    : Math.max(0, started + 5_000 - android.os.SystemClock.uptimeMillis());
            handler.postDelayed(SmartHomeSession.this, delay);
        } });
    }

    CameraFeed preview(String camera, CameraFeed.Listener listener) {
        return new CameraFeed(handler, new HomeAssistant(address, token), camera, listener);
    }

    void close() {
        closed = true;
        handler.removeCallbacks(this);
        if (server != null) server.cancel();
    }
}
