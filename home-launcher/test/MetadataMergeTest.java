package com.homeswitch.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

final class MetadataMergeTest {
    public static void main(String[] args) {
        MetadataMerge.Fields preferred = new MetadataMerge.Fields();
        preferred.startYear = 2020;
        preferred.genre = "Drama";
        preferred.rating = 7.9;
        preferred.statusKnown = true;
        MetadataMerge.Fields lower = new MetadataMerge.Fields();
        lower.startYear = 2021;
        lower.genre = "Comedy";
        lower.rating = 9.5;
        lower.imdb = true;
        lower.tomatoes = 91;
        lower.minutes = 47;
        lower.ended = lower.statusKnown = true;
        lower.endYear = 2023;
        preferred.fillGaps(lower);
        check(preferred.startYear == 2020 && "Drama".equals(preferred.genre) && preferred.rating == 7.9 && !preferred.imdb,
                "lower source cannot replace known fields or rating attribution");
        check(preferred.tomatoes == 91 && preferred.minutes == 47, "lower source fills missing fields");
        check(!preferred.ended && preferred.endYear == 0, "running status takes priority");
        MetadataMerge.Fields empty = new MetadataMerge.Fields();
        empty.fillGaps(lower);
        check(empty.rating == 9.5 && empty.imdb && empty.ended && empty.endYear == 2023, "copy rating and status together");
        check(MetadataMerge.titleMatches("The Wife", 2021, "The Wife", 2021)
                && !MetadataMerge.titleMatches("The Wife", 2021, "The Wife", 2017)
                && !MetadataMerge.titleMatches("The Wife", 2021, "The Wife of Monte Cristo", 2021), "identity checks");

        List<String[]> actors = new ArrayList<>();
        append(actors, new String[]{"Zoë Actor", "First character", null});
        append(actors, new String[]{"Next Actor", null, "preferred.jpg"});
        append(actors, new String[]{"Zoe Actor", "Different character", "filled.jpg"});
        append(actors, new String[]{"Last Actor", null, null});
        append(actors, new String[]{"Next Actor", "Second character", "discarded.jpg"});
        check(actors.size() == 2 && actors.get(0)[0].equals("Zoë Actor") && actors.get(1)[0].equals("Next Actor"), "billing order and cap");
        check("First character".equals(actors.get(0)[1]) && "filled.jpg".equals(actors.get(0)[2]), "fill photo only");
        check("Second character".equals(actors.get(1)[1]) && "preferred.jpg".equals(actors.get(1)[2]), "fill character at capacity");
        System.out.println("Title metadata source priority passed.");
    }

    private static void append(List<String[]> people, String[] row) {
        MetadataMerge.append(people, row, 2, new Function<String[], String>() {
            @Override public String apply(String[] credit) { return MetadataMerge.name(credit[0]); }
        }, new BiConsumer<String[], String[]>() {
            @Override public void accept(String[] existing, String[] added) {
                existing[1] = MetadataMerge.first(existing[1], added[1]);
                existing[2] = MetadataMerge.first(existing[2], added[2]);
            }
        });
    }

    private static void check(boolean ok, String text) {
        if (!ok) throw new AssertionError(text);
    }
}
