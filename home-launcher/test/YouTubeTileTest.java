package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class YouTubeTileTest {
    public static void main(String[] args) {
        String[] songs = {"Song (Official Audio)", "Song (Visualizer)", "Song (Lyric Video)",
                "Song (Official Music Video)", "Song (Official Video)", "Song (Live at Wembley)", "Song (Fan Video)", "Song (Unreleased)"};
        for (String song : songs) check(YouTubeTileRules.musicUpload(song, null, "Artist", false, false), song);
        check(YouTubeTileRules.musicUpload("Untitled", null, "Artist - Topic", false, false), "Topic uploads");
        check(YouTubeTileRules.musicUpload("Untitled", null, "Artist", true, false), "Artist channel uploads");
        check(YouTubeTileRules.musicUpload("Untitled", null, "Uploader", false, true), "Music category");
        check(!YouTubeTileRules.musicUpload("Interstellar Official Trailer", null, "Studio", false, false), "Film trailer");
        String[][] extras = {
                {"Nova - Moonlight | Behind-the-Scenes of the Music Video", "MUSIC_VIDEO"},
                {"Nova - Moonlight (BTS)", "MUSIC_VIDEO"},
                {"Nova - Moonlight (The Making Of)", "MUSIC_VIDEO"},
                {"Nova presents Moonlight (Visual Album Trailer)", "ALBUM"},
                {"Nova – Moonlight EP (Official Trailer)", "ALBUM"},
                {"Nova - Moonlight is out now", ""},
                {"Nova | Studio vlog behind the scenes", ""},
                {"Nova (Official Trailer)", ""}
        };
        for (String[] row : extras) {
            YouTubeTileRules.Extra extra = YouTubeTileRules.musicExtra(row[0], null, "Nova", true, true);
            check(row[1].equals(extra == null ? "" : extra.name()), row[0]);
            check(YouTubeTileRules.musicExtra(row[0], null, "Nova", false, true) == null, "Unverified artist");
        }
        check(!SongVideo.trackTitle(extras[0][0]), "Music BTS stays out of Music");
        check(!SongVideo.trackTitle(extras[4][0]), "Album trailers stay out of Music");
        String awards = "Nova accepts Best New Artist at the GRAMMYs";
        String interview = "Nova interview with the Breakfast Club";
        String documentary = "Nova documentary excerpt";
        check(YouTubeTileRules.artistMoment(awards, 1500, "Nova", true, true, false, false)
                == YouTubeTileRules.Extra.MOMENT, "Award speech");
        check(YouTubeTileRules.artistMoment(interview, 60, "Nova", true, false, true, false)
                == YouTubeTileRules.Extra.INTERVIEW, "Interview");
        check(YouTubeTileRules.artistMoment(documentary, 1500, "Nova", true, false, false, true)
                == YouTubeTileRules.Extra.DOCUMENTARY, "Documentary excerpt");
        check(YouTubeTileRules.artistMoment(awards, 1501, "Nova", true, true, false, false) == null, "Over 25 minutes");
        check(YouTubeTileRules.artistMoment(awards, 900, "Other artist", true, true, false, false) == null, "Artist must be mentioned");
        check(YouTubeTileRules.artistMoment(awards, 900, "Nova", false, true, false, false) == null, "Award channel must be verified");
        for (String title : new String[]{awards, interview, documentary, "Nova Performs at the GRAMMYs"})
            check(!SongVideo.trackTitle(title), "Artist moment stays out of Music: " + title);

        for (String cue : new String[]{"behind-the-scenes", "making of", "featurette", "set visit"}) {
            String video = "Interstellar | " + cue;
            check(YouTubeTileRules.filmExtra(video, 60, "Interstellar", true, true), video);
            check(!YouTubeTileRules.filmExtra(video, 60, "Interstellar", false, true), "Requires watchlist or like");
            check(!YouTubeTileRules.filmExtra(video, 60, "Interstellar", true, false), "Requires official channel");
            check(!YouTubeTileRules.filmExtra(video, 1201, "Interstellar", true, true), "Over 20 minutes");
            check(!YouTubeTileRules.filmExtra(video, 59, "Interstellar", true, true), "Under one minute");
            check(!YouTubeTileRules.filmExtra(video, 90, "Inception", true, true), "Wrong title");
        }
        check(!YouTubeTileRules.filmExtra("This Is Us | Featurette", 120, "Us", true, true), "Short titles require title placement");
        check(YouTubeTileRules.filmExtra("Us | Featurette", 120, "Us", true, true), "Short title in title position");
        check(!YouTubeTileRules.Extra.FILM.music(), "Film extras do not count against music cap");
        check("Behind the scenes · Interstellar".equals(YouTubeTileRules.Extra.FILM.label("Interstellar")), "Film pill label");

        DailyRotation day = new DailyRotation();
        List<String> ranked = new ArrayList<>();
        Set<String> music = new HashSet<>();
        for (int i = 0; i < 90; i++) {
            String id = "item-" + i;
            ranked.add(id);
            if (i < 40) music.add(id);
        }
        day.startYouTubeDay("today", ranked, music);
        checkDay(day, ranked, music, 40, 6);
        day.startYouTubeDay("tomorrow", ranked.subList(35, 53), music);
        checkDay(day, ranked, music, 15, 2);

        DailyRotation late = new DailyRotation();
        late.startYouTubeDay("today", ranked.subList(40, 80), music);
        check(late.addYouTubeExtras(ranked.subList(0, 20), music), "Late discoveries enter the day set");
        checkDay(late, ranked, music, 40, 6);
        check(!late.addYouTubeExtras(ranked.subList(20, 40), music), "Late arrivals cannot reuse music slots");

        Set<String> films = java.util.Collections.singleton("film-extra");
        check(late.addYouTubeFilm("film-extra", "item-40", films), "Film extra can take its parent's unused slot");
        check(late.inSet("film-extra") && !late.inSet("item-40"), "Only one item per film parent");

        int served = 0;
        for (int i = 1; i <= 100; i++) {
            boolean extra = day.youtubeMusicAllowed();
            if (extra && i <= 50) served++;
            day.youtubePicked(extra);
            day = DailyRotation.load(day.save());
            String persisted = day.save().split("youtubePicks\\t")[1].split("\\n")[0];
            int musicInWindow = persisted.replace("0", "").length();
            check(musicInWindow <= YouTubeTileRules.musicLimit(Math.min(i, 50)), "Sliding cap at pick " + i);
        }
        check(served == 7, "Up Next can serve 7 extras in its first 50 picks");
    }

    private static void checkDay(DailyRotation day, List<String> ranked, Set<String> music, int total, int extras) {
        int size = 0, count = 0;
        for (String id : ranked) if (day.inSet(id)) {
            size++;
            if (music.contains(id)) count++;
        }
        check(size == total && count == extras && count <= YouTubeTileRules.musicLimit(size), "Daily cap");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
