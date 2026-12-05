package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the watch metadata and channel header without fetching media. */
final class MixYouTube {
    private static final Pattern PLAYER = Pattern.compile(
            "(?:\\bytInitialPlayerResponse|window\\[\"ytInitialPlayerResponse\"\\])\\s*=\\s*(?=\\{)");

    static MixTracklist tracklist(String page, AreaFinder.Video video, MixTracklist.Artists artists) {
        Object response = playerResponse(page);
        Object videoDetails = field(response, "videoDetails");
        if (!video.id.equals(field(videoDetails, "videoId"))) return null;
        Object shortDescription = field(videoDetails, "shortDescription");
        String description = shortDescription instanceof String ? (String) shortDescription : "";
        List<MixTracklist.Marker> chapters = new ArrayList<>();
        Object watch = ChannelSearch.initialData(page);
        long duration = video.duration * 1000L;
        chapters(field(watch, "playerOverlays"), "chapterRenderer", "timeRangeStartMillis", chapters);
        if (chapters.isEmpty()) {
            Object panels = field(watch, "engagementPanels");
            if (panels instanceof List) for (Object panel : (List<?>) panels) {
                Object renderer = field(panel, "engagementPanelSectionListRenderer");
                Object target = field(renderer, "targetId");
                if ("engagement-panel-macro-markers-description-chapters".equals(target)
                        || "engagement-panel-macro-markers-auto-chapters".equals(target)) {
                    chapters(field(renderer, "content"), "macroMarkersListItemRenderer", null, chapters);
                    if (!chapters.isEmpty()) break;
                }
            }
        }
        return MixTracklist.parse(description, chapters, duration, artists);
    }

    static boolean playable(String page, String id) {
        return playableDetails(page, id) != null;
    }

    static int playableTrackSeconds(String page, String id) {
        AreaFinder.Video video = playableTrack(page, id);
        return video == null ? 0 : video.duration;
    }

    static AreaFinder.Video playableTrack(String page, String id) {
        Object details = playableDetails(page, id);
        Object seconds = field(details, "lengthSeconds"), title = field(details, "title");
        if (Boolean.TRUE.equals(field(details, "isLive")) || Boolean.TRUE.equals(field(details, "isLiveNow"))
                || !(title instanceof String) || !(seconds instanceof String)
                || !((String) seconds).matches("[0-9]{1,9}")) return null;
        int duration = Integer.parseInt((String) seconds);
        if (!SongVideo.track((String) title, duration)) return null;
        Object author = field(details, "author"), channel = field(details, "channelId");
        return new AreaFinder.Video(id, (String) title, channel instanceof String ? (String) channel : "",
                author instanceof String ? (String) author : "", 0, duration, false, false);
    }

    private static Object playableDetails(String page, String id) {
        Object response = playerResponse(page);
        Object status = field(response, "playabilityStatus");
        Object details = field(response, "videoDetails");
        return id.equals(field(details, "videoId"))
                && "OK".equals(field(status, "status")) && !Boolean.FALSE.equals(field(status, "playableInEmbed"))
                && field(status, "desktopLegacyAgeGateReason") == null ? details : null;
    }

    private static Object playerResponse(String page) {
        Matcher player = PLAYER.matcher(page);
        return player.find() ? new JsonValue(page, player.end()).value(0) : null;
    }

    private static void chapters(Object value, String renderer, String millis, List<MixTracklist.Marker> out) {
        if (value instanceof Map) {
            Object chapter = field(value, renderer);
            if (chapter != null) {
                String label = ChannelSearch.text(field(chapter, "title"));
                Object start = field(chapter, millis);
                if (millis == null) {
                    Object endpoint = field(field(chapter, "onTap"), "watchEndpoint");
                    start = field(endpoint, "startTimeSeconds");
                }
                long time = -1;
                long multiplier = millis == null ? 1000L : 1;
                if (start instanceof Number) time = ((Number) start).longValue() * multiplier;
                else if (start instanceof String && ((String) start).matches("[0-9]{1,9}"))
                    time = Long.parseLong((String) start) * multiplier;
                else if (start == null && millis == null) {
                    String timeText = ChannelSearch.text(field(chapter, "timeDescription"));
                    if (!timeText.isEmpty()) time = AreaFinder.seconds(timeText) * 1000L;
                }
                out.add(new MixTracklist.Marker(time, label));
                return;
            }
            for (Object child : ((Map<?, ?>) value).values()) chapters(child, renderer, millis, out);
        } else if (value instanceof List) {
            for (Object child : (List<?>) value) chapters(child, renderer, millis, out);
        }
    }

    /** -1 indicates the response could not be identified as the requested channel. */
    static long subscribers(String page, String id) {
        Object data = ChannelSearch.initialData(page);
        Object header = field(data, "header");
        Object legacy = field(header, "c4TabbedHeaderRenderer");
        Object metadata = field(field(data, "metadata"), "channelMetadataRenderer");
        if (!id.equals(field(metadata, "externalId")) && !id.equals(field(legacy, "channelId"))) return -1;
        long count = ChannelSearch.subscribers(ChannelSearch.text(field(legacy, "subscriberCountText")));
        Object pageHeader = field(field(header, "pageHeaderRenderer"), "content");
        Object view = field(pageHeader, "pageHeaderViewModel");
        Object rows = field(field(field(view, "metadata"), "contentMetadataViewModel"), "metadataRows");
        if (rows instanceof List) for (Object row : (List<?>) rows) {
            Object parts = field(row, "metadataParts");
            if (!(parts instanceof List)) continue;
            for (Object part : (List<?>) parts) {
                Object text = field(field(part, "text"), "content");
                if (text instanceof String && ((String) text).matches("(?i).*\\bsubscribers?\\b.*"))
                    count = Math.max(count, ChannelSearch.subscribers((String) text));
            }
        }
        return count;
    }

    static boolean topic(AreaFinder.Video video) {
        return video.channel.toLowerCase(Locale.ROOT).endsWith(" - topic");
    }

    static void addTopics(MixTracklist.Artists artists, List<AreaFinder.Video> videos) {
        for (AreaFinder.Video video : videos) if (topic(video)) artists.add(video.channel);
    }

    private static Object field(Object value, String key) {
        return value instanceof Map && key != null ? ((Map<?, ?>) value).get(key) : null;
    }
}
