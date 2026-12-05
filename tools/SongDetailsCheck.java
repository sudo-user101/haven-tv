package com.homeswitch.launcher;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

final class SongDetailsCheck {
    public static void main(String[] args) throws IOException {
        int count = 0, matched = 0;
        SongDetailsSources.Http http = new SongDetailsSources.Http() {
            private long lastBrainz;

            @Override public String get(String url) throws IOException {
                boolean brainz = url.startsWith(SongDetailsSources.MUSICBRAINZ);
                if (brainz) {
                    long wait = 1_000_000_000L - (System.nanoTime() - lastBrainz);
                    if (lastBrainz != 0 && wait > 0) {
                        try { Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L)); }
                        catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException(e);
                        }
                    }
                }
                HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(8_000);
                connection.setReadTimeout(15_000);
                if (brainz) connection.setRequestProperty("User-Agent", SongDetailsSources.USER_AGENT);
                try {
                    try (BufferedReader response = new BufferedReader(new InputStreamReader(
                            connection.getInputStream(), StandardCharsets.UTF_8))) {
                        StringBuilder result = new StringBuilder();
                        String line;
                        while ((line = response.readLine()) != null) result.append(line).append('\n');
                        return result.toString();
                    }
                } finally {
                    connection.disconnect();
                    if (brainz) lastBrainz = System.nanoTime();
                }
            }
        };
        BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String row;
        while ((row = input.readLine()) != null) {
            String[] song = row.split("\t", 2);
            SongDetailsSources.Result result = new SongDetailsSources.Result(song[0], song[1], http);
            System.out.println(SongDetails.heading(song[0], song[1], false));
            String summary = show(result.details);
            System.out.println("  Merged: " + summary);
            if (!summary.equals("(no confirmed fields)")) matched++;
            count++;
            for (SongDetails.Source source : SongDetails.Source.values()) {
                SongDetails details = result.evidence.get(source);
                String error = result.failures.get(source);
                System.out.println("  " + source + ": " + (details == null ? "(no match)" : show(details))
                        + (error == null ? "" : " [" + error + "]"));
            }
        }
        System.out.println(matched + "/" + count + " songs with confirmed fields");
        if (matched == 0) System.exit(1);
    }

    private static String show(SongDetails details) {
        return (details.releaseType == SongDetails.ReleaseType.UNKNOWN && details.releaseTitle == null
                && details.label == null && details.year == 0 && details.genre == null)
                ? "(no confirmed fields)"
                : details.releaseType + " | release=" + value(details.releaseTitle) + " | label=" + value(details.label)
                + " | year=" + (details.year == 0 ? "—" : details.year) + " | genre=" + value(details.genre);
    }

    private static String value(String value) { return value == null ? "—" : value; }
}
