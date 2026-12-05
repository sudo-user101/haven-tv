package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

public final class FullRotationTest {
    private static final long DAY = ForYou.DAY, NOW = 100 * DAY;

    public static void main(String[] args) {
        exposure();
        cooldowns();
        nativeTile();
        rapidNext();
        weighted();
        recordings();
        musicCooldowns();
        System.out.println("Full-screen duplicate rates (duplicates / completed Nexts)");
        for (int size : new int[]{8, 40, 150}) {
            StringBuilder row = new StringBuilder("pool " + size);
            for (int count : new int[]{20, 50, 100})
                row.append(" | ").append(simulateVideos(size, count)).append('/').append(count);
            System.out.println(row);
        }
        for (int size : new int[]{20, 60, 150}) simulateSongs(size);
    }

    private static void exposure() {
        ForYou feed = new ForYou(), otherMode = new ForYou(), otherProfile = new ForYou();
        ForYou.Item movie = video(0);
        check(feed.full.shown(movie, "a", NOW), "First full start counts");
        feed.full.shown(movie, "b", NOW + 1);
        check(!feed.full.shown(movie, "a", NOW + 2), "Out-of-order duplicate start");
        feed.full.settled(movie, "a", NOW + 3, FullPlayback.Completion.COMPLETED, false, 31_000);
        feed.full.settled(movie, "a", NOW + 4, FullPlayback.Completion.COMPLETED, false, 31_000);
        feed.full.settled(movie, "b", NOW + 5, null, true, 1_000);
        feed.full.settled(movie, "b", NOW + 6, null, true, 1_000);
        ForYou.Seen seen = feed.history.get(movie.id);
        check(seen.fullShown == 2 && seen.lastFull == NOW + 1 && seen.completes == 1
                && seen.lastComplete == NOW + 3 && seen.skips == 1 && seen.lastSkip == NOW + 5,
                "Only the first event of each kind per attempt updates exposure");
        check(feed.full.parentLast.get(movie.parent) == NOW + 1, "Parent time is the last full start");
        check(feed.pickNextVideo(Collections.singletonList(movie), null, NOW + 7, new Random(1)) == null,
                "The session exclusion survives relaxation");
        check(choose(otherMode, movie, NOW).item == movie && choose(otherProfile, movie, NOW).item == movie,
                "Full-screen exposure is isolated by profile and mode");
        feed.full.endSession();
        check(choose(feed, movie, NOW + 8).item == movie, "Exit clears the session");
        feed.full.shown(movie, "c", NOW + 9);
        check(choose(feed, movie, NOW + 9 + ForYou.SESSION).item == movie, "Idle clears the session");
        feed.prune(NOW + 30 * DAY);
        check(feed.history.get(movie.id) == seen, "Full exposure keeps an entry inside retention");
        feed.prune(NOW + 31 * DAY);
        check(feed.history.isEmpty() && feed.full.parentLast.isEmpty(), "Full exposure prunes with history");
        feed.resetImplicit();
        check(!feed.full.settled(movie, "c", NOW + 31 * DAY, FullPlayback.Completion.COMPLETED, false, 30_000)
                && feed.history.isEmpty(), "An old attempt cannot recreate cleared history");
    }

