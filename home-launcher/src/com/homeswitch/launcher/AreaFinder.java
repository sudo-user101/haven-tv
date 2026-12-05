package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Finds local creators for an interest (e.g. restaurant reviews around Gauteng) from one YouTube search
 * at a time: keeps videos whose title is on-topic, skips Shorts and tiny uploads, and follows a creator
 * once they've turned up with {@link #FOLLOW_AFTER} good videos. Android-free so it can be unit-tested.
 */
final class AreaFinder {
    static final int MAX_VIDEOS = 150, MAX_CREATORS = 40, FOLLOW_AFTER = 2;
    static final long MIN_VIEWS = 1_000;
    private static final int MIN_SECONDS = 90;
    static final class Video {
        final String id, title, channelId, channel;
        final long views;
        final int duration;
        final boolean verified, artist, ageRestricted, explicitLyrics;
        Video(String id, String title, String channelId, String channel, long views) {
            this(id, title, channelId, channel, views, 0);
        }
        Video(String id, String title, String channelId, String channel, long views, int duration) {
            this(id, title, channelId, channel, views, duration, false, false);
        }
        Video(String id, String title, String channelId, String channel, long views, int duration,
              boolean verified, boolean artist) {
            this(id, title, channelId, channel, views, duration, verified, artist, false);
        }

        Video(String id, String title, String channelId, String channel, long views, int duration,
              boolean verified, boolean artist, boolean ageRestricted) {
            this(id, title, channelId, channel, views, duration, verified, artist, ageRestricted, false);
        }

        Video(String id, String title, String channelId, String channel, long views, int duration,
              boolean verified, boolean artist, boolean ageRestricted, boolean explicitLyrics) {
            this.explicitLyrics = explicitLyrics;
            this.ageRestricted = ageRestricted;
            this.duration = duration;
            this.verified = verified;
            this.artist = artist;
            this.id = id;
            this.title = title;
            this.channelId = channelId;
            this.channel = channel;
            this.views = views;
        }
    }

    private int query;
    private final Map<String, Video> videos = new LinkedHashMap<>();       // oldest first
    private final Map<String, String> names = new LinkedHashMap<>();       // channelId -> name
    private final Map<String, Integer> hits = new LinkedHashMap<>();       // channelId -> good videos seen

    /** The next query to run, rotating through the list so each search is different. */
    String nextQuery(String[] queries) {
        if (queries.length == 0) return null;
        String q = queries[Math.floorMod(query, queries.length)];
        query = Math.floorMod(query + 1, queries.length);
        return q;
    }

    /** Adds the on-topic videos from one search; returns the ones not seen before. */
    List<Video> add(List<Video> found, String[] words) {
        List<Video> fresh = new ArrayList<>();
        for (Video v : found) {
            if (!onTopic(v.title, words) || v.views < MIN_VIEWS) continue;
            if (videos.containsKey(v.id)) continue;
            videos.put(v.id, v);
            fresh.add(v);
            if (!v.channelId.isEmpty()) {
                names.put(v.channelId, v.channel);
                Integer n = hits.get(v.channelId);
                hits.put(v.channelId, n == null ? 1 : n + 1);
            }
        }
        while (videos.size() > MAX_VIDEOS) videos.remove(videos.keySet().iterator().next());
        while (hits.size() > MAX_CREATORS * 3) {
            String oldest = hits.keySet().iterator().next();
            hits.remove(oldest);
            names.remove(oldest);
        }
        return fresh;
    }

    /** Newest first. */
    List<Video> videos() {
        List<Video> out = new ArrayList<>(videos.values());
        java.util.Collections.reverse(out);
        return out;
    }

