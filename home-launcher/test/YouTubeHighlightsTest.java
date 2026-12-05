package com.homeswitch.launcher;

public final class YouTubeHighlightsTest {
    public static void main(String[] args) {
        String sample = "{\"markersMap\":[{\"key\":\"HEATSEEKER\",\"value\":{\"heatMarkers\":["
                + "{\"heatMarkerRenderer\":{\"timeRangeStartMillis\":10000,\"heatMarkerIntensityScoreNormalized\":0.3}},"
                + "{\"startMillis\":62000,\"intensityScoreNormalized\":0.96},"
                + "{\"startMillis\":88000,\"intensityScoreNormalized\":0.45}]}}]}";
        check(62_000, YouTubeHighlights.peak(sample));
        check(62_000, YouTubeHighlights.watchPagePeak("<script>var ytInitialData = " + sample + ";</script>"));
        check(-1, YouTubeHighlights.peak("{\"heatMarkers\":[{\"startMillis\":123}]}"));
        check(-1, YouTubeHighlights.watchPagePeak("var ytInitialData = {\"heatMarkers\":["));
        check(18_000, YouTubeHighlights.start(-1, 120_000));
        check(0, YouTubeHighlights.start(-1, 0));
        check(3_000, YouTubeHighlights.start(-1, 20_000));
        System.out.println("YouTubeHighlightsTest OK");
    }

    private static void check(long expected, long actual) {
        if (expected != actual) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