    private static void cooldowns() {
        ForYou feed = new ForYou();
        ForYou.Item skipped = video(0), completed = video(2), fresh = video(4);
        for (int i = 0; i < 3; i++) {
            feed.full.shown(skipped, "skip" + i, NOW - 2 * DAY + i);
            feed.full.settled(skipped, "skip" + i, NOW - 2 * DAY + i, null, true, 5_000);
        }
        feed.full.endSession();
        check(choose(feed, skipped, NOW).item == null && feed.full.replay(
                Collections.singletonList(skipped), null, NOW) == null, "Three recent skips are a hard exclusion");
        check(choose(feed, skipped, NOW + 12 * DAY).item == skipped, "Only the last 14 days of skips count");
        feed.full.shown(completed, "done", NOW - DAY);
        feed.full.settled(completed, "done", NOW - DAY, FullPlayback.Completion.COMPLETED, false, 30_000);
        FullRotation.Choice choice = feed.pickNextVideo(Arrays.asList(completed, fresh), null, NOW,
                new Random(3), true, null);
        check(choice.item == fresh && choice.eligible == 1, "A completed item is excluded with alternatives");
        check(choose(feed, completed, NOW).relaxed == FullRotation.Relaxed.COMPLETED_30D,
                "Completion relaxes after the two score penalties");
        check(choose(feed, completed, NOW + 29 * DAY).relaxed == FullRotation.Relaxed.NONE,
                "Completion expires at 30 days");
        check(Arrays.toString(FullRotation.Relaxed.values()).equals(
                "[NONE, SHOWN_48H, SKIP, COMPLETED_30D, PARENT]"), "Relaxation order");

        ForYou.Item sameParent = video(5);
        check(feed.pickNextVideo(Collections.singletonList(sameParent), fresh, NOW, new Random(4)) == null
                && feed.full.replay(Collections.singletonList(sameParent), fresh, NOW) == null,
                "The parent rule always prevents consecutive items from the same film");
        check(FullRotation.parent("L’Été", 2026, null).equals(FullRotation.parent("L'ete", 2026, null))
                && !FullRotation.parent("L’Été", 2026, null).equals(FullRotation.parent("L'ete", 1999, null)),
                "Film parents use the normalized name and year");
        check(FullRotation.parent(null, 0, "UC1").equals("channel:UC1"), "Creator parent uses its channel id");
        ForYou.Item sameCreator = item("alternate", fresh.channel, fresh.genre, "alternate", 1, 0);
        choice = feed.pickNextVideo(Collections.singletonList(sameCreator), fresh, NOW, new Random(4), true, null);
        check(choice.item == sameCreator && choice.relaxed == FullRotation.Relaxed.PARENT,
                "Creator variety can relax for different parents");
        feed.applyVote(feed.toggleVote(fresh, -1, NOW));
        check(choose(feed, fresh, NOW).item == null && feed.full.replay(
                Collections.singletonList(fresh), null, NOW) == null, "Dislikes never relax");
    }

    private static void nativeTile() {
        ForYou feed = new ForYou();
        String show = FullRotation.parent("Die Kaiserin", 2022, null);
        ForYou.Item current = nativeItem("plex:0", show, show);
        feed.full.shown(current, "native-start", NOW);
        List<ForYou.Item> pool = new ArrayList<>();
        pool.add(current);
        for (int i = 1; i < 150; i++) pool.add(nativeItem("plex:" + i, show, show));
        FullRotation.Choice choice = feed.pickNextVideo(pool, current, NOW, new Random(4), true, null);
        check(choice.item != null && choice.item != current && choice.eligible == 149
                && choice.relaxed == FullRotation.Relaxed.PARENT, "A native tile can advance to another episode");
        String other = FullRotation.parent("Die Königin", 2022, null);
        ForYou.Item otherShow = nativeItem("plex:150", "tmdb:tv:150", other);
        pool.add(otherShow);
        check(feed.pickNextVideo(pool, current, NOW, new Random(4)) == otherShow,
                "A different native programme wins before a shared parent");
        check(!show.equals(other), "A shared first word does not merge titles");

        ForYou.Item creatorA = new ForYou.Item("yt:a", "studio", null, "creator", "tile", 100, 0);
        ForYou.Item creatorB = new ForYou.Item("yt:b", "studio", null, "creator", "tile", 100, 0);
        choice = feed.pickNextVideo(Collections.singletonList(creatorB), creatorA, NOW, new Random(4), true, null);
        check(choice.item == creatorB && choice.relaxed == FullRotation.Relaxed.PARENT,
                "A shared creator can relax without replaying the same upload");

        ForYou.Item alias = nativeItem("plex:alias", "tmdb:tv:150", show);
        ForYou.Item remake = nativeItem("plex:remake", "tmdb:tv:151", other);
        choice = feed.pickNextVideo(Arrays.asList(alias, remake), otherShow, NOW, new Random(4), true, null);
        check(choice.item == remake && choice.eligible == 1,
                "ID groups aliases and distinguishes works with the same title and year");
        ForYou.Item uncached = nativeItem("plex:uncached", other, other);
        ForYou.Item separate = nativeItem("plex:separate", show, show);
        choice = feed.pickNextVideo(Arrays.asList(uncached, separate), otherShow, NOW, new Random(4), true, null);
        check(choice.item == separate && choice.eligible == 1,
                "An uncached title still matches a cached ID through its name and year");
    }

