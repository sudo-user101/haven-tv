package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

public final class HistoryPrivacyQueueTest {
    public static void main(String[] args) {
        exportLine();
        deleteScope();
        resolvesById();
        System.out.println("History privacy and queue tests passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void exportLine() {
        String title = "A \"title\"\nwith a backslash \\";
        String line = HistoryExport.playbackLine(0L, 2500L, "Viewer", "Guest Mode", title, "Creator",
                "Drama", "movie", "Plex", "partial", 1250L, 10_000L, "exit", "https://example.test/video");
        check(!line.contains("\n"), "Each record occupies one line");
        Map<?, ?> row = (Map<?, ?>) new JsonValue(line, 0).value(0);
        check(row.size() == 18, "All playback fields are present");
        for (String field : Arrays.asList("strategy", "reason_type", "related_id", "related_title"))
            check(row.containsKey(field) && row.get(field) == null, "Unranked playback exports null " + field);
        check(Objects.equals(row.get("title"), title), "Title escaping round trips");
        check(Objects.equals(row.get("started"), "1970-01-01T00:00:00Z"), "Start time is UTC ISO 8601");
        check(Objects.equals(row.get("ended"), "1970-01-01T00:00:02.500Z"), "End time keeps milliseconds");
        check(Objects.equals(row.get("profile"), "Viewer") && Objects.equals(row.get("mode"), "Guest Mode"),
                "Display names are exported");
        check(Objects.equals(row.get("tile"), "Plex"), "Tile stores app label");
        check(Objects.equals(row.get("played_seconds"), 1.25) && Objects.equals(row.get("duration_seconds"), 10.0),
                "Elapsed time converts to numeric seconds");
        check(Objects.equals(row.get("end_reason"), "exit"), "End reason is present");
        check(Objects.equals(row.get("url"), "https://example.test/video"), "URL is present");
        String ranked = HistoryExport.playbackLine(2500L, null, "p", "m", "Song", null, null, "song",
                "Music", null, null, null, null, null, null, null, null, null, 1000L);
        Map<?, ?> recommendation = (Map<?, ?>) new JsonValue(ranked, 0).value(0);
        check(Objects.equals(recommendation.get("recommended_at"), "1970-01-01T00:00:01Z"),
                "A ranked song preserves its recommendation time separately from playback");
        line = HistoryExport.playbackLine(0L, null, "Viewer", "Just Me", null, null, null, null,
                null, null, null, null, null, null);
        row = (Map<?, ?>) new JsonValue(line, 0).value(0);
        check(row.containsKey("ended") && row.get("ended") == null && row.get("played_seconds") == null,
                "An unsettled attempt keeps unknown values as JSON null");
    }

    private static void deleteScope() {
        HistoryScope mode = new HistoryScope("p1", ViewingModes.DEFAULT);
        check(mode.matchesRanking("p1") && !mode.matchesRanking("p1:guest"), "Default rotation/affinity key");
        check(mode.matchesFinder("p1:just_me:local") && !mode.matchesFinder("p1:guest:local"), "Mode finder isolation");
        check(mode.where().equals("profile=? AND mode=?")
                && Arrays.equals(mode.args(), new String[]{"p1", "just_me"}), "Mode SQL selection");

        HistoryScope profile = new HistoryScope("p1", null);
        check(profile.matchesRanking("p1") && profile.matchesRanking("p1:old_mode")
                && !profile.matchesRanking("p10:guest"), "Profile includes legacy modes and isolates similarly named profiles");
        check(profile.matchesFinder("p1:guest:local") && !profile.matchesFinder("p10:guest:local"), "Profile finder isolation");
        check(profile.where().equals("profile=?") && Arrays.equals(profile.args(), new String[]{"p1"}), "Profile SQL selection");

        HistoryScope everything = new HistoryScope(null, null);
        check(everything.where() == null && everything.args() == null, "All rows selected");
        check(everything.matchesRanking("p99:old_mode") && everything.matchesFinder("p99:old_mode:local"),
                "Caches for deleted profiles are included");
    }

    private static void resolvesById() {
        Function<String[], String> id = new Function<String[], String>() {
            @Override public String apply(String[] item) { return item[0]; }
        };
        String[] original = {"video-1", "original"}, replacement = {"video-1", "updated"}, other = {"video-2"};
        FullNextPlan<String[]> plan = new FullNextPlan<>("p1", "guest", "tile", 4, "video-1", original);
        check(plan.matches("p1", "guest", "tile"), "Original scope is valid");
        check(!plan.matches("p2", "guest", "tile") && !plan.matches("p1", "wife", "tile")
                && !plan.matches("p1", "guest", "other"), "Plans do not cross scopes or tiles");
        check(plan.indexIn(Arrays.asList(original, other), id) == 0, "Original ID resolves");
        int index = plan.indexIn(Arrays.asList(other, replacement), id);
        check(index == 1, "Replacement at a different index resolves");
        FullNextPlan<String[]> resolved = plan.resolved(5, replacement);
        check(resolved.generation == 5 && resolved.item == replacement && resolved.id.equals(plan.id),
                "Resolution rebinds the ID to the refreshed pool and object");
        check(plan.indexIn(java.util.Collections.singletonList(other), id) == -1, "Missing ID triggers fallback");
    }
}
