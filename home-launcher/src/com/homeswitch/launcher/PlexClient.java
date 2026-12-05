package com.homeswitch.launcher;

import com.homeswitch.ui.KindGlyph;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Plex: sign-in with a plex.tv/link code, server discovery, and background items
 * (Continue Watching + Recently Added) with artwork, logos and trailer previews.
 */
final class PlexClient {

    static final String TAG = "HomeLauncher";
    private final SharedPreferences p;

    PlexClient(Context c) {
        p = c.getSharedPreferences("plex", Context.MODE_PRIVATE);
        if (!p.contains("clientId")) p.edit().putString("clientId", UUID.randomUUID().toString()).apply();
    }

    boolean signedIn() { return p.getString("token", null) != null; }

    String serverName() { return p.getString("serverName", null); }

    void signOut() { p.edit().remove("token").remove("server").remove("serverToken").remove("serverName").remove("machineId").apply(); }

    JSONObject cataloguePayload(ShelfItem item) throws Exception {
        JSONObject payload = item.toJson();
        for (String field : new String[]{"previewUrl", "previewFallbackUrl", "imageUrl", "posterUrl", "logoUrl"}) {
            String url = Credits.character(payload, field);
            if (url == null) continue;
            int marker = url.lastIndexOf("X-Plex-Token=");
            if (marker < 1) {
                payload.remove(field);
                continue;
            }
            payload.put(field, url.substring(0, marker - 1));
        }
        return payload;
    }

    boolean restoreCatalogueItem(ShelfItem item) {
        String server = p.getString("server", null), token = p.getString("serverToken", null);
        String machine = p.getString("machineId", null);
        if (!signedIn() || server == null || token == null || machine == null || item.openUri == null
                || !item.openUri.startsWith("plex://server://" + machine + "/")) return false;
        item.previewUrl = catalogueUrl(item.previewUrl, server, token);
        item.previewFallbackUrl = catalogueUrl(item.previewFallbackUrl, server, token);
        item.imageUrl = catalogueUrl(item.imageUrl, server, token);
        item.posterUrl = catalogueUrl(item.posterUrl, server, token);
        item.logoUrl = catalogueUrl(item.logoUrl, server, token);
        return item.previewUrl != null || item.youtubeId != null;
    }

    private static String catalogueUrl(String url, String server, String token) {
        return url == null || !url.startsWith(server + "/") ? null
                : url + (url.contains("?") ? "&" : "?") + "X-Plex-Token=" + token;
    }

    private Map<String, String> headers(String token) {
        Map<String, String> h = new HashMap<>();
        h.put("Accept", "application/json");
        h.put("X-Plex-Product", "Bedroom TV Home");
        h.put("X-Plex-Version", "1.0");
        h.put("X-Plex-Client-Identifier", p.getString("clientId", ""));
        h.put("X-Plex-Device-Name", "Bedroom TV");
        h.put("X-Plex-Platform", "Android");
        if (token != null) h.put("X-Plex-Token", token);
        return h;
    }

    // ---- sign-in (plex.tv/link) --------------------------------------------------------

    /** Returns {pinId, code}. */
    String[] startLink() throws Exception {
        JSONObject o = new JSONObject(Net.post("https://plex.tv/api/v2/pins", headers(null), "strong=false"));
        return new String[]{String.valueOf(o.getLong("id")), o.getString("code")};
    }

    /** True once the user has entered the code; stores the token and finds a server. */
    boolean pollLink(String pinId) throws Exception {
        JSONObject o = new JSONObject(Net.get("https://plex.tv/api/v2/pins/" + pinId, headers(null)));
        String token = o.optString("authToken", "");
        if (token.isEmpty() || token.equals("null")) return false;
        p.edit().putString("token", token).apply();
        findServer();
        return true;
    }

