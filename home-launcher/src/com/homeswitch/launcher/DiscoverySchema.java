package com.homeswitch.launcher;

final class DiscoverySchema {
    static final int VERSION = 5;
    static final String COLUMNS = "strategy, reason_type, related_id, related_title";
    static final String DEFINITION = "strategy TEXT, reason_type TEXT, related_id TEXT, related_title TEXT";

    static String[] upgrade(int oldVersion, int newVersion) {
        if (oldVersion >= VERSION || newVersion < VERSION) return new String[0];
        String[] columns = DEFINITION.split(", ");
        for (int i = 0; i < columns.length; i++) columns[i] = "ALTER TABLE playback ADD COLUMN " + columns[i];
        return columns;
    }
}