    private static ForYou.Item nativeItem(String id, String parent, String titleParent) {
        return new ForYou.Item(id, "plex", "drama", "show", "tile", 0, 0, 0, 1, parent, null, 0,
                null, titleParent, true);
    }

    private static void rapidNext() {
        ForYou feed = new ForYou();
        ForYou.Item a = item("a", "a", "drama", "a", 1, 0), b = item("b", "b", "comedy", "b", 1, 0);
        feed.full.shown(a, "a1", NOW);
        feed.full.shown(b, "b1", NOW + 1);
        check(!feed.full.userNext(NOW + 2) && !feed.full.userNext(NOW + 20_003)
                && !feed.full.userNext(NOW + 20_004), "Three presses across more than 20 seconds do not qualify");
        check(feed.full.userNext(NOW + 39_999), "Three presses inside 20 seconds enable rapid mode");
        ForYou.Item current = b, previous = a;
        for (int i = 0; i < 3; i++) {
            ForYou.Item sameGenre = item("g" + i, "other", previous.genre, "g" + i, 100, 0);
            ForYou.Item sameCreator = item("c" + i, previous.channel, "news", "c" + i, 100, 0);
            ForYou.Item other = item("u" + i, "artist" + i, "genre" + i, "u" + i, 1, 0);
            FullRotation.Choice choice = feed.pickNextVideo(Arrays.asList(sameGenre, sameCreator, other),
                    current, NOW + 40_000 + i, new Random(5), true, null);
            check(choice.item == other && choice.temperature == 1, "Rapid pick differs from both recent picks");
            feed.full.picked(other, NOW + 40_000 + i, true);
            feed.full.shown(other, "rapid" + i, NOW + 40_000 + i);
            previous = current;
            current = other;
        }
        check(choose(feed, video(10), NOW + 40_999).temperature == .7, "Rapid lasts for three promoted picks");
        feed.full.userNext(NOW + 41_000);
        feed.full.userNext(NOW + 41_001);
        feed.full.userNext(NOW + 41_002);
        ForYou.Item sameGenre = item("same-genre", "new-creator", current.genre, "new-parent", 1, 0);
        FullRotation.Choice choice = feed.pickNextVideo(Collections.singletonList(sameGenre), current,
                NOW + 41_003, new Random(6), true, null);
        check(choice.item == sameGenre && choice.temperature == 1, "Rapid falls back when no diverse option remains");
    }

    private static void weighted() {
        ForYou feed = new ForYou();
        List<ForYou.Item> pool = new ArrayList<>();
        for (int i = 0; i < 12; i++) pool.add(item("w" + i, "c" + i, "g" + i, "p" + i, 12 - i, 0));
        Random random = new Random(930);
        int[] counts = new int[12];
        for (int i = 0; i < 800; i++)
            counts[pool.indexOf(feed.pickNextVideo(pool, null, NOW, random))]++;
        check(counts[0] > counts[7] * 3 && counts[7] > 0, "Softmax samples and favors higher scores");
        for (int i = 8; i < counts.length; i++) check(counts[i] == 0, "Softmax only samples the top eight");
    }