    /** Picks the owned server, preferring a direct local connection that actually answers. */
    void findServer() throws Exception {
        String token = p.getString("token", null);
        if (token == null) return;
        JSONArray res = new JSONArray(Net.get("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1", headers(token)));
        JSONObject best = null;
        for (int i = 0; i < res.length(); i++) {
            JSONObject r = JsonItems.object(res, i, "Plex server");
            if (r == null || r.optJSONArray("connections") == null) continue;
            if (!r.optString("provides").contains("server")) continue;
            if (best == null || (r.optBoolean("owned") && !best.optBoolean("owned"))) best = r;
        }
        if (best == null) { Log.w(TAG, "plex: no server on this account"); return; }
        String serverToken = best.optString("accessToken", token);
        JSONArray conns = best.getJSONArray("connections");
        List<String> order = new ArrayList<>();
        for (int pass = 0; pass < 3; pass++) {
            for (int i = 0; i < conns.length(); i++) {
                JSONObject c = JsonItems.object(conns, i, "Plex connection");
                if (c == null || c.optString("uri").isEmpty()) continue;
                boolean local = c.optBoolean("local"), relay = c.optBoolean("relay");
                if ((pass == 0 && local && !relay) || (pass == 1 && !local && !relay) || (pass == 2 && relay)) order.add(c.optString("uri"));
            }
        }
        for (String uri : order) {
            try {
                Net.get(uri + "/identity", headers(serverToken));
                p.edit().putString("server", uri).putString("serverToken", serverToken)
                        .putString("serverName", best.optString("name"))
                        .putString("machineId", best.optString("clientIdentifier")).apply();
                Log.i(TAG, "plex: using " + best.optString("name") + " at " + uri);
                return;
            } catch (Exception e) { Log.d(TAG, "Plex server discovery failed (" + e.getClass().getSimpleName() + ")"); }
        }
        Log.w(TAG, "plex: server found but not reachable");
    }

    // ---- content -------------------------------------------------------------------------

    List<ShelfItem> fetchItems(int max) throws Exception {
        List<ShelfItem> out = new ArrayList<>();
        String server = p.getString("server", null), token = p.getString("serverToken", null);
        if (server == null) { findServer(); server = p.getString("server", null); token = p.getString("serverToken", null); }
        if (server == null) return out;
        Set<String> seen = new HashSet<>();
        String[] paths = {"/library/onDeck?X-Plex-Container-Size=12", "/library/recentlyAdded?X-Plex-Container-Size=30"};
        for (String path : paths) {
            JSONObject mc;
            try {
                mc = new JSONObject(Net.get(server + path + (path.contains("?") ? "&" : "?") + "includeImages=1", headers(token)))
                        .getJSONObject("MediaContainer");
            } catch (Exception e) {
                Log.w(TAG, "plex: " + path + " failed: " + e.getMessage());
                continue;
            }
            JSONArray md = mc.optJSONArray("Metadata");
            if (md == null) continue;
            for (int i = 0; i < md.length() && out.size() < max; i++) {
                try {
                    ShelfItem it = toItem(server, token, md.getJSONObject(i), path.contains("onDeck"));
                    if (it == null) continue;
                    String key = it.title + "|" + it.subtitle;
                    if (seen.add(key)) out.add(it);
                } catch (Exception error) {
                    JsonItems.skip("Plex shelf", i);
                }
            }
        }
        // Trailers for the first few items (Plex Pass extras); otherwise preview the title itself.
        for (int i = 0; i < Math.min(out.size(), 8); i++) addTrailer(server, token, out.get(i));
        return out;
    }

