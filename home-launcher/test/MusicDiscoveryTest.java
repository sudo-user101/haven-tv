package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

public final class MusicDiscoveryTest {
    private static final String ARTIST = "UC1234567890123456789012", OTHER = "UCabcdefghijklmnopqrstuv";

    public static void main(String[] args) {
        MusicDiscovery rotation = new MusicDiscovery();
        List<MusicDiscovery.Query> chill = MusicDiscovery.queries(Collections.<String[]>emptyList(),
                Collections.singletonList("Hip-Hop"), 2026, MusicSequence.Target.CHILL, true);
        check(chill.get(0).text.startsWith("mellow Hip-Hop"), "Chill uses a mood-specific track search");
        List<MusicDiscovery.Query> party = MusicDiscovery.queries(Collections.<String[]>emptyList(),
                Collections.singletonList("Afrobeats"), 2026, MusicSequence.Target.PARTY, true);
        check(party.get(0).text.startsWith("upbeat dance Afrobeats"), "Party searches for dance tracks");
        List<MusicDiscovery.Query> partyRefill = MusicDiscovery.queries(
                Collections.singletonList(new String[]{ARTIST, "The Band", "Hip-Hop"}),
                Collections.singletonList("Hip-Hop"), 2026, MusicSequence.Target.PARTY, true);
        check(partyRefill.size() == 1 && partyRefill.get(0).artist == null
                        && "Club Hip-Hop".equals(partyRefill.get(0).genre),
                "Party shortage prioritizes club tracks over general artist uploads");
        List<MusicDiscovery.Query> queries = MusicDiscovery.queries(Collections.singletonList(
                new String[]{ARTIST, "The Band", "Rock"}), Collections.singletonList("Jazz"), 2026);
        String[] expected = {"The Band official music video", "The Band live performance", "Jazz new songs 2026", "The Band unreleased", "The Band unreleased song",
                "The Band official music video"};
        for (String query : expected) {
            rotation.advanced();
            check(rotation.take(queries, Collections.<MusicDiscovery.Query>emptyList()) == null, "one advance waits");
            rotation.advanced();
            check(rotation.take(queries, Collections.<MusicDiscovery.Query>emptyList()).text.equals(query), "rotate artist and genre queries");
            check(rotation.take(queries, Collections.<MusicDiscovery.Query>emptyList()) == null, "consume request once");
        }

        for (int i = 0; i < 4; i++) rotation.advanced();
        check(rotation.take(queries, Collections.<MusicDiscovery.Query>emptyList()) != null && rotation.take(queries, Collections.<MusicDiscovery.Query>emptyList()) != null && !rotation.due(),
                "advances during a fetch retain each two-advance request");

        List<AreaFinder.Video> videos = Arrays.asList(
                video("aaaaaaaaaaa", ARTIST, "Their official channel", 90, false, false),
                video("aaaaaaaaaaa", ARTIST, "Their official channel", 90, false, false),
                video("bbbbbbbbbbb", OTHER, "The Band - Topic", 120, false, false),
                video("ccccccccccc", OTHER, "TheBandVEVO", 120, false, false),
                video("ddddddddddd", OTHER, "The Band", 120, true, true),
                video("eeeeeeeeeee", OTHER, "The Band", 120, false, false),
                video("fffffffffff", OTHER, "Different Artist - Topic", 120, false, false),
                video("ggggggggggg", ARTIST, "The Band", 89, false, false));
        List<AreaFinder.Video> selected = MusicDiscovery.select(queries.get(0), videos,
                Collections.singleton("aaaaaaaaaaa"), Collections.<String>emptySet(), 5);
        check(selected.size() == 3 && selected.get(0).id.equals("bbbbbbbbbbb"),
                "exclude recent, short, unrelated and unverified results");
        check(MusicDiscovery.select(queries.get(0), videos, Collections.<String>emptySet(),
                Collections.<String>emptySet(), 5).size() == 4, "dedupe repeated results");
        check(MusicDiscovery.select(queries.get(2), videos, Collections.<String>emptySet(),
                Collections.singleton(ARTIST), 2).size() == 2, "limit approved genre results");
        String search = "{\"videoRenderer\":{\"videoId\":\"ddddddddddd\",\"title\":{\"simpleText\":\"Song\"},"
                + "\"lengthText\":{\"simpleText\":\"1:30\"},\"ownerBadges\":[{\"metadataBadgeRenderer\":"
                + "{\"style\":\"BADGE_STYLE_TYPE_VERIFIED_ARTIST\"}}]}}";
        check(AreaFinder.parse(search).get(0).artist, "read official artist badge from search");

        List<String> pool = new ArrayList<>();
        for (int i = 0; i < 150; i++) pool.add(Integer.toString(i));
        List<String> capped = MusicDiscovery.append(pool, Arrays.asList("150", "151", "150", "42"),
                Collections.singleton("0"), 150, new Function<String, String>() {
                    @Override public String apply(String id) { return id; }
                });
        check(capped.size() == 150 && capped.get(0).equals("0") && capped.get(1).equals("3")
                && capped.get(148).equals("150") && capped.get(149).equals("151"),
                "append unique IDs and drop oldest unseen first");

        DailyRotation history = new DailyRotation();
        long now = 2 * MusicDiscovery.RECENT_MS;
        history.musicSeen("aaaaaaaaaaa", now - MusicDiscovery.RECENT_MS - 1);
        history.musicSeen("bbbbbbbbbbb", now);
        history.startDay("next day", Collections.<String>emptyList());
        check(!history.eligible("fresh", now) && history.eligible("fresh", now, true),
                "discovered songs can join after the daily set has been chosen");
        history.skippedFast("fresh");
        check(!history.eligible("fresh", now, true), "discovery still respects fast skips");
        history = DailyRotation.load(history.save());
        check(history.musicSeenSince(now - MusicDiscovery.RECENT_MS).equals(Collections.singleton("bbbbbbbbbbb")),
                "music history survives a new day and expires after 14 days");
        System.out.println("MusicDiscoveryTest: ALL PASSED");
    }

    private static AreaFinder.Video video(String id, String channelId, String channel, int duration,
                                         boolean verified, boolean artist) {
        return new AreaFinder.Video(id, "Song", channelId, channel, 0, duration, verified, artist);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
