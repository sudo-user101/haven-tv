package com.homeswitch.launcher;

final class LookupTitleTest {
    public static void main(String[] args) {
        check("Gatto Trailer #1 (2027)", "Gatto", 2027);
        check("RESIDENT EVIL Creator Deep Dive With Filmmakers", "RESIDENT EVIL", 0);
        check("Dune: Part Three | Official Trailer | In Theaters", "Dune: Part Three", 0);
        check("Superman - Official Trailer 2", "Superman", 0);
        check("Percy - The Lightning Thief - Official Trailer (2010)", "Percy - The Lightning Thief", 2010);
        check("Percy - Sea of Monsters | Official Trailer (2013)", "Percy - Sea of Monsters", 2013);
        check("“The Last of Us” Season 2 Trailer - HBO Max", "The Last of Us", 0);
        check("Severance Season 2 Preview | Apple TV+", "Severance", 0);
        check("Fallout Episode 4 Preview — Prime Video", "Fallout", 0);
        check("Mission: Impossible – Final Trailer #2 (2025)", "Mission: Impossible", 2025);
        check("   'Knives Out'    Official Teaser   (2019)  ", "Knives Out", 2019);
        check("Selling Sunset Season 8 | Official Trailer", "Selling Sunset", 0);
        check("Chernobyl Limited Series | Official Trailer", "Chernobyl", 0);
        check("Stranger Things 5 | Netflix", "Stranger Things 5", 0);
        check("Ocean's Eleven (2001) - Official Trailer", "Ocean's Eleven", 2001);
        check("Spider-Man: Brand New Day ( 2026 ) Official Trailer", "Spider-Man: Brand New Day", 2026);
        check("1917 (2019) FINAL TRAILER", "1917", 2019);
        check("Breaking Bad (2008) | AMC", "Breaking Bad", 2008);
        check("Official Wicked Teaser", "Wicked", 0);
        check("Trailer Park Boys", "Trailer Park Boys", 0);
        check(null, "", 0);
        if (!"Percy - Sea of Monsters".equals(LookupTitle.catalogue("Percy - Sea of Monsters").name))
            throw new AssertionError("Catalogue titles keep subtitle separators");
        if (!LookupTitle.laterSeason("Name | Season 2 (2026)") || !LookupTitle.laterSeason("Name | S10E1")
                || LookupTitle.laterSeason("Name | Season 1 (2026)")) throw new AssertionError("Season year hints");
        System.out.println("LookupTitleTest passed");
    }

    private static void check(String input, String name, int year) {
        LookupTitle actual = LookupTitle.parse(input);
        if (!name.equals(actual.name) || year != actual.year)
            throw new AssertionError(input + ": expected " + name + " / " + year
                    + ", got " + actual.name + " / " + actual.year);
    }
}
