package com.homeswitch.launcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class MixesCheck {
    private static final String YOUTUBE = "https://www.youtube.com";
    private static final String[][] QUERIES = {
        {"chill R&B mix Brent Faiyaz SZA", "R&B"}, {"amapiano mix", "Amapiano"},
        {"SA gospel mix", "South African Gospel"}, {"Brent Faiyaz & SZA mix", "R&B"},
        {"R&B hip hop throwback mix", "Hip-Hop"}
    };

    public static void main(String[] args) throws IOException {
        CookieHandler.setDefault(new CookieManager(null, CookiePolicy.ACCEPT_ALL));
        List<String[]> favourites = Arrays.asList(
                new String[]{"", "Brent Faiyaz", "R&B"}, new String[]{"", "SZA", "R&B"},
                new String[]{"", "PARTYNEXTDOOR", "R&B"});
        MixRules.Taste taste = new MixRules.Taste(Arrays.asList("R&B", "Hip-Hop", "Amapiano", "South African Gospel"),
                favourites);
        MixTracklist.Artists known = new MixTracklist.Artists();
        for (String[] artist : favourites) known.add(artist[1]);
        byte[] catalogue = Files.readAllBytes(Paths.get(args[0]));
        Map<?, ?> root = (Map<?, ?>) new JsonValue(new String(catalogue, StandardCharsets.UTF_8), 0).value(0);
        for (Object genre : (List<?>) root.get("music_genres")) {
            for (Object channel : (List<?>) ((Map<?, ?>) genre).get("channels"))
                known.add((String) ((Map<?, ?>) channel).get("name"));
        }

        Map<String, Long> subscribers = new HashMap<>();
        Map<String, MixTracklist> lists = new HashMap<>();
        int total = 0;
        boolean failed = false;
        for (String[] query : QUERIES) {
            System.out.println("\n" + query[0]);
            List<AreaFinder.Video> results;
            try {
                results = AreaFinder.parse(fetch("/results?search_query=" + URLEncoder.encode(query[0], "UTF-8")));
            } catch (IOException | IllegalArgumentException e) {
                System.err.println("  Search unavailable: " + e.getMessage());
                failed = true;
                continue;
            }
            MixYouTube.addTopics(known, results);
            Set<String> seen = new HashSet<>();
            int accepted = 0, checked = 0;
            for (AreaFinder.Video video : results) {
                if (accepted >= MusicDiscovery.BATCH_SIZE || checked >= MusicDiscovery.BATCH_SIZE * 2) break;
                if (!MixRules.candidate(video) || !seen.add(video.id)) continue;
                checked++;
                try {
                    boolean verified = MixRules.trusted(video, 0);
                    long count = 0;
                    if (!verified) {
                        if (!subscribers.containsKey(video.channelId)) {
                            long value = MixYouTube.subscribers(fetch("/channel/" + video.channelId), video.channelId);
                            if (value >= 0) subscribers.put(video.channelId, value);
                        }
                        count = subscribers.getOrDefault(video.channelId, 0L);
                    }
                    if (!MixRules.trusted(video, count)) continue;
                    MixTracklist list = lists.get(video.id);
                    if (list == null) list = MixYouTube.tracklist(fetch("/watch?v=" + video.id), video, known);
                    if (list == null) {
                        System.err.println("  Watch metadata unavailable for " + video.id);
                        continue;
                    }
                    list = list.withArtists(known);
                    lists.put(video.id, list);
                    String genre = taste.match(video.title, list.tracks, query[1]);
                    if (genre == null) continue;
                    accepted++;
                    print(video, genre, verified ? "verified" : count + " subscribers", list);
                } catch (IOException | IllegalArgumentException e) {
                    System.err.println("  Metadata unavailable for " + video.id + ": " + e.getMessage());
                }
            }
            total += accepted;
            System.out.println("  Accepted " + accepted + " of " + checked + " candidates.");
        }
        if (failed || total == 0) System.exit(1);
    }

    private static void print(AreaFinder.Video video, String genre, String trust, MixTracklist list) {
        System.out.printf(Locale.ROOT, "  %s · %s (%s) · %s · %s · %d tracks, confidence %.1f%n",
                video.id, video.title, video.channel, trust, genre, list.tracks.size(), list.confidence);
        for (MixTracklist.Track track : list.tracks) {
            long seconds = track.startMs / 1000;
            System.out.printf(Locale.ROOT, "    %d:%02d:%02d  %s — %s (%.1f)%n",
                    seconds / 3600, seconds / 60 % 60, seconds % 60,
                    track.artist == null ? "[unknown artist]" : track.artist, track.title, track.confidence);
        }
    }

    static String fetch(String path) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(YOUTUBE + path).openConnection();
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(12_000);
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Safari/537.36");
        connection.setRequestProperty("Accept-Language", "en");
        connection.setRequestProperty("Cookie", "SOCS=CAI; CONSENT=YES+1");
        try (InputStream in = connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (out.size() + count > 4 * 1024 * 1024) throw new IOException("Page exceeds 4 MiB");
                out.write(buffer, 0, count);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            connection.disconnect();
        }
    }
}
