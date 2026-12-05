package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

final class DiscoveryTest {
    private static final long NOW = 50 * ForYou.DAY;
    private static final Set<String> NONE = Collections.emptySet();

    public static void main(String[] args) {
        if (args.length > 0 && "--sql".equals(args[0])) {
            for (String sql : DiscoverySchema.upgrade(Integer.parseInt(args[1]), DiscoverySchema.VERSION))
                System.out.println(sql + ";");
            return;
        }
        relations();
        slotsAndRanking();
        explanations();
        classification();
        artistSpacing();
        credits();
        export();
        System.out.println("DiscoveryTest: evidence, rotation, pill, music and export passed.");
    }

    private static void relations() {
        Discovery.Identity old = identity("tmdb:movie:841", "Dune (1984)", "genre:sci-fi", "kind:movie"),
                newer = identity("tmdb:movie:438631", "Dune (2021)", "genre:sci-fi", "kind:movie", "tmdb:collection:726871");
        equal(null, Discovery.related(newer, old, "old", Discovery.Reason.LIKED));
        equal(null, Discovery.related(newer, newer, "alt-upload", Discovery.Reason.LIKED));
        Discovery.Identity sequel = identity("tmdb:movie:693134", "Dune: Part Two", "tmdb:collection:726871");
        Discovery.Tag tag = Discovery.related(sequel, newer, "asset", Discovery.Reason.LIKED);
        equal("tmdb:movie:438631", tag.relatedId);
        equal("tmdb:collection:726871", tag.evidence);
        equal("Because you liked Dune (2021)", tag.explanation());
        equal("You finished Dune (2021)", Discovery.related(sequel, newer, "asset", Discovery.Reason.COMPLETED).explanation());
        equal(null, Discovery.related(sequel, newer, "asset", Discovery.Reason.BOOKMARKED).explanation());
        equal(null, Discovery.related(sequel, newer, "asset", null));
        equal("tmdb:person:4", identity("one", "One", "tmdb:person:4").relation(identity("two", "Two", "tmdb:person:4")));
        equal("mb:artist:1aaaaaaa-0000-0000-0000-000000000000", identity("song1", "One", "mb:artist:1aaaaaaa-0000-0000-0000-000000000000")
                .relation(identity("song2", "Two", "mb:artist:1aaaaaaa-0000-0000-0000-000000000000")));
    }

