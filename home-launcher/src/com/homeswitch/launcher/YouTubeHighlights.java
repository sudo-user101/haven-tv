package com.homeswitch.launcher;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the watch page's heat markers without depending on renderer wrapper names. */
final class YouTubeHighlights {
    static final long LENGTH_MS = 50_000;
    static final long CACHE_MS = 7 * 86_400_000L;
    private static final Pattern MARKERS = Pattern.compile("\"heatMarkers\"\\s*:\\s*\\[");
    private static final Pattern OBJECT = Pattern.compile("\\{([^{}]{1,2048})\\}");
    private static final Pattern START = Pattern.compile("\"(?:startMillis|timeRangeStartMillis)\"\\s*:\\s*\"?(\\d+)\"?\\s*[,}]");
    private static final Pattern SCORE = Pattern.compile("\"(?:intensityScoreNormalized|heatMarkerIntensityScoreNormalized)\""
            + "\\s*:\\s*(0(?:\\.\\d+)?|1(?:\\.0+)?)\\s*[,}]");

    private YouTubeHighlights() {}

    static long peak(String json) {
        Matcher arrays = MARKERS.matcher(json);
        long peak = -1;
        double highest = -1;
        while (arrays.find()) {
            int end = closingBracket(json, arrays.end() - 1, '[', ']');
            if (end < 0) continue;
            Matcher objects = OBJECT.matcher(json).region(arrays.end(), end);
            while (objects.find()) {
                String marker = objects.group();
                Matcher start = START.matcher(marker);
                Matcher score = SCORE.matcher(marker);
                if (!start.find() || !score.find()) continue;
                try {
                    long ms = Long.parseLong(start.group(1));
                    double intensity = Double.parseDouble(score.group(1));
                    if (ms / 1000 <= Integer.MAX_VALUE && intensity > highest) {
                        highest = intensity;
                        peak = ms;
                    }
                } catch (NumberFormatException ignored) {}
            }
        }
        return peak;
    }

    static long watchPagePeak(String html) {
        int key = html.indexOf("ytInitialData");
        while (key >= 0) {
            int start = html.indexOf('{', key);
            if (start >= 0 && start - key < 80) {
                int end = closingBracket(html, start, '{', '}');
                if (end >= 0) return peak(html.substring(start, end + 1));
            }
            key = html.indexOf("ytInitialData", key + 13);
        }
        return -1;
    }

    static long start(long peak, long duration) {
        if (duration <= 0) return 0;
        long candidate = peak >= 0 ? peak : (long) (duration * .15);
        return Math.min(candidate, Math.max(0, duration - 1000));
    }

    private static int closingBracket(String text, int start, char open, char close) {
        int depth = 0;
        boolean quoted = false;
        for (int i = start; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted && ch == '\\') { i++; continue; }
            if (ch == '"') quoted = !quoted;
            if (quoted) continue;
            if (ch == open) depth++;
            if (ch == close && --depth == 0) return i;
        }
        return -1;
    }
}
