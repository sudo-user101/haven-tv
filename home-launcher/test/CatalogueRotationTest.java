package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

public final class CatalogueRotationTest {
    private static final long DAY = ForYou.DAY, NOW = 100 * DAY;

    public static void main(String[] args) {
        if (args.length > 0 && "--sql".equals(args[0])) {
            for (String sql : CatalogueSchema.upgrade(5, CatalogueSchema.VERSION)) System.out.println(sql);
            System.out.println(CatalogueSchema.TRIM);
            System.out.println(CatalogueSchema.TRIM_ROUTES);
            System.out.println(CatalogueSchema.ORPHANS);
            System.out.println(CatalogueSchema.read("?,?", "?"));
            return;
        }
        equal(0, CatalogueSchema.upgrade(6, 6).length, "Migration runs once");
        equal(0, CatalogueSchema.upgrade(4, 5).length, "No catalogue before v6");
        ladder();
        trailerParents();
        music();
        gate();

        System.out.println("Duplicates / completed Nexts (cache only → cache plus 40 catalogue entries)");
        for (int size : new int[]{8, 40, 150}) {
            StringBuilder row = new StringBuilder("Pool ").append(size);
            for (int nexts : new int[]{20, 50, 100}) {
                int cached = simulate(size, 0, nexts);
                int refilled = simulate(size, 40, nexts);
                row.append(" | ").append(cached).append('/').append(nexts)
                        .append(" → ").append(refilled).append('/').append(nexts);
                equal(Math.max(0, nexts - size + 1), cached, "Cached unique picks before replay");
                equal(Math.max(0, nexts - size - 40 + 1), refilled, "Catalogue unique picks before replay");
            }
            System.out.println(row);
        }
    }

    private static void ladder() {
        ForYou feed = new ForYou();
        ForYou.Item cached = creator(0), local = creator(1), adjacent = creator(2), verified = creator(3);
        long recent = NOW - DAY;
        feed.full.shown(cached, "cached", recent);
        feed.full.endSession();
        equal(false, feed.full.unseenCatalogueId(cached.id, NOW), "Recent rows cannot displace unseen catalogue entries");
        equal(true, feed.full.unseenCatalogueId(local.id, NOW), "A new row can refill the pool");
        Sources sources = new Sources(feed, null, NOW, Arrays.asList(one(local), one(adjacent), one(verified)));
        equal(local, RotationLadder.pick(one(cached), sources).item, "Same app catalogue beats recent pool replay");
        equal(Arrays.asList("NONE", "catalogue", "NONE", "refill"), sources.steps, "Catalogue precedes network");
        feed.full.shown(local, "local", NOW);
        equal(adjacent, RotationLadder.pick(one(cached), sources).item, "Adjacent interest before other source");
        feed.full.shown(adjacent, "adjacent", NOW);
        equal(verified, RotationLadder.pick(one(cached), sources).item, "Verified source before any relaxation");
        feed.full.shown(verified, "verified", NOW);
        sources.steps.clear();
        equal(FullRotation.Relaxed.SHOWN_48H, RotationLadder.pick(one(cached), sources).choice.relaxed,
                "48h soft cooldown comes after network");
        feed.seen(cached.id).skipTimes.add(NOW - DAY);
        sources.steps.clear();
        equal(FullRotation.Relaxed.SKIP, RotationLadder.pick(one(cached), sources).choice.relaxed, "Skip relaxes last");
        equal(Arrays.asList("NONE", "catalogue", "NONE", "NONE", "NONE", "refill",
                "SHOWN_48H", "SHOWN_48H", "SHOWN_48H", "SHOWN_48H", "SKIP"), sources.steps, "Ladder order");
        feed.full.shown(cached, "cached-again", NOW);
        equal(true, RotationLadder.pick(one(cached), sources).replay, "Exhausted choice is marked for the pill");
        feed.applyVote(feed.toggleVote(cached, -1, NOW));
        equal(null, RotationLadder.pick(one(cached), new Sources(feed, null, NOW, Collections.<List<ForYou.Item>>emptyList())).item,
                "A dislike survives all stages including replay");
        List<ForYou.Item> healthy = new ArrayList<>();
        for (int i = 10; i < 10 + FullRotation.REFILL_BELOW; i++) healthy.add(creator(i));
        Sources healthySources = new Sources(feed, null, NOW, Collections.<List<ForYou.Item>>emptyList());
        equal(0, RotationLadder.pick(healthy, healthySources).tier, "A healthy pool supplies the next item");
        equal(Collections.singletonList("NONE"), healthySources.steps, "A healthy pool skips catalogue and network");
    }

