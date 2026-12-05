package com.homeswitch.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.util.Xml;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * YouTube: Google sign-in for TVs (code at google.com/device), your subscription list
 * from the YouTube Data API, and each channel's latest uploads from its public feed
 * (which costs no API quota). Shorts are skipped.
 *
 * The Google OAuth "TV and Limited Input" client is read from google.json in the app's
 * external files folder: {"client_id": "...", "client_secret": "..."}.
 */
final class YouTubeClient {

    static final String TAG = "HomeLauncher";
    private static final String SCOPE = "https://www.googleapis.com/auth/youtube.readonly";

    private final Context ctx;
    private final SharedPreferences p;

    YouTubeClient(Context c) {
        ctx = c;
        p = c.getSharedPreferences("youtube", Context.MODE_PRIVATE);
    }

    boolean signedIn() { return p.getString("refresh", null) != null; }

    void signOut() { p.edit().clear().apply(); }

    /** {client_id, client_secret} or null if google.json hasn't been added yet. */
    String[] credentials() {
        try {
            File f = new File(ctx.getExternalFilesDir(null), "google.json");
            if (!f.exists()) return null;
            JSONObject o = new JSONObject(new String(Net.readAll(new FileInputStream(f)), StandardCharsets.UTF_8));
            if (o.has("installed")) o = o.getJSONObject("installed"); // accept Google's download format too
            return new String[]{o.getString("client_id"), o.getString("client_secret")};
        } catch (Exception e) {
            return null;
        }
    }

    // ---- sign-in (google.com/device) -----------------------------------------------------

    /** Returns {deviceCode, userCode, verificationUrl, intervalSeconds}. */
    String[] startLink() throws Exception {
        String[] cr = credentials();
        if (cr == null) throw new IllegalStateException("no google.json");
        JSONObject o = new JSONObject(Net.post("https://oauth2.googleapis.com/device/code", null,
                "client_id=" + Net.enc(cr[0]) + "&scope=" + Net.enc(SCOPE)));
        return new String[]{o.getString("device_code"), o.getString("user_code"),
                o.optString("verification_url", "google.com/device"), String.valueOf(o.optInt("interval", 5))};
    }

    /** True once approved; stores the tokens. */
    boolean pollLink(String deviceCode) throws Exception {
        String[] cr = credentials();
        try {
            JSONObject o = new JSONObject(Net.post("https://oauth2.googleapis.com/token", null,
                    "client_id=" + Net.enc(cr[0]) + "&client_secret=" + Net.enc(cr[1]) + "&device_code=" + Net.enc(deviceCode)
                            + "&grant_type=" + Net.enc("urn:ietf:params:oauth:grant-type:device_code")));
            store(o);
            return true;
        } catch (Net.HttpError e) {
            if (e.body.contains("authorization_pending") || e.body.contains("slow_down")) return false;
            throw e;
        }
    }

    private void store(JSONObject o) throws Exception {
        SharedPreferences.Editor ed = p.edit();
        ed.putString("access", o.getString("access_token"));
        ed.putLong("expires", System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000 - 60_000);
        if (o.has("refresh_token")) ed.putString("refresh", o.getString("refresh_token"));
        ed.apply();
    }

    private String accessToken() throws Exception {
        if (System.currentTimeMillis() < p.getLong("expires", 0)) return p.getString("access", null);
        String[] cr = credentials();
        JSONObject o = new JSONObject(Net.post("https://oauth2.googleapis.com/token", null,
                "client_id=" + Net.enc(cr[0]) + "&client_secret=" + Net.enc(cr[1])
                        + "&refresh_token=" + Net.enc(p.getString("refresh", "")) + "&grant_type=refresh_token"));
        store(o);
        return p.getString("access", null);
    }

    // ---- content -------------------------------------------------------------------------

    private static final class Video {
        String id, title, channel, channelId, uri;
        long published, views;
    }

    List<ShelfItem> fetchItems(int max) throws Exception {
        List<ShelfItem> out = new ArrayList<>();
        if (!signedIn() || credentials() == null) return out;
        List<String> channels = subscriptions();
        List<Video> all = new ArrayList<>();
        for (String channel : channels) {
            try { all.addAll(latest(channel)); }
            catch (Exception e) { Log.d(TAG, "Could not collect YouTube feed result (" + e.getClass().getSimpleName() + ")"); }
        }
        Collections.sort(all, new Comparator<Video>() {
            @Override public int compare(Video a, Video b) { return Long.compare(b.published, a.published); }
        });
        for (Video v : all) {
            if (out.size() >= max) break;
            ShelfItem it = new ShelfItem();
            it.source = ShelfItem.YOUTUBE;
            it.channelId = v.channelId;
            it.channelName = v.channel;
            it.published = v.published;
            it.views = v.views;
            it.title = v.title;
            it.subtitle = v.channel + " · " + ago(v.published);
            it.imageUrl = "https://i.ytimg.com/vi/" + v.id + "/maxresdefault.jpg";
            it.youtubeId = v.id;
            it.openUri = v.uri == null ? "https://www.youtube.com/watch?v=" + v.id : v.uri;
            it.openPackage = "com.google.android.youtube.tv";
            out.add(it);
        }
        Log.i(TAG, "youtube: " + channels.size() + " channels, " + out.size() + " videos");
        return out;
    }

