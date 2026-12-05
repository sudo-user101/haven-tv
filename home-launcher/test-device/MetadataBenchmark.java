package com.homeswitch.launcher;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.json.JSONArray;
import org.json.JSONObject;

/** Host-side entry point for the launcher's actual ladder, parsers and consensus. */
public final class MetadataBenchmark {
    private static final class Coverage {
        int checked, matches, correct, ambiguous, errors, transport, years, genres, ratings, people;

        void record(Credits.Details found, Exception error, String expectedKind) {
            checked++;
            if (error != null) {
                errors++;
                if (error instanceof java.io.IOException && !(error instanceof Net.HttpError)) transport++;
            }
            if (found.kind != null) matches++;
            if (expectedKind.equals(found.kind)) correct++;
            if (found.kindConflict || found.alternateYear > 0) ambiguous++;
            if (found.startYear > 0) years++;
            if (found.genre != null) genres++;
            if (found.rating > 0 || found.tomatoes >= 0) ratings++;
            if (!found.cast.isEmpty() || !found.crew.isEmpty()) people++;
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) throw new IllegalArgumentException("Pass fixture and providers paths");
        boolean selfTest = args.length == 3 && "--self-test".equals(args[2]);
        final boolean keyless = args.length == 3 && "--keyless".equals(args[2]);
        if (args.length == 3 && !keyless && !selfTest) throw new IllegalArgumentException("Unknown option " + args[2]);
        final Map<String, Coverage> sources = new LinkedHashMap<>();
        for (Credits.Source source : Credits.Source.values()) sources.put(source.label, new Coverage());
        JSONObject providers = new JSONObject(new String(Files.readAllBytes(Paths.get(args[1])), StandardCharsets.UTF_8));
        String[][] networks = channels(providers, "shows"), studios = channels(providers, "trailers");
        List<String[]> fixture = new ArrayList<>();
        for (String row : Files.readAllLines(Paths.get(args[0]), StandardCharsets.UTF_8)) {
            if (row.trim().isEmpty() || row.startsWith("#")) continue;
            String[] cols = row.split("\t", -1);
            if (cols.length < 4 || cols.length > 9 || !("movie".equals(cols[0]) || "tv".equals(cols[0]))
                    || Credits.dateYear(cols[1]) == 0 || cols[2].isEmpty() || cols[3].isEmpty())
                throw new IllegalArgumentException("Invalid fixture row: " + row);
            input(cols, networks, studios);
            fixture.add(cols);
        }
        if (fixture.size() != 40) throw new IllegalArgumentException("Expected 40 fixture titles, got " + fixture.size());
        if (selfTest) {
            selfTest(networks, studios);
            System.out.println("Offline resolver self-test passed and all 40 fixture titles validated.");
            return;
        }
        Function<String, String> keys = new Function<String, String>() {
            @Override public String apply(String key) {
                String value = keyless ? null : System.getenv(key.toUpperCase(Locale.ROOT));
                return value == null ? "" : value.trim();
            }
        };
        int total = 0, correct = 0, neutral = 0, years = 0, genres = 0, allGenres = 0, ratings = 0;
        for (final String[] cols : fixture) {
            Credits.TrailerInput input = input(cols, networks, studios);
            MetadataConsensus.Result result = Credits.filmCredits(input, keys, new Credits.Observation() {
                @Override public void source(String name, Credits.Details details, Exception error) {
                    sources.get(name).record(details, error, cols[0]);
                }
            }, null).consensus;
            total++;
            if (cols[0].equals(result.kind)) correct++;
            if (result.kind == null) neutral++;
            if (result.year == Integer.parseInt(cols[1])) years++;
            Set<String> expected = new HashSet<>();
            for (String genre : cols[3].split("\\|")) expected.add(MetadataConsensus.genreName(genre));
            if (result.genres != null) {
                int matching = 0;
                String[] actual = result.genres.split(" · ");
                for (String genre : actual) if (expected.contains(MetadataConsensus.genreName(genre))) matching++;
                if (matching > 0) genres++;
                if (matching == actual.length) allGenres++;
            }
            if (result.rating != null) ratings++;
            System.out.printf(Locale.ROOT, "%-32s expected %-5s %d %-30s got %-7s %-4s %s%n", cols[2], cols[0], Integer.parseInt(cols[1]),
                    cols[3], result.kind == null ? "neutral" : result.kind, result.year == 0 ? "-" : Integer.toString(result.year),
                    (result.genres == null ? "-" : result.genres) + (result.disagreement ? " [disagreement]" : ""));
        }
        System.out.println();
        print("Kind correct", correct, total);
        print("Kind neutral", neutral, total);
        print("Kind correct or neutral", correct + neutral, total);
        print("Year exact", years, total);
        print("Genre with at least one expected label", genres, total);
        print("Genre with all labels expected", allGenres, total);
        print("Rating present", ratings, total);
        System.out.println();
        for (Map.Entry<String, Coverage> entry : sources.entrySet()) {
            Coverage hit = entry.getValue();
            if (hit.checked == 0) {
                System.out.println(entry.getKey() + " — skipped");
                continue;
            }
            System.out.printf(Locale.ROOT,
                    "%s — %d/%d (%.1f%%) kind hits, %d/%d fixture coverage, correct=%d ambiguous=%d, "
                            + "fields year=%d genre=%d rating=%d people=%d, errors=%d transport=%d%n",
                    entry.getKey(), hit.matches, hit.checked, 100.0 * hit.matches / hit.checked, hit.matches, total,
                    hit.correct, hit.ambiguous, hit.years, hit.genres, hit.ratings, hit.people, hit.errors, hit.transport);
        }
        if (correct + neutral != total || years * 100 < total * 95 || allGenres * 100 < total * 95) System.exit(1);
    }

