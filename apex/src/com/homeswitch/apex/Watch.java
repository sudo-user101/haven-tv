package com.homeswitch.apex;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HttpsURLConnection;

/** Server diagnostics: the CyberNet Labs website, Plex Media Server and the Tailscale machines. */
final class Watch {
    private static final String TAG = "Apex";

    static final int UNKNOWN = 0, OK = 1, WARN = 2, DOWN = 3, INFO = 4;

    /** One line of diagnostics. `id` is stable so history and alerts can follow it. */
    static final class Check {
        String id, group, name, value, detail;
        int state = UNKNOWN, ms = -1;
        boolean important;        // alert when it changes; counts towards the status pill
        String machine;           // Tailscale machine name (for watch on/off)

        JSONObject json() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("group", group); o.put("name", name); o.put("value", value);
            o.put("detail", detail); o.put("state", state); o.put("ms", ms); o.put("important", important);
            o.put("machine", machine);
            return o;
        }
        static Check of(JSONObject o) {
            Check c = new Check();
            c.id = o.optString("id"); c.group = o.optString("group"); c.name = o.optString("name");
            c.value = o.optString("value", null); c.detail = o.optString("detail", null);
            c.state = o.optInt("state"); c.ms = o.optInt("ms", -1); c.important = o.optBoolean("important");
            c.machine = o.optString("machine", null);
            return c;
        }
    }

    private static Watch instance;
    static synchronized Watch get(Context c) {
        if (instance == null) instance = new Watch(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final SharedPreferences p;
    volatile long checkedAt;
    volatile boolean checking;
    volatile String tsSource = "", plexNote = "";

    private Watch(Context c) {
        ctx = c;
        p = Storage.prefs(c);
        checkedAt = p.getLong("checked_at", 0);
        tsSource = p.getString("ts_source", "");
        plexNote = p.getString("plex_note", "");
    }

    // ---- saved results -----------------------------------------------------------------

    synchronized List<Check> results() {
        List<Check> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("results", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(Check.of(a.getJSONObject(i)));
        } catch (Exception e) { Log.d(TAG, "Could not read saved check results (" + e.getClass().getSimpleName() + ")"); }
        return out;
    }

    List<Check> group(String g) {
        List<Check> out = new ArrayList<>();
        for (Check c : results()) if (g.equals(c.group)) out.add(c);
        return out;
    }

    /** Recent response times / states for a check (oldest first): [time, ms, state]. */
    List<long[]> history(String id) {
        List<long[]> out = new ArrayList<>();
        try {
            JSONArray a = new JSONObject(p.getString("history", "{}")).optJSONArray(id);
            if (a != null) for (int i = 0; i < a.length(); i++) {
                JSONArray x = a.getJSONArray(i);
                out.add(new long[]{x.getLong(0), x.getLong(1), x.getLong(2)});
            }
        } catch (Exception e) { Log.d(TAG, "Could not read saved check history (" + e.getClass().getSimpleName() + ")"); }
        return out;
    }

    // ---- run everything ----------------------------------------------------------------

    /** Runs every check (≈5–10 s). Returns the checks whose state changed (for alerts). */
    List<Check[]> runAll(final AdbShell sh) {
        android.net.ConnectivityManager network = (android.net.ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (network != null && network.getActiveNetwork() == null) return Collections.emptyList();
        synchronized (this) { if (checking) return Collections.emptyList(); checking = true; }
        try {
            importConfig(sh);
            final List<Check> all = Collections.synchronizedList(new ArrayList<Check>());
            ExecutorService ex = Executors.newFixedThreadPool(3);
            List<Future<?>> fs = new ArrayList<>();
            fs.add(ex.submit(new Runnable() { @Override public void run() { all.addAll(checkSites()); } }));
            fs.add(ex.submit(new Runnable() { @Override public void run() { all.addAll(checkPlex()); } }));
            fs.add(ex.submit(new Runnable() { @Override public void run() { all.addAll(checkTailscale(sh)); } }));
            for (Future<?> f : fs) try { f.get(60, TimeUnit.SECONDS); } catch (Exception e) { Log.w(TAG, "check failed", e); }
            ex.shutdownNow();
            return save(new ArrayList<>(all));
        } finally {
            checking = false;
        }
    }

    private synchronized List<Check[]> save(List<Check> now) {
        Map<String, Check> before = new HashMap<>();
        for (Check c : results()) before.put(c.id, c);
        List<Check[]> changed = new ArrayList<>();
        // Keep the old order stable: sites, plex, tailscale.
        List<Check> sorted = new ArrayList<>();
        for (String g : new String[]{"site", "plex", "ts"}) for (Check c : now) if (g.equals(c.group)) sorted.add(c);
        try {
            JSONArray arr = new JSONArray();
            JSONObject hist = new JSONObject(p.getString("history", "{}"));
            long t = System.currentTimeMillis();
            for (Check c : sorted) {
                arr.put(c.json());
                Check old = before.get(c.id);
                if (c.important && old != null && old.state != UNKNOWN && c.state != UNKNOWN
                        && (old.state == DOWN) != (c.state == DOWN)) changed.add(new Check[]{old, c});
                if (c.important) {
                    JSONArray h = hist.optJSONArray(c.id);
                    if (h == null) h = new JSONArray();
                    h.put(new JSONArray().put(t).put(c.ms).put(c.state));
                    while (h.length() > 96) h.remove(0);              // 24 h at one check per 15 min
                    hist.put(c.id, h);
                }
            }
            checkedAt = t;
            postNotices(sorted);
            p.edit().putString("results", arr.toString()).putString("history", hist.toString())
                    .putLong("checked_at", t).putString("ts_source", tsSource).putString("plex_note", plexNote).apply();
        } catch (Exception e) {
            Log.w(TAG, "save failed", e);
        }
        return changed;
    }

    /** Anything you watch that's down gets a line in Control Center's Notifications (via Home Switch). */
    private void postNotices(List<Check> now) {
        Set<String> posted = new HashSet<>();
        try {
            JSONArray a = new JSONArray(p.getString("noticed", "[]"));
            for (int i = 0; i < a.length(); i++) posted.add(a.getString(i));
        } catch (Exception e) { Log.d(TAG, "Could not read saved notices (" + e.getClass().getSimpleName() + ")"); }
        Set<String> live = new HashSet<>();
        for (Check c : now) {
            if (!c.important || c.state != DOWN) continue;
            live.add(c.id);
            Intent i = new Intent("com.homeswitch.tv.STATUS").setPackage("com.homeswitch.tv")
                    .putExtra("key", "apex:" + c.id).putExtra("pkg", "com.homeswitch.apex").putExtra("source", "Apex")
                    .putExtra("title", c.name + " is down").putExtra("text", c.value).putExtra("color", 0xFFFF453A);
            if (!posted.contains(c.id)) ctx.sendBroadcast(i, "com.homeswitch.permission.CONTROL");
        }
        for (String id : posted) if (!live.contains(id)) {
            ctx.sendBroadcast(new Intent("com.homeswitch.tv.STATUS").setPackage("com.homeswitch.tv")
                    .putExtra("key", "apex:" + id).putExtra("clear", true), "com.homeswitch.permission.CONTROL");
        }
        p.edit().putString("noticed", new JSONArray(live).toString()).apply();
    }

    // ---- website -----------------------------------------------------------------------

    List<String> sites() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("sites", "[\"https://cybernetlabs.cc/\"]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception e) { out.add("https://cybernetlabs.cc/"); }
        return out;
    }

    private List<Check> checkSites() {
        List<Check> out = new ArrayList<>();
        for (String base : sites()) {
            if (!base.endsWith("/")) base += "/";
            String host = Uri.host(base);
            Check home = new Check();
            home.id = "site:" + host; home.group = "site"; home.name = host; home.important = true;
            Check ssl = new Check();
            ssl.id = "ssl:" + host; ssl.group = "site"; ssl.name = "Security certificate"; ssl.important = true;
            Resp r = http("GET", base, null, 15_000);
            home.ms = r.ttfb;
            if (r.code >= 200 && r.code < 400) {
                home.state = r.ttfb > 3000 ? WARN : OK;
                home.value = "Up · " + r.ttfb + " ms";
                home.detail = "HTTP " + r.code + " · page " + Storage.size(r.bytes) + " in " + r.total + " ms";
            } else {
                home.state = DOWN;
                home.value = r.code > 0 ? "Down · HTTP " + r.code : "Down";
                home.detail = r.error != null ? r.error : "HTTP " + r.code;
            }
            if (r.certExpiry > 0) {
                long days = (r.certExpiry - System.currentTimeMillis()) / 86_400_000L;
                ssl.state = days < 0 ? DOWN : days < 14 ? WARN : OK;
                ssl.value = days < 0 ? "Expired" : "Valid · " + days + " days left";
                ssl.detail = r.certIssuer == null ? null : "Issued by " + r.certIssuer;
            } else if (home.state == DOWN) {
                ssl.state = UNKNOWN; ssl.value = "Can't check while the site is down";
            } else {
                ssl.state = WARN; ssl.value = "Not using HTTPS";
            }
            out.add(home);
            out.add(ssl);

            Check wp = new Check();
            wp.id = "wp:" + host; wp.group = "site"; wp.name = "WordPress"; wp.important = false;
            Resp w = http("GET", base + "wp-json/", null, 15_000);
            wp.ms = w.ttfb;
            if (w.code == 200) { wp.state = OK; wp.value = "Responding · " + w.ttfb + " ms"; }
            else if (home.state == DOWN) { wp.state = DOWN; wp.value = "Down"; }
            else { wp.state = WARN; wp.value = w.code > 0 ? "HTTP " + w.code : "No answer"; wp.detail = w.error; }
            out.add(wp);
        }
        return out;
    }

    // ---- Plex --------------------------------------------------------------------------

    /** Ask the launcher (same signing key) for the Plex sign-in; cached afterwards. */
    private Bundle plexCreds() {
        final Bundle[] got = {null};
        final CountDownLatch done = new CountDownLatch(1);
        HandlerThread t = new HandlerThread("plex-share");
        t.start();
        try {
            ctx.sendOrderedBroadcast(new Intent("com.homeswitch.launcher.PLEX_SHARE").setPackage("com.homeswitch.launcher"),
                    null, new BroadcastReceiver() {
                        @Override public void onReceive(Context c, Intent i) {
                            if (getResultCode() == 1) got[0] = getResultExtras(true);
                            done.countDown();
                        }
                    }, new Handler(t.getLooper()), Activity.RESULT_CANCELED, null, null);
            done.await(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.d(TAG, "Could not read ordered broadcast result (" + e.getClass().getSimpleName() + ")");
        } finally {
            t.quitSafely();
        }
        if (got[0] != null && got[0].getString("token") != null) {
            p.edit().putString("plex_token", got[0].getString("token"))
                    .putString("plex_client", got[0].getString("clientId", "")).apply();
        }
        if (p.getString("plex_token", null) == null) return null;
        Bundle b = new Bundle();
        b.putString("token", p.getString("plex_token", null));
        b.putString("clientId", p.getString("plex_client", ""));
        return b;
    }

    private Map<String, String> plexHeaders(String token, String client) {
        Map<String, String> h = new HashMap<>();
        h.put("Accept", "application/json");
        h.put("X-Plex-Product", "Apex");
        h.put("X-Plex-Version", "1.0");
        h.put("X-Plex-Client-Identifier", client == null || client.isEmpty() ? clientId() : client);
        h.put("X-Plex-Device-Name", "Bedroom TV");
        h.put("X-Plex-Platform", "Android");
        if (token != null) h.put("X-Plex-Token", token);
        return h;
    }

    private String clientId() {
        String id = p.getString("client_id", null);
        if (id == null) { id = UUID.randomUUID().toString(); p.edit().putString("client_id", id).apply(); }
        return id;
    }

    private List<Check> checkPlex() {
        List<Check> out = new ArrayList<>();
        Bundle creds = plexCreds();
        if (creds == null) {
            plexNote = "Sign in to Plex in Settings → Accounts and Apex will use it too.";
            return out;
        }
        plexNote = "";
        String token = creds.getString("token");
        Map<String, String> acct = plexHeaders(token, creds.getString("clientId"));
        Resp r = http("GET", "https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1", acct, 15_000);
        if (r.code != 200) {
            plexNote = r.code == 401 ? "Plex sign-in has expired. Sign in again in Settings → Accounts." : "Can't reach plex.tv right now.";
            return out;
        }
        try {
            JSONArray res = new JSONArray(r.body);
            List<JSONObject> servers = new ArrayList<>();
            for (int i = 0; i < res.length(); i++) {
                JSONObject o = res.getJSONObject(i);
                if (o.optString("provides").contains("server")) servers.add(o);
            }
            Collections.sort(servers, new java.util.Comparator<JSONObject>() { @Override public int compare(JSONObject a, JSONObject b) { return Boolean.compare(b.optBoolean("owned"), a.optBoolean("owned")); } });
            if (servers.isEmpty()) plexNote = "No Plex Media Server on this Plex account.";
            for (int s = 0; s < Math.min(3, servers.size()); s++) out.addAll(checkPlexServer(servers.get(s), token, acct));
        } catch (Exception e) {
            plexNote = "Plex answered in a way Apex didn't understand.";
        }
        return out;
    }

    private List<Check> checkPlexServer(JSONObject srv, String accountToken, Map<String, String> acct) throws Exception {
        List<Check> out = new ArrayList<>();
        String name = srv.optString("name", "Plex"), id = srv.optString("clientIdentifier", name);
        String token = srv.optString("accessToken", accountToken);
        Map<String, String> h = new HashMap<>(acct);
        h.put("X-Plex-Token", token);

        Check main = new Check();
        main.id = "plex:" + id; main.group = "plex"; main.name = name; main.important = srv.optBoolean("owned");
        JSONArray conns = srv.optJSONArray("connections");
        String uri = null, via = null;
        if (conns != null) {
            for (int pass = 0; pass < 3 && uri == null; pass++) {
                for (int i = 0; i < conns.length() && uri == null; i++) {
                    JSONObject c = conns.getJSONObject(i);
                    boolean local = c.optBoolean("local"), relay = c.optBoolean("relay");
                    if (!((pass == 0 && local && !relay) || (pass == 1 && !local && !relay) || (pass == 2 && relay))) continue;
                    Resp idr = http("GET", c.optString("uri") + "/identity", h, 5_000);
                    if (idr.code == 200) { uri = c.optString("uri"); via = pass == 0 ? "Local" : pass == 1 ? "Remote" : "Relay"; main.ms = idr.ttfb; }
                }
            }
        }
        String version = srv.optString("productVersion", "");
        if (version.contains("-")) version = version.substring(0, version.indexOf('-'));
        String platform = srv.optString("platform", "");
        if (uri == null) {
            main.state = DOWN;
            main.value = "Unreachable";
            String seen = srv.optString("lastSeenAt", "");
            main.detail = (srv.optBoolean("presence") ? "plex.tv sees it, but the TV can't connect" : "Offline")
                    + (seen.isEmpty() ? "" : " · last seen " + ago(parseIso(seen)));
            out.add(main);
            return out;
        }
        main.state = "Relay".equals(via) ? WARN : OK;
        main.value = "Online · " + via + " · " + main.ms + " ms";
        main.detail = "Plex Media Server " + version + (platform.isEmpty() ? "" : " on " + platform);
        out.add(main);

        // Now playing
        Check play = new Check();
        play.id = "plexplay:" + id; play.group = "plex"; play.name = "Now playing"; play.state = INFO;
        Resp ses = http("GET", uri + "/status/sessions", h, 8_000);
        int transcodes = 0;
        List<Check> sessions = new ArrayList<>();
        if (ses.code == 200) {
            JSONObject mc = new JSONObject(ses.body).optJSONObject("MediaContainer");
            JSONArray md = mc == null ? null : mc.optJSONArray("Metadata");
            int n = md == null ? 0 : md.length();
            for (int i = 0; i < n; i++) {
                JSONObject m = md.getJSONObject(i);
                Check s = new Check();
                s.id = "plexses:" + id + ":" + i; s.group = "plex"; s.state = INFO;
                String t = m.optString("title");
                if ("episode".equals(m.optString("type"))) t = m.optString("grandparentTitle") + " · " + t;
                s.name = "   " + t;
                JSONObject user = m.optJSONObject("User"), player = m.optJSONObject("Player"), tc = m.optJSONObject("TranscodeSession");
                boolean transcoding = tc != null && "transcode".equals(tc.optString("videoDecision"));
                if (transcoding) transcodes++;
                s.value = (user == null ? "" : user.optString("title") + " · ") + (transcoding ? "Transcoding" : "Direct");
                s.detail = player == null ? null : player.optString("title") + " (" + player.optString("product") + ")"
                        + ("paused".equals(player.optString("state")) ? " · paused" : "");
                sessions.add(s);
            }
            play.value = n == 0 ? "Nothing" : n + (n == 1 ? " stream" : " streams") + (transcodes > 0 ? " · " + transcodes + " transcoding" : "");
        } else {
            play.value = "Not available";
        }
        out.add(play);
        out.addAll(sessions);

        // Host load (only with Plex Pass; quietly skipped otherwise)
        Resp st = http("GET", uri + "/statistics/resources?timespan=6", h, 8_000);
        if (st.code == 200) {
            try {
                JSONArray a = new JSONObject(st.body).getJSONObject("MediaContainer").getJSONArray("StatisticsResources");
                JSONObject last = a.getJSONObject(a.length() - 1);
                Check load = new Check();
                load.id = "plexload:" + id; load.group = "plex"; load.name = "Server load";
                double cpu = last.optDouble("hostCpuUtilization"), mem = last.optDouble("hostMemoryUtilization");
                load.state = cpu > 90 || mem > 92 ? WARN : INFO;
                load.value = String.format(Locale.US, "CPU %.0f%% · Memory %.0f%%", cpu, mem);
                out.add(load);
            } catch (Exception e) { Log.d(TAG, "Could not parse Plex server load (" + e.getClass().getSimpleName() + ")"); }
        }
        // Updates
        Resp up = http("GET", uri + "/updater/status", h, 8_000);
        if (up.code == 200) {
            try {
                JSONObject mc = new JSONObject(up.body).getJSONObject("MediaContainer");
                JSONArray rel = mc.optJSONArray("Release");
                if (rel != null && rel.length() > 0) {
                    String v = rel.getJSONObject(0).optString("version");
                    if (v.contains("-")) v = v.substring(0, v.indexOf('-'));
                    if (!v.isEmpty() && !v.equals(version)) {
                        Check u = new Check();
                        u.id = "plexupd:" + id; u.group = "plex"; u.name = "Update"; u.state = INFO;
                        u.value = v + " available";
                        out.add(u);
                    }
                }
            } catch (Exception e) { Log.d(TAG, "Could not parse Plex update status (" + e.getClass().getSimpleName() + ")"); }
        }
        return out;
    }

    // ---- Tailscale ---------------------------------------------------------------------

    /** Known machines: {name, ip, os, lastSeen(ms), online(bool from Tailscale), self}. */
    List<JSONObject> machines() {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("machines", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getJSONObject(i));
        } catch (Exception e) { Log.d(TAG, "Could not read configured machines (" + e.getClass().getSimpleName() + ")"); }
        return out;
    }

    Set<String> watched() {
        Set<String> s = new HashSet<>();
        try {
            JSONArray a = new JSONArray(p.getString("watched", "[]"));
            for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
        } catch (Exception e) { Log.d(TAG, "Could not read watched checks (" + e.getClass().getSimpleName() + ")"); }
        return s;
    }

    void setWatched(String machine, boolean on) {
        Set<String> s = watched();
        if (on) s.add(machine); else s.remove(machine);
        p.edit().putString("watched", new JSONArray(s).toString()).putBoolean("watched_init", true).apply();
    }

    boolean hasTailscaleApi() {
        return !p.getString("ts_api_key", "").isEmpty() || !p.getString("ts_client_id", "").isEmpty();
    }

    private String tailscaleToken() {
        String key = p.getString("ts_api_key", "");
        if (!key.isEmpty()) return key;
        String id = p.getString("ts_client_id", ""), secret = p.getString("ts_client_secret", "");
        if (id.isEmpty()) return null;
        if (p.getLong("ts_token_exp", 0) > System.currentTimeMillis() + 60_000) return p.getString("ts_token", null);
        Resp r = http("POST", "https://api.tailscale.com/api/v2/oauth/token", null, 15_000,
                "client_id=" + Uri.enc(id) + "&client_secret=" + Uri.enc(secret) + "&grant_type=client_credentials");
        if (r.code != 200) return null;
        try {
            JSONObject o = new JSONObject(r.body);
            p.edit().putString("ts_token", o.getString("access_token"))
                    .putLong("ts_token_exp", System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000).apply();
            return o.getString("access_token");
        } catch (Exception e) { return null; }
    }

    /** Refresh the machine list from Tailscale's API when it's set up. */
    private void refreshMachinesFromApi() {
        if (!hasTailscaleApi()) { tsSource = "Checked from this TV"; return; }
        String tok = tailscaleToken();
        if (tok == null) { tsSource = "Tailscale sign-in failed · checked from this TV"; return; }
        Map<String, String> h = new HashMap<>();
        h.put("Authorization", "Bearer " + tok);
        Resp r = http("GET", "https://api.tailscale.com/api/v2/tailnet/-/devices?fields=all", h, 15_000);
        if (r.code != 200) { tsSource = "Tailscale API error " + r.code + " · checked from this TV"; return; }
        try {
            JSONArray d = new JSONObject(r.body).getJSONArray("devices");
            JSONArray out = new JSONArray();
            for (int i = 0; i < d.length(); i++) {
                JSONObject x = d.getJSONObject(i);
                JSONObject m = new JSONObject();
                m.put("name", x.optString("hostname", x.optString("name")));
                JSONArray ad = x.optJSONArray("addresses");
                m.put("ip", ad != null && ad.length() > 0 ? ad.getString(0) : "");
                m.put("os", x.optString("os"));
                m.put("lastSeen", parseIso(x.optString("lastSeen")));
                m.put("online", x.optBoolean("connectedToControl", false));
                m.put("update", x.optBoolean("updateAvailable", false));
                if (!x.optBoolean("keyExpiryDisabled", true)) m.put("expires", parseIso(x.optString("expires")));
                out.put(m);
            }
            p.edit().putString("machines", out.toString()).apply();
            tsSource = "Live from Tailscale";
        } catch (Exception e) {
            tsSource = "Tailscale answered oddly · checked from this TV";
        }
    }

    private static final int[] PORTS = {22, 80, 443, 8006, 9443, 32400, 3389, 445, 5900};
    private static final String[] PORT_NAMES = {"SSH", "Web", "HTTPS", "Proxmox", "Portainer", "Plex", "Remote Desktop", "File sharing", "Screen sharing"};

    private List<Check> checkTailscale(AdbShell sh) {
        refreshMachinesFromApi();
        List<JSONObject> ms = machines();
        List<Check> out = new ArrayList<>();
        if (ms.isEmpty()) return out;
        // First time: watch the always-on kinds of machine that were seen recently.
        if (!p.getBoolean("watched_init", false)) {
            Set<String> w = new HashSet<>();
            for (JSONObject m : ms) {
                String os = m.optString("os").toLowerCase(Locale.ROOT);
                boolean serverish = os.contains("linux") || os.contains("freebsd") || os.contains("windows");
                boolean recent = m.optBoolean("online") || System.currentTimeMillis() - m.optLong("lastSeen") < 3 * 86_400_000L;
                if (serverish && recent && !m.optBoolean("self")) w.add(m.optString("name"));
            }
            p.edit().putString("watched", new JSONArray(w).toString()).putBoolean("watched_init", true).apply();
        }
        final Set<String> watched = watched();
        final String myIp = new TvStats(ctx).tailscaleIpNow();
        ExecutorService ex = Executors.newFixedThreadPool(Math.min(12, ms.size()));
        List<Future<Check>> fs = new ArrayList<>();
        for (final JSONObject m : ms) fs.add(ex.submit(new java.util.concurrent.Callable<Check>() {
            @Override public Check call() { return probeMachine(m, watched, myIp); }
        }));
        for (Future<Check> f : fs) try { out.add(f.get(20, TimeUnit.SECONDS)); } catch (Exception e) { Log.d(TAG, "Could not collect machine check (" + e.getClass().getSimpleName() + ")"); }
        ex.shutdownNow();
        // Watched first, then online, then name.
        Collections.sort(out, new java.util.Comparator<Check>() { @Override public int compare(Check a, Check b) {
            int wa = a.important ? 0 : 1, wb = b.important ? 0 : 1;
            if (wa != wb) return wa - wb;
            int oa = a.state == OK || a.state == WARN ? 0 : 1, ob = b.state == OK || b.state == WARN ? 0 : 1;
            if (oa != ob) return oa - ob;
            return a.name.compareToIgnoreCase(b.name);
        } });
        return out;
    }

    private Check probeMachine(JSONObject m, Set<String> watched, String myIp) {
        Check c = new Check();
        final String name = m.optString("name"), ip = m.optString("ip"), os = m.optString("os");
        c.id = "ts:" + name; c.group = "ts"; c.name = name; c.machine = name;
        c.important = watched.contains(name);
        if (ip.equals(myIp) || m.optBoolean("self")) {
            c.state = OK; c.value = "This TV"; c.detail = ip + " · " + os; c.important = false;
            return c;
        }
        final List<String> open = Collections.synchronizedList(new ArrayList<String>());
        final int[] best = {Integer.MAX_VALUE};
        final boolean[] answered = {false};
        ExecutorService ex = Executors.newFixedThreadPool(PORTS.length);
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < PORTS.length; i++) {
            final int port = PORTS[i];
            final String label = PORT_NAMES[i];
            fs.add(ex.submit(new Runnable() { @Override public void run() {
                long t0 = System.nanoTime();
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(ip, port), 1800);
                    open.add(label);
                    hit(best, answered, t0);
                } catch (ConnectException e) {
                    hit(best, answered, t0);    // refused = the machine is up, that port is just closed
                } catch (Exception e) { Log.d(TAG, "Could not probe machine port (" + e.getClass().getSimpleName() + ")"); }
            } }));
        }
        for (Future<?> f : fs) try { f.get(5, TimeUnit.SECONDS); } catch (Exception e) { Log.d(TAG, "Could not collect port probe (" + e.getClass().getSimpleName() + ")"); }
        ex.shutdownNow();
        boolean apiOnline = m.optBoolean("online", false);
        // Keep the services in a fixed, friendly order.
        List<String> svc = new ArrayList<>();
        for (String l : PORT_NAMES) if (open.contains(l)) svc.add(l);
        String services = svc.isEmpty() ? "" : " · " + join(svc);
        if (answered[0]) {
            c.ms = best[0];
            c.state = OK;
            c.value = "Online · " + best[0] + " ms";
            c.detail = ip + " · " + os + services;
        } else if (apiOnline) {
            c.state = c.important ? WARN : OK;
            c.value = "Online · no reply here";
            c.detail = ip + " · " + os + " · connected to Tailscale but not answering the TV";
        } else {
            c.state = c.important ? DOWN : INFO;
            long seen = m.optLong("lastSeen", 0);
            c.value = seen > 0 ? "Offline · " + ago(seen) : "Offline";
            c.detail = ip + " · " + os;
        }
        if (m.optBoolean("update")) c.detail += " · Tailscale update available";
        long exp = m.optLong("expires", 0);
        if (exp > 0 && exp - System.currentTimeMillis() < 14 * 86_400_000L) {
            c.detail += " · key expires " + (exp < System.currentTimeMillis() ? "— expired" : "in " + ((exp - System.currentTimeMillis()) / 86_400_000L) + " days");
            if (c.state == OK && c.important) c.state = WARN;
        }
        return c;
    }

    private static synchronized void hit(int[] best, boolean[] answered, long t0) {
        int ms = (int) ((System.nanoTime() - t0) / 1_000_000);
        answered[0] = true;
        if (ms < best[0]) best[0] = ms;
    }

    // ---- config dropped by the Mac ------------------------------------------------------

    /**
     * The Mac can configure Apex without typing on the TV: push a JSON file to
     * /data/local/tmp/apex-config.json and Apex imports it (then deletes it) via the helper.
     * Keys: sites[], machines[{name,ip,os,lastSeen,online,self}], tailscale{apiKey|clientId,clientSecret}, watched[].
     */
    void importConfig(AdbShell sh) {
        String raw = sh.quiet("cat /data/local/tmp/apex-config.json 2>/dev/null && rm -f /data/local/tmp/apex-config.json", 5000);
        if (raw == null || raw.trim().isEmpty() || !raw.trim().startsWith("{")) return;
        try {
            JSONObject o = new JSONObject(raw.trim());
            SharedPreferences.Editor e = p.edit();
            if (o.has("sites")) e.putString("sites", o.getJSONArray("sites").toString());
            if (o.has("machines")) e.putString("machines", o.getJSONArray("machines").toString());
            if (o.has("watched")) e.putString("watched", o.getJSONArray("watched").toString()).putBoolean("watched_init", true);
            JSONObject ts = o.optJSONObject("tailscale");
            if (ts != null) {
                e.putString("ts_api_key", ts.optString("apiKey", ""))
                        .putString("ts_client_id", ts.optString("clientId", ""))
                        .putString("ts_client_secret", ts.optString("clientSecret", ""))
                        .remove("ts_token").remove("ts_token_exp");
            }
            e.apply();
            Log.i(TAG, "imported config from the Mac");
        } catch (Exception ex) {
            Log.w(TAG, "config file not understood", ex);
        }
    }

    // ---- small helpers -----------------------------------------------------------------

    static String ago(long t) {
        if (t <= 0) return "";
        long s = (System.currentTimeMillis() - t) / 1000;
        if (s < 90) return "just now";
        if (s < 3600) return (s / 60) + " min ago";
        if (s < 86400) return (s / 3600) + " h ago";
        return (s / 86400) + (s / 86400 == 1 ? " day ago" : " days ago");
    }

    static long parseIso(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            String x = s.replaceAll("\\.\\d+", "").replace("Z", "+0000").replaceAll("([+-]\\d\\d):(\\d\\d)$", "$1$2");
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            return f.parse(x).getTime();
        } catch (Exception e) {
            try { return Long.parseLong(s) * 1000; } catch (Exception e2) { return 0; }
        }
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) { if (b.length() > 0) b.append(", "); b.append(s); }
        return b.toString();
    }

    static final class Uri {
        static String host(String url) { try { return new URL(url).getHost(); } catch (Exception e) { return url; } }
        static String enc(String s) { try { return java.net.URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; } }
    }

    static final class Resp {
        int code = -1, ttfb = -1, total = -1;
        long bytes, certExpiry;
        String body, error, certIssuer;
    }

    static Resp http(String method, String url, Map<String, String> headers, int timeout) { return http(method, url, headers, timeout, null); }

    static Resp http(String method, String url, Map<String, String> headers, int timeout, String form) {
        Resp r = new Resp();
        HttpURLConnection c = null;
        long t0 = System.nanoTime();
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(Math.min(timeout, 8_000));
            c.setReadTimeout(Math.min(timeout, 15_000));
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "Apex/1.0 (Android TV)");
            if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
            if (form != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (java.io.OutputStream out = c.getOutputStream()) { out.write(form.getBytes("UTF-8")); }
            }
            r.code = c.getResponseCode();
            r.ttfb = (int) ((System.nanoTime() - t0) / 1_000_000);
            if (c instanceof HttpsURLConnection) {
                try {
                    Certificate[] certs = ((HttpsURLConnection) c).getServerCertificates();
                    if (certs.length > 0 && certs[0] instanceof X509Certificate) {
                        X509Certificate x = (X509Certificate) certs[0];
                        r.certExpiry = x.getNotAfter().getTime();
                        String issuer = x.getIssuerX500Principal().getName();
                        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:^|,)O=([^,]+)").matcher(issuer);
                        r.certIssuer = m.find() ? m.group(1).replace("\\", "") : null;
                    }
                } catch (Exception e) { Log.d(TAG, "Could not read server certificate (" + e.getClass().getSimpleName() + ")"); }
            }
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            String type = c.getContentType();
            int limit = type != null && type.contains("text/html") ? 4 << 20 : 2 << 20;
            if (in != null) try (InputStream source = in) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = source.read(buf)) > 0) {
                    if (n > limit - bo.size()) throw new java.io.IOException("Response too large");
                    bo.write(buf, 0, n);
                    r.bytes += n;
                }
            }
            r.body = bo.toString("UTF-8");
        } catch (Exception e) {
            String m = e.getClass().getSimpleName();
            r.error = m.contains("UnknownHost") ? "Name not found (DNS)" : m.contains("Timeout") ? "Timed out"
                    : m.contains("SSL") ? "Certificate problem" : m.contains("Connect") ? "Connection refused" : m;
        } finally {
            r.total = (int) ((System.nanoTime() - t0) / 1_000_000);
            if (c != null) c.disconnect();
        }
        return r;
    }
}
