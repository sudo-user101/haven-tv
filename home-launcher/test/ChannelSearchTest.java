package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class ChannelSearchTest {
    private static final String OFFICIAL = "UCabcdefghijklmnopqrstuv";
    private static final String FAN = "UCABCDEFGHIJKLMNOPQRSTUV";

    public static void main(String[] args) throws Exception {
        check("sabc".equals(ChannelSearch.normalize("SABC TV+ Official App")), "strip service qualifiers");
        check("showmax".equals(ChannelSearch.normalize("ShowmaxTV")), "strip attached TV suffix");
        check("telecine".equals(ChannelSearch.normalize("Télecine+")), "fold accents and plus");

        String json = "{\"contents\":[{\"channelRenderer\":{\"channelId\":\"" + FAN + "\","
                + "\"title\":{\"simpleText\":\"Showmax Fans\"},\"subscriberCountText\":{\"simpleText\":\"950 subscribers\"}}},"
                + "{\"other\":{\"channelRenderer\":{\"channelId\":\"" + OFFICIAL + "\","
                + "\"title\":{\"runs\":[{\"text\":\"Showmax\"},{\"text\":\" \\u002b Official\"}]},"
                + "\"ownerBadges\":[{\"metadataBadgeRenderer\":{\"style\":\"BADGE_STYLE_TYPE_VERIFIED\"}}],"
                + "\"subscriberCountText\":{\"simpleText\":\"1.2M subscribers\"}}}},"
                + "{\"videoRenderer\":{\"channelId\":\"ignored\"}}]}";
        List<ChannelSearch.Candidate> candidates = ChannelSearch.extract(
                "<script>var ytInitialData = " + json + ";</script>");
        check(candidates.size() == 2, "extract nested channel renderers only");
        ChannelSearch.Candidate official = candidates.get(1);
        check(official.verified && official.subscribers == 1_200_000 && official.title.equals("Showmax + Official"),
                "extract badge, subscribers and escaped title runs");
        check(ChannelSearch.best("Showmax TV", candidates) == official, "prefer the strong title match");
        check(ChannelSearch.best("Showmax", Collections.singletonList(candidates.get(0))) == null,
                "weak unverified containment does not qualify");
        ChannelSearch.Candidate regional = new ChannelSearch.Candidate(OFFICIAL, "Showmax Africa", true, 30_000);
        check(ChannelSearch.best("Showmax", Collections.singletonList(regional)) == regional,
                "verified containment qualifies");
        ChannelSearch.Candidate popular = new ChannelSearch.Candidate(FAN, "Showmax", false, 200_000);
        ChannelSearch.Candidate small = new ChannelSearch.Candidate(OFFICIAL, "Showmax", false, 200);
        check(ChannelSearch.best("Showmax", Arrays.asList(small, popular)) == popular, "subscribers break ties");
        check(ChannelSearch.best("Different TV", candidates) == null, "unrelated titles do not qualify");
        check(ChannelSearch.extract(json).size() == 2, "accept raw search JSON");
        check(!official.artist, "a generic verified channel is not an Official Artist Channel");
        String featured = json.replace("channelRenderer", "gridChannelRenderer")
                .replace("BADGE_STYLE_TYPE_VERIFIED", "BADGE_STYLE_TYPE_VERIFIED_ARTIST");
        check(ChannelSearch.extract(featured).get(1).artist, "recognize a featured Official Artist Channel");
        String script = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("home-launcher/test/fixtures/youtube-channel-search-script.html")),
                java.nio.charset.StandardCharsets.UTF_8);
        ChannelSearch.Candidate drake = ChannelSearch.extract(script).get(0);
        check(drake.artist && drake.id.equals(OFFICIAL) && drake.title.equals("Drake"), "read the JSON script after a placeholder");
        check(ChannelSearch.extract("<script>window['ytInitialData']=JSON.parse('" + featured.replace("\\", "\\\\")
                + "');</script>").get(1).artist, "decode the single-quoted assignment");
        try {
            ChannelSearch.extract("<script>var ytInitialData = {\"contents\":[}</script>");
            throw new AssertionError("invalid JSON should trigger fallback");
        } catch (IllegalArgumentException expected) { }
        System.out.println("ChannelSearchTest passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