    private static void trailerParents() {
        String normalized = FullRotation.parent("Dune: Part Two", 2024, null);
        ForYou.Item trailer = trailer("trailer", "tmdb:movie:693134", normalized);
        ForYou.Item teaser = trailer("teaser", "imdb:tt15239678", normalized);
        ForYou.Item clip = trailer("clip", "tmdb:movie:693134", normalized);
        ForYou.Item interview = trailer("interview", FullRotation.parent("Dune: Part Two", 0, null),
                FullRotation.parent("Dune: Part Two", 0, null));
        ForYou.Item other = trailer("other", "tmdb:movie:1", normalized);
        for (String suffix : new String[]{" | Official Trailer", " — Official Teaser", " | Official Clip", " Cast Interview"})
            equal("Dune: Part Two", TrailerParent.lookup("Dune: Part Two" + suffix).name, "The promo shares a title");
        equal("Interview with the Vampire", TrailerParent.lookup("Interview with the Vampire | Official Teaser").name,
                "A leading word can be part of the title");
        ForYou feed = new ForYou();
        feed.full.shown(trailer, "started", NOW);
        ForYou restarted = new ForYou();
        // These scoped timestamp entries are the ones ForYouStore serializes as parentLast pairs.
        restarted.full.parentLast.putAll(feed.full.parentLast);
        for (ForYou.Item alternate : Arrays.asList(trailer, teaser, clip, interview)) {
            equal(false, restarted.full.unseen(alternate, other, NOW + DAY - 1), "No alternate for 24h after restart");
            equal(null, restarted.full.replayFull(one(alternate), other, NOW + DAY - 1), "Replay keeps the hard cap");
            equal(true, restarted.full.unseen(alternate, null, NOW + DAY), "Expires at 24h");
        }
        equal(true, restarted.full.unseen(other, null, NOW + 1), "Distinct BE IDs in the same catalogue stay distinct");
        equal(true, new ForYou().full.unseen(teaser, null, NOW + 1), "Another scope has its own timestamps");
    }

    private static void music() {
        MusicRules.Recording studio = MusicRules.recording("Artist - Track (Official Video)", "ArtistVEVO", null);
        MusicRules.Recording audio = MusicRules.recording("Track (Official Audio)", "Artist - Topic", null);
        MusicRules.Recording live = MusicRules.recording("Artist - Track (Live at Home)", "Uploader", null);
        MusicRules.Recording remix = MusicRules.recording("Artist - Track (Club Remix)", "Uploader", null);
        equal(studio.key, audio.key, "Official audio and video are the same recording");
        equal("artist|track|live", live.key, "Live version remains distinct");
        equal("artist|track|remix", remix.key, "Remix remains distinct");
        ForYou feed = new ForYou();
        ForYou.Item played = song("played", studio), alias = song("alias", audio);
        feed.full.shown(played, "audio", NOW);
        equal(false, feed.full.unseen(alias, null, NOW + 1), "Catalogue reuploads share session history");
        equal(false, feed.full.unseen(played, null, NOW + 1), "Session video IDs are hard exclusions");
        equal("New from Artist", Discovery.freshMusicLabel("Artist", NOW - 14 * DAY + 1, NOW), "Recent release");
        equal(null, Discovery.freshMusicLabel("Artist", NOW - 14 * DAY, NOW), "14 days old");
        equal(null, Discovery.freshMusicLabel("Artist", NOW - 100 * DAY, NOW), "Old but unseen");
        equal(null, Discovery.freshMusicLabel("Artist", 0, NOW), "Unknown date");
        equal(null, Discovery.freshMusicLabel("Artist", NOW + 1, NOW), "Future date");
    }