    private List<String> subscriptions() throws Exception {
        List<String> ids = new ArrayList<>();
        String page = "";
        for (int n = 0; n < 4; n++) { // up to 200 channels
            JSONObject o = new JSONObject(Net.get("https://www.googleapis.com/youtube/v3/subscriptions?part=snippet&mine=true&maxResults=50&order=relevance"
                    + (page.isEmpty() ? "" : "&pageToken=" + page), bearer()));
            JSONArray items = o.optJSONArray("items");
            if (items != null) for (int i = 0; i < items.length(); i++) {
                try {
                    ids.add(items.getJSONObject(i).getJSONObject("snippet").getJSONObject("resourceId").getString("channelId"));
                } catch (org.json.JSONException error) {
                    JsonItems.skip("YouTube subscription", i);
                }
            }
            page = o.optString("nextPageToken", "");
            if (page.isEmpty()) break;
        }
        return ids;
    }

    private java.util.Map<String, String> bearer() throws Exception {
        java.util.Map<String, String> h = new java.util.HashMap<>();
        h.put("Authorization", "Bearer " + accessToken());
        return h;
    }

    /** Latest non-Short uploads from a channel's public feed. */
    private static List<Video> latest(String channelId) {
        List<Video> out = new ArrayList<>();
        try {
            String xml = Net.get("https://www.youtube.com/feeds/videos.xml?channel_id=" + channelId, null);
            XmlPullParser x = Xml.newPullParser();
            x.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            x.setInput(new StringReader(xml));
            SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
            iso.setTimeZone(TimeZone.getTimeZone("UTC"));
            String channel = "";
            Video v = null;
            boolean inAuthor = false;
            for (int e = x.getEventType(); e != XmlPullParser.END_DOCUMENT; e = x.next()) {
                if (e == XmlPullParser.START_TAG) {
                    String n = x.getName();
                    if (n.equals("entry")) v = new Video();
                    else if (n.equals("author")) inAuthor = true;
                    else if (n.equals("name") && inAuthor && v == null) channel = x.nextText();
                    else if (v != null && n.equals("yt:videoId")) v.id = x.nextText();
                    else if (v != null && n.equals("title")) v.title = x.nextText();
                    else if (v != null && n.equals("media:statistics")) {
                        String views = x.getAttributeValue(null, "views");
                        try { if (views != null) v.views = Long.parseLong(views); }
                        catch (NumberFormatException error) { Log.w(TAG, "Skipping malformed YouTube view count"); }
                    } else if (v != null && n.equals("published")) {
                        String published = x.nextText();
                        try { v.published = iso.parse(published.substring(0, 19)).getTime(); }
                        catch (java.text.ParseException | IndexOutOfBoundsException error) {
                            Log.w(TAG, "Skipping malformed YouTube publication date");
                        }
                    }
                    else if (v != null && n.equals("link") && "alternate".equals(x.getAttributeValue(null, "rel")))
                        v.uri = x.getAttributeValue(null, "href");
                } else if (e == XmlPullParser.END_TAG) {
                    if (x.getName().equals("author")) inAuthor = false;
                    if (x.getName().equals("entry") && v != null) {
                        if (v.id != null && v.title != null && (v.uri == null || !v.uri.contains("/shorts/"))) {
                            v.channel = channel;
                            v.channelId = channelId;
                            out.add(v);
                        }
                        v = null;
                        if (out.size() >= 3) break;
                    }
                }
            }
        } catch (Exception e) { Log.d(TAG, "Could not parse YouTube feed (" + e.getClass().getSimpleName() + ")"); }
        return out;
    }

    private static String ago(long t) {
        long h = (System.currentTimeMillis() - t) / 3_600_000L;
        if (h < 1) return "just now";
        if (h < 24) return h + (h == 1 ? " hour ago" : " hours ago");
        long d = h / 24;
        return d + (d == 1 ? " day ago" : " days ago");
    }
}
