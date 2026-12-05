package com.homeswitch.launcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.homeswitch.launcher.Credits.*;

final class TitleSources {
    private static final Pattern JSON_LD = Pattern.compile(
            "<script\\b[^>]*type=[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern NEXT_DATA = Pattern.compile(
            "<script\\b[^>]*id=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern PROVIDER_ZA = Pattern.compile("https?://(?:www\\.)?justwatch\\.com/za/(?:movie|tv-show)/[^\\s\"?#]+");
    private static final Pattern WIKI_TV = Pattern.compile("(?i)\\b(?:(?:TV|television)(?: [\\w-]+){0,3} "
            + "(?:series|show|programme|program|drama)|soap opera|telenovela|sitcom|reality series|web series|"
            + "mini[ -]?series|limited series)\\b");
    private static final Pattern WIKI_FILM = Pattern.compile("(?i)\\bfilm\\b");
    private static final Pattern WIKI_TITLE_SUFFIX = Pattern.compile(
            "(?i) \\((?:[0-9]{4} )?(?:(?:[\\w-]+ ){0,3}(?:film|TV series|miniseries))\\)$");
    private static final Map<String, String> WEB = Collections.singletonMap("User-Agent", "Mozilla/5.0");
    private static String tvdbToken, tvdbConfiguration;
    private static long tvdbExpires;
    private static volatile Map<Integer, String> tvdbPeopleTypes;

    private TitleSources() { }

    static void imdb(Details out, String id, String name, int year) throws Exception {
        String titleUrl = "https://www.imdb.com/title/" + id + "/";
        imdbTitle(out, Net.html(titleUrl, WEB, true), name, year);
        if (out.kind != null && !out.kindConflict) out.titleId = "imdb:" + id;
        if (out.kind != null && !hasCrew(out, PRODUCER))
            imdbFullCredits(out, Net.html(titleUrl + "fullcredits/", WEB, true));
    }

    private static boolean hasCrew(Details details, String role) {
        for (Person person : details.crew) if (role.equals(person.role)) return true;
        return false;
    }

    private static void imdbTitle(Details out, String page, String name, int year) throws Exception {
        schema(out, page, name, year);
        if (out.kind == null || out.kindConflict) return;
        boolean tv = MetadataConsensus.TV.equals(out.kind);
        out.imdb = out.rating > 0;
        Matcher match = NEXT_DATA.matcher(page);
        if (!match.find()) return;
        JSONObject data = object(new JSONObject(match.group(1)), "props", "pageProps");
        if (data == null) return;
        JSONObject main = data.optJSONObject("mainColumnData");
        JSONObject top = data.optJSONObject("aboveTheFoldData");
        JSONObject runtime = object(top, "runtime");
        if (out.minutes == 0 && runtime != null) out.minutes = runtime.optInt("seconds") / 60;
        JSONObject cast = object(main, "cast");
        List<Credits.Person> billed = new ArrayList<>();
        JSONArray edges = cast == null ? null : cast.optJSONArray("edges");
        for (int i = 0; edges != null && i < edges.length() && billed.size() < CAST_LIMIT; i++) {
            JSONObject credit = object(edges.optJSONObject(i), "node");
            Person actor = imdbPerson(credit, ACTOR);
            if (actor == null) continue;
            JSONArray characters = credit.optJSONArray("characters");
            actor.character = character(characters == null ? null : characters.optJSONObject(0), "name");
            billed.add(actor);
        }
        if (!billed.isEmpty()) {
            out.cast.clear();
            out.cast.addAll(billed);
        }
        imdbCrew(out, main, "directors", DIRECTOR);
        imdbCrew(out, main, "producers", PRODUCER);
        imdbCrew(out, main, "writers", WRITER);
        if (tv) imdbCrew(out, main, "creators", "Created by");
        JSONArray principal = top == null ? null : top.optJSONArray("principalCredits");
        for (int i = 0; principal != null && i < principal.length(); i++) {
            JSONObject group = principal.optJSONObject(i);
            String label = character(object(group, "category"), "id");
            if ("director".equals(label)) imdbGroup(out, group, DIRECTOR);
            if ("producer".equals(label)) imdbGroup(out, group, PRODUCER);
            if ("writer".equals(label)) imdbGroup(out, group, WRITER);
            if (tv && "creator".equals(label)) imdbGroup(out, group, "Created by");
        }
    }

    /** The full credits page includes production credits omitted from the title overview. */
    private static void imdbFullCredits(Details out, String page) {
        imdbSection(out, page, "producer", PRODUCER);
        imdbSection(out, page, "director", DIRECTOR);
        imdbSection(out, page, "writer", WRITER);
    }

    private static void imdbSection(Details out, String page, String category, String role) {
        Pattern section = Pattern.compile("(?is)<h4[^>]+id=[\"']" + category
                + "[\"'][^>]*>.*?</h4>.*?<table[^>]*>(.*?)</table>");
        Matcher legacy = section.matcher(page);
        String body = null;
        if (legacy.find()) body = legacy.group(1);
        else {
            Matcher heading = Pattern.compile("data-testid=[\"']sub-section-" + category + "[\"']").matcher(page);
            if (heading.find()) {
                int end = page.indexOf("data-testid=\"sub-section-", heading.end());
                body = page.substring(heading.end(), end < 0 ? page.length() : end);
            }
        }
        if (body == null) return;
        Matcher link = Pattern.compile("(?is)<a\\b[^>]+href=[\"']/name/nm[0-9]+[^\"']*[\"'][^>]*>\\s*([^<>]+)</a>").matcher(body);
        java.util.Set<String> seen = new java.util.HashSet<>();
        while (seen.size() < CREW_LIMIT && link.find()) {
            String name = android.text.Html.fromHtml(link.group(1), android.text.Html.FROM_HTML_MODE_COMPACT).toString().trim();
            if (!name.isEmpty() && seen.add(name)) out.crew.add(person(name, role, null));
        }
    }

    private static Person imdbPerson(JSONObject row, String role) {
        JSONObject name = object(row, "name");
        String person = character(object(name, "nameText"), "text");
        if (person == null) return null;
        String photo = character(object(name, "primaryImage"), "url");
        if (photo != null) photo = photo.replaceFirst("\\._V1.*$", "._V1_QL75_UY176_.jpg");
        return person(person, role, photo);
    }

    private static void imdbCrew(Details out, JSONObject main, String key, String role) {
        JSONArray groups = main == null ? null : main.optJSONArray(key);
        for (int i = 0; groups != null && i < groups.length(); i++) imdbGroup(out, groups.optJSONObject(i), role);
    }

    private static void imdbGroup(Details out, JSONObject group, String role) {
        JSONArray credits = group == null ? null : group.optJSONArray("credits");
        for (int i = 0; credits != null && i < credits.length(); i++) {
            JSONObject credit = credits.optJSONObject(i);
            Person p = imdbPerson(credit, role);
            if ((DIRECTOR.equals(role) || "Created by".equals(role)) && out.creditedCreators.size() < 10) {
                String id = character(object(credit, "name"), "id");
                if (id != null && id.matches("nm[0-9]+")) out.creditedCreators.add("imdb:person:" + id);
            }
            if (p != null) out.crew.add(p);
        }
    }

    static String wikipedia(Details out, String name, int year, boolean tv) throws Exception {
        String suffix = tv ? "TV series" : "film";
        List<String> titles = new ArrayList<>();
        if (year > 0) {
            titles.add(name + " (" + year + " " + suffix + ")");
            if (tv) titles.add(name + " (" + year + " miniseries)");
        }
        titles.add(name + " (" + suffix + ")");
        if (tv) titles.add(name + " (miniseries)");
        titles.add(name);
        if (tv) titles.add(name + " (South African TV series)");
        for (String candidate : titles) {
            JSONObject record;
            try {
                record = json("https://en.wikipedia.org/api/rest_v1/page/summary/"
                        + Net.enc(candidate.replace(' ', '_')).replace("+", "%20"), wikiHeaders());
            } catch (Net.HttpError e) {
                if (e.code == 404) continue;
                throw e;
            }
            String resolvedTitle = record.optString("title");
            String label = resolvedTitle;
            if (!MetadataMerge.titleMatches(name, 0, label, 0)) label = WIKI_TITLE_SUFFIX.matcher(label).replaceFirst("");
            String description = record.optString("description");
            String overview = character(record, "extract");
            String kind = tv ? MetadataConsensus.TV : MetadataConsensus.MOVIE;
            boolean isSeries = WIKI_TV.matcher(description).find();
            boolean typed = tv ? isSeries : !isSeries && WIKI_FILM.matcher(description).find();
            if (!typed || !MetadataMerge.titleMatches(name, 0, label, 0)) continue;
            int foundYear = Credits.year(description);
            if (foundYear == 0) {
                Matcher qualified = Pattern.compile("\\(([0-9]{4}) ").matcher(resolvedTitle);
                if (qualified.find()) foundYear = Integer.parseInt(qualified.group(1));
            }
            if (foundYear == 0 && overview != null) {
                Matcher premiere = Pattern.compile("(?i)\\b(?:premiered|first aired|debuted|was released)\\b[^.]{0,65}?\\b((?:19|20)[0-9]{2})\\b").matcher(overview);
                if (premiere.find()) foundYear = Integer.parseInt(premiere.group(1));
            }
            String wiki = record.optString("wikibase_item");
            if (foundYear > 0 || year == 0) {
                if (!MetadataConsensus.matches(name, year, label, foundYear)) continue;
                out.kind = kind;
                out.startYear = foundYear;
                out.genre = descriptionGenres(description);
                out.overview = overview;
                out.poster = character(record.optJSONObject("originalimage"), "source");
            }
            return wiki.matches("Q[0-9]+") ? wiki : null;
        }
        return null;
    }

    static void review(Details out, String title, int year, boolean tv, String source) throws Exception {
        String slug = slug(title);
        if (slug.isEmpty()) return;
        String url;
        if ("rottentomatoes".equals(source)) url = "https://www.rottentomatoes.com/" + (tv ? "tv/" : "m/") + slug.replace('-', '_');
        else if ("metacritic".equals(source)) url = "https://www.metacritic.com/" + (tv ? "tv/" : "movie/") + slug + "/";
        else url = "https://letterboxd.com/film/" + slug + "/";
        String page = Net.html(url, WEB, true);
        for (JSONObject record : structured(page)) {
            if (!identity(record, title, year, tv)) continue;
            fields(out, record, tv, "metacritic".equals(source) ? 100 : "letterboxd".equals(source) ? 5 : 10);
            if ("rottentomatoes".equals(source)) {
                Matcher critics = Pattern.compile("(?i)(?:critics-score|tomatometerscore)=[\"']([0-9]{1,3})[\"']").matcher(page);
                if (critics.find()) {
                    out.tomatoes = Integer.parseInt(critics.group(1));
                    out.rating = 0;
                }
            }
            return;
        }
    }

    static void justWatch(Details out, String title, int year, boolean tv) throws Exception {
        String slug = slug(title);
        if (slug.isEmpty()) return;
        String url = "https://www.justwatch.com/za/" + (tv ? "tv-show/" : "movie/") + slug;
        for (JSONObject record : structured(Net.html(url, WEB, true))) {
            if (!identity(record, title, year, tv)) continue;
            fields(out, record, tv, 10);
            Object offers = record.opt("offers");
            if (offers instanceof JSONObject || offers instanceof JSONArray && ((JSONArray) offers).length() > 0
                    || hasWatchAction(record.opt("potentialAction"))) {
                String canonical = record.optString("url", url);
                out.availability = PROVIDER_ZA.matcher(canonical).matches() ? canonical : url;
            }
            return;
        }
    }

    private static boolean hasWatchAction(Object value) {
        if (value instanceof JSONObject) {
            JSONObject action = (JSONObject) value;
            return "WatchAction".equals(action.optString("@type")) && !action.isNull("target");
        }
        if (value instanceof JSONArray) {
            JSONArray actions = (JSONArray) value;
            for (int i = 0; i < actions.length(); i++) if (hasWatchAction(actions.opt(i))) return true;
        }
        return false;
    }

    static void omdb(Details out, String key, String name, int year, boolean tv, String imdbId) throws Exception {
        String query = imdbId != null && imdbId.matches("tt[0-9]+") ? "&i=" + imdbId
                : "&t=" + Net.enc(name) + "&type=" + (tv ? "series" : "movie") + (year > 0 ? "&y=" + year : "");
        JSONObject hit = new JSONObject(Net.getWithoutRedirects("https://www.omdbapi.com/?apikey=" + Net.enc(key) + query, null));
        int first = dateYear(hit.optString("Year").split("[–—-]", -1)[0]);
        if (!(tv ? "series" : "movie").equals(hit.optString("Type"))
                || !MetadataConsensus.matches(name, year, hit.optString("Title"), first)) return;
        out.kind = tv ? MetadataConsensus.TV : MetadataConsensus.MOVIE;
        out.startYear = first;
        String id = hit.optString("imdbID");
        if (id.matches("tt[0-9]+")) out.titleId = "imdb:" + id;
        out.rating = hit.optDouble("imdbRating", 0);
        out.imdb = out.rating > 0;
        out.genre = genres(none(hit, "Genre"));
        out.overview = none(hit, "Plot");
        out.poster = none(hit, "Poster");
        String minutes = hit.optString("Runtime").replaceFirst(" min$", "");
        if (minutes.matches("[0-9]{1,4}")) out.minutes = Integer.parseInt(minutes);
        names(out.cast, none(hit, "Actors"), ACTOR);
        names(out.crew, none(hit, "Director"), DIRECTOR);
        names(out.crew, none(hit, "Writer"), WRITER);
        JSONArray ratings = hit.optJSONArray("Ratings");
        for (int i = 0; ratings != null && i < ratings.length(); i++) {
            JSONObject row = ratings.optJSONObject(i);
            if (row == null || !RatingValues.TOMATOES.equals(row.optString("Source"))) continue;
            String value = row.optString("Value");
            if (value.matches("[0-9]{1,3}%")) out.tomatoes = Integer.parseInt(value.substring(0, value.length() - 1));
        }
    }

    static void trakt(Details out, String key, String name, int year, boolean tv) throws Exception {
        String type = tv ? "show" : "movie", root = "https://api.trakt.tv";
        Map<String, String> headers = new HashMap<>();
        headers.put("trakt-api-key", key);
        headers.put("trakt-api-version", "2");
        headers.put("Content-Type", "application/json");
        JSONArray hits = new JSONArray(Net.getWithoutRedirects(root + "/search/" + type + "?query=" + Net.enc(name) + "&extended=full", headers));
        JSONArray rows = new JSONArray();
        for (int i = 0; i < hits.length(); i++) {
            JSONObject hit = object(hits.optJSONObject(i), type);
            if (hit != null) rows.put(hit);
        }
        JSONObject hit = best(rows, name, year, "title", "year");
        if (hit == null) return;
        out.kind = tv ? MetadataConsensus.TV : MetadataConsensus.MOVIE;
        standard(out, hit);
        JSONObject ids = hit.optJSONObject("ids");
        int id = ids == null ? 0 : ids.optInt("trakt");
        if (id > 0) traktPeople(out, json(root + "/" + type + "s/" + id + "/people", headers));
    }

    private static void traktPeople(Details out, JSONObject data) {
        JSONArray cast = data.optJSONArray("cast");
        for (int i = 0; cast != null && i < cast.length() && i < CAST_LIMIT; i++) {
            JSONObject row = cast.optJSONObject(i);
            String name = character(object(row, "person"), "name");
            if (name == null) continue;
            Person actor = person(name, ACTOR, null);
            JSONArray parts = row.optJSONArray("characters");
            actor.character = parts == null ? character(row, "character") : parts.optString(0, null);
            out.cast.add(actor);
        }
        JSONObject crew = data.optJSONObject("crew");
        for (Iterator<String> groups = crew == null ? Collections.<String>emptyList().iterator() : crew.keys(); groups.hasNext(); ) {
            JSONArray group = crew.optJSONArray(groups.next());
            for (int i = 0; group != null && i < group.length(); i++) {
                JSONObject row = group.optJSONObject(i);
                String name = character(object(row, "person"), "name");
                if (name == null) continue;
                JSONArray jobs = row.optJSONArray("jobs");
                for (int j = 0; jobs != null && j < jobs.length(); j++) {
                    String role = CreditMetadata.role(jobs.optString(j));
                    if (role != null) out.crew.add(person(name, role, null));
                }
            }
        }
    }

    static void tvdb(Details out, String key, String pin, String name, int year, boolean tv) throws Exception {
        String type = tv ? "series" : "movie", root = "https://api4.thetvdb.com/v4";
        Map<String, String> headers = Collections.singletonMap("Authorization", "Bearer " + tvdbToken(root, key, pin));
        JSONArray hits = json(root + "/search?type=" + type + "&query=" + Net.enc(name), headers).optJSONArray("data");
        JSONObject hit = best(hits, name, year, "name", "year");
        if (hit != null) {
            out.kind = tv ? MetadataConsensus.TV : MetadataConsensus.MOVIE;
            out.startYear = hit.optInt("year");
            out.poster = character(hit, "image_url");
            out.overview = character(hit, "overview");
            int id = hit.optInt("tvdb_id");
            if (id <= 0) return;
            JSONObject record = json(root + "/" + (tv ? "series" : "movies") + "/" + id + "/extended", headers).optJSONObject("data");
            if (record == null) return;
            out.genre = genres(record.optJSONArray("genres"));
            out.minutes = tv ? record.optInt("averageRuntime") : record.optInt("runtime");
            JSONArray rows = record.optJSONArray("characters");
            List<JSONObject> ordered = new ArrayList<>();
            for (int j = 0; rows != null && j < rows.length(); j++) if (rows.optJSONObject(j) != null) ordered.add(rows.optJSONObject(j));
            Collections.sort(ordered, new Comparator<JSONObject>() {
                @Override public int compare(JSONObject a, JSONObject b) { return Integer.compare(a.optInt("sort"), b.optInt("sort")); }
            });
            Map<Integer, String> types = ordered.isEmpty() ? Collections.<Integer, String>emptyMap() : tvdbPeopleTypes(root, headers);
            for (JSONObject row : ordered) {
                String personName = character(row, "personName");
                if (personName == null) continue;
                int peopleType = row.optInt("peopleType", row.optInt("type"));
                String job = row.optString("peopleTypeName", types.get(peopleType));
                if ("Actor".equalsIgnoreCase(job)) {
                    Person actor = person(personName, ACTOR, character(row, "personImgURL"));
                    actor.character = character(row, "name");
                    out.cast.add(actor);
                } else {
                    String role = job == null ? null : CreditMetadata.role(job);
                    if (role != null) out.crew.add(person(personName, role, character(row, "personImgURL")));
                }
            }
            return;
        }
    }

    private static Map<Integer, String> tvdbPeopleTypes(String root, Map<String, String> headers) throws Exception {
        Map<Integer, String> cached = tvdbPeopleTypes;
        if (cached != null) return cached;
        Map<Integer, String> types = new HashMap<>();
        JSONArray records = json(root + "/people/types", headers).optJSONArray("data");
        for (int i = 0; records != null && i < records.length(); i++) {
            JSONObject row = records.optJSONObject(i);
            if (row != null) types.put(row.optInt("id"), row.optString("name"));
        }
        if (!types.isEmpty()) tvdbPeopleTypes = types;
        return types;
    }

    private static synchronized String tvdbToken(String root, String key, String pin) throws Exception {
        long now = System.currentTimeMillis();
        String config = key + "|" + pin;
        if (config.equals(tvdbConfiguration) && now < tvdbExpires) return tvdbToken;
        JSONObject payload = new JSONObject().put("apikey", key);
        if (!pin.isEmpty()) payload.put("pin", pin);
        JSONObject response = new JSONObject(Net.postJson(root + "/login", payload.toString()));
        String token = character(response.optJSONObject("data"), "token");
        if (token == null) throw new java.io.IOException("TVDB login returned no token");
        tvdbConfiguration = config;
        tvdbExpires = now + 86_400_000L;
        return tvdbToken = token;
    }

    static void simkl(Details out, String key, String name, int year, boolean tv) throws Exception {
        Map<String, String> headers = new HashMap<>();
        headers.put("simkl-api-key", key);
        headers.put("Content-Type", "application/json");
        JSONArray hits = new JSONArray(Net.getWithoutRedirects("https://api.simkl.com/search/" + (tv ? "tv" : "movie")
                + "?q=" + Net.enc(name) + "&extended=full&limit=10", headers));
        JSONObject hit = best(hits, name, year, "title", "year");
        if (hit == null) return;
        out.kind = tv ? MetadataConsensus.TV : MetadataConsensus.MOVIE;
        standard(out, hit);
        JSONObject rating = object(hit, "ratings", "simkl");
        if (rating != null) out.rating = rating.optDouble("rating", out.rating);
        out.simklLink = character(hit, "url");
        if (out.simklLink == null || !out.simklLink.startsWith("https://simkl.com/")) out.simklLink = "https://simkl.com/";
        names(out.cast, character(hit, "actors"), ACTOR);
        names(out.crew, character(hit, "director"), DIRECTOR);
    }

    private static void standard(Details out, JSONObject hit) {
        out.startYear = hit.optInt("year");
        out.genre = genres(hit.optJSONArray("genres"));
        out.rating = hit.optDouble("rating", 0);
        out.overview = character(hit, "overview");
        out.minutes = hit.optInt("runtime");
    }

    private static JSONObject json(String url, Map<String, String> headers) throws Exception {
        return new JSONObject(headers != null && (headers.containsKey("Authorization") || headers.containsKey("trakt-api-key"))
                ? Net.getWithoutRedirects(url, headers) : Net.get(url, headers));
    }

    private static JSONObject object(JSONObject root, String... path) {
        for (String key : path) {
            if (root == null) return null;
            root = root.optJSONObject(key);
        }
        return root;
    }

    private static List<JSONObject> structured(String page) {
        List<JSONObject> out = new ArrayList<>();
        Matcher match = JSON_LD.matcher(page);
        while (match.find()) {
            try { collect(new org.json.JSONTokener(match.group(1)).nextValue(), out, 0); }
            catch (org.json.JSONException ignored) { }
        }
        return out;
    }

    private static void collect(Object value, List<JSONObject> out, int depth) {
        if (depth > 6) return;
        if (value instanceof JSONObject) {
            JSONObject row = (JSONObject) value;
            out.add(row);
            for (String field : new String[]{"@graph", "mainEntity", "about", "itemReviewed"})
                collect(row.opt(field), out, depth + 1);
        } else if (value instanceof JSONArray) {
            JSONArray rows = (JSONArray) value;
            for (int i = 0; i < rows.length(); i++) collect(rows.opt(i), out, depth + 1);
        }
    }

    private static boolean type(JSONObject row, boolean tv) {
        Object value = row.opt("@type");
        if (value instanceof JSONArray) {
            JSONArray types = (JSONArray) value;
            for (int i = 0; i < types.length(); i++) if (schemaType(types.optString(i), tv)) return true;
            return false;
        }
        return value instanceof String && schemaType((String) value, tv);
    }

    private static boolean schemaType(String label, boolean tv) {
        String type = label.replaceFirst("^https?://schema\\.org/", "");
        return tv ? "TVSeries".equals(type) || "TVMiniSeries".equals(type) : "Movie".equals(type);
    }

    private static int releaseYear(JSONObject row) {
        for (String key : new String[]{"datePublished", "startDate", "releaseDate"}) {
            int year = dateYear(row.optString(key));
            if (year > 0) return year;
        }
        JSONObject release = row.optJSONObject("releasedEvent");
        return release == null ? 0 : dateYear(release.optString("startDate"));
    }

    private static boolean identity(JSONObject row, String name, int year, boolean tv) {
        return type(row, tv) && MetadataConsensus.matches(name, year, row.optString("name"), releaseYear(row));
    }

    private static void fields(Details out, JSONObject row, boolean tv, int maxRating) {
        out.kind = tv ? MetadataConsensus.TV : MetadataConsensus.MOVIE;
        out.startYear = releaseYear(row);
        out.genre = genres(row.opt("genre"));
        out.rating = score(row.optJSONObject("aggregateRating"), maxRating);
        out.overview = character(row, "description");
        Object poster = row.opt("image");
        if (poster instanceof String) out.poster = (String) poster;
        if (poster instanceof JSONObject) out.poster = character((JSONObject) poster, "url");
        try { out.minutes = (int) java.time.Duration.parse(row.optString("duration")).toMinutes(); }
        catch (java.time.DateTimeException ignored) { }
        people(out.cast, row.opt("actor"), ACTOR);
        people(out.crew, row.opt("director"), DIRECTOR);
        people(out.crew, row.opt("producer"), PRODUCER);
        if (tv) people(out.crew, row.opt("creator"), WRITER);
    }

    static void schema(Details out, String page, String name, int year) {
        JSONObject chosen = null;
        boolean tv = false;
        int rank = -1;
        for (JSONObject row : structured(page)) {
            boolean show = identity(row, name, year, true);
            if (!show && !identity(row, name, year, false)) continue;
            int score = MetadataConsensus.matchRank(year, releaseYear(row));
            if (score > rank) {
                chosen = row;
                tv = show;
                rank = score;
                out.kindConflict = false;
            } else if (score == rank && tv != show) out.kindConflict = true;
        }
        if (chosen != null && !out.kindConflict) fields(out, chosen, tv, 10);
    }

    static void publicPage(Details out, String name, int year, boolean tv, boolean tvdb) throws Exception {
        String slug = slug(name);
        if (slug.isEmpty()) return;
        String root = tvdb ? "https://www.thetvdb.com" : "https://www.tvguide.com";
        String path = tvdb ? (tv ? "/series/" : "/movies/") : (tv ? "/tvshows/" : "/movies/");
        if (tvdb) {
            String page = Net.html(root + path + slug, WEB, true);
            for (JSONObject row : structured(page)) {
                if (!identity(row, name, year, tv)) continue;
                fields(out, row, tv, 10);
                return;
            }
            String title = extract(page, "(?is)<title>\\s*(.*?)\\s*-\\s*TheTVDB\\.com\\s*</title>");
            String date = extract(page, "(?is)(?:First Aired|Released)\\s*</[^>]+>\\s*(?:</[^>]+>\\s*)*<[^>]+>\\s*([^<]{1,80})");
            int foundYear = Credits.year(date);
            if (!MetadataConsensus.matches(name, year, title, foundYear)) return;
            out.kind = tv ? MetadataConsensus.TV : MetadataConsensus.MOVIE;
            out.startYear = foundYear;
            Matcher genre = Pattern.compile("(?is)href=[\"'](?:https://www\\.thetvdb\\.com)?/genres/[^\"']+[\"'][^>]*>\\s*([^<]+)").matcher(page);
            List<String> labels = new ArrayList<>();
            while (genre.find()) labels.add(genre.group(1).trim());
            if (!labels.isEmpty()) out.genre = String.join(" · ", labels);
            return;
        }
        String search = Net.html(root + "/search/?q=" + Net.enc(name), WEB, true);
        Matcher links = Pattern.compile("href=[\"'](?:https://www\\.tvguide\\.com)?(" + path + Pattern.quote(slug)
                + "/[0-9]+/)[\"']").matcher(search);
        java.util.Set<String> visited = new java.util.HashSet<>();
        while (links.find() && visited.size() < 3) {
            String link = links.group(1);
            if (!visited.add(link)) continue;
            for (JSONObject row : structured(Net.html(root + link, WEB, true))) {
                if (!identity(row, name, year, tv)) continue;
                fields(out, row, tv, 10);
                return;
            }
        }
    }

    private static String extract(String page, String pattern) {
        Matcher match = Pattern.compile(pattern).matcher(page);
        return match.find() ? android.text.Html.fromHtml(match.group(1)).toString().trim() : null;
    }

    static void official(Details out, String provider, String description, String name, int year) throws Exception {
        if (provider == null || description == null) return;
        String hosts;
        switch (provider) {
            case "Netflix": hosts = "netflix.com|www.netflix.com"; break;
            case "Prime Video": hosts = "primevideo.com|www.primevideo.com"; break;
            case "Warner Bros.": case "Warner Bros. Entertainment": case "Warner Bros. Pictures": hosts = "www.warnerbros.com|warnerbros.com"; break;
            case "Universal Pictures": hosts = "www.universalpictures.com|universalpictures.com"; break;
            case "Sony Pictures Entertainment": hosts = "www.sonypictures.com|sonypictures.com"; break;
            case "Hulu": hosts = "www.hulu.com|press.hulu.com"; break;
            case "Paramount Plus": case "Paramount Pictures": hosts = "www.paramountmovies.com|paramountmovies.com|www.paramountplus.com"; break;
            case "Disney": case "Disney+": case "Disney Plus": hosts = "movies.disney.com|www.disneyplus.com"; break;
            case "HBO": case "Max": case "HBO Max": hosts = "www.hbo.com|www.max.com|www.hbomax.com"; break;
            case "Apple TV": case "Apple TV+": hosts = "tv.apple.com|www.apple.com"; break;
            default:
                if (!provider.startsWith("SABC")) return;
                hosts = "www.sabc.co.za|www.sabc1.co.za|www.sabc-plus.com|sabc-plus.com";
        }
        List<String> allowed = java.util.Arrays.asList(hosts.split("\\|"));
        Matcher links = Pattern.compile("https://[^\\s<>\"']+").matcher(description);
        while (links.find()) {
            java.net.URI url;
            try { url = java.net.URI.create(links.group().replaceFirst("[.,)]+$", "")); }
            catch (IllegalArgumentException ignored) { continue; }
            if (url.getUserInfo() != null || url.getPort() != -1 || !allowed.contains(url.getHost())
                    || url.getRawPath() == null || url.getRawPath().length() < 2) continue;
            try { schema(out, Net.html(url.toASCIIString(), WEB, false), name, year); }
            catch (Net.HttpError error) {
                if (error.code == 404 || error.code >= 300 && error.code < 400) continue;
                throw error;
            }
            if (out.kind != null || out.kindConflict) return;
        }
    }

    private static String descriptionGenres(String description) {
        Matcher words = Pattern.compile("(?i)\\b(science fiction|soap opera|reality(?: television)?|sitcom|telenovela|"
                + "action|adventure|animation|biographical|comedy|crime|documentary|drama|fantasy|horror|"
                + "mystery|romance|thriller|western)\\b").matcher(description);
        List<String> genres = new ArrayList<>();
        while (words.find()) genres.add(words.group());
        return genres.isEmpty() ? null : String.join(" · ", genres);
    }

    static String genres(Object value) {
        List<String> genres = new ArrayList<>();
        if (value instanceof JSONArray) {
            JSONArray rows = (JSONArray) value;
            for (int i = 0; i < rows.length(); i++) {
                Object entry = rows.opt(i);
                if (entry instanceof JSONObject) entry = character((JSONObject) entry, "name");
                if (entry instanceof String && !((String) entry).trim().isEmpty()) genres.add((String) entry);
            }
        } else if (value instanceof String) {
            for (String name : ((String) value).split(","))
                if (!name.trim().isEmpty()) genres.add(name.trim());
        }
        return genres.isEmpty() ? null : android.text.TextUtils.join(" · ", genres);
    }

    private static double score(JSONObject data, int defaultMax) {
        if (data == null) return 0;
        String raw = data.optString("ratingValue");
        boolean percent = raw.endsWith("%");
        double value;
        try { value = Double.parseDouble(percent ? raw.substring(0, raw.length() - 1) : raw); }
        catch (NumberFormatException ignored) { return 0; }
        double max = percent ? 100 : data.optDouble("bestRating", defaultMax);
        return value > 0 && max > 0 && value <= max ? value * 10 / max : 0;
    }

    private static String none(JSONObject row, String field) {
        String value = character(row, field);
        return "N/A".equals(value) ? null : value;
    }

    private static void people(List<Person> into, Object value, String role) {
        if (value instanceof JSONObject) {
            JSONObject row = (JSONObject) value;
            if ("Organization".equals(row.optString("@type"))) return;
            String name = character(row, "name");
            if (name != null) into.add(person(name, role, null));
        } else if (value instanceof JSONArray) {
            JSONArray list = (JSONArray) value;
            for (int i = 0; i < list.length(); i++) {
                JSONObject row = list.optJSONObject(i);
                if (row != null) people(into, row, role);
            }
        }
    }

    private static void names(List<Person> into, String names, String role) {
        if (names == null) return;
        for (String name : names.split("\\s*,\\s*")) if (!name.isEmpty()) into.add(person(name, role, null));
    }

    private static String slug(String name) { return MetadataMerge.name(name).toLowerCase(Locale.ROOT).replace(' ', '-'); }
}
