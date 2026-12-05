package com.homeswitch.launcher;


import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Home Assistant state transitions and the demo use the same Island rules. */
final class SmartHome {
    private static final boolean ASSISTANT_AVAILABLE = false;

    static String mode(String saved) {
        if ("demo".equals(saved) || (ASSISTANT_AVAILABLE && "assistant".equals(saved))) return saved;
        return "off";
    }

    static final String MODE = "island.smart.mode", SERVER = "island.smart.server",
            TOKEN = "island.smart.token", DEVICES = "island.smart.devices";
    static final String CAMERA = "island.smart.camera.", DEMO_CAMERA = "demo.camera";
    static final long OPEN_WARNING = 600_000L, DEMO_INTERVAL = 40_000L;

    enum Type {
        BELL("Doorbells"), DOOR("Doors, windows & garages"), MOTION("Motion"),
        LOCK("Locks"), ALARM("Alarms"), APPLIANCE("Appliances"),
        TEMPERATURE("Temperature"), ENERGY("Energy"), CAMERA("Cameras");

        final String label;
        Type(String label) { this.label = label; }
    }

    static final class Device {
        final String id, name, state, changedBy;
        String area, camera = "";
        final Type type;
        final long changedAt;

        Device(String id, String name, Type type, String state, long changedAt) {
            this(id, name, type, state, changedAt, "", "");
        }

        Device(String id, String name, Type type, String state, long changedAt, String area, String changedBy) {
            this.id = id;
            this.name = name;
            this.type = type;
            this.state = state.toLowerCase(Locale.ROOT);
            this.changedAt = changedAt;
            this.area = area;
            this.changedBy = changedBy;
        }
    }

    enum Display { ALERT, DOORBELL, CAMERA, CLEARED, OPEN, TRIGGERED, TEMPERATURE }

    static final class Item {
        final String id, title, subtitle, camera;
        final Type type;
        final Display display;

        Item(Device device, Display display, String title, String subtitle) {
            this.id = device.id;
            this.type = device.type;
            this.camera = device.camera;
            this.display = display;
            this.title = title;
            this.subtitle = subtitle;
        }
    }

    static boolean cameraTrigger(Type type) { return type == Type.BELL || type == Type.MOTION; }

    static String cameraKey(String server, String id) { return CAMERA + server + "/" + id; }

    static String matchCamera(Device trigger, List<Device> devices) {
        java.util.Set<String> words = nameWords(trigger.name + " " + trigger.id);
        int best = 0;
        String match = "";
        for (Device camera : devices) {
            if (camera.type != Type.CAMERA) continue;
            java.util.Set<String> names = nameWords(camera.name + " " + camera.id);
            int total = names.size();
            names.retainAll(words);
            if (names.isEmpty()) continue;
            int score = names.size() * 100 / total + names.size() * 100;
            if (score > best || (score == best && camera.id.compareTo(match) < 0)) {
                best = score;
                match = camera.id;
            }
        }
        return match;
    }