    private static void recordings() {
        MusicRules.Recording first = MusicRules.recording("Beyoncé - Halo (Official Video) [HD]", "BeyoncéVEVO", "I Am… Sasha Fierce");
        MusicRules.Recording studio = MusicRules.recording("Halo [lyrics] feat. guest", "Beyonce - Topic", "I Am... Sasha Fierce");
        MusicRules.Recording reupload = MusicRules.recording("Beyonce (feat. guest) - Halo - Official Audio HD", "Uploader", null);
        MusicRules.Recording live = MusicRules.recording("Beyonce - Halo (Live at Wembley)", "Uploader", null);
        MusicRules.Recording liveAudio = MusicRules.recording("Halo Live (Official Audio)", "Beyoncé", null);
        check("beyonce|halo".equals(first.key) && first.key.equals(studio.key) && first.key.equals(reupload.key),
                "Studio reuploads and upload labels share a recording key");
        check("beyonce|halo|live".equals(live.key) && live.key.equals(liveAudio.key) && first.album.equals(studio.album),
                "Live performances and album labels are identified");
        ForYou feed = new ForYou();
        ForYou.Item song = song("song", first), alias = song("alias", reupload), performance = song("live", live);
        feed.full.songShown(song, NOW);
        check(chooseMusic(feed, alias, NOW + 1, null).item == null, "The dock excludes the same recording");
        check(choose(feed, alias, NOW + 1).item == null, "Full screen also excludes the recording shown by the dock");
        check(chooseMusic(feed, performance, NOW + 1, null).item == null, "Live still shares the current artist");
        feed.full.songShown(song(3), NOW + 1);
        check(chooseMusic(feed, performance, NOW + 2, null).item == performance, "A live take can follow a different artist");
        check(chooseMusic(feed, alias, NOW + ForYou.SESSION + 1, null).item == alias, "Music session expires after idle");

        ForYou.Item compilation = song("compilation",
                MusicRules.recording("another track", "other artist", "Compilation", "itunes:1"));
        feed.full.songShown(song, NOW + ForYou.SESSION + 2);
        feed.full.songRelease(MusicRules.recording("Halo", "Beyonce", "Compilation", "itunes:1"));
        check(chooseMusic(feed, compilation, NOW + ForYou.SESSION + 3, null).item == null,
                "Known release metadata excludes a shared album across different artists");
    }

    private static void musicCooldowns() {
        ForYou feed = new ForYou();
        ForYou.Item song = song(1);
        ForYou.Item alias = song("reupload", song.recording);
        feed.full.shown(song, "complete", NOW - DAY);
        feed.full.settled(song, "complete", NOW - DAY, FullPlayback.Completion.COMPLETED, false, 40_000);
        check(chooseMusic(feed, alias, NOW, null).item == null, "Completed recording excludes alternate uploads for 7 days");
        check(chooseMusic(feed, alias, NOW + 6 * DAY, null).item == alias, "Music completion expires after 7 days");
        feed.applyVote(feed.toggleVote(song, 1, NOW));
        check(chooseMusic(feed, alias, NOW, null).item == alias, "A liked completed recording remains eligible");

        ForYou required = new ForYou();
        ForYou.Item played = song(3), unplayed = song(7);
        required.full.shown(played, "short", NOW - DAY);
        required.full.settled(played, "short", NOW - DAY, FullPlayback.Completion.PARTIAL, false, 29_999);
        check(required.history.get(played.id).musicPlayedAt == 0, "Short playback does not start the seven-day cooldown");
        required.full.shown(played, "enough", NOW - DAY);
        required.full.songPlayed(played, "enough", NOW - DAY);
        required.full.settled(played, "enough", NOW - DAY + 1000, FullPlayback.Completion.PARTIAL, false, 30_000);
        check(required.history.get(played.id).musicPlayedAt == NOW - DAY, "Thirty seconds starts the cooldown");
        Random random = new Random(73);
        int pickedPlayed = 0;
        for (int i = 0; i < 100; i++)
            if (required.full.pick(Arrays.asList(played, unplayed), null, NOW, random,
                    false, true, null, null).item == played) pickedPlayed++;
        check(pickedPlayed < 10, "The recent-play penalty lowers selection weight");
        final int[] requested = {0};
        chooseMusic(required, played, NOW, new Runnable() {
            @Override public void run() { requested[0]++; }
        });
        check(requested[0] == 1, "A low pool requests discovery once per ranking");
        MusicDiscovery discovery = new MusicDiscovery();
        discovery.request();
        discovery.request();
        List<MusicDiscovery.Query> queries = MusicDiscovery.queries(Collections.<String[]>emptyList(),
                Collections.singletonList("Jazz"), 2026);
        List<MusicDiscovery.Query> noMixes = Collections.emptyList();
        check(discovery.take(queries, noMixes) != null && discovery.take(queries, noMixes) == null,
                "Song-only discovery requests coalesce");
    }