    private ShelfItem toItem(String server, String token, JSONObject m, boolean continueWatching) {
        String type = m.optString("type");
        ShelfItem it = new ShelfItem();
        it.source = ShelfItem.PLEX;
        it.kind = "movie".equals(type) ? KindGlyph.MOVIE : ("show".equals(type) || "episode".equals(type) || "season".equals(type)) ? KindGlyph.TV : null;
        String art;
        String ratingKey = m.optString("ratingKey");
        if (type.equals("episode")) {
            it.title = m.optString("grandparentTitle");
            it.subtitle = (continueWatching ? "Continue · " : "New episode · ") + "S" + m.optInt("parentIndex") + " E" + m.optInt("index") + " · " + m.optString("title");
            art = m.optString("grandparentArt", m.optString("art"));
            it.logoUrl = logo(server, token, m, true);
        } else if (type.equals("movie")) {
            it.title = m.optString("title");
            it.subtitle = (continueWatching ? "Continue watching" : "Recently added") + (m.has("year") ? " · " + m.optInt("year") : "");
            art = m.optString("art");
            it.logoUrl = logo(server, token, m, false);
        } else if (type.equals("season")) {
            it.title = m.optString("parentTitle");
            it.subtitle = "New · " + m.optString("title");
            art = m.optString("art", m.optString("parentArt"));
            ratingKey = m.optString("parentRatingKey", ratingKey);
        } else {
            return null; // music, photos etc. don't make good backdrops
        }
        if (art == null || art.isEmpty()) return null;
        String thumb = m.optString(type.equals("episode") ? "grandparentThumb"
                : type.equals("season") ? "parentThumb" : "thumb");
        if (!thumb.isEmpty()) it.posterUrl = server + "/photo/:/transcode?width=500&height=750&url="
                + Net.enc(thumb) + "&X-Plex-Token=" + token;
        it.imageUrl = server + "/photo/:/transcode?width=1920&height=1080&minSize=1&upscale=1&url=" + Net.enc(art) + "&X-Plex-Token=" + token;
        it.openUri = "plex://server://" + p.getString("machineId", "") + "/com.plexapp.plugins.library/library/metadata/" + m.optString("ratingKey");
        it.openPackage = "com.plexapp.android";
        // Fallback preview: the title itself, muted, from about a quarter of the way in.
        JSONArray media = m.optJSONArray("Media");
        if (media != null && media.length() > 0) {
            JSONObject first = JsonItems.object(media, 0, "Plex media");
            if (first == null) return null;
            JSONArray parts = first.optJSONArray("Part");
            if (parts == null && first.has("Part") && !first.isNull("Part")) {
                JsonItems.skip("Plex media parts", 0);
                return null;
            }
            if (parts != null && parts.length() > 0) {
                String part = partKey(parts);
                if (part == null) return null;
                it.previewUrl = server + part + "?X-Plex-Token=" + token;
                it.previewStartMs = m.optLong("duration", 0) / 4;
            }
        }
        it.youtubeId = null;
        // remember which ratingKey has extras (shows use the show, not the episode)
        it.subtitle = it.subtitle == null ? "" : it.subtitle;
        it.openUri = it.openUri + "#extras=" + (type.equals("episode") ? m.optString("grandparentRatingKey") : ratingKey);
        return it;
    }

    private String logo(String server, String token, JSONObject m, boolean show) {
        JSONArray imgs = m.optJSONArray("Image");
        if (imgs != null) {
            for (int i = 0; i < imgs.length(); i++) {
                JSONObject im = imgs.optJSONObject(i);
                if (im != null && "clearLogo".equals(im.optString("type"))) {
                    String url = im.optString("url");
                    if (show && !url.contains("grandparent") && m.has("grandparentRatingKey")) continue;
                    return server + "/photo/:/transcode?width=900&height=360&minSize=0&url=" + Net.enc(url) + "&X-Plex-Token=" + token;
                }
            }
        }
        return null;
    }

    static String previewPart(JSONArray media) {
        JSONObject first = JsonItems.object(media, 0, "Plex media");
        return first == null ? null : partKey(first.optJSONArray("Part"));
    }

    private static String partKey(JSONArray parts) {
        JSONObject part = JsonItems.object(parts, 0, "Plex media part");
        if (part == null) return null;
        String key = part.optString("key");
        if (!key.startsWith("/")) {
            JsonItems.skip("Plex media key", 0);
            return null;
        }
        return key;
    }

    private void addTrailer(String server, String token, ShelfItem it) {
        int k = it.openUri.indexOf("#extras=");
        if (k < 0) return;
        String key = it.openUri.substring(k + 8);
        it.openUri = it.openUri.substring(0, k);
        if (key.isEmpty()) return;
        try {
            JSONObject mc = new JSONObject(Net.get(server + "/library/metadata/" + key + "/extras", headers(token)))
                    .getJSONObject("MediaContainer");
            JSONArray md = mc.optJSONArray("Metadata");
            if (md == null) return;
            for (int i = 0; i < md.length(); i++) {
                JSONObject x = JsonItems.object(md, i, "Plex extra");
                if (x == null) continue;
                if (!"trailer".equals(x.optString("subtype")) && x.optInt("extraType") != 1) continue;
                JSONArray media = x.optJSONArray("Media");
                String part = previewPart(media);
                if (part == null) continue;
                it.plexTrailer = true;
                it.previewFallbackUrl = it.previewUrl;
                it.previewFallbackStartMs = it.previewStartMs;
                it.previewUrl = server + part + "?X-Plex-Token=" + token;
                it.previewStartMs = 0;
                return;
            }
        } catch (Exception e) { Log.d(TAG, "Could not find an inline Plex trailer (" + e.getClass().getSimpleName() + ")"); }
    }
}