    /** Creators seen with at least FOLLOW_AFTER good videos: {channelId, name}. */
    String[][] creators() {
        List<String[]> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : hits.entrySet())
            if (e.getValue() >= FOLLOW_AFTER && out.size() < MAX_CREATORS) out.add(new String[]{e.getKey(), names.get(e.getKey())});
        return out.toArray(new String[0][]);
    }

    static boolean onTopic(String title, String[] words) {
        String low = " " + title.toLowerCase(Locale.ROOT) + " ";
        if (low.contains("#shorts") || low.contains(" shorts ")) return false;
        for (String w : words) if (low.contains(w.toLowerCase(Locale.ROOT))) return true;
        return false;
    }

    // ---- search page -------------------------------------------------------------------------

    static List<Video> parse(String page) {
        return parse(page, MIN_SECONDS);
    }

    static List<Video> parse(String page, int minSeconds) {
        List<Video> out = new ArrayList<>();
        Object root = ChannelSearch.initialData(page);
        if (root == null) throw new IllegalArgumentException("Missing search data");
        collect(root, out, minSeconds);
        return out;
    }

    private static void collect(Object value, List<Video> out, int minSeconds) {
        if (value instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) value;
            Object renderer = map.get("videoRenderer");
            if (renderer instanceof Map) {
                Video v = video((Map<?, ?>) renderer, minSeconds);
                if (v != null) out.add(v);
                return;
            }
            for (Object child : map.values()) collect(child, out, minSeconds);
        } else if (value instanceof List) {
            for (Object child : (List<?>) value) collect(child, out, minSeconds);
        }
    }

    private static Video video(Map<?, ?> r, int minSeconds) {
        String id = string(r.get("videoId")), title = text(r.get("title"));
        if (!id.matches("[\\w-]{11}") || title.isEmpty()) return null;
        int duration = seconds(text(r.get("lengthText")));
        if (duration == 0 && r.get("thumbnailOverlays") instanceof List)
            for (Object entry : (List<?>) r.get("thumbnailOverlays")) {
                if (!(entry instanceof Map)) continue;
                Object overlay = ((Map<?, ?>) entry).get("thumbnailOverlayTimeStatusRenderer");
                if (overlay instanceof Map) duration = Math.max(duration, seconds(text(((Map<?, ?>) overlay).get("text"))));
            }
        if (duration < minSeconds) return null;      // Shorts and live have no length
        String channelId = "", channel = text(r.get("ownerText"));
        Object owner = r.get("ownerText");
        if (owner instanceof Map && ((Map<?, ?>) owner).get("runs") instanceof List) {
            for (Object run : (List<?>) ((Map<?, ?>) owner).get("runs")) {
                Object nav = run instanceof Map ? ((Map<?, ?>) run).get("navigationEndpoint") : null;
                Object browse = nav instanceof Map ? ((Map<?, ?>) nav).get("browseEndpoint") : null;
                if (browse instanceof Map) channelId = string(((Map<?, ?>) browse).get("browseId"));
            }
        }
        if (!channelId.startsWith("UC")) channelId = "";
        Object badges = r.get("ownerBadges");
        boolean restricted = String.valueOf(r.get("badges")).toLowerCase(Locale.ROOT).contains("age-restricted")
                || String.valueOf(r.get("badges")).contains("AGE_RESTRICTED");
        return new Video(id, title, channelId, channel, views(text(r.get("viewCountText"))), duration,
                ChannelSearch.verified(badges, false), ChannelSearch.verified(badges, true), restricted,
                explicitLyricsBadge(r.get("badges")));
    }

    static boolean explicitLyricsBadge(Object badges) {
        if (!(badges instanceof List)) return false;
        for (Object badge : (List<?>) badges) {
            if (!(badge instanceof Map)) continue;
            Object renderer = ((Map<?, ?>) badge).get("metadataBadgeRenderer");
            if (!(renderer instanceof Map)) continue;
            Map<?, ?> details = (Map<?, ?>) renderer;
            if ("explicit lyrics".equalsIgnoreCase(string(details.get("label")))
                    || "explicit".equalsIgnoreCase(string(details.get("label")))) return true;
        }
        return false;
    }

    static int seconds(String length) {
        if (length.isEmpty()) return 0;
        int total = 0;
        for (String part : length.trim().split(":")) {
            try { total = total * 60 + Integer.parseInt(part.trim()); } catch (NumberFormatException e) { return 0; }
        }
        return total;
    }

    static long views(String text) {
        String digits = text.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return 0;
        try { return Long.parseLong(digits); } catch (NumberFormatException e) { return 0; }
    }

    private static String text(Object value) {
        if (!(value instanceof Map)) return "";
        Map<?, ?> map = (Map<?, ?>) value;
        if (map.containsKey("simpleText")) return string(map.get("simpleText"));
        StringBuilder out = new StringBuilder();
        Object runs = map.get("runs");
        if (runs instanceof List) for (Object run : (List<?>) runs)
            if (run instanceof Map) out.append(string(((Map<?, ?>) run).get("text")));
        return out.toString();
    }

    private static String string(Object value) { return value instanceof String ? (String) value : ""; }

    // ---- storage: plain lines, so tests run on the JDK -----------------------------------------

    String save() {
        StringBuilder out = new StringBuilder("q\t").append(query).append('\n');
        for (Video v : videos.values())
            out.append("v\t").append(v.id).append('\t').append(clean(v.title)).append('\t').append(v.channelId)
                    .append('\t').append(clean(v.channel)).append('\t').append(v.views).append('\t').append(v.duration)
                    .append('\t').append(v.verified).append('\t').append(v.artist).append('\t').append(v.ageRestricted)
                    .append('\n');
        for (Map.Entry<String, Integer> e : hits.entrySet())
            out.append("c\t").append(e.getKey()).append('\t').append(clean(names.get(e.getKey()))).append('\t')
                    .append(e.getValue()).append('\n');
        return out.toString();
    }

    static AreaFinder load(String text) {
        AreaFinder f = new AreaFinder();
        if (text == null) return f;
        for (String line : text.split("\n")) {
            String[] p = line.split("\t", -1);
            try {
                if (p[0].equals("q")) f.query = Integer.parseInt(p[1]);
                else if (p[0].equals("v") && p.length >= 6) {
                    Video video = p.length < 10 ? new Video(p[1], p[2], p[3], p[4], Long.parseLong(p[5]))
                            : new Video(p[1], p[2], p[3], p[4], Long.parseLong(p[5]), Integer.parseInt(p[6]),
                                    Boolean.parseBoolean(p[7]), Boolean.parseBoolean(p[8]), Boolean.parseBoolean(p[9]));
                    f.videos.put(video.id, video);
                }
                else if (p[0].equals("c") && p.length >= 4) { f.names.put(p[1], p[2]); f.hits.put(p[1], Integer.parseInt(p[3])); }
            } catch (RuntimeException ignored) { /* a damaged line just drops that entry */ }
        }
        return f;
    }

    private static String clean(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' '); }
}
