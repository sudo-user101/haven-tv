package com.homeswitch.apex;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

final class AirPlayWatch {
    private static final String PACKAGE = "com.homeswitch.airplay";
    private static final String STATUS = "airplay_status", ATTEMPT = "airplay_attempt", RESTARTED = "airplay_restarted";
    private static final String STAGE = "airplay_stage", STAGE_HEADER = "X-Haven-AirPlay-Stage";
    private static final String SESSION_HEADER = "X-Haven-AirPlay-Session";
    private static final int TIMEOUT_MS = 2_000, NO_HTTP = -2;
    private final Context context;
    private final AdbShell shell;
    private final Handler worker;
    private final SharedPreferences prefs;
    private boolean whitelisted, pending;

    AirPlayWatch(Context context, AdbShell shell, Handler worker) {
        this.context = context;
        this.shell = shell;
        this.worker = worker;
        prefs = Performance.prefs(context);
    }

    void whitelist() {
        if (whitelisted) return;
        whitelisted = Performance.succeeded(Performance.mutate(shell,
                "cmd deviceidle whitelist +" + PACKAGE, 5_000));
    }

    void sample() {
        if (pending || Performance.screenOff(context)) return;
        final Reading before = read();
        record(before);
        long now = System.currentTimeMillis();
        if (!AirPlayPolicy.restart(!Performance.screenOff(context), before.processKnown && before.foregroundKnown, before.alive,
                before.foreground, before.http, before.session, now, prefs.getLong(ATTEMPT, -1))) return;
        if (Performance.screenOff(context)) return;
        prefs.edit().putLong(ATTEMPT, now).apply();
        context.sendBroadcast(new Intent(PACKAGE + ".START").setClassName(PACKAGE, PACKAGE + ".BootReceiver")
                .putExtra("apexHealthCheck", true));
        pending = true;
        worker.postDelayed(new Runnable() {
            @Override public void run() {
                pending = false;
                String result = "unavailable";
                try {
                    Reading after = read();
                    if (after.healthy()) prefs.edit().putLong(RESTARTED, System.currentTimeMillis()).apply();
                    record(after);
                    result = after.toString();
                } catch (RuntimeException e) {
                    android.util.Log.w("Apex", "AirPlay follow-up failed", e);
                } finally {
                    Performance.log(context, "AirPlay START", "Before " + before + " · after " + result);
                }
            }
        }, 10_000);
    }

    private Reading read() {
        String pids = Performance.dump(shell, "pidof " + PACKAGE + " || test \"$?\" = 1");
        boolean known = pids != null && pids.matches("(?:[0-9]+(?:\\s+[0-9]+)*)?");
        boolean alive = known && !pids.isEmpty();
        String services = Performance.dump(shell, "dumpsys -t 3 activity -a services " + PACKAGE);
        boolean foreground = AirPlayPolicy.foreground(services);
        String[] stage = new String[1];
        int session = info(stage);
        boolean http = session != NO_HTTP;
        if (!http) session = AirPlayPolicy.UNKNOWN;
        if (session != AirPlayPolicy.ACTIVE && alive && (!http || !foreground)) {
            String reported = Performance.ask(context, new Intent(PACKAGE + ".APEX_SESSION")
                    .setClassName(PACKAGE, PACKAGE + ".SessionReceiver"), 1_500);
            session = "idle".equals(reported) ? AirPlayPolicy.IDLE
                    : "active".equals(reported) ? AirPlayPolicy.ACTIVE : AirPlayPolicy.UNKNOWN;
        } else if (!alive && known && session != AirPlayPolicy.ACTIVE) {
            session = AirPlayPolicy.IDLE;
        }
        return new Reading(known, alive, foreground, services != null || !alive, http, session, http ? stage[0] : null);
    }

