package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

final class HistoryRetention {
    static final long MAX_AGE = 180 * ForYou.DAY;
    static final int KEEP = 20_000;
    static final String SCOPES = "SELECT DISTINCT profile, mode FROM playback";
    private static final String SCOPE = "profile=? AND mode=?";
    static final String PRUNE_SCOPE = SCOPE + " AND (" + olderThan()
            + " OR id IN (SELECT id FROM playback WHERE " + SCOPE + beyondNewest() + "))";

    static final class Row {
        final String id;
        final long started;

        Row(String id, long started) {
            this.id = id;
            this.started = started;
        }
    }

    static String olderThan() { return "started < ?"; }

    static String beyondNewest() { return " ORDER BY started DESC, id DESC LIMIT -1 OFFSET " + KEEP; }

    /** Reference selection for a single scope (older than 180 days OR beyond the newest 20,000), same tie-break as the database. */
    static List<String> expired(List<Row> rows, long now) {
        List<Row> newest = new ArrayList<>(rows);
        Collections.sort(newest, new Comparator<Row>() {
            @Override public int compare(Row a, Row b) {
                int byTime = Long.compare(b.started, a.started);
                return byTime != 0 ? byTime : b.id.compareTo(a.id);
            }
        });
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < newest.size(); i++) {
            Row row = newest.get(i);
            if (i >= KEEP || row.started < now - MAX_AGE) ids.add(row.id);
        }
        return ids;
    }
}
