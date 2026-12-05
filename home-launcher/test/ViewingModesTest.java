package com.homeswitch.launcher;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class ViewingModesTest {
    public static void main(String[] args) {
        ViewingModes defaults = ViewingModes.load(Collections.<String, Object>emptyMap());
        check(defaults.modes.size() == 3, "three default modes");
        check(defaults.active.id.equals(ViewingModes.DEFAULT), "Just Me is active initially");
        check(defaults.active.name.equals("Just Me"), "default display name");
        check(defaults.modes.get(1).id.equals(ViewingModes.COUPLE), "Couple Mode is available immediately");
        check(defaults.modes.get(2).name.equals("Guest Mode") && defaults.modes.get(2).color == 0xFF30B0C7, "teal Guest Mode");

        check(defaults.rename(ViewingModes.DEFAULT, "New name") == defaults, "Just Me cannot be renamed");
        check(defaults.rename("guest", "  ") == defaults, "blank names are ignored");
        check(defaults.select("unknown") == defaults, "invalid switches are ignored");

        String guest = defaults.modes.get(2).id;
        ViewingModes changed = defaults.select(guest).rename(guest, "  Family, friends & guests  ")
                .recolor(guest, 0xFF30D158).recolor(ViewingModes.DEFAULT, 0xFF5E5CE6);
        check(defaults.active.id.equals(ViewingModes.DEFAULT), "edits preserve the original profile state");

        Map<String, Object> saved = new HashMap<>(changed.save());
        ViewingModes restored = ViewingModes.load(saved);
        check(restored.active.id.equals(guest), "active mode survives reloading");
        check(restored.active.name.equals("Family, friends & guests"), "new name survives reloading");
        check(restored.active.color == 0xFF30D158, "new colour survives reloading");
        check(restored.find(ViewingModes.DEFAULT).color == 0xFF5E5CE6, "Just Me supports custom colours");
        check(restored.modes.get(2) == restored.active, "renaming preserves mode identity and order");
        check(ViewingModes.load(defaults.save()).find(guest).name.equals("Guest Mode"), "another profile keeps its defaults");

        saved.put("active", "missing");
        check(ViewingModes.load(saved).active.id.equals(ViewingModes.DEFAULT), "unknown stored mode falls back to Just Me");
        ViewingModes custom = defaults.add(" Family ", 0xFF0A84FF).add("Film night", 0xFF30D158);
        check(custom.modes.size() == 5, "custom modes append to the defaults");
        check(custom.modes.get(3).name.equals("Family"), "custom modes keep creation order");
        String customId = custom.modes.get(4).id;
        ViewingModes customRestored = ViewingModes.load(custom.select(customId).save());
        check(customRestored.active.id.equals(customId) && customRestored.active.name.equals("Film night"),
                "custom modes and selection survive reloading");
        Map<String, Object> legacy = new HashMap<>();
        legacy.put("wife.name", "Wife Mode");
        legacy.put("person_1.name", "Person 1");
        legacy.put("custom", "custom_couple");
        legacy.put("custom_couple.name", "Couple Mode");
        legacy.put("custom_couple.color", 0xFFBF5AF2);
        check(ViewingModes.load(legacy).modes.size() == 3, "unused legacy modes disappear and Couple is unique");
        legacy.put("wife.tastes", "{}");
        ViewingModes migrated = ViewingModes.load(legacy);
        check(migrated.find(ViewingModes.WIFE) != null, "configured legacy Wife Mode survives");
        check(ViewingModes.load(migrated.save()).find(ViewingModes.WIFE) != null, "legacy identity survives export");
        check(ViewingModes.load(migrated.select(ViewingModes.COUPLE).save()).active.id.equals(ViewingModes.COUPLE),
                "Couple Mode keeps selection across reloads");
        System.out.println("Viewing modes passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
