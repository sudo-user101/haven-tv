package com.homeswitch.launcher;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class MusicVarietyTest {
    public static void main(String[] args) {
        mornings();
        crossGenre();
        discoveryCadence();
        canonicalUploads();
        mixLookAhead();
        System.out.println("Music variety, canonical uploads and mix prefetch passed");
    }

    private static void mornings() {
        ForYou feed = new ForYou();
        String scope = "guest";
        long salt = 48151623L;
        List<ForYou.Item> pool = new ArrayList<>();
        Set<String> liked = new HashSet<>();
        String[] genres = {"Soul", "R&B", "Pop", "Rock", "Country", "Chill Hip-Hop"};
        for (String genre : genres) for (int i = 0; i < 95; i++) {
            String title = genre + " Track " + i, artist = genre + " Artist " + i;
            MusicRules.Recording recording = MusicRules.knownRecording(title, artist, null, null);
            MusicSequence.Song song = MusicSequence.infer(genre, 2, null, 0, null, recording.artist, "Track " + i, null);
            ForYou.Item item = new ForYou.Item(title, artist, genre, "music", MusicRules.PACKAGE,
                    0, 0, 1, 1, recording.key, recording, 0, song);
            pool.add(item);
            if (i % 4 == 0) {
                feed.applyVote(new ForYou.Vote(item.id, 1, 0));
                liked.add(item.id);
            }
        }
        List<MusicGenre.Family> leads = new ArrayList<>();
        Set<String> previous = Collections.emptySet();
        int totalLikes = 0, totalLead = 0;
        LocalDate start = LocalDate.of(2026, 11, 2);
        for (int day = 0; day < 14; day++) {
            long now = start.plusDays(day).atTime(7, 0).atZone(MusicSequence.ZONE).toInstant().toEpochMilli();
            MusicSequence.Window window = MusicSequence.window(now, true, false);
            ForYou.Item current = null;
            Set<String> heard = new HashSet<>();
            boolean wasLiked = false;
            for (int pick = 0; pick < 18; pick++, now += 120_000) {
                FullRotation.Choice choice = feed.full.pickMusic(pool, current, now, scope, salt, window, true, true, null);
                check(choice.item != null, "Morning pool exhausted");
                ForYou.Item next = choice.item;
                check(MusicVariety.fits(window.target, next.song), "Morning band");
                boolean isLiked = liked.contains(next.id);
                check(!isLiked || !wasLiked, "Liked songs must be spaced");
                check(!previous.contains(next.id) || isLiked, "Consecutive morning repeated an unliked song");
                heard.add(next.id);
                totalLikes += isLiked ? 1 : 0;
                feed.full.promoteMusic(choice, current, window, now, scope, salt);
                feed.full.musicHeard(next, window);
                wasLiked = isLiked;
                current = next;
            }
            MusicVariety.Part part = feed.full.variety.part(window.day, window.target);
            check(part.lead != null && pool.stream().anyMatch(new java.util.function.Predicate<ForYou.Item>() {
                @Override public boolean test(ForYou.Item item) {
                    return item.song.genreFamily == part.lead && MusicVariety.fits(window.target, item.song);
                }
            }), "Lead must be present and mood-true");
            for (int offset = 1; offset <= Math.min(2, day); offset++)
                check(leads.get(day - offset) != part.lead, "Lead repeated within two days");
            totalLead += part.leadPicks;
            leads.add(part.lead);
            previous = heard;
        }
        int weekdayMatches = 0;
        for (int i = 0; i < 7; i++) if (leads.get(i) == leads.get(i + 7)) weekdayMatches++;
        check(weekdayMatches <= 1, "Morning leads appeared tied to weekdays: " + leads);
        check(totalLikes >= 36 && totalLikes <= 45, "Liked share should be near 1/6: " + totalLikes);
        check(totalLead >= 164 && totalLead <= 202, "Star share should be 65–80%: " + totalLead);
    }

    private static void crossGenre() {
        MusicRadio.Artist seed = new MusicRadio.Artist(1, "Favourite");
        MusicRadio.Artist neighbour = new MusicRadio.Artist(2, "Related");
        MusicRadio.Track track = new MusicRadio.Track(neighbour, "Song", 180, 0, null);
        track.crossGenreSeeds.put(seed, new MusicSequence.Song(2, "Hip-Hop", null, "favourite", null));
        Set<String> seeds = Collections.singleton("favourite");
        MusicSequence.Song compatible = new MusicSequence.Song(2, "R&B", null, "related", null);
        MusicSequence.Song blocked = new MusicSequence.Song(2, "Gospel", null, "related", null);
        MusicSequence.Song energetic = new MusicSequence.Song(3, "R&B", null, "related", null);
        Discovery.Tag tag = MusicRadio.crossGenreTag(track, compatible, MusicSequence.Target.MORNING, seeds);
        check(tag != null && "Because you like Favourite".equals(tag.explanation()), "Cross-genre explanation");
        check(MusicRadio.crossGenreTag(track, blocked, MusicSequence.Target.MORNING, seeds) == null, "BR matrix");
        check(MusicRadio.crossGenreTag(track, energetic, MusicSequence.Target.MORNING, seeds) == null, "Mood band");
        MusicRadio.Track second = new MusicRadio.Track(neighbour, "Song 2", 180, 0, null);
        MusicRadio.Track third = new MusicRadio.Track(neighbour, "Song 3", 180, 0, null);
        track.genre = "Pop";
        second.genre = "Christian";
        third.genre = "Gospel";
        String majority = MusicRadio.majorityGenre(Arrays.asList(track, second, third));
        check(MusicGenre.family(MusicRadio.sacredGenre("Pop", majority)) == MusicGenre.Family.SACRED,
                "Christian and Gospel top tracks correct the Pop tag");
        check(MusicRadio.majorityGenre(Arrays.asList(track, second)) == null, "A tie is not a majority");
    }

    private static void discoveryCadence() {
        ForYou feed = new ForYou();
        feed.full.favouriteArtists(Collections.singletonList("1|Favourite"));
        MusicRadio.Artist seed = new MusicRadio.Artist(1, "Favourite");
        MusicSequence.Song origin = new MusicSequence.Song(2, "Hip-Hop", null, "favourite", null);
        List<ForYou.Item> pool = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            MusicRadio.Artist artist = new MusicRadio.Artist(i + 2, "Neighbour " + i);
            MusicRadio.Track track = new MusicRadio.Track(artist, "Song " + i, 180, 0, null);
            track.genre = "R&B";
            track.shelves.add(MusicRadio.Shelf.DISCOVER);
            if (i % 2 == 0) track.crossGenreSeeds.put(seed, origin);
            MusicRules.Recording recording = MusicRules.knownRecording(track.title, artist.name, null, null);
            MusicSequence.Song song = new MusicSequence.Song(2, track.genre, null, recording.artist, track.title);
            ForYou.Item item = new ForYou.Item(track.key, artist.name, track.genre, "music", MusicRules.PACKAGE,
                    0, 0, 1, 1, recording.key, recording, 0, song);
            item.radio = track;
            pool.add(item);
        }
        long now = LocalDate.of(2026, 11, 2).atTime(7, 0).atZone(MusicSequence.ZONE).toInstant().toEpochMilli();
        MusicSequence.Window window = MusicSequence.window(now, true, false);
        ForYou.Item current = null;
        for (int i = 0; i < 18; i++) {
            FullRotation.Choice choice = feed.full.pickMusic(pool, current, now, "guest", 21, window, true, true, null);
            check(choice.item != null, "Discovery candidates available");
            feed.full.promoteMusic(choice, current, window, now, "guest", 21);
            current = choice.item;
        }
        MusicVariety.Part part = feed.full.variety.part(window.day, window.target);
        check(part.discoveries == 18 && part.crossGenre == 6, "About one in three Discover picks is cross-genre");
    }

    private static void canonicalUploads() {
        String[] labels = {"(Official Video)", "[Fan Video]", "(Audio with Picture)", "- Audio",
                "(Live)", "Live at Wembley", "[Live at Wembley] (Official Video)", "(Unreleased)"};
        for (String label : labels) {
            SongMatch.Upload upload = new SongMatch.Upload("Fan Channel", "Artist — Song " + label, null);
            check("Artist".equals(upload.artist) && "Song".equals(upload.title), "Canonical upload: " + label);
            check(upload.live == label.contains("Live"), "Live flag: " + label);
        }
        SongMatch.Upload cleaned = new SongMatch.Upload("Artist - Topic", "Song", "Artist - Song (Official Audio)");
        check("Artist".equals(cleaned.artist) && "Song".equals(cleaned.title), "Topic upload");
    }

    private static void mixLookAhead() {
        MixTracklist.Track first = new MixTracklist.Track(0, "Artist", "Opening", .9);
        MixTracklist.Track next = new MixTracklist.Track(60_000, "Another Artist", "Next", .9);
        MixTracklist list = new MixTracklist(Arrays.asList(first, next), .9);
        check(list.at(0, 120_000) == first, "Current track available at playback start");
        check(list.upcoming(39_999, 120_000) == null, "Outside look-ahead");
        check(list.upcoming(40_000, 120_000) == next, "Next track prefetches 20 seconds before boundary");
        check(list.at(60_000, 120_000) == next && list.upcoming(60_000, 120_000) == null, "Crossed boundary");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