    private static void slotsAndRanking() {
        Discovery.Rotation rotation = new Discovery.Rotation();
        Set<Discovery.Strategy> all = EnumSet.allOf(Discovery.Strategy.class);
        for (Discovery.Strategy expected : Arrays.asList(Discovery.Strategy.PERSONAL, Discovery.Strategy.RELATED,
                Discovery.Strategy.PERSONAL, Discovery.Strategy.EXPLORE, Discovery.Strategy.PERSONAL)) {
            Discovery.Decision decision = rotation.choose(all);
            equal(expected, decision.requested);
            equal(expected, decision.served);
            equal(false, decision.fallback());
            equal(expected, rotation.choose(all).requested);
            rotation.promote(decision);
        }
        Discovery.Decision skipped = rotation.choose(EnumSet.of(Discovery.Strategy.EXPLORE));
        equal(Discovery.Strategy.RELATED, skipped.requested);
        equal(Discovery.Strategy.EXPLORE, skipped.served);
        equal(true, skipped.fallback());
        rotation.promote(skipped);
        equal(Discovery.Strategy.PERSONAL, rotation.choose(all).requested);
        equal(null, rotation.choose(EnumSet.noneOf(Discovery.Strategy.class)).served);

        ForYou feed = new ForYou(), other = new ForYou();
        ForYou.Item anchor = item("one", "anchor", 0), personal = item("two", "interest", 0),
                related = item("three", "next", 0), explore = item("four", "trusted", NOW - 1);
        anchor.discoveryIdentity = identity("tmdb:movie:1", "One", "tmdb:person:4");
        related.discoveryIdentity = identity("tmdb:movie:2", "Two", "tmdb:person:4");
        feed.discovery.remember(anchor.id, anchor.discoveryIdentity);
        feed.applyVote(new ForYou.Vote(anchor.id, 1, NOW));
        List<ForYou.Item> pool = Arrays.asList(personal, related, related, explore);
        DiscoveryRanking.Pool discovery = pool(feed, pool);
        FullRotation.Choice first = feed.full.pickDiscovery(pool, anchor, NOW, new Random(1), discovery);
        equal(personal, first.item);
        feed.discovery.rotation.promote(first.discovery);
        equal(Discovery.Strategy.PERSONAL, other.discovery.rotation.choose(all).requested);
        equal(null, pool(other, pool).tags(related).get(Discovery.Strategy.RELATED));
        FullRotation.Choice second = feed.full.pickDiscovery(pool, anchor, NOW, new Random(1), discovery);
        equal(related, second.item);
        equal(Discovery.Reason.LIKED, second.discovery.tag.reasonType);
        feed.full.shown(related, "attempt", NOW);
        feed.discovery.rotation.promote(second.discovery);
        feed.applyVote(new ForYou.Vote(anchor.id, 0, NOW));
        equal(null, pool(feed, pool).tags(related).get(Discovery.Strategy.RELATED));
        feed.seen(anchor.id).lastComplete = NOW;
        equal(Discovery.Reason.COMPLETED, pool(feed, pool).tags(related).get(Discovery.Strategy.RELATED).reasonType);
        equal(Discovery.Reason.NEW, pool(feed, pool).tags(explore).get(Discovery.Strategy.EXPLORE).reasonType);
        feed.applyVote(new ForYou.Vote(personal.id, -1, NOW));
        FullRotation.Choice third = feed.full.pickDiscovery(pool, anchor, NOW, new Random(1), pool(feed, pool));
        equal(explore, third.item);
        equal(Discovery.Strategy.EXPLORE, third.discovery.served);
        for (int i = 0; i < 100; i++) feed.discovery.remember("anchor-" + i, anchor.discoveryIdentity);
        equal(Discovery.ANCHOR_LIMIT, feed.discovery.anchors.size());
    }

    private static void explanations() {
        Discovery.ExplanationSlots slots = new Discovery.ExplanationSlots();
        for (int i = 1; i <= 20; i++) equal(i % 4 == 0, slots.next());
        equal(false, Discovery.quiet(40_000, 10_001));
        equal(true, Discovery.quiet(40_000, 10_000));
        Discovery.Tag unsupported = new Discovery.Tag(Discovery.Strategy.EXPLORE, Discovery.Reason.NEW,
                null, null, null, null);
        equal(null, unsupported.explanation());
        String longName = "🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿🍿";
        String label = Discovery.related(identity("one", "One", "tmdb:person:4"),
                identity("two", longName, "tmdb:person:4"), "asset", Discovery.Reason.LIKED).explanation();
        equal(34, label.codePointCount(0, label.length()));
    }

    private static void classification() {
        String[][] examples = {
            {"performance", "A - B (Official Music Video)", "A"}, {"performance", "A – B [Official Video]", "A"},
            {"performance", "A - B (Official Audio)", "A"}, {"performance", "B", "A - Topic"},
            {"performance", "A (Live at the Apollo)", ""}, {"performance", "A — Live", ""},
            {"performance", "A – Live from Cape Town", ""}, {"performance", "A – Live in Studio", ""},
            {"performance", "A (Live Session)", ""}, {"performance", "A (Live Performance)", ""},
            {"performance", "Song Performed Live", ""}, {"performance", "A Full Concert", ""},
            {"performance", "SONG (MUSIC VIDEO)", "AVevo"}, {"performance", "A [Official Audio]", "Label"},
            {"other", "Artist Interview", ""}, {"other", "A (Behind the Scenes)", ""},
            {"other", "Making of the Official Video", ""}, {"other", "Music Video Reaction", ""},
            {"other", "A Guitar Tutorial", ""}, {"other", "Album Review", ""},
            {"other", "A Documentary Trailer", ""}, {"other", "Music video teaser", ""},
            {"other", "A fan edit", ""}, {"other", "A (Remix)", "A - Topic"},
            {"other", "A (Cover)", ""}, {"other", "A (Lyrics)", ""},
            {"other", "A Official Lyric Video", ""}, {"other", "A Visualizer", ""},
            {"other", "A Visualiser", ""}, {"other", "A Karaoke Version", ""},
            {"unknown", "A – B", "A"}, {"unknown", "A – B", "AVevo"},
            {"unknown", "A Live Forever", "A"}, {"unknown", "A – B (HD)", "A"},
            {"unknown", "A — B (Single)", "A"}, {"unknown", "Acoustic Version", ""},
            {"unknown", "Album Sampler", ""}, {"unknown", "A Studio Recording", ""},
            {"unknown", "A at the Apollo", ""}, {"unknown", "", ""}
        };
        for (String[] row : examples) equal(row[0], Discovery.name(Discovery.musicType(row[1], row[2])));
    }