    private static void gate() {
        RefillGate gate = new RefillGate();
        equal(true, gate.start(0), "First request");
        equal(false, gate.start(1), "Single in flight");
        gate.finish(2, false);
        equal(false, gate.start(Backoff.BASE_MS + 1), "Backoff");
        equal(true, gate.start(Backoff.BASE_MS + 2), "First retry");
        gate.finish(Backoff.BASE_MS + 3, false);
        equal(false, gate.start(3 * Backoff.BASE_MS + 2), "Backoff grows on consecutive dry rounds");
        equal(true, gate.start(3 * Backoff.BASE_MS + 3), "Second retry");
    }

    private static int simulate(int size, int refill, int nexts) {
        ForYou feed = new ForYou();
        List<ForYou.Item> pool = new ArrayList<>(), stored = new ArrayList<>();
        for (int i = 0; i < size; i++) pool.add(creator(i));
        for (int i = size; i < size + refill; i++) stored.add(creator(i));
        ForYou.Item current = pool.get(0);
        Set<String> history = new HashSet<>();
        history.add(current.id);
        feed.full.shown(current, "entry", NOW);
        Random random = new Random(973);
        int duplicates = 0;
        for (int i = 0; i < nexts; i++) {
            long now = NOW + (i + 1) * 1000L;
            List<ForYou.Item> extra = new ArrayList<>();
            for (ForYou.Item item : stored)
                if (!pool.contains(item) && feed.full.unseenCatalogueId(item.id, now)
                        && feed.full.unseen(item, current, now)) extra.add(item);
            Sources sources = new Sources(feed, current, now, Collections.singletonList(extra), random);
            RotationLadder.Result next = RotationLadder.pick(pool, sources);
            if (next.item == null) throw new AssertionError("No pick at " + i + " for pool " + size);
            if (!history.add(next.item.id)) {
                equal(true, next.replay, "Only replay repeats within a session");
                duplicates++;
            }
            if (!pool.contains(next.item)) {
                int remove = pool.indexOf(current) == 0 ? 1 : 0;
                pool.remove(remove);
                pool.add(next.item);
            }
            feed.full.shown(next.item, "next" + i, now);
            current = next.item;
        }
        return duplicates;
    }

    private static final class Sources implements RotationLadder.Sources {
        final ForYou feed;
        final ForYou.Item current;
        final long now;
        final Random random;
        final List<List<ForYou.Item>> tiers;
        final List<String> steps = new ArrayList<>();

        Sources(ForYou feed, ForYou.Item current, long now, List<List<ForYou.Item>> tiers) {
            this(feed, current, now, tiers, new Random(1));
        }

        Sources(ForYou feed, ForYou.Item current, long now, List<List<ForYou.Item>> tiers, Random random) {
            this.feed = feed;
            this.current = current;
            this.now = now;
            this.tiers = tiers;
            this.random = random;
        }

        @Override public List<List<ForYou.Item>> catalogue() { steps.add("catalogue"); return tiers; }
        @Override public int unseen(List<ForYou.Item> items) { return feed.full.unseenCount(items, current, now); }
        @Override public void refill() { steps.add("refill"); }
        @Override public FullRotation.Choice replay(List<ForYou.Item> items) {
            return new FullRotation.Choice(feed.full.replayFull(items, current, now), 0, FullRotation.Relaxed.NONE, .7);
        }
        @Override public FullRotation.Choice pick(List<ForYou.Item> items, FullRotation.Relaxed stage) {
            steps.add(stage.name());
            return feed.full.pickFullStage(items, current, now, random, false, "", 0, null, null, stage);
        }
    }

    private static List<ForYou.Item> one(ForYou.Item item) { return Collections.singletonList(item); }

    private static ForYou.Item creator(int i) {
        return new ForYou.Item("video" + i, "channel" + i % 7, "genre" + i % 4, "creator", "app", 100, 0);
    }

    private static ForYou.Item trailer(String id, String parent, String titleParent) {
        return new ForYou.Item(id, id, "Sci-fi", "trailer", "app", 0, 0, 0, 1,
                parent, null, 0, null, titleParent, false);
    }

    private static ForYou.Item song(String id, MusicRules.Recording recording) {
        return new ForYou.Item(id, id, "R&B", "music", "music", 0, 0, 1, 1, recording.key, recording, 0);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(message + ": expected " + expected + " got " + actual);
    }
}
