package com.homeswitch.launcher;

public final class ModeTastesTest {
    public static void main(String[] args) {
        ModeTastes empty = ModeTastes.load(null);
        check(empty.empty(), "nothing saved = empty tastes (today's behaviour)");
        check(ModeTastes.load("{not json").empty(), "damaged data is ignored");

        ModeTastes t = new ModeTastes();
        t.interests.add("faith");
        t.genres.add("Romance");
        t.discover.add("oprah");
        check(t.add(true, new ModeTastes.Title(0, 82, "Grey's Anatomy", 2005, null)), "a TVmaze show can be added");
        check(!t.add(true, new ModeTastes.Title(0, 82, "Grey's Anatomy", 2005, null)), "the same show isn't added twice");
        check(!t.add(false, new ModeTastes.Title(0, 82, "No id", 2020, null)), "a movie needs a TMDB id");
        check(t.add(false, new ModeTastes.Title(313369, 0, "La La Land", 2016, "../../etc/passwd")), "a TMDB movie can be added");
        check(t.favouriteMovies.get(0).posterFile == null, "unsafe poster file names are dropped");

        check(empty.livesWithMe && empty.leavesAt == -1, "old profiles use the clock");
        t.livesWithMe = false;
        t.leavesAt = 16 * 60 + 30;
        ModeTastes back = ModeTastes.load(t.save());
        check(!back.livesWithMe && back.leavesAt == 990, "visitor settings round trip");
        check(ModeTastes.load("{\"livesWithMe\":false,\"leavesAt\":1050}").leavesAt == 1050,
                "settings can be pushed as JSON");
        check(back.interests.contains("faith") && back.genres.contains("Romance") && back.discover.contains("oprah"), "choices survive a save");
        check(back.favouriteShows.size() == 1 && back.favouriteShows.get(0).year == 2005, "shows survive a save");
        check(back.favouriteMovies.size() == 1 && back.favouriteMovies.get(0).tmdbId == 313369, "movies survive a save");
        check(!back.save().contains("http"), "no links are stored");
        check(ModeTastes.scope("p1", ViewingModes.DEFAULT).equals("p1"), "Just Me uses the profile's own For You");
        check(!ModeTastes.scope("p1", "wife").equals("p1"), "other modes learn separately");
        System.out.println("ModeTastesTest: ALL PASSED");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
