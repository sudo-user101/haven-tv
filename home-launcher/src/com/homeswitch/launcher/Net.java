package com.homeswitch.launcher;

import android.content.Context;
import android.net.ConnectivityManager;
import android.os.SystemClock;
import android.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

/** Small HTTP helpers (no libraries). */
final class Net {
    static final int JSON_LIMIT = 2 * 1024 * 1024;
    static final int HTML_LIMIT = 4 * 1024 * 1024;
    private static final int IMAGE_LIMIT = 8 * 1024 * 1024;
    static final int CONNECT_MS = 8_000, READ_MS = 15_000;

    private static final ThreadLocal<Boolean> TITLE_TIMEOUTS = new ThreadLocal<>();

    static void titleTimeouts(boolean enabled) {
        if (enabled) TITLE_TIMEOUTS.set(Boolean.TRUE);
        else TITLE_TIMEOUTS.remove();
    }

    private static ConnectivityManager connectivity;
    private static final LruCache<String, Failure> failures = new LruCache<>(256);

    private Net() {}

    static void init(Context context) {
        connectivity = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    static void trimMemory() { failures.evictAll(); }

    static boolean offline() { return connectivity != null && connectivity.getActiveNetwork() == null; }

    private static final class Failure {
        final long until;
        final int count;
        Failure(int count) {
            this.count = count;
            until = SystemClock.elapsedRealtime() + Backoff.delayAfter(count, 2_000, 120_000);
        }
    }

    static final class HttpError extends IOException {
        final int code;
        final String body;
        HttpError(int code, String body) { super("HTTP " + code); this.code = code; this.body = body; }
    }

    private static final Object MUSICBRAINZ_LOCK = new Object();
    private static long musicBrainzReadyAt;

    static String get(String url, Map<String, String> headers) throws IOException {
        if (url.startsWith(SongDetailsSources.MUSICBRAINZ)) {
            synchronized (MUSICBRAINZ_LOCK) {
                long wait = musicBrainzReadyAt - SystemClock.elapsedRealtime();
                while (wait > 0) {
                    try { Thread.sleep(wait); }
                    catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new InterruptedIOException();
                    }
                    wait = musicBrainzReadyAt - SystemClock.elapsedRealtime();
                }
                try {
                    return text(url, Collections.singletonMap("User-Agent", SongDetailsSources.USER_AGENT),
                            JSON_LIMIT, true);
                } finally {
                    musicBrainzReadyAt = SystemClock.elapsedRealtime() + 1_000;
                }
            }
        }
        return text(url, headers, JSON_LIMIT, true);
    }

    static String html(String url, Map<String, String> headers, boolean redirects) throws IOException {
        return text(url, headers, HTML_LIMIT, redirects);
    }

    static String getWithoutRedirects(String url, Map<String, String> headers) throws IOException {
        return text(url, headers, JSON_LIMIT, false);
    }

    private static String text(String url, Map<String, String> headers, int limit, boolean redirects) throws IOException {
        return new String(request("GET", url, headers, null, limit, redirects), StandardCharsets.UTF_8);
    }

    static String post(String url, Map<String, String> headers, String form) throws IOException {
        return new String(request("POST", url, headers, form, JSON_LIMIT, true), StandardCharsets.UTF_8);
    }

    static String postJson(String url, String body) throws IOException {
        return new String(request("POST", url, java.util.Collections.singletonMap("Content-Type", "application/json"),
                body, JSON_LIMIT, false), StandardCharsets.UTF_8);
    }

    static byte[] image(String url) throws IOException {
        return request("GET", url, null, null, IMAGE_LIMIT, true);
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static byte[] request(String method, String url, Map<String, String> headers, String form,
                                  int limit, boolean followRedirects) throws IOException {
        if (offline()) throw new IOException("Offline");
        final String key = method + followRedirects + url;
        Failure last = failures.get(key);
        if (last != null && SystemClock.elapsedRealtime() < last.until) throw new IOException("Request cooling down");
        Workers.waitForNetworkWindow();
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod(method);
            boolean trailer = TITLE_TIMEOUTS.get() != null;
            c.setConnectTimeout(trailer ? 3_500 : CONNECT_MS);
            c.setReadTimeout(trailer ? 5_000 : READ_MS);
            c.setInstanceFollowRedirects(followRedirects);
            if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
            if (form != null) {
                c.setDoOutput(true);
                if (c.getRequestProperty("Content-Type") == null)
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                byte[] b = form.getBytes(StandardCharsets.UTF_8);
                try (OutputStream o = c.getOutputStream()) { o.write(b); }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            byte[] body = in == null ? new byte[0] : readAll(in, limit);
            if (code >= 400) throw new HttpError(code, new String(body, StandardCharsets.UTF_8));
            if (!followRedirects && code >= 300) throw new HttpError(code, "");
            failures.remove(key);
            return body;
        } catch (IOException error) {
            int status = error instanceof HttpError ? ((HttpError) error).code : 0;
            if (!offline() && (status == 0 || status == 429 || status >= 500))
                failures.put(key, new Failure(last == null ? 1 : last.count + 1));
            throw error;
        } finally {
            c.disconnect();
        }
    }

    static byte[] readAll(InputStream in) throws IOException { return readAll(in, JSON_LIMIT); }

    static byte[] readAll(InputStream in, int limit) throws IOException {
        try (InputStream source = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            while (true) {
                Workers.waitForBulkWindow();
                int count = source.read(buffer);
                if (count < 0) break;
                if (count > limit - out.size()) throw new IOException("Response exceeds " + limit + " bytes");
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        }
    }
}
