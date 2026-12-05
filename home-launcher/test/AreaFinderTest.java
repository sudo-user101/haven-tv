package com.homeswitch.launcher;

import java.util.Arrays;
import java.util.List;

public final class AreaFinderTest {
    private static String video(String id, String title, String channelId, String channel, String views, String length) {
        return "{\"videoRenderer\":{\"videoId\":\"" + id + "\",\"title\":{\"runs\":[{\"text\":\"" + title + "\"}]},"
                + "\"ownerText\":{\"runs\":[{\"text\":\"" + channel + "\",\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"" + channelId + "\"}}}]},"
                + "\"viewCountText\":{\"simpleText\":\"" + views + " views\"}"
                + (length == null ? "" : ",\"lengthText\":{\"simpleText\":\"" + length + "\"}") + "}}";
    }

    public static void main(String[] args) {
        String page = "var ytInitialData = {\"contents\":[" + String.join(",", Arrays.asList(
                video("aaaaaaaaaa1", "Best brunch in Sandton | restaurant review", "UCaaaaaaaaaaaaaaaaaaaaaa", "Joburg Eats", "12,400", "12:31"),
                video("aaaaaaaaaa2", "Sandton nightlife vlog", "UCbbbbbbbbbbbbbbbbbbbbbb", "Party", "50,000", "8:00"),
                video("aaaaaaaaaa3", "Rosebank food tour #shorts", "UCaaaaaaaaaaaaaaaaaaaaaa", "Joburg Eats", "90,000", "0:45"),
                video("aaaaaaaaaa4", "Dinner at a new Sandton restaurant", "UCaaaaaaaaaaaaaaaaaaaaaa", "Joburg Eats", "3,100", "1:02:10"),
                video("aaaaaaaaaa5", "Tiny cafe review", "UCcccccccccccccccccccccc", "New", "120", "5:00"),
                video("aaaaaaaaaa6", "Live: restaurant stream", "UCdddddddddddddddddddddd", "Live", "900", null))) + "]};";
        String[] words = {"restaurant", "brunch", "dinner", "cafe", "food"};
        List<AreaFinder.Video> parsed = AreaFinder.parse(page);
        check(parsed.size() == 4, "Shorts (<90 s) and live (no length) are skipped: " + parsed.size());
        check(parsed.get(0).channelId.equals("UCaaaaaaaaaaaaaaaaaaaaaa") && parsed.get(0).views == 12400, "channel and views are read");

        AreaFinder f = new AreaFinder();
        List<AreaFinder.Video> fresh = f.add(parsed, words);
        check(fresh.size() == 2, "off-topic and tiny videos are dropped: " + fresh.size());
        check(f.add(parsed, words).isEmpty(), "the same videos aren't added twice");
        check(f.creators().length == 1 && f.creators()[0][1].equals("Joburg Eats"), "a creator with two good videos is followed");
        check(f.videos().get(0).id.equals("aaaaaaaaaa4"), "newest find first");

        String[] queries = {"Sandton restaurant review", "Rosebank restaurant review"};
        check(f.nextQuery(queries).equals(queries[0]) && f.nextQuery(queries).equals(queries[1])
                && f.nextQuery(queries).equals(queries[0]), "searches rotate");
        AreaFinder back = AreaFinder.load(f.save());
        check(back.videos().size() == 2 && back.creators().length == 1, "finds survive a save");
        check(back.nextQuery(queries).equals(queries[1]), "rotation survives a save");
        check(AreaFinder.load("garbage\tline\nv\tx").videos().isEmpty(), "damaged storage is ignored");
        System.out.println("AreaFinderTest: ALL PASSED");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