    private static Credits.TrailerInput input(String[] cols, String[][] networks, String[][] studios) {
        String title = cols[2], raw = optional(cols, 5), hint = optional(cols, 4);
        LookupTitle lookup = raw == null ? LookupTitle.catalogue(title) : LookupTitle.parse(raw);
        if (!MetadataMerge.titleMatches(title, 0, lookup.name, 0))
            throw new IllegalArgumentException("Trailer title does not normalize to " + title + " (got " + lookup.name + ")");
        int year = hint == null ? lookup.year : Credits.dateYear(hint);
        if (hint != null && year == 0) throw new IllegalArgumentException("Invalid input year for " + title);
        String id = optional(cols, 6), channel = optional(cols, 7);
        if (id != null && !MusicRules.videoId(id) || channel != null && !channel.matches("UC[\\w-]{22}"))
            throw new IllegalArgumentException("Invalid YouTube fixture ID for " + title);
        return new Credits.TrailerInput(lookup.name, year, false, id, raw, optional(cols, 8), channel, networks, studios);
    }

    private static void selfTest(String[][] networks, String[][] studios) {
        URL.setURLStreamHandlerFactory(new java.net.URLStreamHandlerFactory() {
            @Override public URLStreamHandler createURLStreamHandler(String protocol) {
                return new URLStreamHandler() {
                    @Override protected URLConnection openConnection(URL url) {
                        final String body = sample(url);
                        return new HttpURLConnection(url) {
                            @Override public int getResponseCode() { return body == null ? 404 : 200; }
                            @Override public InputStream getInputStream() {
                                return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
                            }
                            @Override public void connect() { }
                            @Override public void disconnect() { }
                            @Override public boolean usingProxy() { return false; }
                        };
                    }
                };
            }
        });
        Credits.TrailerInput input = new Credits.TrailerInput("Fixture Show", 2024, true, null,
                "Fixture Show | Season 1 | Official Trailer", null, null, networks, studios);
        Credits.Details details = Credits.filmCredits(input, new Function<String, String>() {
            @Override public String apply(String key) { return ""; }
        }, new Credits.Observation() {
            @Override public void source(String name, Credits.Details result, Exception error) {
                if (error != null) throw new IllegalStateException("Offline source failed: " + name, error);
            }
        }, null);
        MetadataConsensus.Result result = details.consensus;
        if (!MetadataConsensus.TV.equals(result.kind) || result.kindSources != 2 || result.year != 2024
                || !"Drama".equals(result.genres) || !"IMDb 8.0".equals(result.rating)
                || details.cast.size() != 1 || !"A summary.".equals(details.overview))
            throw new IllegalStateException("Unexpected offline metadata result");
    }

    private static String sample(URL url) {
        switch (url.getHost()) {
            case "v3.sg.media-imdb.com":
                return "{\"d\":[{\"id\":\"tt12345\",\"l\":\"Fixture Show\",\"qid\":\"tvMiniSeries\",\"y\":2024}]}";
            case "www.imdb.com":
                return !url.getPath().equals("/title/tt12345/") ? null : "<script type=\"application/ld+json\">"
                        + "{\"@type\":\"TVSeries\",\"name\":\"Fixture Show\",\"datePublished\":\"2024-01-01\","
                        + "\"genre\":[\"Drama\"],\"aggregateRating\":{\"ratingValue\":8},"
                        + "\"actor\":{\"@type\":\"Person\",\"name\":\"Sample Actor\"}}</script>";
            case "api.tvmaze.com":
                if (url.getPath().equals("/shows/1")) return "{\"_embedded\":{\"cast\":[],\"crew\":[]}}";
                return "[{\"show\":{\"id\":1,\"name\":\"Fixture Show\",\"premiered\":\"2024-01-01\","
                        + "\"genres\":[\"Drama\"],\"summary\":\"<p>A summary.</p>\"}}]";
            default:
                return null;
        }
    }

    private static String optional(String[] cols, int index) {
        return index >= cols.length || cols[index].isEmpty() ? null : cols[index];
    }

    private static void print(String label, int count, int total) {
        System.out.printf(Locale.ROOT, "%s — %d/%d (%.1f%%)%n", label, count, total, 100.0 * count / total);
    }

    private static String[][] channels(JSONObject root, String kind) throws Exception {
        JSONArray providers = root.getJSONArray("providers");
        List<String[]> channels = new ArrayList<>();
        for (int i = 0; i < providers.length(); i++) {
            JSONObject provider = providers.getJSONObject(i);
            if (!kind.equals(provider.optString("kind"))) continue;
            JSONArray rows = provider.getJSONArray("channels");
            for (int j = 0; j < rows.length(); j++) {
                JSONObject row = rows.getJSONObject(j);
                channels.add(new String[]{row.getString("id"), row.getString("name")});
            }
        }
        return channels.toArray(new String[0][]);
    }
}