    /** Bounded localhost request with one deadline shared by connection and all response headers. */
    private static int info(String[] stage) {
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", 7000), TIMEOUT_MS);
            socket.getOutputStream().write(("GET /info HTTP/1.1\r\nHost: 127.0.0.1:7000\r\n"
                    + "Connection: close\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            InputStream input = new BufferedInputStream(socket.getInputStream());
            if (!line(input, socket, deadline).matches("HTTP/1\\.[01] 200(?: .*)?")) return NO_HTTP;
            boolean receiver = false;
            int session = AirPlayPolicy.UNKNOWN, length = 0;
            for (int i = 0; i < 32; i++) {
                String line = line(input, socket, deadline);
                if (line.isEmpty()) {
                    if (!receiver || length <= 0 || length > 65_536) return NO_HTTP;
                    byte[] body = new byte[Math.min(4096, length)];
                    while (length > 0) {
                        timeout(socket, deadline);
                        int count = input.read(body, 0, Math.min(body.length, length));
                        if (count < 0) return NO_HTTP;
                        length -= count;
                    }
                    return session;
                }
                if (line.regionMatches(true, 0, "Server: AirTunes/", 0, 17)) receiver = true;
                if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                    String value = line.substring(15).trim();
                    if (!value.matches("[0-9]{1,5}")) return NO_HTTP;
                    length = Integer.parseInt(value);
                }
                if (line.regionMatches(true, 0, STAGE_HEADER + ":", 0, STAGE_HEADER.length() + 1)) {
                    String value = line.substring(STAGE_HEADER.length() + 1).trim();
                    if (value.matches("[A-Za-z ]{1,48}")) stage[0] = value;
                }
                if (line.regionMatches(true, 0, SESSION_HEADER + ":", 0, SESSION_HEADER.length() + 1)) {
                    String value = line.substring(SESSION_HEADER.length() + 1).trim();
                    if ("active".equals(value)) session = AirPlayPolicy.ACTIVE;
                    if ("idle".equals(value)) session = AirPlayPolicy.IDLE;
                }
            }
        } catch (IOException ignored) { /* Unreachable or incomplete. */ }
        return NO_HTTP;
    }

    private static String line(InputStream input, Socket socket, long deadline) throws IOException {
        StringBuilder line = new StringBuilder();
        while (line.length() < 1_024) {
            timeout(socket, deadline);
            int b = input.read();
            if (b < 0) break;
            if (b == '\n') return line.toString();
            if (b != '\r') line.append((char) b);
        }
        throw new IOException("Incomplete AirPlay response");
    }

    private static void timeout(Socket socket, long deadline) throws IOException {
        long remaining = deadline - SystemClock.elapsedRealtime();
        if (remaining <= 0) throw new java.net.SocketTimeoutException("AirPlay health check");
        socket.setSoTimeout((int) remaining);
    }

    private void record(Reading reading) {
        prefs.edit().putString(STATUS, reading.healthy() ? "OK" : "Unavailable")
                .putString(STAGE, reading.stage).apply();
    }

    static String status(Context context) {
        SharedPreferences prefs = Performance.prefs(context);
        String status = prefs.getString(STATUS, "Checking…");
        String stage = prefs.getString(STAGE, null);
        if (stage != null) status += " · " + stage;
        long at = prefs.getLong(RESTARTED, -1);
        if (at >= 0) status += " / restarted " + DateTimeFormatter.ofPattern("HH:mm")
                .format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()));
        return status;
    }

    private static final class Reading {
        final boolean processKnown, alive, foreground, foregroundKnown, http;
        final int session;
        final String stage;

        Reading(boolean processKnown, boolean alive, boolean foreground, boolean foregroundKnown, boolean http, int session, String stage) {
            this.processKnown = processKnown;
            this.alive = alive;
            this.foreground = foreground;
            this.foregroundKnown = foregroundKnown;
            this.http = http;
            this.session = session;
            this.stage = stage;
        }

        boolean healthy() { return AirPlayPolicy.healthy(alive, foreground, http); }

        @Override public String toString() {
            return "pid=" + (!processKnown ? "unknown" : alive ? "alive" : "absent")
                    + " foreground=" + foreground + " info=" + http
                    + " session=" + (session == AirPlayPolicy.ACTIVE ? "active"
                            : session == AirPlayPolicy.IDLE ? "idle" : "unknown");
        }
    }
}
