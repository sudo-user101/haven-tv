package com.homeswitch.launcher;

final class MixSchema {
    static final int VERSION = 4;

    static final String[] CREATE = {
        "CREATE TABLE mix (video_id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, channel TEXT NOT NULL,"
                + " duration_ms INTEGER NOT NULL, genre TEXT NOT NULL, band INTEGER NOT NULL,"
                + " confidence REAL NOT NULL, fetched INTEGER NOT NULL)",
        "CREATE TABLE mix_track (video_id TEXT NOT NULL, position INTEGER NOT NULL, start_ms INTEGER NOT NULL,"
                + " artist TEXT, title TEXT NOT NULL, recording_key TEXT, confidence REAL NOT NULL,"
                + " PRIMARY KEY(video_id, position), FOREIGN KEY(video_id) REFERENCES mix(video_id) ON DELETE CASCADE)",
        "CREATE INDEX mix_track_recording_key ON mix_track(recording_key)",
        "CREATE INDEX mix_track_artist ON mix_track(artist)"
    };

    static String[] upgrade(int oldVersion, int newVersion) {
        return oldVersion < VERSION && newVersion >= VERSION ? CREATE : new String[0];
    }

    static final String EXPIRE = "fetched <= ?";
    static final String OVER_MIX_CAP = "rowid IN (SELECT rowid FROM mix ORDER BY fetched DESC, rowid DESC"
            + " LIMIT -1 OFFSET " + MixRules.MAX_MIXES + ")";
    static final String TRACK_COUNTS = "SELECT m.rowid, m.fetched, COUNT(t.position) FROM mix m"
            + " LEFT JOIN mix_track t ON t.video_id=m.video_id GROUP BY m.rowid ORDER BY m.fetched DESC, m.rowid DESC";
    static final String OVER_TRACK_CAP = "fetched < ? OR (fetched = ? AND rowid <= ?)";
}
