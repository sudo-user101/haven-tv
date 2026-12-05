package com.homeswitch.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Which YouTube channels feed each app's tile.
 *
 * Known services come from assets/providers.json (built from tools/providers.src.json by
 * tools/resolve_providers.py). Each entry has a "kind":
 *   creators — most-viewed recent videos from a list of top creators (YouTube)
 *   trailers — most-viewed trailers from official studio/streaming channels (Plex)
 *   shows    — uploads grouped into shows and ranked, top 10 (SABC+)
 *   channel  — the service's own official YouTube channel(s) (Netflix, Prime Video, …)
 *
 * Unlisted media apps use a weekly cached YouTube channel search.
 */
final class Providers {

    static final class Provider {
        String name, kind;
        String[][] channels;     // {channelId, channelName, provenance}
        boolean mixTrailers;     // alternate the service's videos with movie/TV trailers
        boolean uploads;         // show the channels' own posts as they are (not trailers-only)
        String[] watchNames = new String[0];
        boolean auto;            // found automatically, not from the registry
    }

    private static Providers instance;

    static synchronized Providers get(Context c) {
        if (instance == null) instance = new Providers(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final SharedPreferences cache;
    private final Map<String, Provider> byPackage = new HashMap<>();
    private final WatchlistSources watchlistSources = new WatchlistSources();
    private final Map<String, Provider> byKind = new HashMap<>();

    private Providers(Context c) {
        ctx = c;
        cache = c.getSharedPreferences(MetadataPrefs.PROVIDERS, Context.MODE_PRIVATE);
        try (InputStream in = c.getAssets().open("providers.json")) {
            JSONArray list = new JSONObject(new String(Net.readAll(in), StandardCharsets.UTF_8)).getJSONArray("providers");
            for (int i = 0; i < list.length(); i++) {
                try {
                    JSONObject o = list.getJSONObject(i);
                    Provider p = new Provider();
                    p.name = o.getString("name");
                    p.kind = o.getString("kind");
                    p.mixTrailers = o.optBoolean("mixTrailers", false);
                    p.uploads = o.optBoolean("uploads", false);
                    JSONArray names = o.optJSONArray("tmdbWatchNames");
                    if (names != null) {
                        p.watchNames = new String[names.length()];
                        for (int j = 0; j < names.length(); j++) p.watchNames[j] = names.getString(j);
                    }
                    JSONArray ch = o.getJSONArray("channels");
                    JSONArray official = o.optJSONArray("watchlistChannels");
                    String[] officialNames = new String[official == null ? 0 : official.length()];
                    for (int j = 0; j < officialNames.length; j++) officialNames[j] = official.getString(j);
                    List<String[]> channels = new ArrayList<>();
                    for (int j = 0; j < ch.length(); j++) {
                        try {
                            JSONObject channel = ch.getJSONObject(j);
                            String provenance = "confirmed".equals(channel.optString("provenance")) ? "confirmed" : "registry";
                            String id = channel.getString("id"), name = channel.getString("name");
                            channels.add(new String[]{id, name, provenance});
                            watchlistSources.register(p.name, p.kind, id, name, officialNames);
                        } catch (org.json.JSONException error) {
                            JsonItems.skip("registry channel", j);
                        }
                    }
                    p.channels = channels.toArray(new String[0][]);
                    if (p.channels.length == 0 && p.watchNames.length == 0) continue;
                    JSONArray pk = o.getJSONArray("packages");
                    for (int j = 0; j < pk.length(); j++) byPackage.put(pk.getString(j), p);
                    if (!p.kind.equals("channel") && !byKind.containsKey(p.kind)) byKind.put(p.kind, p);
                } catch (org.json.JSONException error) {
                    JsonItems.skip("provider registry", i);
                }
            }
        } catch (Exception e) {
            Log.w(TrendingClient.TAG, "providers.json: " + e);
        }
    }

    /** The channels behind a built-in kind (creators / trailers / shows). */
    String[][] channels(String kind) {
        Provider p = byKind.get(kind);
        return p == null ? new String[0][] : p.channels;
    }

    boolean officialFilmChannel(String id) {
        if (id == null || id.isEmpty()) return false;
        if (watchlistSources.source(true, id) != null) return true;
        for (String kind : new String[]{"trailers", "shows"}) for (String[] channel : channels(kind))
            if (id.equals(channel[0]) && !"Rotten Tomatoes Trailers".equals(channel[1])) return true;
        return false;
    }

    String watchlistSource(boolean youtube, String channelId) {
        return watchlistSources.source(youtube, channelId);
    }

    boolean registered(String pkg) { return byPackage.containsKey(pkg); }

    /** The provider for an installed app: from the registry, or found automatically (or null). */
    Provider forPackage(String pkg) {
        Provider p = byPackage.get(pkg);
        if (p != null) return p;
        JSONObject hit = cached(pkg);
        String id = hit.optString("channelId");
        String provenance = hit.optString("provenance", "discovered");
        String title = hit.optString("title");
        boolean confirmed = "confirmed".equals(provenance);
        long checked = hit.optLong("checkedAt");
        long age = System.currentTimeMillis() - checked;
        if (!confirmed && (age < 0 || age > MetadataBudget.AGE)) return null;
        if (!id.matches("UC[\\w-]{22}") || (!confirmed && !strongNameMatch(hit.optString("label"), title))) return null;
        Provider auto = new Provider();
        auto.kind = "channel";
        auto.auto = true;
        auto.name = hit.optString("label", pkg);
        auto.channels = new String[][]{{id, title, confirmed ? "confirmed" : "discovered"}};
        return auto;
    }

    static boolean strongNameMatch(String label, String channel) {
        return ChannelSearch.nameMatch(label, channel) > 65;
    }

    private JSONObject cached(String pkg) {
        try { return new JSONObject(cache.getString("channel:" + pkg, "{}")); }
        catch (org.json.JSONException | ClassCastException e) { return new JSONObject(); }
    }

    static boolean isMediaApp(PackageManager pm, ApplicationInfo app, String label) {
        String pkg = app.packageName;
        String name = (label + " " + pkg).toLowerCase(Locale.ROOT);
        int category = app.category;
        if (pkg.startsWith("com.homeswitch.") || pkg.equals("android")
                || name.matches(".*(?:settings|file[ ._-]*(?:manager|explorer)|filemanager|documentsui"
                        + "|browser|launcher|optimizer|system[ ._-]*(?:ui|updat|tool)|packageinstaller).*")) return false;
        Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg);
        if (!pm.queryIntentActivities(web, 0).isEmpty()
                && !pm.queryIntentActivities(web.setData(Uri.parse("https://example.org")), 0).isEmpty()) return false;
        if (category == ApplicationInfo.CATEGORY_VIDEO || category == ApplicationInfo.CATEGORY_AUDIO
                || category == ApplicationInfo.CATEGORY_NEWS) return true;
        return pm.getLeanbackLaunchIntentForPackage(pkg) != null
                && name.matches(".*(?:tv|play|video|movie|film|stream|music|news|sport|plus|max|prime|kids|anime).*");
    }

    /** Run only on the feed worker. Keep a good match through transient search failures. */
    Provider discover(String pkg, String label, String key) throws org.json.JSONException {
        JSONObject hit = cached(pkg);
        if (Net.offline() || registered(pkg) || "confirmed".equals(hit.optString("provenance"))) return forPackage(pkg);
        long now = System.currentTimeMillis(), checked = hit.optLong("checkedAt");
        if ((label.equals(hit.optString("label")) && now >= checked && now - checked < 7L * 24 * 3600_000)
                || !Backoff.mayRetry(hit.optLong("failAt"), hit.optInt("fails"), now)) return forPackage(pkg);
        ChannelSearch.Candidate chosen = null;
        boolean failed = false;
        try {
            List<ChannelSearch.Candidate> candidates = key.isEmpty()
                    ? ChannelSearch.extract(Net.html("https://www.youtube.com/results?search_query="
                            + Net.enc(label) + "+official&sp=EgIQAg%3D%3D", browserHeaders(), true))
                    : apiSearch(label, key);
            chosen = bestDiscovery(label, candidates);
        } catch (Exception e) {
            failed = true;
        }
        if (chosen == null) {
            List<ChannelSearch.Candidate> handles = new ArrayList<>();
            String base = label.replaceAll("[^A-Za-z0-9]", "");
            if (base.length() >= 3) for (String handle : new String[]{base, base + "TV", base + "Official"}) {
                try {
                    String page = Net.html("https://www.youtube.com/@" + handle, browserHeaders(), true);
                    java.util.regex.Matcher id = java.util.regex.Pattern.compile("\"externalId\":\"(UC[\\w-]{22})\"").matcher(page);
                    java.util.regex.Matcher t = java.util.regex.Pattern.compile("<meta property=\"og:title\" content=\"([^\"]*)\"").matcher(page);
                    if (!id.find() || !t.find()) continue;
                    String title = android.text.Html.fromHtml(t.group(1)).toString();
                    handles.add(new ChannelSearch.Candidate(id.group(1), title, false, 0));
                } catch (Net.HttpError e) {
                    if (e.code != 404) failed = true;
                } catch (Exception e) {
                    failed = true;
                }
            }
            chosen = bestDiscovery(label, handles);
        }
        if (chosen == null && failed) {
            hit.put("failAt", now).put("fails", hit.optInt("fails") + 1);
        } else {
            hit = new JSONObject().put("label", label).put("checkedAt", now)
                    .put("provenance", "discovered").put("channelId", chosen == null ? "" : chosen.id)
                    .put("title", chosen == null ? "" : chosen.title);
            if (chosen != null) Log.i(TrendingClient.TAG, "Auto provider: " + chosen.title);
        }
        MetadataPrefs.save(cache, MetadataPrefs.PROVIDERS, cache.edit().putString("channel:" + pkg, hit.toString()));
        return forPackage(pkg);
    }

    private static ChannelSearch.Candidate bestDiscovery(String label, List<ChannelSearch.Candidate> candidates) {
        List<ChannelSearch.Candidate> matches = new ArrayList<>();
        for (ChannelSearch.Candidate candidate : candidates)
            if (strongNameMatch(label, candidate.title)) matches.add(candidate);
        return ChannelSearch.best(label, matches);
    }

    private static List<ChannelSearch.Candidate> apiSearch(String label, String key) throws Exception {
        String api = "https://www.googleapis.com/youtube/v3/";
        String auth = "&key=" + Net.enc(key);
        JSONArray results = new JSONObject(Net.get(api + "search?part=snippet&type=channel&maxResults=10&q="
                + Net.enc(label) + auth, null)).getJSONArray("items");
        List<ChannelSearch.Candidate> out = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < results.length(); i++) {
            try {
                ids.add(results.getJSONObject(i).getJSONObject("id").getString("channelId"));
            } catch (org.json.JSONException error) {
                JsonItems.skip("provider search", i);
            }
        }
        if (ids.isEmpty()) return out;
        JSONArray channels = new JSONObject(Net.get(api + "channels?part=snippet,statistics&id="
                + Net.enc(android.text.TextUtils.join(",", ids)) + auth, null)).getJSONArray("items");
        for (int i = 0; i < channels.length(); i++) {
            try {
                JSONObject channel = channels.getJSONObject(i);
                JSONObject stats = channel.optJSONObject("statistics");
                // The Data API has no verified-badge field.
                out.add(new ChannelSearch.Candidate(channel.getString("id"), channel.getJSONObject("snippet").getString("title"),
                        false, stats == null ? 0 : stats.optLong("subscriberCount")));
            } catch (org.json.JSONException error) {
                JsonItems.skip("provider search channel", i);
            }
        }
        return out;
    }

    static Map<String, String> browserHeaders() {
        // Keep cookies across redirects (YouTube's consent hop sets one, then redirects back);
        // without a cookie store HttpURLConnection loops until "too many follow-up requests".
        if (java.net.CookieHandler.getDefault() == null)
            java.net.CookieHandler.setDefault(new java.net.CookieManager(null, java.net.CookiePolicy.ACCEPT_ALL));
        Map<String, String> h = new HashMap<>();
        // Desktop Chrome: with an Android UA YouTube serves its mobile site, which carries none of
        // the data we read. The consent cookie avoids the cookie-wall redirect loop.
        h.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Safari/537.36");
        h.put("Accept-Language", "en");
        h.put("Cookie", "SOCS=CAI; CONSENT=YES+1");
        return h;
    }

    /** Every provider in the registry (for Settings / About). */
    List<String> names() {
        List<String> out = new ArrayList<>();
        for (Provider p : byPackage.values()) if (!out.contains(p.name)) out.add(p.name);
        return out;
    }
}
