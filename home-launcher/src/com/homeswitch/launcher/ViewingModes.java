package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A profile's mode choices and active mode. */
final class ViewingModes {
    static final String DEFAULT = "just_me", WIFE = "wife", COUPLE = "custom_couple";

    static final class Mode {
        final String id, name;
        final int color;

        Mode(String id, String name, int color) {
            this.id = id;
            this.name = name;
            this.color = color;
        }
    }

    private static final String ACTIVE = "active", CUSTOM = "custom";
    private static final List<Mode> DEFAULTS = Arrays.asList(
            new Mode(DEFAULT, "Just Me", 0xFF8E8E93),
            new Mode(COUPLE, "Couple Mode", 0xFFBF5AF2),
            new Mode("guest", "Guest Mode", 0xFF30B0C7));
    private static final List<Mode> LEGACY = Arrays.asList(
            new Mode(WIFE, "Wife Mode", 0xFFFF375F),
            new Mode("person_1", "Person 1", 0xFF5E5CE6));

    final List<Mode> modes;
    final Mode active;

    private ViewingModes(List<Mode> modes, String activeId) {
        this.modes = Collections.unmodifiableList(modes);
        Mode selected = find(activeId);
        active = selected == null ? modes.get(0) : selected;
    }

    static ViewingModes load(Map<String, ?> values) {
        List<Mode> modes = new ArrayList<>();
        for (Mode mode : DEFAULTS) {
            Object name = values.get(mode.id + ".name");
            Object color = values.get(mode.id + ".color");
            modes.add(new Mode(mode.id, !DEFAULT.equals(mode.id) && name instanceof String ? (String) name : mode.name,
                    color instanceof Integer ? (Integer) color : mode.color));
        }
        for (Mode legacy : LEGACY) {
            Object name = values.get(legacy.id + ".name");
            Object color = values.get(legacy.id + ".color");
            boolean saved = legacy.id.equals(values.get(ACTIVE))
                    || name instanceof String && !legacy.name.equals(name)
                    || color instanceof Integer && legacy.color != (Integer) color;
            for (String key : values.keySet()) {
                if (key.startsWith(legacy.id + ".") && !key.endsWith(".name") && !key.endsWith(".color"))
                    saved = true;
            }
            Object customModes = values.get(CUSTOM);
            if (customModes instanceof String && Arrays.asList(((String) customModes).split(",")).contains(legacy.id))
                saved = true;
            if (saved) modes.add(new Mode(legacy.id, name instanceof String ? (String) name : legacy.name,
                    color instanceof Integer ? (Integer) color : legacy.color));
        }
        Object custom = values.get(CUSTOM);
        if (custom instanceof String) {
            for (String id : ((String) custom).split(",")) {
                if (!id.startsWith("custom_") || COUPLE.equals(id)) continue;
                Object name = values.get(id + ".name");
                Object color = values.get(id + ".color");
                if (name instanceof String && !((String) name).trim().isEmpty() && color instanceof Integer)
                    modes.add(new Mode(id, (String) name, (Integer) color));
            }
        }
        Object active = values.get(ACTIVE);
        return new ViewingModes(modes, active instanceof String ? (String) active : DEFAULT);
    }

    Map<String, Object> save() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(ACTIVE, active.id);
        List<String> custom = new ArrayList<>();
        for (Mode mode : modes) {
            values.put(mode.id + ".name", mode.name);
            values.put(mode.id + ".color", mode.color);
            if (mode.id.startsWith("custom_") && !COUPLE.equals(mode.id)
                    || WIFE.equals(mode.id) || "person_1".equals(mode.id)) custom.add(mode.id);
        }
        if (!custom.isEmpty()) values.put(CUSTOM, String.join(",", custom));
        return values;
    }

    Mode find(String id) {
        for (Mode mode : modes) if (mode.id.equals(id)) return mode;
        return null;
    }

    ViewingModes select(String id) {
        return find(id) == null || active.id.equals(id) ? this : new ViewingModes(modes, id);
    }

    ViewingModes add(String name, int color) {
        if (name == null || name.trim().isEmpty()) return this;
        int number = 1;
        while (find("custom_" + number) != null) number++;
        List<Mode> updated = new ArrayList<>(modes);
        updated.add(new Mode("custom_" + number, name.trim(), color));
        return new ViewingModes(updated, active.id);
    }

    ViewingModes rename(String id, String name) {
        Mode mode = find(id);
        if (mode == null || DEFAULT.equals(id) || name == null) return this;
        String trimmed = name.trim();
        if (trimmed.isEmpty() || trimmed.equals(mode.name)) return this;
        return replace(mode, new Mode(id, trimmed, mode.color));
    }

    ViewingModes recolor(String id, int color) {
        Mode mode = find(id);
        return mode == null || mode.color == color ? this : replace(mode, new Mode(id, mode.name, color));
    }

    private ViewingModes replace(Mode mode, Mode replacement) {
        List<Mode> updated = new ArrayList<>(modes);
        updated.set(updated.indexOf(mode), replacement);
        return new ViewingModes(updated, active.id);
    }
}
