package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

public final class MusicRulesTest {
    private static final String SETTINGS = "settings", MUSIC = MusicRules.PACKAGE;

    public static void main(String[] args) {
        routes();
        migration();
        pools();
        uploadAndCookies();
        System.out.println("Music rules passed.");
    }

    private static void routes() {
        check(!MusicRules.privatePlayback(ViewingModes.DEFAULT), "Just Me uses the app");
        for (String mode : Arrays.asList("wife", "guest", "person_1", "custom_1"))
            check(MusicRules.privatePlayback(mode), mode + " uses Haven");
    }

    private static void migration() {
        List<String> original = Arrays.asList("plex", SETTINGS, "youtube", "sabc");
        List<String> expected = Arrays.asList("plex", MUSIC, "youtube", "sabc");
        List<String> migrated = MusicRules.migrateDock(original, SETTINGS, true, false);
        check(migrated.equals(expected) && !migrated.contains(SETTINGS), "Settings gives its slot to Music");
        check(MusicRules.migrateDock(migrated, SETTINGS, true, true) == migrated, "migration is idempotent");
        check(MusicRules.migrateDock(original, SETTINGS, false, false) == original, "nothing moves without Music");
        check(MusicRules.migrateDock(original, SETTINGS, true, true) == original, "later owner edits survive");
        check(MusicRules.migrateDock(Arrays.asList("plex", SETTINGS, "youtube", MUSIC), SETTINGS, true, false)
                .equals(Arrays.asList("plex", MUSIC, "youtube")), "an existing Music tile is moved without duplication");
        check(MusicRules.migrateDock(Arrays.asList("plex", MUSIC, "youtube", SETTINGS, "sabc"), SETTINGS, true, false)
                .equals(Arrays.asList("plex", "youtube", "sabc", MUSIC)), "keeps the Settings index when Music was earlier");
        List<String> customised = Arrays.asList("plex", "youtube");
        check(MusicRules.migrateDock(customised, SETTINGS, true, false) == customised, "no Settings slot to migrate");
        check(MusicRules.appsRowStartsWithSettings(migrated, SETTINGS), "Settings leads Apps");
        check(!MusicRules.appsRowStartsWithSettings(original, SETTINGS), "Settings doesn't appear twice");
    }

    private static void pools() {
        List<String> none = Collections.emptyList();
        List<String> normal = Arrays.asList("normal");
        List<String> wife = pool(Arrays.asList("a", "b", "c"), Arrays.asList("g", "h"),
                Arrays.asList("g", "related"), Arrays.asList("played"), normal);
        check(wife.equals(Arrays.asList("a", "b", "g", "c", "h", "related", "played")), "two favourites per genre song");
        check(pool(none, Arrays.asList("guest genre"), none, Arrays.asList("guest play"), normal)
                .equals(Arrays.asList("guest genre", "guest play")), "Guest uses only its pool");
        check(pool(none, none, none, Arrays.asList("owner play"), normal)
                .equals(Arrays.asList("owner play")), "Just Me can seed from its own plays");
        check(pool(none, none, none, none, normal).equals(normal), "normal music is the empty-mode fallback");

        ModeTastes tastes = new ModeTastes();
        tastes.musicGenres.add("worship");
        check(ModeTastes.load(tastes.save()).musicGenres.contains("worship"), "music tastes persist");
        check(ModeTastes.load("{\"artists\":[\"old choice\"]}").musicGenres.isEmpty(), "old tastes still load");
        ForYou owner = new ForYou(), guest = new ForYou();
        guest.rememberMusic("guest play", "guest song");
        check(owner.music.isEmpty(), "guest replay history is private to its For You store");
        guest.resetImplicit();
        check(guest.music.isEmpty(), "For You reset clears replay history");
    }

    private static List<String> pool(List<String> favourites, List<String> genres, List<String> related,
                                     List<String> played, List<String> normal) {
        return MusicRules.pool(favourites, genres, related, played, normal, new Function<String, String>() {
            @Override public String apply(String id) { return id; }
        }, 150);
    }

    private static void uploadAndCookies() {
        check(MusicRules.musicUpload("Act - Track (Official Video)", null), "official track");
        check(MusicRules.musicUpload("Track (Live)", null), "live performance");
        check(!MusicRules.musicUpload("Act - Album Trailer", null), "promo excluded");
        check(!MusicRules.musicUpload("Act - Something", null), "ambiguous uploads excluded");
        check(MusicRules.songTitle("Act - Track (Official Video)", "Act").equals("Track"), "song label");
        check(MusicRules.accountCookies("PREF=1; SAPISID=abc"), "recognizes Google auth");
        check(MusicRules.accountCookies("__Secure-3PSIDTS=abc"), "recognizes secure variants");
        check(!MusicRules.accountCookies("PREF=SID; VISITOR_INFO1_LIVE=1"), "ignores anonymous cookies");
    }

    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
}
