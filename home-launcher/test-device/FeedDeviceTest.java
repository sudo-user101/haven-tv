package com.homeswitch.launcher;

import com.homeswitch.ui.KindGlyph;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * Feed parsing and cache-format checks that need Android's own org.json, so they run ON THE TV
 * (via app_process, no app or screen involved): ./scripts/device-test.sh
 */
public class FeedDeviceTest {

    static int pass;

    public static void main(String[] a) throws Exception {
        shelfItems();
        malformedItems();
        titles();
        providers(a[0]);
        // Backoff also runs here, on the TV's own runtime.
        check(Backoff.delayAfter(1) == 5 * 60_000L && Backoff.delayAfter(99) == Backoff.MAX_MS, "backoff on the TV runtime");
        System.out.println("FeedDeviceTest: ALL PASSED (" + pass + " checks)");
    }

    static void shelfItems() throws Exception {
        ShelfItem i = new ShelfItem();
        i.source = "plex"; i.title = "Dune"; i.subtitle = "2024"; i.imageUrl = "/data/x.jpg"; i.logoUrl = "https://l";
        i.previewUrl = "https://p"; i.previewStartMs = 12345; i.youtubeId = "abc"; i.openUri = "plex://x";
        i.openPackage = "com.plexapp.android"; i.kind = "movie";
        ShelfItem b = ShelfItem.fromJson(new JSONObject(i.toJson().toString()));
        check(eq(b.source, "plex") && eq(b.title, "Dune") && eq(b.subtitle, "2024") && eq(b.imageUrl, "/data/x.jpg")
                && eq(b.logoUrl, "https://l") && eq(b.previewUrl, "https://p") && b.previewStartMs == 12345
                && eq(b.youtubeId, "abc") && eq(b.openUri, "plex://x") && eq(b.openPackage, "com.plexapp.android")
                && eq(b.kind, "movie"), "ShelfItem survives a cache round trip");

        // Items saved with missing optional fields (older cache versions) still load, with safe defaults.
        ShelfItem m = ShelfItem.fromJson(new JSONObject("{\"imageUrl\":\"/x.jpg\"}"));
        check(m.title.equals("") && m.subtitle.equals("") && m.youtubeId == null && m.openUri == null
                && m.previewStartMs == 0 && m.kind == null, "missing fields get defaults");
        // Explicit JSON nulls are read as null, not the string "null".
        ShelfItem n = ShelfItem.fromJson(new JSONObject("{\"youtubeId\":null,\"logoUrl\":null,\"kind\":null}"));
        check(n.youtubeId == null && n.logoUrl == null && n.kind == null, "JSON nulls stay null");

        // A corrupt cached list throws (Feeds.load logs it and returns an empty list rather than crashing).
        try { new JSONArray("[{\"title\":\"x\""); check(false, "corrupt cache accepted"); }
        catch (JSONException e) { pass++; }

        // Kind guessing used for the profile-circle badge.
        check(kind("Uzalo", "Season 3 Episode 12", null).equals(KindGlyph.TV), "episode → TV");
        check(kind("Dune: Part Two", "Official Trailer", null).equals(KindGlyph.MOVIE), "trailer → movie");
        check(kind("The Daily", "Podcast", null).equals(KindGlyph.PODCAST), "podcast");
        check(kind("Cat video", "", null).equals(KindGlyph.VIDEO), "anything else → video");
        check(kind("Anything", "", "movie").equals("movie"), "explicit kind wins");
    }

    static void malformedItems() throws Exception {
        JSONArray list = new JSONArray("[null,3,{},[null],[{\"Part\":[null]}],[{\"Part\":[{\"key\":\"/library/part/1\"}]}]]");
        check(JsonItems.object(list, 0, "feed fixture") == null, "null list entry is skipped");
        check(JsonItems.object(list, 1, "feed fixture") == null, "non-object list entry is skipped");
        check(JsonItems.object(list, 2, "feed fixture") != null, "valid sibling is retained");
        check(PlexClient.previewPart(list.getJSONArray(3)) == null, "null Plex media is skipped");
        check(PlexClient.previewPart(list.getJSONArray(4)) == null, "null Plex part is skipped");
        check("/library/part/1".equals(PlexClient.previewPart(list.getJSONArray(5))), "valid Plex part is kept");
    }

    static String kind(String t, String sub, String k) {
        ShelfItem i = new ShelfItem();
        i.title = t; i.subtitle = sub; i.kind = k;
        return i.kind();
    }

    static void titles() {
        // From the documented examples in TrendingClient.showName
        check(eq(TrendingClient.showName("UZALO 186 -190"), "Uzalo"), "showName: episode range, shouted title");
        check(eq(TrendingClient.showName("Skeem Saam Promo 12 NOV 26"), "Skeem Saam"), "showName: promo with date");
        check(eq(TrendingClient.showName("Generations"), "Generations: The Legacy"), "showName: Generations");
        check(TrendingClient.showName("SABC News at 7") == null, "showName: news is not a show");
        check(TrendingClient.showName("Bafana vs Ghana") == null, "showName: sport is not a show");
        check(TrendingClient.showName("#shorts") == null, "showName: hashtags only");
        check(eq(TrendingClient.cleanTrailerTitle("Dune: Part Three | Official Trailer | In Theaters"), "Dune: Part Three"), "trailer title: pipes");
        check(eq(TrendingClient.cleanTrailerTitle("Superman - Official Trailer 2"), "Superman"), "trailer title: numbered");
        check(eq(TrendingClient.cleanTrailerTitle("Trailer"), "Trailer"), "trailer title: never empty");
    }

    /** The bundled registry, checked with the same rules Providers.java applies when loading it. */
    static void providers(String path) throws Exception {
        JSONArray list = new JSONObject(new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8)).getJSONArray("providers");
        check(list.length() > 0, "registry not empty");
        Map<String, String> owner = new HashMap<>();
        java.util.Set<String> kinds = new java.util.HashSet<>(java.util.Arrays.asList("creators", "trailers", "shows", "channel"));
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.getJSONObject(i);
            String name = o.getString("name");
            check(kinds.contains(o.getString("kind")), name + ": known kind (" + o.getString("kind") + ")");
            JSONArray ch = o.getJSONArray("channels");
            check(ch.length() > 0, name + ": has channels");
            for (int j = 0; j < ch.length(); j++) {
                String id = ch.getJSONObject(j).getString("id");
                check(id.matches("UC[A-Za-z0-9_-]{22}"), name + ": channel id looks like a YouTube channel (" + id + ")");
                check(!ch.getJSONObject(j).getString("name").isEmpty(), name + ": channel has a name");
            }
            JSONArray pk = o.getJSONArray("packages");
            for (int j = 0; j < pk.length(); j++) {
                String p = pk.getString(j);
                check(p.matches("[a-zA-Z][\\w]*(\\.[\\w]+)+"), name + ": package name " + p);
                String prev = owner.put(p, name);
                check(prev == null, "package " + p + " claimed by both " + prev + " and " + name);
            }
        }
    }

    static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    static void check(boolean ok, String what) {
        if (!ok) { System.out.println("FAILED: " + what); System.exit(1); }
        pass++;
    }
}
