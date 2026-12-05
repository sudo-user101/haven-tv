package com.homeswitch.launcher;

final class ListeningSchema {
    static final int VERSION = 8;
    static final int RECORDING_VERSION = 7;
    static final String ADD_RECOMMENDED_AT = "ALTER TABLE playback ADD COLUMN recommended_at INTEGER";
    static final String[] UPGRADE = {
            "ALTER TABLE playback ADD COLUMN recording_key TEXT",
            "ALTER TABLE playback ADD COLUMN music_part TEXT",
            "ALTER TABLE feedback_event ADD COLUMN recording_key TEXT"
    };
    static final String[] INDEXES = {
            "CREATE INDEX playback_listening ON playback(profile, mode, recording_key, started) WHERE kind='song'",
            "CREATE INDEX feedback_listening ON feedback_event(profile, mode, recording_key, ts) WHERE value=1"
    };
    static final String PLAYS = "SELECT recording_key, content_id, title, creator, started, played_ms,"
            + " duration_ms, completion, end_reason, music_part FROM playback WHERE profile=? AND mode=?"
            + " AND kind='song' AND ended IS NOT NULL AND recording_key IS ? AND started>=?";
}