    private static java.util.Set<String> nameWords(String name) {
        java.util.Set<String> words = new java.util.HashSet<>(java.util.Arrays.asList(
                name.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")));
        words.removeAll(java.util.Arrays.asList("", "camera", "binary", "sensor", "event", "motion",
                "occupancy", "person", "detection", "detected", "doorbell", "ring", "bell"));
        return words;
    }

    private static Item cameraAlert(Device device) {
        String location = device.name.replaceFirst(
                "(?i)\\s+(?:(?:person|motion|occupancy)(?:[ _]+(?:detection|detected|sensor))?|doorbell)$", "").trim();
        return new Item(device, Display.CAMERA, "Person at " + location, null);
    }

    private static String cycleDuration(long start, long end, String area) {
        if (start <= 0 || end <= start) return area;
        long minutes = (end - start) / 60_000;
        if (minutes == 0) return "Cycle took <1 min";
        long hours = minutes / 60;
        long remainder = minutes % 60;
        return "Cycle took " + (hours == 0 ? "" : hours + " h")
                + (remainder == 0 ? "" : (hours == 0 ? "" : " ") + remainder + " min");
    }

    private final Map<String, Long> cycleStarts = new HashMap<>();
    private final Map<String, Device> previous = new HashMap<>();

    Device forget(String id) {
        cycleStarts.remove(id);
        return previous.remove(id);
    }

    List<Item> update(List<Device> devices, long now) {
        List<Item> items = new ArrayList<>();
        for (Device device : devices) {
            Device old = previous.get(device.id);
            String state = device.state;
            if ("unavailable".equals(state) || "unknown".equals(state)) {
                forget(device.id);
                if (old != null && !old.camera.isEmpty())
                    items.add(new Item(device, Display.CLEARED, null, null));
                continue;
            }
            previous.put(device.id, device);
            boolean changed = old != null && !old.state.equals(state);
            boolean retrigger = changed || (old != null && device.changedAt > old.changedAt);
            if (cameraTrigger(device.type) && !device.camera.isEmpty()) {
                if (retrigger && ("on".equals(state) || device.id.startsWith("event."))) {
                    items.add(cameraAlert(device));
                    continue;
                }
                if (changed && "off".equals(state)) {
                    items.add(new Item(device, Display.CLEARED, null, null));
                    continue;
                }
            }
            String alert = null, subtitle = null;
            switch (device.type) {
                case BELL:
                    if (changed && ("on".equals(state) || device.id.startsWith("event.")))
                        items.add(new Item(device, Display.DOORBELL, "Someone's at the door", device.name));
                    break;
                case DOOR:
                    if ("on".equals(state) || "open".equals(state)) {
                        long age = device.changedAt > 0 ? now - device.changedAt : 0;
                        if (age >= OPEN_WARNING) items.add(new Item(device, Display.OPEN,
                                device.name + " open · " + age / 60_000 + " min", null));
                        else if (changed) alert = "opened";
                    }
                    break;
                case MOTION:
                    if (changed && "on".equals(state)) alert = "detected";
                    break;
                case LOCK:
                    if (changed && ("locked".equals(state) || "unlocked".equals(state))) {
                        alert = state;
                        if (!device.changedBy.isEmpty()) subtitle = "by " + device.changedBy;
                    }
                    break;
                case ALARM:
                    if ("triggered".equals(state))
                        items.add(new Item(device, Display.TRIGGERED, device.name + " triggered", null));
                    if (changed && (state.startsWith("armed_") || "armed".equals(state)
                            || "disarmed".equals(state) || "triggered".equals(state)))
                        alert = state.startsWith("armed_") ? "armed" : state;
                    break;
                case APPLIANCE:
                    if (running(state) && (old == null || !running(old.state)))
                        cycleStarts.put(device.id, device.changedAt);
                    if (changed && !done(old.state) && (done(state)
                            || (idle(state) && running(old.state)))) {
                        alert = "finished";
                        Long start = cycleStarts.remove(device.id);
                        subtitle = cycleDuration(start == null ? 0 : start, device.changedAt, device.area);
                    }
                    break;
                case TEMPERATURE:
                    try {
                        double degrees = Double.parseDouble(state);
                        if (Double.isFinite(degrees)) items.add(new Item(device, Display.TEMPERATURE,
                                Math.round(degrees) + "°", null));
                    } catch (NumberFormatException ignored) { }
                    break;
                case CAMERA:
                case ENERGY:
                    break;
            }
            if (alert != null) items.add(new Item(device, Display.ALERT, device.name + " " + alert, subtitle));
        }
        return items;
    }

    private static boolean running(String state) {
        return "running".equals(state) || "on".equals(state) || "in_progress".equals(state);
    }

    private static boolean idle(String state) {
        return "idle".equals(state) || "off".equals(state);
    }

    private static boolean done(String state) {
        return "done".equals(state) || "finished".equals(state) || "complete".equals(state)
                || "completed".equals(state);
    }

    static final class Demo {
        static final String[] LABELS = {"Doorbell rings", "Front door unlocks", "Front door locks",
                "Washing machine finishes", "Garage left open for 10 minutes", "Living room at 21°", "Alarm armed",
                "Person at Front Door"};
        private final SmartHome rules = new SmartHome();
        private int step;

        List<Item> next(long now) {
            if (step == 0) {
                rules.previous.clear();
                rules.cycleStarts.clear();
                rules.update(states(-1, now), now);
            }
            List<Item> items = rules.update(states(step, now), now);
            step = (step + 1) % LABELS.length;
            return items;
        }

        private List<Device> states(int event, long now) {
            List<Device> devices = new ArrayList<>();
            devices.add(new Device("demo.bell", "Front door doorbell", Type.BELL, event == 0 ? "on" : "off", now));
            devices.add(new Device("demo.lock", "Front door", Type.LOCK, event == 1 ? "unlocked" : "locked", now));
            devices.add(new Device("demo.washer", "Washing machine", Type.APPLIANCE, event == 3 ? "done" : "running",
                    event <= 0 ? now - 5_400_000 : now));
            devices.add(new Device("demo.garage", "Garage", Type.DOOR, event == 4 ? "on" : "off",
                    event == 4 ? now - OPEN_WARNING : now));
            if (event >= 5) devices.add(new Device("demo.temperature", "Living room", Type.TEMPERATURE, "21", now));
            devices.add(new Device("demo.alarm", "Alarm", Type.ALARM, event >= 6 ? "armed_home" : "disarmed", now));
            Device motion = new Device("demo.motion", "Front Door Motion", Type.MOTION,
                    event == 7 ? "on" : "off", now);
            motion.camera = DEMO_CAMERA;
            devices.add(motion);
            return devices;
        }
    }
}
