package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class WatchlistTest {
    public static void main(String[] args) {
        String jpeg = "8e14495dce3a43c7b58aef6181aefa27-poster.jpg";
        List<Watchlist.Actor> cast = new ArrayList<>();
        cast.add(new Watchlist.Actor("Actor \"One\"\nJr.", "8e14495dce3a43c7b58aef6181aefa27-cast0.jpg"));
        for (int i = 1; i < 12; i++) cast.add(new Watchlist.Actor("Actor " + i, null));

        Watchlist watchlist = new Watchlist();
        watchlist.add(new Watchlist.Entry("Amélie — Paris", 2001, cast, jpeg, "Netflix", 1));
        watchlist.add(entry("  AMÉLIE   PARIS  ", 2001, 2));
        watchlist.add(entry("AMÉLIE – PARIS", 2024, 3));
        check(watchlist.size() == 2, "Equivalent title and year dedupe, remakes still save");
        check(watchlist.find("amélie paris", 2001).savedAt == 1, "Dedupe preserves the first save");
        check(watchlist.findPlaybackTitle("Amélie — Paris", 0) == null, "Missing years do not pick an arbitrary remake");

        String json = watchlist.save();
        Watchlist restored = Watchlist.load(json);
        check(restored.save().equals(json), "Save and load round-trip");
        check(restored.entries().get(0).year == 2024, "Entries read newest first");
        Watchlist.Entry first = restored.find("Amélie Paris", 2001);
        check(first.cast.size() == 10 && first.cast.get(0).name.equals(cast.get(0).name), "Top ten, escaped actor names");
        check(first.posterFile.equals(jpeg) && first.source.equals("Netflix")
                && first.cast.get(0).photoFile.equals(cast.get(0).photoFile), "Local artwork and verified source survive");

        Watchlist imported = Watchlist.load("[{\"title\":\"Film\",\"year\":2025,\"savedAt\":9,"
                + "\"youtubeId\":\"ABCDEFGHIJK\",\"url\":\"https://example.org/video\","
                + "\"posterFile\":\"https://example.org/poster\","
                + "\"cast\":[{\"name\":\"Actor\",\"photoFile\":\"../../external.jpg\"}]}]");
        String clean = imported.save();
        check(!clean.contains("://") && !clean.contains("ABCDEFGHIJK") && !clean.contains("external.jpg")
                && !clean.contains("\"url\"") && !clean.contains("youtubeId"), "Only local artwork and the watchlist schema are stored");
        check(imported.entries().get(0).posterFile == null && imported.entries().get(0).cast.get(0).photoFile == null,
                "Reject external and non-owned image filenames");
        check(restored.remove(first) && restored.size() == 1, "Remove a saved entry");

        Watchlist capped = new Watchlist();
        Watchlist.Entry displaced = null;
        for (int i = 0; i <= Watchlist.LIMIT; i++) displaced = capped.add(entry("Movie " + i, 2000, i));
        check(capped.size() == Watchlist.LIMIT && displaced.title.equals("Movie 0"), "Cap displaces the oldest title");
        check(Watchlist.load(capped.save()).entries().get(0).title.equals("Movie 200"), "Preserve capacity and order");

        WatchlistSources sources = new WatchlistSources();
        String official = "UCWOA1ZGywLbqmigxE4Qlvuw";
        String studio = "UCq0OueAsdxH6b8nyAspwViw";
        String creator = "UCX6OQ3DkcsbYNE6H8uQQuVA";
        sources.register("Netflix", "channel", official, "Netflix", new String[]{"Netflix"});
        sources.register("Disney+", "channel", studio, "Marvel Entertainment", new String[]{"Disney Plus"});
        sources.register("YouTube", "creators", creator, "Creator", new String[]{"Creator"});
        check("Netflix".equals(sources.source(true, official)), "Verified exact channel ID gets the service label");
        check(sources.source(false, official) == null && sources.source(true, null) == null
                && sources.source(true, official.toLowerCase(java.util.Locale.ROOT)) == null
                && sources.source(true, studio) == null && sources.source(true, creator) == null
                && sources.source(true, "Netflix") == null, "Reject native, missing, mismatched, studio and creator associations");
    }

    private static Watchlist.Entry entry(String title, int year, long savedAt) {
        return new Watchlist.Entry(title, year, Collections.<Watchlist.Actor>emptyList(), null, null, savedAt);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
