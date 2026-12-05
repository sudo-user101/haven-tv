package com.homeswitch.launcher;

import com.homeswitch.ui.KindGlyph;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.function.Function;

/**
 * Resolves and caches title metadata for View More and the clock pill.
 * Creator videos continue to use their YouTube channel and collaborator credits.
 */
final class Credits {
    static final int CAST_LIMIT = 5, CREW_LIMIT = 2;
    static final String ACTOR = "Starring", DIRECTOR = "Directed by", PRODUCER = "Produced by", WRITER = "Written by";
    static final long TTL = 30 * 86_400_000L;
    private static final Object[] TITLE_LOCKS = new Object[16];
    static {
        for (int i = 0; i < TITLE_LOCKS.length; i++) TITLE_LOCKS[i] = new Object();
    }

    private Credits() { }

    static final class Person {
        String name, role, photo, character;
        JSONObject json() throws Exception { return new JSONObject().put("name", name).put("role", role).put("photo", photo == null ? "" : photo).put("character", character); }
        static Person of(JSONObject o) {
            Person p = new Person();
            p.name = o.optString("name"); p.role = o.optString("role");
            String ph = o.optString("photo", ""); p.photo = ph.isEmpty() ? null : ph;
            p.character = character(o, "character");
            return p;
        }
    }

    static final class Details extends MetadataMerge.Fields {
        final List<Person> people = new ArrayList<>();
        final List<Person> cast = new ArrayList<>(), crew = new ArrayList<>();
        String uploadDate;
        String simklLink, kind, titleId;
        boolean kindConflict;
        int alternateYear;
        MetadataConsensus.Result consensus;
        long checkedAt;
        int configuration;
        boolean retry;
        long views, tmdbCollection;
        final java.util.Set<String> creditedCreators = new java.util.LinkedHashSet<>();

        boolean hasMetadata() {
            return !people.isEmpty() || !cast.isEmpty() || !crew.isEmpty() || overview != null
                    || uploadDate != null || views > 0 || startYear > 0 || genre != null || rating > 0 || tomatoes >= 0;
        }

        void dates(JSONObject source, String start, String end) {
            int first = dateYear(source.optString(start));
            if (first > 0 && startYear == 0) startYear = first;
            String status = source.optString("status");
            statusKnown |= !status.isEmpty();
            if ("Ended".equalsIgnoreCase(status) || "Canceled".equalsIgnoreCase(status)
                    || "Cancelled".equalsIgnoreCase(status)) {
                ended = true;
                if (endYear == 0) endYear = dateYear(source.optString(end));
            }
        }
    }

    static int dateYear(String date) {
        return date != null && date.matches("[0-9]{4}(?:-[0-9]{2}-[0-9]{2}(?:T.*)?)?")
                ? Integer.parseInt(date.substring(0, 4)) : 0;
    }