    private static int simulateVideos(int size, int nexts) {
        ForYou feed = new ForYou();
        List<ForYou.Item> pool = new ArrayList<>();
        for (int i = 0; i < size; i++) pool.add(video(i));
        ForYou.Item current = pool.get(0);
        feed.full.shown(current, "initial", NOW);
        Set<String> seen = new HashSet<>();
        seen.add(current.id);
        Random random = new Random(173);
        int repeats = 0;
        for (int i = 1; i <= nexts; i++) {
            long now = NOW + 1000L * i;
            ForYou.Item next = feed.pickNextVideo(pool, current, now, random);
            if (next == null) {
                for (ForYou.Item item : pool)
                    check(item.parent.equals(current.parent) || seen.contains(item.id), "Exhaust all eligible items first");
                next = feed.full.replay(pool, current, now);
                check(next != null, "There is a replay candidate outside the current parent");
                check(!seen.add(next.id), "Replay should be used only after eligible unseen items run out");
                repeats++;
            } else {
                check(seen.add(next.id), "No duplicate when an eligible unseen item remains");
            }
            check(!next.parent.equals(current.parent), "Parent never repeats consecutively");
            feed.full.shown(next, "next" + i, now);
            current = next;
        }
        return repeats;
    }

    private static void simulateSongs(int size) {
        ForYou feed = new ForYou();
        List<ForYou.Item> pool = new ArrayList<>(), history = new ArrayList<>();
        for (int i = 0; i < size; i++) pool.add(song(i));
        Set<String> recordings = new HashSet<>();
        final boolean[] refill = {false};
        Runnable request = new Runnable() {
            @Override public void run() { refill[0] = true; }
        };
        Random random = new Random(73);
        int nextId = size, repeats = 0, artistRuns = 0, albumRepeats = 0;
        for (int played = 0; played < 100; played++) {
            long now = NOW + played * 180_000L;
            ForYou.Item current = history.isEmpty() ? null : history.get(history.size() - 1);
            FullRotation.Choice choice = feed.pickNextVideo(pool, current, now, random, true, request);
            if (refill[0]) {
                // Simulate a successful BD batch and a bounded catalogue. The next call sees the new pool.
                for (int i = 0; i < MusicDiscovery.BATCH_SIZE; i++) {
                    pool.remove(0);
                    pool.add(song(nextId++));
                }
                refill[0] = false;
                if (choice.item == null) choice = feed.pickNextVideo(pool, current, now, random, true, null);
            }
            ForYou.Item next = choice.item;
            check(next != null, "Discovery supplies enough music for a 100-song session");
            if (!recordings.add(next.recording.key)) repeats++;
            if (current != null && next.recording.artist.equals(current.recording.artist)) artistRuns++;
            int sameArtist = 0;
            for (int i = Math.max(0, history.size() - 5); i < history.size(); i++) {
                ForYou.Item prior = history.get(i);
                if (next.recording.album.equals(prior.recording.album)) albumRepeats++;
                if (next.recording.artist.equals(prior.recording.artist)) sameArtist++;
            }
            check(sameArtist <= 1, "At most two songs by an artist in six picks");
            feed.full.shown(next, "song" + played, now);
            history.add(next);
        }
        check(repeats == 0 && artistRuns == 0 && albumRepeats == 0, "Music diversity across the session");
        System.out.println("Music pool " + size + " | " + history.size() + " songs | recordings repeated " + repeats
                + " | consecutive artist runs " + artistRuns + " | album repeats in six " + albumRepeats);
    }

    private static FullRotation.Choice choose(ForYou feed, ForYou.Item item, long now) {
        return feed.pickNextVideo(Collections.singletonList(item), null, now, new Random(12), true, null);
    }

    private static FullRotation.Choice chooseMusic(ForYou feed, ForYou.Item item, long now, Runnable refill) {
        return feed.full.pick(Collections.singletonList(item), null, now, new Random(12), false, true, refill, null);
    }

    private static ForYou.Item video(int i) {
        return item("video" + i, "channel" + i % 8, "genre" + i % 4, "parent" + i / 2, 1, i % 10);
    }

    private static ForYou.Item item(String id, String creator, String genre, String parent, int weight, double rating) {
        return new ForYou.Item(id, creator, genre, "trailer", "tile", 100, 0, 0, weight, parent, null, rating);
    }

    private static ForYou.Item song(int i) {
        return song("song" + i, MusicRules.recording("track " + i, "artist " + i % 8, "album " + i / 24));
    }

    private static ForYou.Item song(String id, MusicRules.Recording recording) {
        return new ForYou.Item(id, id, "music", "music", "music", 100, 0, 1, 1, recording.key, recording, 0);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
