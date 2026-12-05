package com.homeswitch.launcher;


import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class SmartHomeTest {
    private static final long NOW = 1_000_000;

    public static void main(String[] args) {
        transitions();
        demo();
        cameraMatch();
        applianceDuration();
        System.out.println("Smart Home transitions and demo passed.");
    }

    private static void transitions() {
        SmartHome rules = new SmartHome();
        check(rules.update(Arrays.asList(device("bell", SmartHome.Type.BELL, "off", NOW),
                device("Garage", SmartHome.Type.DOOR, "off", NOW),
                device("Washer", SmartHome.Type.APPLIANCE, "running", NOW),
                device("Alarm", SmartHome.Type.ALARM, "armed_home", NOW)), NOW));
        List<SmartHome.Item> ring = rules.update(
                Collections.singletonList(device("bell", SmartHome.Type.BELL, "on", NOW)), NOW);
        check(ring, "DOORBELL:Someone's at the door");
        if (!"bell".equals(ring.get(0).subtitle)) throw new AssertionError("Doorbell detail");
        check(rules.update(Collections.singletonList(device("bell", SmartHome.Type.BELL, "on", NOW)), NOW));
        SmartHome.Device open = device("Garage", SmartHome.Type.DOOR, "on", NOW);
        check(rules.update(Collections.singletonList(open), NOW), "ALERT:Garage opened");
        check(rules.update(Collections.singletonList(open), NOW + SmartHome.OPEN_WARNING - 1));
        check(rules.update(Collections.singletonList(open), NOW + SmartHome.OPEN_WARNING), "OPEN:Garage open · 10 min");
        check(rules.update(Collections.singletonList(open), NOW + SmartHome.OPEN_WARNING + 120_000), "OPEN:Garage open · 12 min");
        check(rules.update(Collections.singletonList(device("Garage", SmartHome.Type.DOOR, "off", NOW)), NOW));
        check(rules.update(Collections.singletonList(device("Washer", SmartHome.Type.APPLIANCE, "idle", NOW)), NOW),
                "ALERT:Washer finished");
        SmartHome.Device alarm = device("Alarm", SmartHome.Type.ALARM, "triggered", NOW);
        check(rules.update(Collections.singletonList(alarm), NOW), "TRIGGERED:Alarm triggered", "ALERT:Alarm triggered");
        check(rules.update(Collections.singletonList(alarm), NOW), "TRIGGERED:Alarm triggered");
        check(rules.update(Collections.singletonList(device("Alarm", SmartHome.Type.ALARM, "disarmed", NOW)), NOW),
                "ALERT:Alarm disarmed");
        check(rules.update(Collections.singletonList(device("Room", SmartHome.Type.TEMPERATURE, "20.8", NOW)), NOW),
                "TEMPERATURE:21°");
        check(rules.update(Collections.singletonList(device("Room", SmartHome.Type.TEMPERATURE, "unavailable", NOW)), NOW));
    }

    private static void demo() {
        SmartHome.Demo demo = new SmartHome.Demo();
        String[][] expected = {{"DOORBELL:Someone's at the door"}, {"ALERT:Front door unlocked"},
                {"ALERT:Front door locked"}, {"ALERT:Washing machine finished"}, {"OPEN:Garage open · 10 min"},
                {"TEMPERATURE:21°"}, {"TEMPERATURE:21°", "ALERT:Alarm armed"},
                {"TEMPERATURE:21°", "CAMERA:Person at Front Door"}, {"DOORBELL:Someone's at the door"}};
        for (int i = 0; i < expected.length; i++) {
            long now = NOW + i * SmartHome.DEMO_INTERVAL;
            check(demo.next(now), expected[i]);
        }
    }

    private static void cameraMatch() {
        SmartHome.Device motion = new SmartHome.Device("binary_sensor.front_door_person",
                "Front Door Motion", SmartHome.Type.MOTION, "on", NOW);
        List<SmartHome.Device> cameras = Arrays.asList(
                new SmartHome.Device("camera.garage", "Garage Camera", SmartHome.Type.CAMERA, "idle", NOW),
                new SmartHome.Device("camera.front_yard", "Front Yard", SmartHome.Type.CAMERA, "idle", NOW),
                new SmartHome.Device("camera.front_door", "Front Door", SmartHome.Type.CAMERA, "idle", NOW));
        equal("camera.front_door", SmartHome.matchCamera(motion, cameras));
        equal("", SmartHome.matchCamera(motion, cameras.subList(0, 1)));
    }

    private static void applianceDuration() {
        SmartHome rules = new SmartHome();
        SmartHome.Device start = device("Washer", SmartHome.Type.APPLIANCE, "running", NOW);
        rules.update(Collections.singletonList(start), NOW);
        rules.update(Collections.singletonList(device("Washer", SmartHome.Type.APPLIANCE, "in_progress", NOW + 60_000)), NOW);
        long finished = NOW + 92 * 60_000;
        SmartHome.Device done = device("Washer", SmartHome.Type.APPLIANCE, "done", finished);
        equal("Cycle took 1 h 32 min", rules.update(Collections.singletonList(done), finished).get(0).subtitle);

        SmartHome.Device unknownStart = device("Dryer", SmartHome.Type.APPLIANCE, "running", 0);
        rules.update(Collections.singletonList(unknownStart), NOW);
        SmartHome.Device dryer = new SmartHome.Device("Dryer", "Dryer", SmartHome.Type.APPLIANCE,
                "done", finished, "Laundry", "");
        equal("Laundry", rules.update(Collections.singletonList(dryer), finished).get(0).subtitle);
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static SmartHome.Device device(String name, SmartHome.Type type, String state, long changedAt) {
        return new SmartHome.Device(name, name, type, state, changedAt);
    }

    private static void check(List<SmartHome.Item> items, String... expected) {
        java.util.List<String> labels = new java.util.ArrayList<>();
        for (SmartHome.Item item : items) labels.add(item.display + ":" + item.title);
        if (!labels.equals(Arrays.asList(expected)))
            throw new AssertionError("Expected " + Arrays.toString(expected) + ", got " + labels);
    }
}