    // Wikimedia asks automated clients for a descriptive User-Agent; nothing personal is sent.
    static Map<String, String> wikiHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", "BedroomTV/1.0 (home-screen launcher)");
        h.put("Accept", "application/json");
        return h;
    }

    /** Blocking; call off the main thread. Empty list when nothing useful was found. */
    static Details lookup(Context c, ShelfItem it) {
        Details out = new Details();
        if (it == null) return out;
        String kind = it.kind();
        boolean film = KindGlyph.MOVIE.equals(kind) || KindGlyph.TV.equals(kind);
        if (!film && it.youtubeId == null) return out;
        return film ? lookupTrailer(c, it, null) : lookupRecord(c, it, false, "yt|" + it.youtubeId, null);
    }

    private static String titleKey(ShelfItem item) {
        LookupTitle title = item.catalogueTitle();
        int year = item.lookupYear(title);
        return title.name.isEmpty() ? null : "title6|" + norm(title.name) + "|" + year;
    }

    static JSONObject cachedTitle(Context c, ShelfItem item) {
        String key = titleKey(item);
        if (key == null) return null;
        try {
            SharedPreferences prefs = c.getSharedPreferences(MetadataPrefs.CREDITS, Context.MODE_PRIVATE);
            String saved = prefs.getString(key, null);
            if (saved == null) {
                LookupTitle title = item.catalogueTitle();
                String identity = norm(title.name) + "|" + item.lookupYear(title);
                saved = prefs.getString("title5|" + identity, null);
                if (saved == null) saved = prefs.getString("title4|" + identity, null);
                if (saved == null) saved = prefs.getString("title3|" + identity, null);
                if (saved == null) saved = prefs.getString("title2|" + item.kind() + "|" + identity, null);
            }
            return saved == null ? null : new JSONObject(saved);
        } catch (Exception ignored) { return null; }
    }

    interface Progress { void update(MetadataConsensus.Result result); }

    static Details lookupTrailer(Context c, ShelfItem item, Progress progress) {
        String key = titleKey(item);
        if (key == null) return new Details();
        Object lock = TITLE_LOCKS[(key.hashCode() & Integer.MAX_VALUE) % TITLE_LOCKS.length];
        synchronized (lock) { return lookupRecord(c, item, true, key, progress); }
    }

    private static Details lookupRecord(Context c, ShelfItem it, boolean film, String key, Progress progress) {
        Details out = new Details();
        String kind = it.kind();
        LookupTitle title = it.catalogueTitle();
        String name = title.name;
        int year = film ? it.lookupYear(title) : 0;
        SharedPreferences p = c.getSharedPreferences(MetadataPrefs.CREDITS, Context.MODE_PRIVATE);
        String cached = p.getString(key, null);
        final Map<String, String> keys = film ? Feeds.get(c).trending.titleKeys() : Collections.<String, String>emptyMap();
        int configuration = keys.hashCode();
        Details previous = null;
        if (cached != null) {
            try {
                previous = read(new JSONObject(cached));
                long ttl = previous.retry ? 60 * 60_000L : film || previous.hasMetadata() ? TTL : 86_400_000L;
                if ((!film || previous.configuration == configuration)
                        && System.currentTimeMillis() - previous.checkedAt < ttl) return previous;
            } catch (Exception ignored) { }
        }
        if (Net.offline()) {
            if (film && previous == null) {
                JSONObject saved = cachedTitle(c, it);
                if (saved != null) previous = read(saved);
            }
            return previous == null ? out : previous;
        }
        try {
            if (!film) out.people.addAll(youtube(out, it.youtubeId, it.title));
            else {
                TrailerInput input = new TrailerInput(name, year, KindGlyph.TV.equals(kind), it.youtubeId,
                        it.trailerTitle == null ? it.title : it.trailerTitle, it.trailerDescription,
                        it.channelId, Providers.get(c).channels("shows"), Providers.get(c).channels("trailers"));
                out = filmCredits(input, new Function<String, String>() {
                            @Override public String apply(String name) { return keys.get(name); }
                        }, null, progress);
                if (out.startYear == 0) out.startYear = year;
                out.people.addAll(out.cast);
                out.people.addAll(out.crew);
                if (progress != null) progress.update(out.consensus);
                Net.titleTimeouts(true);
                try {
                    for (Person person : out.people) if (person.photo == null) person.photo = imdbPhoto(person.name);
                } finally { Net.titleTimeouts(false); }
            }
        } catch (Exception e) {
            // network trouble (e.g. Wikidata's rate limit): don't remember it as "nobody"
            android.util.Log.w("HomeLauncher", "Credits lookup failed (" + e.getClass().getSimpleName() + ")");
            return out;
        }
        out.checkedAt = System.currentTimeMillis();
        out.configuration = configuration;
        try {
            JSONObject record = new JSONObject().put("at", out.checkedAt)
                    .put("configuration", configuration).put("retry", out.retry)
                    .put("genre", out.genre).put("rating", out.rating).put("imdb", out.imdb)
                    .put("tomatoes", out.tomatoes).put("minutes", out.minutes).put("availability", out.availability).put("sourceLink", out.simklLink)
                    .put("consensus", consensusJson(out.consensus)).put("tmdbCollection", out.tmdbCollection)
                    .put("creditedCreators", new JSONArray(out.creditedCreators))
                    .put("people", peopleJson(out.people)).put("cast", peopleJson(out.cast))
                    .put("crew", peopleJson(out.crew)).put("overview", out.overview).put("poster", out.poster)
                    .put("uploadDate", out.uploadDate).put("views", out.views)
                    .put("startYear", out.startYear).put("endYear", out.endYear).put("ended", out.ended).put("statusKnown", out.statusKnown);
            MetadataPrefs.save(p, MetadataPrefs.CREDITS, p.edit().putString(key, record.toString()));
        } catch (Exception e) { android.util.Log.d("HomeLauncher", "Could not cache credits (" + e.getClass().getSimpleName() + ")"); }
        return out;
    }

    private static Details read(JSONObject o) {
        Details record = new Details();
        readPeople(o, "people", record.people);
        readPeople(o, "cast", record.cast);
        readPeople(o, "crew", record.crew);
        record.checkedAt = o.optLong("at");
        record.configuration = o.optInt("configuration");
        record.retry = o.optBoolean("retry");
        record.startYear = o.optInt("startYear");
        record.endYear = o.optInt("endYear");
        record.ended = o.optBoolean("ended");
        record.statusKnown = o.optBoolean("statusKnown");
        record.overview = character(o, "overview");
        record.poster = character(o, "poster");
        record.uploadDate = character(o, "uploadDate");
        record.views = o.optLong("views");
        record.tmdbCollection = o.optLong("tmdbCollection");
        JSONArray creators = o.optJSONArray("creditedCreators");
        for (int i = 0; creators != null && i < creators.length() && i < 20; i++)
            record.creditedCreators.add(creators.optString(i));
        record.genre = character(o, "genre");
        record.availability = character(o, "availability");
        record.simklLink = character(o, "sourceLink");
        record.rating = o.optDouble("rating", 0);
        record.imdb = o.optBoolean("imdb");
        record.tomatoes = o.optInt("tomatoes", -1);
        record.minutes = o.optInt("minutes");
        JSONObject consensus = o.optJSONObject("consensus");
        if (consensus != null) {
            MetadataConsensus.Result result = new MetadataConsensus.Result();
            result.kind = character(consensus, "kind");
            result.kindSources = consensus.optInt("kindSources");
            result.movieSources = consensus.optInt("movieSources");
            result.tvSources = consensus.optInt("tvSources");
            result.disagreement = consensus.optBoolean("disagreement");
            result.year = consensus.optInt("year");
            result.yearSources = consensus.optInt("yearSources");
            result.genres = character(consensus, "genres");
            result.genreSources = consensus.optInt("genreSources");
            result.rating = character(consensus, "rating");
            result.ratingSource = character(consensus, "ratingSource");
            result.titleId = character(consensus, "titleId");
            record.consensus = result;
        }
        return record;
    }

    static Set<String> titleStudios(String key, String id, String title, int year) {
        Set<String> studios = new java.util.LinkedHashSet<>();
        if (key.isEmpty()) return studios;
        try {
            String[] ref = id == null ? new String[0] : id.split(":");
            if (ref.length != 3 || !"tmdb".equals(ref[0])) {
                JSONObject movie = tmdbTitle(key, title, year, false);
                JSONObject show = tmdbTitle(key, title, year, true);
                if ((movie == null) == (show == null)) return studios;
                ref = new String[]{"tmdb", movie != null ? "movie" : "tv",
                        (movie != null ? movie : show).optString("id")};
            }
            if (!ref[2].matches("[1-9][0-9]*")) return studios;
            JSONObject details = new JSONObject(Net.getWithoutRedirects("https://api.themoviedb.org/3/"
                    + ref[1] + "/" + ref[2] + "?api_key=" + Net.enc(key), null));
            for (String field : new String[]{"production_companies", "networks"}) {
                JSONArray rows = details.optJSONArray(field);
                for (int i = 0; rows != null && i < rows.length() && i < 12; i++) {
                    String name = character(rows.optJSONObject(i), "name");
                    if (name != null) studios.add(YouTubeTileRules.normalize(name));
                }
            }
        } catch (Exception ignored) { /* Registry channels are sufficient when title details are unavailable. */ }
        return studios;
    }

    private static JSONObject consensusJson(MetadataConsensus.Result r) throws Exception {
        if (r == null) return null;
        return new JSONObject().put("kind", r.kind).put("titleId", r.titleId).put("kindSources", r.kindSources)
                .put("movieSources", r.movieSources).put("tvSources", r.tvSources)
                .put("disagreement", r.disagreement).put("year", r.year).put("yearSources", r.yearSources)
                .put("genres", r.genres).put("genreSources", r.genreSources)
                .put("rating", r.rating).put("ratingSource", r.ratingSource);
    }

    private static JSONArray peopleJson(List<Person> people) throws Exception {
        JSONArray array = new JSONArray();
        for (Person person : people) array.put(person.json());
        return array;
    }

    private static void readPeople(JSONObject record, String field, List<Person> people) {
        JSONArray array = record.optJSONArray(field);
        if (array == null) return;
        for (int i = 0; i < array.length(); i++) {
            JSONObject entry = JsonItems.object(array, i, "cached credits");
            if (entry != null) people.add(Person.of(entry));
        }
    }

    // ---- films & shows: several sources, merged -----------------------------------------

    enum Source {
        IMDB_PAGE("IMDb title page", "IMDb", 0), IMDB_SUGGESTION("IMDb suggestion", "IMDb", 99),
        OMDB("OMDb", 1), TOMATOES("Rotten Tomatoes", 2), TVMAZE("TVmaze", 4),
        WIKIPEDIA("Wikipedia", "Wikimedia", 99), WIKIDATA("Wikidata", "Wikimedia", 99), ITUNES("Apple iTunes", 99),
        METACRITIC("Metacritic", 3), LETTERBOXD("Letterboxd", 5), JUSTWATCH("JustWatch ZA", 6),
        TV_GUIDE("TV Guide", 11), TVDB_PAGE("TheTVDB public", "TheTVDB", 11),
        TMDB("TMDB", 7), TRAKT("Trakt", 8), TVDB("TheTVDB API", "TheTVDB", 11), SIMKL("Simkl", 9),
        YOUTUBE_SCHEMA("YouTube JSON-LD", "YouTube", 10), OFFICIAL_SCHEMA("Official-site JSON-LD", 10),
        YOUTUBE("YouTube title/description", "YouTube", 99), CHANNEL("Curated YouTube channel", "YouTube", 99);

        final String label, group;
        final int ratingPriority;
        Source(String label, int priority) { this(label, label, priority); }
        Source(String label, String group, int priority) {
            this.label = label;
            this.group = group;
            ratingPriority = priority;
        }

        boolean keyed() { return this == TMDB || this == OMDB || this == TRAKT || this == TVDB || this == SIMKL; }
        boolean contextual() { return this == YOUTUBE || this == CHANNEL; }
    }

    interface Observation {
        void source(String name, Details result, Exception failure);
    }

    static final class TrailerInput {
        final String name, youtubeId, rawTitle, description, channelId;
        final int year;
        final boolean tvFirst;
        final String[][] networks, studios;

        TrailerInput(String name, int year, boolean tvFirst, String youtubeId, String rawTitle, String description,
                     String channelId, String[][] networks, String[][] studios) {
            this.name = name;
            this.year = year;
            this.tvFirst = tvFirst;
            this.youtubeId = youtubeId;
            this.rawTitle = rawTitle;
            this.description = description;
            this.channelId = channelId;
            this.networks = networks;
            this.studios = studios;
        }

        String channel(String id, String[][] channels) {
            if (id == null) return null;
            for (String[] channel : channels) if (id.equals(channel[0])) return channel[1];
            return null;
        }
    }

    private static final ExecutorService SOURCES = Executors.newFixedThreadPool(6, new ThreadFactory() {
        @Override public Thread newThread(Runnable task) {
            Thread worker = new Thread(task, "trailer-source");
            worker.setDaemon(true);
            return worker;
        }
    });

    private static final class SourceResult {
        final Source source;
        final Details details;
        final Exception error;

        SourceResult(Source source, Details details, Exception error) {
            this.source = source;
            this.details = details;
            this.error = error;
        }
    }

    private static final class Ladder {
        final TrailerInput input;
        final Function<String, String> keys;
        final BlockingQueue<SourceResult> results;
        String imdbId, wikiMovie, wikiShow, youtubePage, videoTitle, description, channelId;

        Ladder(TrailerInput input, Function<String, String> keys, BlockingQueue<SourceResult> results) {
            this.input = input;
            this.keys = keys;
            this.results = results;
            videoTitle = input.rawTitle;
            description = input.description;
            channelId = input.channelId;
        }

        void run(Source source) {
            if (source == Source.IMDB_PAGE && imdbId == null || source == Source.YOUTUBE_SCHEMA && youtubePage == null) {
                results.add(new SourceResult(source, null, null));
                return;
            }
            Details found = new Details();
            Exception error = null;
            try {
                read(source, found);
            } catch (Exception failure) {
                if (!(failure instanceof Net.HttpError) || ((Net.HttpError) failure).code != 404) error = failure;
            }
            results.add(new SourceResult(source, found, error));
        }

        private void read(final Source source, final Details found) throws Exception {
            final String name = input.name;
            final int year = input.year;
            switch (source) {
                case TVMAZE: addCredits(found, tvmaze(found, name, year)); return;
                case IMDB_SUGGESTION:
                    JSONObject hit = imdbFind(name, year, null, found);
                    if (hit != null && !found.kindConflict) {
                        imdbId = character(hit, "id");
                        if (imdbId != null && imdbId.matches("tt[0-9]+")) found.titleId = "imdb:" + imdbId;
                        found.poster = imdbPoster(hit);
                        found.cast.addAll(imdbStars(hit));
                    }
                    return;
                case IMDB_PAGE:
                    if (imdbId != null && imdbId.matches("tt[0-9]+")) TitleSources.imdb(found, imdbId, name, year);
                    return;
                case WIKIPEDIA: case WIKIDATA:
                    both(found, source);
                    return;
                case YOUTUBE:
                    if (input.youtubeId != null && MusicRules.videoId(input.youtubeId)) {
                        try {
                            youtubePage = Net.html("https://www.youtube.com/watch?v=" + input.youtubeId, Providers.browserHeaders(), true);
                            JSONObject video = youtubeVideoDetails(youtubePage);
                            if (input.youtubeId.equals(character(video, "videoId"))) {
                                videoTitle = MetadataMerge.first(character(video, "title"), videoTitle);
                                description = MetadataMerge.first(character(video, "shortDescription"), description);
                                channelId = MetadataMerge.first(character(video, "channelId"), channelId);
                            }
                        } finally {
                            trailerText(found);
                        }
                    } else trailerText(found);
                    return;
                case YOUTUBE_SCHEMA:
                    if (youtubePage != null) TitleSources.schema(found, youtubePage, name, year);
                    return;
                case OFFICIAL_SCHEMA:
                    String provider = input.channel(channelId, input.studios);
                    if (provider == null) provider = input.channel(channelId, input.networks);
                    TitleSources.official(found, provider, description, name, year);
                    return;
                case CHANNEL:
                    // A verified publisher can corroborate its promo wording. Many publish both films and shows.
                    if (input.channel(channelId, input.networks) != null || input.channel(channelId, input.studios) != null)
                        found.kind = MetadataConsensus.titleKind(videoTitle, description);
                    return;
                default:
                    both(found, source);
            }
        }

        private void trailerText(Details found) {
            found.kind = MetadataConsensus.titleKind(input.rawTitle, input.description);
            if (found.kind == null) found.kind = MetadataConsensus.titleKind(videoTitle, description);
            addCredits(found, fromDescription(description));
        }

        private void both(Details found, Source source) throws Exception {
            Details first = new Details(), second = new Details();
            Exception error = null;
            try { readKind(source, first, input.tvFirst); }
            catch (Exception failure) { if (!missing(failure)) error = failure; }
            if (error == null || !domainFailure(error)) {
                try { readKind(source, second, !input.tvFirst); }
                catch (Exception failure) { if (!missing(failure) && error == null) error = failure; }
            }
            choose(found, first, second, input.year);
            if (error != null) throw error;
        }

        private void readKind(Source source, Details found, boolean tv) throws Exception {
            String name = input.name;
            int year = input.year;
            switch (source) {
                case WIKIPEDIA:
                    String candidate = TitleSources.wikipedia(found, name, year, tv);
                    if (tv) wikiShow = candidate;
                    else wikiMovie = candidate;
                    break;
                case WIKIDATA: addCredits(found, wikidata(found, name, year, tv, tv ? wikiShow : wikiMovie)); break;
                case ITUNES: addCredits(found, itunes(found, name, year, tv)); break;
                case TOMATOES: case METACRITIC: case LETTERBOXD:
                    if (!tv || source != Source.LETTERBOXD) TitleSources.review(found, name, year, tv,
                            source == Source.TOMATOES ? "rottentomatoes" : source == Source.METACRITIC ? "metacritic" : "letterboxd");
                    break;
                case JUSTWATCH: TitleSources.justWatch(found, name, year, tv); break;
                case TV_GUIDE: case TVDB_PAGE: TitleSources.publicPage(found, name, year, tv, source == Source.TVDB_PAGE); break;
                case TMDB: addCredits(found, tmdb(found, serviceKey(keys, "tmdb_api_key"), name, year, tv)); break;
                case OMDB: TitleSources.omdb(found, serviceKey(keys, Ratings.KEY), name, year, tv, null); break;
                case TRAKT: TitleSources.trakt(found, serviceKey(keys, "trakt_api_key"), name, year, tv); break;
                case TVDB: TitleSources.tvdb(found, serviceKey(keys, "tvdb_api_key"),
                        serviceKey(keys, "tvdb_pin"), name, year, tv); break;
                case SIMKL: TitleSources.simkl(found, serviceKey(keys, "simkl_api_key"), name, year, tv); break;
                default: throw new AssertionError(source);
            }
        }
    }

    private static boolean missing(Exception failure) {
        return failure instanceof Net.HttpError && ((Net.HttpError) failure).code == 404;
    }

    private static boolean domainFailure(Exception failure) {
        if (failure instanceof Net.HttpError) {
            int code = ((Net.HttpError) failure).code;
            return code == 401 || code == 403 || code == 429 || code >= 500;
        }
        return failure instanceof java.io.IOException;
    }

    private static void choose(Details into, Details a, Details b, int year) {
        int first = a.kind == null ? -1 : MetadataConsensus.matchRank(year, a.startYear);
        int second = b.kind == null ? -1 : MetadataConsensus.matchRank(year, b.startYear);
        if (first < 0 && second < 0) return;
        if (first == second && !a.kind.equals(b.kind)) {
            into.kindConflict = true;
            return;
        }
        Details picked = first >= second ? a : b;
        into.kind = picked.kind;
        into.tmdbCollection = picked.tmdbCollection;
        into.creditedCreators.addAll(picked.creditedCreators);
        merge(into, picked);
    }

    private static final Source[][] LADDER = {
            {Source.IMDB_SUGGESTION, Source.IMDB_PAGE},
            {Source.TVMAZE},
            {Source.ITUNES},
            {Source.WIKIPEDIA, Source.WIKIDATA},
            {Source.YOUTUBE, Source.YOUTUBE_SCHEMA, Source.CHANNEL, Source.OFFICIAL_SCHEMA},
            {Source.TMDB}, {Source.OMDB}, {Source.JUSTWATCH},
            {Source.TOMATOES}, {Source.METACRITIC}, {Source.LETTERBOXD},
            {Source.TRAKT}, {Source.TVDB}, {Source.SIMKL},
            {Source.TV_GUIDE}, {Source.TVDB_PAGE}
    };

    static Details filmCredits(TrailerInput input, Function<String, String> keys, Observation observer, Progress progress) {
        BlockingQueue<SourceResult> results = new LinkedBlockingQueue<>();
        int remaining = 0;
        for (Source[] group : LADDER) {
            final List<Source> enabled = new ArrayList<>();
            for (Source source : group) if (enabled(source, input, keys)) enabled.add(source);
            if (enabled.isEmpty()) continue;
            remaining += enabled.size();
            SOURCES.execute(new Runnable() {
                @Override public void run() {
                    Net.titleTimeouts(true);
                    try {
                        Ladder ladder = new Ladder(input, keys, results);
                        for (Source source : enabled) ladder.run(source);
                    } finally { Net.titleTimeouts(false); }
                }
            });
        }
        Map<Source, Details> observations = new EnumMap<>(Source.class);
        boolean failed = false;
        while (remaining-- > 0) {
            SourceResult hit;
            try { hit = results.take(); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failed = true;
                break;
            }
            if (hit.details == null) continue;
            observations.put(hit.source, hit.details);
            failed |= hit.error != null && retriable(hit.error);
            if (observer != null) observer.source(hit.source.label, hit.details, hit.error);
            if (progress != null) {
                MetadataConsensus.Result partial = consensus(observations, input);
                // Fields can fill the cycle early while the glyph waits for contradictory sources.
                if (remaining > 0) partial.kind = null;
                progress.update(partial);
            }
        }
        Details out = new Details();
        out.consensus = consensus(observations, input);
        if (!out.consensus.disagreement) {
            for (Map.Entry<Source, Details> entry : observations.entrySet()) {
                Details found = entry.getValue();
                if (entry.getKey() == Source.YOUTUBE || entry.getKey() != Source.IMDB_SUGGESTION
                        && found.kind != null && (out.consensus.kind == null || out.consensus.kind.equals(found.kind)))
                    merge(out, found);
            }
            Details suggestion = observations.get(Source.IMDB_SUGGESTION);
            if (suggestion != null && suggestion.kind != null
                    && (out.consensus.kind == null || out.consensus.kind.equals(suggestion.kind))) merge(out, suggestion);
        }
        for (Source source : new Source[]{Source.TMDB, Source.IMDB_PAGE, Source.TVMAZE}) {
            Details found = observations.get(source);
            if (found != null && !out.consensus.disagreement && found.titleId != null
                    && found.titleId.equals(out.consensus.titleId)) {
                out.tmdbCollection = found.tmdbCollection;
                out.creditedCreators.addAll(found.creditedCreators);
            }
        }
        out.startYear = out.consensus.year;
        out.genre = out.consensus.genres;
        out.retry = failed && (out.consensus.kind == null || out.startYear == 0 || out.genre == null || out.consensus.rating == null);
        return out;
    }

    private static boolean enabled(Source source, TrailerInput input, Function<String, String> keys) {
        switch (source) {
            case TMDB: return !serviceKey(keys, "tmdb_api_key").isEmpty();
            case OMDB: return !serviceKey(keys, Ratings.KEY).isEmpty();
            case TRAKT: return !serviceKey(keys, "trakt_api_key").isEmpty();
            case TVDB: return !serviceKey(keys, "tvdb_api_key").isEmpty();
            case SIMKL: return !serviceKey(keys, "simkl_api_key").isEmpty();
            case YOUTUBE_SCHEMA: return input.youtubeId != null;
            case OFFICIAL_SCHEMA: case CHANNEL: return input.youtubeId != null || input.channelId != null;
            case YOUTUBE: return input.youtubeId != null || input.rawTitle != null || input.description != null;
            default: return true;
        }
    }

    private static MetadataConsensus.Result consensus(Map<Source, Details> observations, TrailerInput input) {
        List<MetadataConsensus.Vote> votes = new ArrayList<>();
        String titleEvidence = MetadataConsensus.titleKind(input.rawTitle, input.description);
        for (Map.Entry<Source, Details> entry : observations.entrySet()) {
            Source source = entry.getKey();
            Details found = entry.getValue();
            if (source == Source.YOUTUBE && titleEvidence == null) titleEvidence = found.kind;
            if (found.kind != null) votes.add(vote(source, found, found.kind));
            if (found.alternateYear > 0)
                votes.add(new MetadataConsensus.Vote(source.group, found.kind, MetadataConsensus.CATALOGUE,
                        found.alternateYear, null, null, null, Integer.MAX_VALUE));
            if (found.kindConflict) {
                votes.add(vote(source, found, KindGlyph.MOVIE));
                votes.add(vote(source, found, KindGlyph.TV));
            }
        }
        return MetadataConsensus.resolve(votes, input.year, titleEvidence);
    }

    private static MetadataConsensus.Vote vote(Source source, Details found, String kind) {
        String label = found.imdb ? "IMDb" : source == Source.IMDB_PAGE ? "IMDb" : source.label;
        String rating = null;
        int priority = source.ratingPriority;
        if (found.rating > 0 && found.rating <= 10) rating = label + " " + String.format(Locale.US, "%.1f", found.rating);
        if (rating == null && found.tomatoes >= 0 && found.tomatoes <= 100) {
            label = Source.TOMATOES.label;
            rating = "🍅 " + found.tomatoes + "%";
            priority = Source.TOMATOES.ratingPriority;
        }
        int confidence = source.contextual() ? MetadataConsensus.CONTEXT
                : source.keyed() ? MetadataConsensus.KEYED : MetadataConsensus.CATALOGUE;
        return new MetadataConsensus.Vote(source.group, kind, confidence, found.startYear, found.genre,
                rating, source.label, priority, kind.equals(found.kind) ? found.titleId : null);
    }

    private static String serviceKey(java.util.function.Function<String, String> keys, String name) {
        String value = keys.apply(name);
        return value == null ? "" : value;
    }

    private static boolean retriable(Exception e) {
        if (e instanceof Net.HttpError) {
            int code = ((Net.HttpError) e).code;
            return code == 429 || code >= 500;
        }
        return e instanceof java.io.IOException;
    }

    private static final java.util.function.Function<Person, String> CREDIT_KEY =
            new java.util.function.Function<Person, String>() {
                @Override public String apply(Person p) { return MetadataMerge.name(p.name); }
            };
    private static final java.util.function.BiConsumer<Person, Person> FILL_CREDIT =
            new java.util.function.BiConsumer<Person, Person>() {
                @Override public void accept(Person existing, Person added) {
                    existing.photo = MetadataMerge.first(existing.photo, added.photo);
                    existing.character = MetadataMerge.first(existing.character, added.character);
                }
            };

    private static void merge(Details into, Details from) {
        into.fillGaps(from);
        into.simklLink = MetadataMerge.first(into.simklLink, from.simklLink);
        into.titleId = MetadataMerge.first(into.titleId, from.titleId);
        for (Person actor : from.cast)
            if (!MetadataMerge.name(actor.name).isEmpty())
                MetadataMerge.append(into.cast, actor, CAST_LIMIT, CREDIT_KEY, FILL_CREDIT);
        for (Person p : from.crew) {
            if (MetadataMerge.name(p.name).isEmpty()) continue;
            if ("Created by".equals(p.role)) p.role = WRITER;
            List<Person> sameRole = new ArrayList<>();
            for (Person other : into.crew) if (p.role.equals(other.role)) sameRole.add(other);
            int size = sameRole.size();
            MetadataMerge.append(sameRole, p, CREW_LIMIT, CREDIT_KEY, FILL_CREDIT);
            if (sameRole.size() > size) into.crew.add(p);
        }
    }

    private static void addCredits(Details data, List<Person> people) {
        for (Person person : people) {
            if (ACTOR.equals(person.role)) data.cast.add(person);
            else data.crew.add(person);
        }
    }

    private static List<Person> imdbStars(JSONObject hit) {
        List<Person> out = new ArrayList<>();
        for (String name : hit.optString("s").split("\\s*,\\s*"))
            if (!name.trim().isEmpty()) out.add(person(name.trim(), ACTOR, null));
        return out;
    }

    private static List<Person> providerPeople(CreditMetadata metadata) {
        List<Person> people = new ArrayList<>();
        for (List<CreditMetadata.Entry> group : java.util.Arrays.asList(metadata.cast, metadata.crew)) {
            for (CreditMetadata.Entry entry : group) {
                Person p = person(entry.name, entry.role, entry.photo);
                p.character = entry.character;
                people.add(p);
            }
        }
        return people;
    }

    static String character(JSONObject object, String key) {
        String value = object == null || object.isNull(key) ? "" : object.optString(key).trim();
        return value.isEmpty() ? null : value;
    }

    /** TMDB details with credits appended, including creators and the synopsis. */
    private static List<Person> tmdb(Details details, String key, String name, int year, boolean tv) throws Exception {
        JSONObject best = tmdbTitle(key, name, year, tv);
        if (best == null || best.optLong("id") <= 0) return Collections.emptyList();
        String start = tv ? "first_air_date" : "release_date";
        details.kind = tv ? KindGlyph.TV : KindGlyph.MOVIE;
        details.dates(best, start, "last_air_date");
        details.rating = best.optDouble("vote_average", 0);
        details.overview = character(best, "overview");
        String poster = character(best, "poster_path");
        if (poster != null) details.poster = "https://image.tmdb.org/t/p/w500" + poster;
        String type = tv ? "tv" : "movie";
        details.titleId = "tmdb:" + type + ":" + best.optLong("id");
        String response = Net.getWithoutRedirects("https://api.themoviedb.org/3/" + type + "/" + best.optLong("id")
                + "?append_to_response=credits&api_key=" + Net.enc(key), null);
        JSONObject record = new JSONObject(response);
        JSONObject collection = record.optJSONObject("belongs_to_collection");
        if (!tv && collection != null) details.tmdbCollection = collection.optLong("id");
        details.dates(record, start, "last_air_date");
        details.genre = TitleSources.genres(record.optJSONArray("genres"));
        JSONArray minutes = record.optJSONArray("episode_run_time");
        details.minutes = tv && minutes != null ? minutes.optInt(0) : record.optInt("runtime");
        CreditMetadata metadata = CreditMetadata.tmdb(response);
        details.creditedCreators.addAll(metadata.tmdbCreators);
        if (!metadata.overview.isEmpty()) details.overview = metadata.overview;
        return providerPeople(metadata);
    }

    private static JSONObject tmdbTitle(String key, String name, int year, boolean tv) throws Exception {
        String type = tv ? "tv" : "movie";
        JSONObject response = new JSONObject(Net.getWithoutRedirects("https://api.themoviedb.org/3/search/" + type
                + "?api_key=" + Net.enc(key) + "&query=" + Net.enc(name), null));
        return best(response.optJSONArray("results"), name, year, tv ? "name" : "title",
                tv ? "first_air_date" : "release_date");
    }

    static JSONObject best(JSONArray rows, String name, int year, String titleField, String dateField) {
        JSONObject best = null;
        int rank = -1;
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            int date = dateYear(row.optString(dateField));
            if (!MetadataConsensus.matches(name, year, row.optString(titleField), date)) continue;
            int score = MetadataConsensus.matchRank(year, date);
            if (score > rank) { best = row; rank = score; }
        }
        return best;
    }

    private static List<Person> itunes(Details details, String name, int year, boolean tv) throws Exception {
        List<Person> out = new ArrayList<>();
        String type = tv ? "media=tvShow&entity=tvSeason" : "media=movie&entity=movie";
        JSONArray rows = new JSONObject(Net.get("https://itunes.apple.com/search?country=ZA&" + type
                + "&limit=25&term=" + Net.enc(name), null)).optJSONArray("results");
        JSONObject best = null;
        int rank = -1;
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String kind = row.optString("kind");
            boolean season = "tv-season".equals(kind) || "tvSeason".equals(kind)
                    || "collection".equals(row.optString("wrapperType")) && "TV Season".equals(row.optString("collectionType"));
            if (tv ? !season : !"feature-movie".equals(kind)) continue;
            String title = row.optString(tv ? "collectionName" : "trackName");
            if (tv && LookupTitle.laterSeason(title)) continue;
            if (tv) title = title.replaceFirst("(?i)[, :]+(?:season|series) 1\\b.*$", "");
            int date = dateYear(row.optString("releaseDate"));
            if (!MetadataConsensus.matches(name, year, title, date)) continue;
            int candidate = MetadataConsensus.matchRank(year, date);
            if (candidate > rank) { best = row; rank = candidate; }
        }
        if (best == null) return out;
        details.kind = tv ? KindGlyph.TV : KindGlyph.MOVIE;
        details.genre = character(best, "primaryGenreName");
        details.startYear = dateYear(best.optString("releaseDate"));
        details.minutes = (int) (best.optLong("trackTimeMillis") / 60_000L);
        details.overview = character(best, "longDescription");
        if (!tv) for (String director : best.optString("artistName").split("\\s*(?:,|&)\\s*"))
            if (!director.trim().isEmpty() && out.size() < CREW_LIMIT) out.add(person(director.trim(), DIRECTOR, null));
        return out;
    }

    // ---- IMDb: top-billed stars ----------------------------------------------------------

    private static Map<String, String> imdbHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Safari/537.36");
        h.put("Accept", "application/json");
        return h;
    }

    private static JSONArray imdbSuggest(String q) throws Exception {
        String key = q.toLowerCase(Locale.ROOT).trim();
        JSONObject o = new JSONObject(Net.get("https://v3.sg.media-imdb.com/suggestion/x/" + Net.enc(key).replace("+", "%20") + ".json", imdbHeaders()));
        JSONArray d = o.optJSONArray("d");
        return d == null ? new JSONArray() : d;
    }

    private static JSONObject imdbFind(String name, int year, String wanted, Details details) throws Exception {
        JSONObject best = imdbMatch(imdbSuggest(name), name, year, wanted, details);
        return best == null && !details.kindConflict && details.alternateYear == 0 && year > 0
                ? imdbMatch(imdbSuggest(name + " " + year), name, year, wanted, details) : best;
    }

    private static JSONObject imdbMatch(JSONArray rows, String name, int year, String wanted, Details details) {
        JSONObject best = null;
        int rank = -1;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String type = row.optString("qid");
            String kind;
            if ("tvSeries".equals(type) || "tvMiniSeries".equals(type)) kind = KindGlyph.TV;
            else if ("movie".equals(type)) kind = KindGlyph.MOVIE;
            else continue;
            if (wanted != null && !wanted.equals(kind)) continue;
            int date = row.optInt("y");
            if (!MetadataConsensus.matches(name, year, row.optString("l"), date)) continue;
            int candidate = MetadataConsensus.matchRank(year, date);
            if (candidate > rank) {
                best = row;
                rank = candidate;
                details.kind = kind;
                details.startYear = date;
                details.kindConflict = false;
                details.alternateYear = 0;
            } else if (candidate == rank) {
                if (!kind.equals(details.kind)) details.kindConflict = true;
                else if (date > 0 && details.startYear > 0 && Math.abs(date - details.startYear) > 1) details.alternateYear = date;
            }
        }
        if (details.kindConflict) {
            details.kind = null;
            details.startYear = 0;
            details.alternateYear = 0;
            return null;
        }
        return details.alternateYear > 0 ? null : best;
    }

    static String fallbackPoster(ShelfItem item) {
        LookupTitle title = item.catalogueTitle();
        try {
            return imdbPoster(imdbFind(title.name, item.lookupYear(title), item.kind(), new Details()));
        } catch (Exception e) {
            return null;
        }
    }

    private static String imdbPoster(JSONObject match) {
        JSONObject image = match == null ? null : match.optJSONObject("i");
        String url = image == null ? null : character(image, "imageUrl");
        if (url == null) return null;
        int size = url.lastIndexOf("._V1");
        return size > 0 ? url.substring(0, size) + "._V1_QL80_UX500_.jpg" : url;
    }

    /** An actor's IMDb headshot, sized for the pill. */
    static String imdbPhoto(String person) {
        try {
            JSONArray d = imdbSuggest(person);
            for (int i = 0; i < d.length(); i++) {
                JSONObject r = JsonItems.object(d, i, "IMDb credits");
                if (r == null) continue;
                if (!r.optString("id").startsWith("nm") || !norm(r.optString("l")).equals(norm(person))) continue;
                JSONObject im = r.optJSONObject("i");
                String url = im == null ? null : im.optString("imageUrl", null);
                if (url == null) return null;
                int v = url.lastIndexOf("._V1_");
                return v > 0 ? url.substring(0, v) + "._V1_QL75_UY176_CR0,0,176,176_.jpg" : url;
            }
        } catch (Exception e) { android.util.Log.d("HomeLauncher", "IMDb portrait lookup failed (" + e.getClass().getSimpleName() + ")"); }
        return null;
    }

    // ---- YouTube videos: the channel, and any collaborators ------------------------------

    /**
     * The video's channel (name + avatar) and collaborators: from YouTube's own Collab list in
     * the main video's owner section ("A and B"), or channels @mentioned in the title.
     */
    private static List<Person> youtube(Details details, String id, String title) throws Exception {
        List<Person> out = new ArrayList<>();
        String page = Net.html("https://www.youtube.com/watch?v=" + id, Providers.browserHeaders(), true);
        details.overview = youtubeString(page, "shortDescription");
        details.uploadDate = youtubeString(page, "uploadDate");
        if (details.uploadDate == null) details.uploadDate = youtubeString(page, "publishDate");
        String views = youtubeString(page, "viewCount");
        if (views != null && views.matches("[0-9]{1,18}")) details.views = Long.parseLong(views);
        int i = page.indexOf("\"videoOwnerRenderer\":{");
        // the main video's owner block only (the sidebar has other videos' collab lists)
        int end = page.indexOf("\"subscriberCountText\"", i);
        String owner = i < 0 ? "" : FeedFields.watchOwner(page, i, end);
        String avatar = first(owner, "\"url\":\"(https://yt3[^\"]+)\"");
        java.util.regex.Matcher runs = java.util.regex.Pattern.compile("\"text\":\"([^\"]{1,80})\"").matcher(
                owner.substring(0, Math.max(0, owner.indexOf("\"subscriptionButton\"") > 0 ? owner.indexOf("\"subscriptionButton\"") : owner.length())));
        List<String> names = new ArrayList<>();
        while (runs.find()) {
            String t = unescape(runs.group(1)).trim();
            if (t.isEmpty() || t.equalsIgnoreCase("and") || t.equals(",") || t.matches("(?i)and \\d+ more")) continue;
            names.add(t);
        }
        if (names.isEmpty()) {
            String n = first(page, "\"ownerChannelName\":\"([^\"]+)\"");
            if (n != null) names.add(unescape(n));
        }
        if (names.isEmpty()) return out;
        out.add(person(names.get(0), "Channel", big(avatar)));
        // YouTube Collabs: the owner block carries a "Collaborators" dialog with each channel
        int dlg = owner.indexOf("\"Collaborators\"");
        if (dlg > 0) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"listItemViewModel\":\\{\"title\":\\{\"content\":\"([^\"]+)\"[\\s\\S]{0,4000}?\"url\":\"(https://yt3[^\"]+)\"")
                    .matcher(owner.substring(dlg));
            while (m.find() && out.size() < 4) {
                String n = unescape(m.group(1));
                if (!has(out, n)) out.add(person(n, "With", big(m.group(2))));
            }
        } else {
            for (int k = 1; k < names.size() && out.size() < 4; k++) if (!has(out, names.get(k))) out.add(person(names.get(k), "With", null));
        }
        // @handles in the title ("… with @someone")
        if (title != null) {
            java.util.regex.Matcher h = java.util.regex.Pattern.compile("@([A-Za-z0-9._-]{3,30})").matcher(title);
            while (h.find() && out.size() < 4) {
                try {
                    String ch = Net.html("https://www.youtube.com/@" + h.group(1), Providers.browserHeaders(), true);
                    String n = first(ch, "<meta property=\"og:title\" content=\"([^\"]+)\"");
                    String img = first(ch, "<meta property=\"og:image\" content=\"([^\"]+)\"");
                    if (n != null && !has(out, unescape(n))) out.add(person(android.text.Html.fromHtml(n).toString(), "With", img));
                } catch (Exception e) { android.util.Log.d("HomeLauncher", "YouTube channel credits lookup failed (" + e.getClass().getSimpleName() + ")"); }
            }
        }
        return out;
    }

    private static JSONObject youtubeVideoDetails(String page) {
        java.util.regex.Matcher match = java.util.regex.Pattern.compile("\"videoDetails\"\\s*:\\s*(?=\\{)").matcher(page);
        if (!match.find()) return null;
        try { return (JSONObject) new org.json.JSONTokener(page.substring(match.end())).nextValue(); }
        catch (org.json.JSONException | ClassCastException ignored) { return null; }
    }

    private static String youtubeString(String page, String key) {
        java.util.regex.Matcher match = java.util.regex.Pattern.compile("\"" + key + "\"\\s*:\\s*(?=\")").matcher(page);
        if (!match.find()) return null;
        try {
            String value = (String) new JsonValue(page, match.end()).value(0);
            return value.trim().isEmpty() ? null : value.trim();
        } catch (IllegalArgumentException e) { return null; }
    }

    /**
     * Trailer descriptions often credit the cast: "Starring Jane Doe, John Roe and …",
     * "Directed by …", "Produced by …".
     */
    private static List<Person> fromDescription(String desc) {
        List<Person> out = new ArrayList<>();
        if (desc == null) return out;
        desc = desc.substring(0, Math.min(desc.length(), 3000));
        String[][] roles = {{"(?:starring|cast|with)\\s*[:\\-–]?\\s*", "Starring"}, {"(?:directed by|director\\s*:)\\s*", "Directed by"},
                {"(?:produced by|producers?\\s*:)\\s*", "Produced by"}, {"(?:created by|creators?\\s*:)\\s*", WRITER}, {"(?:written by|writers?\\s*:)\\s*", WRITER}};
        for (String[] r : roles) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)" + r[0] + "([^\\n.;]{3,200})").matcher(desc);
            if (!m.find()) continue;
            int take = r[1].equals(ACTOR) ? CAST_LIMIT : CREW_LIMIT;
            for (String n : m.group(1).split("\\s*(?:,|&|\\band\\b)\\s*")) {
                n = n.trim();
                if (take <= 0) break;
                // a real name: 2–4 capitalised words
                if (!n.matches("(\\p{Lu}[\\p{L}'’\\-]+\\.?\\s+){1,3}\\p{Lu}[\\p{L}'’\\-]+")) continue;
                out.add(person(n, r[1], null));
                take--;
            }
        }
        return out;
    }

    private static String first(String s, String re) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(re).matcher(s);
        return m.find() ? m.group(1) : null;
    }

    /** Ask YouTube for a bigger avatar than the 48px one on the page. */
    private static String big(String url) {
        return url == null ? null : url.replaceAll("=s\\d+-", "=s176-");
    }

    private static String unescape(String s) {
        return s.replace("\\u0026", "&").replace("\\\"", "\"").replace("\\/", "/");
    }

    // ---- TV: TVmaze --------------------------------------------------------------------

    private static List<Person> tvmaze(Details details, String name, int year) throws Exception {
        JSONArray matches = new JSONArray(Net.get("https://api.tvmaze.com/search/shows?q=" + Net.enc(name), null));
        JSONArray rows = new JSONArray();
        for (int i = 0; i < matches.length(); i++) {
            JSONObject row = matches.optJSONObject(i);
            if (row != null && row.optJSONObject("show") != null) rows.put(row.optJSONObject("show"));
        }
        JSONObject show = best(rows, name, year, "name", "premiered");
        if (show == null || show.optInt("id") <= 0) return Collections.emptyList();
        details.kind = KindGlyph.TV;
        details.titleId = "tvmaze:" + show.optInt("id");
        details.dates(show, "premiered", "ended");
        details.genre = TitleSources.genres(show.optJSONArray("genres"));
        if (details.genre == null) {
            String type = character(show, "type");
            if (type != null && type.matches("(?i)reality|animation|documentary|game show|talk show")) details.genre = type;
        }
        details.minutes = show.optInt("averageRuntime", show.optInt("runtime"));
        JSONObject rating = show.optJSONObject("rating");
        if (rating != null) details.rating = rating.optDouble("average", 0);
        if (details.poster == null) details.poster = character(show.optJSONObject("image"), "original");
        String summaryHtml = character(show, "summary");
        if (summaryHtml != null) details.overview = android.text.Html.fromHtml(summaryHtml,
                android.text.Html.FROM_HTML_MODE_COMPACT).toString().replaceAll("\\s+", " ").trim();
        String response = Net.get("https://api.tvmaze.com/shows/" + show.optInt("id") + "?embed[]=cast&embed[]=crew", null);
        CreditMetadata metadata = CreditMetadata.tvmaze(response);
        details.creditedCreators.addAll(metadata.tvmazeCreators);
        if (!metadata.overview.isEmpty()) {
            String summary = android.text.Html.fromHtml(metadata.overview, android.text.Html.FROM_HTML_MODE_COMPACT)
                    .toString().replaceAll("\\s+", " ").trim();
            if (!summary.isEmpty()) details.overview = summary;
        }
        return providerPeople(metadata);
    }

    // ---- Films (and shows TVmaze lacks): Wikidata ----------------------------------------

    /** "THE INTERN (2026)" / "… 2026 …" → 2026; 0 if none. */
    static int year(String title) {
        if (title == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b(18[89]\\d|19\\d\\d|20\\d\\d)\\b").matcher(title);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    /**
     * Finds the right film/series: Wikidata full-text search limited to films (or TV series),
     * then the candidate whose name matches exactly and whose year matches the trailer — or
     * the newest one, since trailers are almost always for new releases.
     */
    private static String findItem(String name, int year, boolean tv) throws Exception {
        String type = tv ? "Q5398426" : "Q11424";             // television series / film
        JSONObject s = new JSONObject(Net.get("https://www.wikidata.org/w/api.php?action=query&list=search&format=json&srlimit=8&srsearch="
                + Net.enc(name + (tv ? " (haswbstatement:P31=" + type + " OR haswbstatement:P31=Q1259759)"
                        : " haswbstatement:P31=" + type)), wikiHeaders()));
        JSONArray hits = s.getJSONObject("query").optJSONArray("search");
        if (hits == null || hits.length() == 0) return null;
        StringBuilder ids = new StringBuilder();
        for (int i = 0; i < hits.length(); i++) { if (i > 0) ids.append('|'); ids.append(hits.getJSONObject(i).optString("title")); }
        JSONObject ents = new JSONObject(Net.get("https://www.wikidata.org/w/api.php?action=wbgetentities&format=json&props=labels%7Cdescriptions&languages=en&languagefallback=1&ids="
                + Net.enc(ids.toString()), wikiHeaders())).getJSONObject("entities");
        String want = norm(name), best = null;
        int bestScore = -1;
        for (int i = 0; i < hits.length(); i++) {
            String q = hits.getJSONObject(i).optString("title");
            JSONObject e = ents.optJSONObject(q);
            if (e == null) continue;
            JSONObject l = e.optJSONObject("labels") == null ? null : e.getJSONObject("labels").optJSONObject("en");
            JSONObject d = e.optJSONObject("descriptions") == null ? null : e.getJSONObject("descriptions").optJSONObject("en");
            String label = l == null ? "" : l.optString("value"), desc = d == null ? "" : d.optString("value");
            int y = year(desc);
            int score = 0;
            if (norm(label).equals(want)) score += 1000;
            else continue;
            if (year > 0 && y > 0 && Math.abs(y - year) > 1) continue;
            if (year > 0 && y == year) score += 500;
            if (year > 0 && Math.abs(y - year) == 1) score += 250;
            score += Math.max(0, y - 1950);                      // newer wins ties
            score -= i;                                          // then search order
            if (score > bestScore) { bestScore = score; best = q; }
        }
        return best;
    }

    private static String norm(String s) { return MetadataMerge.name(s); }

    private static List<Person> wikidata(Details details, String name, int year, boolean tv, String wikiId) throws Exception {
        List<Person> out = new ArrayList<>();
        String q = wikiId == null ? findItem(name, year, tv) : wikiId;
        if (q == null) return out;
        JSONObject claims = new JSONObject(Net.get("https://www.wikidata.org/w/api.php?action=wbgetentities&format=json&props=claims&ids=" + q, wikiHeaders()))
                .getJSONObject("entities").getJSONObject(q).optJSONObject("claims");
        if (claims == null) return out;
        List<String> types = ids(claims, "P31", 20);
        boolean known = tv ? types.contains("Q5398426") || types.contains("Q1259759")
                || types.contains("Q581714") || types.contains("Q15416") : types.contains("Q11424")
                || types.contains("Q1261214") || types.contains("Q93204") || types.contains("Q506240");
        if (!known) return out;
        JSONArray dates = claims.optJSONArray("P577");
        if (dates == null && tv) dates = claims.optJSONArray("P580");
        if (dates != null) for (int i = 0; i < dates.length(); i++) {
            JSONObject statement = dates.optJSONObject(i);
            JSONObject snak = statement == null ? null : statement.optJSONObject("mainsnak");
            JSONObject data = snak == null ? null : snak.optJSONObject("datavalue");
            JSONObject date = data == null ? null : data.optJSONObject("value");
            String time = date == null ? "" : date.optString("time");
            if (time.matches("\\+[0-9]{4}-.*")) {
                int first = Integer.parseInt(time.substring(1, 5));
                if (details.startYear == 0 || first < details.startYear) details.startYear = first;
            }
        }
        if (year > 0 && (details.startYear == 0 || Math.abs(year - details.startYear) > 1)) {
            details.startYear = 0;
            return out;
        }
        details.kind = tv ? KindGlyph.TV : KindGlyph.MOVIE;
        List<String> genres = ids(claims, "P136", 10);
        List<String[]> want = new ArrayList<>(); // person id, role, character id, character name
        JSONArray cast = claims.optJSONArray("P161");
        List<JSONObject> statements = new ArrayList<>();
        if (cast != null) for (int i = 0; i < cast.length(); i++) {
            JSONObject statement = cast.optJSONObject(i);
            if (statement != null) statements.add(statement);
        }
        Collections.sort(statements, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Integer.compare(billing(a), billing(b));
            }
        });
        for (JSONObject statement : statements) {
            String actor = entityId(statement.optJSONObject("mainsnak"));
            if (actor == null) continue;
            JSONObject qualifiers = statement.optJSONObject("qualifiers");
            JSONArray roles = qualifiers == null ? null : qualifiers.optJSONArray("P453");
            String role = null;
            if (roles != null) for (int i = 0; i < roles.length() && role == null; i++) role = entityId(roles.optJSONObject(i));
            want.add(new String[]{actor, "Starring", role, qualifierString(qualifiers, "P4633")});
            if (want.size() == CAST_LIMIT) break;
        }
        for (String id : ids(claims, "P57", CAST_LIMIT)) want.add(new String[]{id, "Directed by", null, null});
        for (String id : ids(claims, "P162", CAST_LIMIT)) want.add(new String[]{id, "Produced by", null, null});
        if (tv) for (String id : ids(claims, "P170", CREW_LIMIT)) want.add(new String[]{id, WRITER, null, null});
        for (String prop : new String[]{"P58", "P50"})
            for (String id : ids(claims, prop, CREW_LIMIT)) want.add(new String[]{id, WRITER, null, null});
        if (want.isEmpty() && genres.isEmpty()) return out;
        java.util.Set<String> unique = new java.util.LinkedHashSet<>();
        for (String[] credit : want) {
            unique.add(credit[0]);
            if (credit[2] != null) unique.add(credit[2]);
        }
        unique.addAll(genres);
        List<String> entityIds = new ArrayList<>(unique);
        Map<String, JSONObject> entities = new HashMap<>();
        for (int i = 0; i < entityIds.size(); i += 50) {
            List<String> batch = entityIds.subList(i, Math.min(i + 50, entityIds.size()));
            JSONObject response = new JSONObject(Net.get("https://www.wikidata.org/w/api.php?action=wbgetentities&format=json"
                    + "&props=labels%7Cclaims&languages=en&languagefallback=1&ids="
                    + Net.enc(android.text.TextUtils.join("|", batch)), wikiHeaders())).getJSONObject("entities");
            for (String id : batch) entities.put(id, response.optJSONObject(id));
        }
        for (String id : genres) {
            JSONObject entity = entities.get(id);
            JSONObject labels = entity == null ? null : entity.optJSONObject("labels");
            String label = labels == null ? null : character(labels.optJSONObject("en"), "value");
            if (label != null) details.genre = details.genre == null ? label : details.genre + " · " + label;
        }
        for (String[] w : want) {
            JSONObject e = entities.get(w[0]);
            if (e == null) continue;
            JSONObject label = e.optJSONObject("labels") == null ? null : e.getJSONObject("labels").optJSONObject("en");
            if (label == null) continue;
            String personName = label.optString("value");
            JSONObject role = w[2] == null ? null : entities.get(w[2]);
            JSONObject labels = role == null ? null : role.optJSONObject("labels");
            String characterName = labels == null ? null : character(labels.optJSONObject("en"), "value");
            if (characterName == null) characterName = w[3];
            List<String> img = e.optJSONObject("claims") == null ? new ArrayList<String>() : strings(e.getJSONObject("claims"), "P18", 1);
            String photo = img.isEmpty() ? null
                    : "https://commons.wikimedia.org/wiki/Special:FilePath/" + Net.enc(img.get(0).replace(' ', '_')) + "?width=160";
            Person credit = person(personName, w[1], photo);
            credit.character = characterName;
            out.add(credit);
        }
        return out;
    }

    private static int billing(JSONObject statement) {
        String ordinal = qualifierString(statement.optJSONObject("qualifiers"), "P1545");
        if (ordinal != null) {
            try { return Integer.parseInt(ordinal); }
            catch (NumberFormatException ignored) { }
        }
        return Integer.MAX_VALUE;
    }

    private static String qualifierString(JSONObject qualifiers, String property) {
        JSONArray values = qualifiers == null ? null : qualifiers.optJSONArray(property);
        if (values != null) for (int i = 0; i < values.length(); i++) {
            JSONObject snak = values.optJSONObject(i);
            JSONObject data = snak == null ? null : snak.optJSONObject("datavalue");
            if (data == null || !(data.opt("value") instanceof String)) continue;
            String value = character(data, "value");
            if (value != null) return value;
        }
        return null;
    }

    private static String entityId(JSONObject snak) {
        JSONObject data = snak == null ? null : snak.optJSONObject("datavalue");
        JSONObject value = data == null ? null : data.optJSONObject("value");
        return value == null ? null : value.optString("id", null);
    }

    private static List<String> ids(JSONObject claims, String prop, int max) {
        List<String> out = new ArrayList<>();
        JSONArray a = claims.optJSONArray(prop);
        if (a != null) for (int i = 0; i < a.length() && out.size() < max; i++) {
            JSONObject statement = a.optJSONObject(i);
            JSONObject v = statement == null ? null : statement.optJSONObject("mainsnak");
            JSONObject dv = v == null ? null : v.optJSONObject("datavalue");
            JSONObject val = dv == null ? null : dv.optJSONObject("value");
            if (val != null && val.has("id")) out.add(val.optString("id"));
        }
        return out;
    }

    private static List<String> strings(JSONObject claims, String prop, int max) {
        List<String> out = new ArrayList<>();
        JSONArray a = claims.optJSONArray(prop);
        if (a != null) for (int i = 0; i < a.length() && out.size() < max; i++) {
            JSONObject statement = a.optJSONObject(i);
            JSONObject v = statement == null ? null : statement.optJSONObject("mainsnak");
            JSONObject dv = v == null ? null : v.optJSONObject("datavalue");
            if (dv != null && dv.opt("value") instanceof String) out.add(dv.optString("value"));
        }
        return out;
    }

    static Person person(String name, String role, String photo) {
        Person p = new Person();
        p.name = name; p.role = role; p.photo = photo;
        return p;
    }

    private static boolean has(List<Person> l, String name) {
        for (Person p : l) if (p.name.equalsIgnoreCase(name)) return true;
        return false;
    }
}