    private static void artistSpacing() {
        ForYou feed = new ForYou();
        ForYou.Item last = song("last", "first alias"), sameArtist = song("same", "second alias"),
                other = song("other", "first alias");
        last.artistId = sameArtist.artistId = "mb:artist:1aaaaaaa-0000-0000-0000-000000000000";
        other.artistId = "mb:artist:2aaaaaaa-0000-0000-0000-000000000000";
        equal(other, feed.full.pick(Arrays.asList(sameArtist, other), last, NOW, new Random(1),
                false, false, null, null).item);
    }

    private static ForYou.Item song(String id, String alias) {
        return new ForYou.Item(id, id, "pop", "music", "tile", 20, 0, 0, 1,
                id, new MusicRules.Recording(id, alias, null, null), 0);
    }

    private static void credits() {
        String main = "1aaaaaaa-0000-0000-0000-000000000000", guest = "2aaaaaaa-0000-0000-0000-000000000000";
        String raw = "{\"title\":\"Song\",\"artist-credit\":[{\"artist\":{\"id\":\"" + main + "\",\"name\":\"Artist\"}},"
                + "{\"artist\":{\"id\":\"" + guest + "\",\"name\":\"Guest\"}}]}";
        equal(Arrays.asList("mb:artist:" + main, "mb:artist:" + guest),
                SongDetailsSources.artistCredits("{\"recordings\":[" + raw + "]}", "Artist", "Song"));
        equal(Collections.emptyList(), SongDetailsSources.artistCredits("{\"recordings\":[" + raw + ","
                + raw.replace(main, guest) + "]}", "Artist", "Song"));
        CreditMetadata tmdb = CreditMetadata.tmdb("{\"credits\":{\"crew\":["
                + "{\"id\":10,\"job\":\"Director\",\"name\":\"A\"},{\"id\":11,\"job\":\"Writer\",\"name\":\"B\"}]},"
                + "\"created_by\":[{\"id\":12,\"name\":\"C\"}]}");
        equal(Arrays.asList("tmdb:person:10", "tmdb:person:12"), tmdb.tmdbCreators);
    }

    private static void export() {
        String line = HistoryExport.playbackLine(0L, null, "p", "m", "Two", null, null, null,
                null, null, null, null, null, null, "related", "liked", "tmdb:movie:1", "One \"film\"");
        Map<?, ?> fields = (Map<?, ?>) new JsonValue(line, 0).value(0);
        equal("related", fields.get("strategy"));
        equal("liked", fields.get("reason_type"));
        equal("tmdb:movie:1", fields.get("related_id"));
        equal("One \"film\"", fields.get("related_title"));
    }

    private static ForYou.Item item(String id, String channel, long published) {
        return new ForYou.Item(id, channel, "drama", "trailer", "tile", 20, published);
    }

    private static DiscoveryRanking.Pool pool(ForYou feed, List<ForYou.Item> items) {
        return new DiscoveryRanking.Pool(feed, items, null, NOW, Collections.singleton("interest"), NONE, NONE,
                Collections.singleton("trusted"), NONE, NONE, NONE);
    }

    private static Discovery.Identity identity(String id, String title, String... credits) {
        return new Discovery.Identity(id, title, new LinkedHashSet<>(Arrays.asList(credits)));
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
