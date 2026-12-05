package com.homeswitch.launcher;

import java.time.Instant;

final class HistoryExport {
    static String playbackLine(Long started, Long ended, String profile, String mode, String title,
                               String creator, String genre, String kind, String tile, String completion,
                               Long playedMs, Long durationMs, String reason, String url) {
        return playbackLine(started, ended, profile, mode, title, creator, genre, kind, tile, completion,
                playedMs, durationMs, reason, url, null, null, null, null);
    }

    static String playbackLine(Long started, Long ended, String profile, String mode, String title,
                               String creator, String genre, String kind, String tile, String completion,
                               Long playedMs, Long durationMs, String reason, String url,
                               String strategy, String reasonType, String relatedId, String relatedTitle) {
        return playbackLine(started, ended, profile, mode, title, creator, genre, kind, tile, completion, playedMs,
                durationMs, reason, url, strategy, reasonType, relatedId, relatedTitle, null);
    }

    static String playbackLine(Long started, Long ended, String profile, String mode, String title,
                               String creator, String genre, String kind, String tile, String completion,
                               Long playedMs, Long durationMs, String reason, String url, String strategy,
                               String reasonType, String relatedId, String relatedTitle, Long recommendedAt) {
        String line = object("started", time(started), "ended", time(ended), "profile", profile, "mode", mode,
                "title", title, "creator", creator, "genre", genre, "kind", kind, "tile", tile,
                "completion", completion, "played_seconds", seconds(playedMs),
                "duration_seconds", seconds(durationMs), "end_reason", reason, "url", url,
                "strategy", strategy, "reason_type", reasonType, "related_id", relatedId, "related_title", relatedTitle);
        return recommendedAt == null ? line : line.substring(0, line.length() - 1)
                + ",\"recommended_at\":\"" + time(recommendedAt) + "\"}";
    }

    static String time(Long epochMs) {
        return epochMs == null ? null : Instant.ofEpochMilli(epochMs).toString();
    }

    private static Double seconds(Long ms) {
        return ms == null ? null : ms / 1000.0;
    }

    static String object(Object... fields) {
        StringBuilder json = new StringBuilder("{");
        for (int i = 0; i < fields.length; i += 2) {
            if (i > 0) json.append(',');
            Watchlist.quote(json, (String) fields[i]);
            json.append(':');
            Object value = fields[i + 1];
            if (value instanceof Number) json.append(value);
            else Watchlist.quote(json, (String) value);
        }
        return json.append('}').toString();
    }
}
