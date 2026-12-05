package com.homeswitch.launcher;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class YouTubeTileCheck {
    public static void main(String[] args) {
        Path assets = Paths.get(args[0]);
        String kind = args[1], subject = args[2];
        Set<String> studios = new HashSet<>();
        for (int i = 4; i < args.length; i++) studios.add(YouTubeTileRules.normalize(args[i]));
        try {
            if (!"artist".equals(kind)) {
                boolean savedOrLiked = Boolean.parseBoolean(args[3]);
                Set<String> filmChannels = filmChannels(assets.resolve("providers.json"));
                System.out.println("Film/TV · " + subject + (savedOrLiked ? " (simulated watchlist or like)" : " (unlisted)"));
                int count = 0;
                for (AreaFinder.Video video : search(subject + " behind the scenes making of featurette")) {
                    boolean official = filmChannels.contains(video.channelId)
                            || video.verified && !video.artist && studios.contains(YouTubeTileRules.normalize(video.channel));
                    if (YouTubeTileRules.filmExtra(video.title, video.duration, subject, savedOrLiked, official)) {
                        print(video, YouTubeTileRules.Extra.FILM, subject);
                        count++;
                    }
                }
                System.out.println("Film/TV matches: " + count);
            }
            if (!"film".equals(kind)) artist(assets.resolve("youtube_tile_channels.json"), subject);
        } catch (IOException | IllegalArgumentException error) {
            System.err.println("Live YouTube lookup unavailable: " + error.getMessage());
            System.exit(1);
        }
    }

    private static void artist(Path registry, String subject) throws IOException {
        List<?> outlets = (List<?>) read(registry);
        Map<String, String> resolved = new HashMap<>();
        Set<String> seen = new HashSet<>();
        System.out.println("Artist · " + subject + " (simulated favourite or related artist)");
        int count = 0;
        for (String suffix : Arrays.asList(" music video behind the scenes", " album official trailer",
                " awards speech performance", " interview documentary clip")) {
            for (AreaFinder.Video video : search(subject + suffix)) {
                if (!video.verified || seen.contains(video.id)) continue;
                boolean artist = video.artist && ChannelSearch.nameMatch(subject, video.channel) == 80;
                String role = "";
                for (Object entry : outlets) {
                    List<?> row = (List<?>) entry;
                    String handle = (String) row.get(1), channel = (String) row.get(2);
                    if (ChannelSearch.nameMatch(channel, video.channel) != 80) continue;
                    if (!resolved.containsKey(handle))
                        resolved.put(handle, ChannelSearch.officialPageId(MixesCheck.fetch("/" + handle), channel));
                    if (video.channelId.equals(resolved.get(handle))) role = (String) row.get(0);
                }
                boolean label = "label".equals(role) && YouTubeTileRules.mentions(video.title, subject);
                YouTubeTileRules.Extra extra = YouTubeTileRules.musicExtra(video.title, null, subject,
                        artist || label, artist || label);
                if (extra == null) extra = YouTubeTileRules.artistMoment(video.title, video.duration, subject,
                        video.verified, "award".equals(role), "interview".equals(role), artist || !role.isEmpty());
                if (extra != null && seen.add(video.id)) {
                    print(video, extra, subject);
                    count++;
                }
            }
        }
        System.out.println("Artist matches: " + count);
    }

    private static Object read(Path path) throws IOException {
        return new JsonValue(new String(Files.readAllBytes(path), StandardCharsets.UTF_8), 0).value(0);
    }

    private static List<AreaFinder.Video> search(String query) throws IOException {
        return AreaFinder.parse(MixesCheck.fetch("/results?search_query=" + URLEncoder.encode(query, "UTF-8")), 60);
    }

    private static Set<String> filmChannels(Path file) throws IOException {
        Set<String> ids = new HashSet<>();
        for (Object entry : (List<?>) ((Map<?, ?>) read(file)).get("providers")) {
            Map<?, ?> provider = (Map<?, ?>) entry;
            String kind = (String) provider.get("kind");
            List<?> confirmed = (List<?>) provider.get("watchlistChannels");
            for (Object row : (List<?>) provider.get("channels")) {
                Map<?, ?> channel = (Map<?, ?>) row;
                String name = (String) channel.get("name");
                if (("trailers".equals(kind) || "shows".equals(kind)) && !"Rotten Tomatoes Trailers".equals(name)
                        || "channel".equals(kind) && confirmed != null && confirmed.contains(name))
                    ids.add((String) channel.get("id"));
            }
        }
        return ids;
    }

    private static void print(AreaFinder.Video video, YouTubeTileRules.Extra extra, String subject) {
        System.out.printf("  %s | %ds | %s (%s) | %s | https://www.youtube.com/watch?v=%s%n",
                extra.label(subject), video.duration, video.channel, video.channelId, video.title, video.id);
    }
}
