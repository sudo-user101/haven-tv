package com.homeswitch.airplay;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.net.SocketTimeoutException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The AirPlay control server (RTSP-style requests on TCP port 7000).
 * One Connection per sender; it handles discovery info, pairing, FairPlay,
 * stream SETUP and TEARDOWN, and owns that sender's video/audio streams.
 */
final class AirPlayServer {

    static final String TAG = "AirPlayRx";
    static final int PORT = 7000;
    /** More simultaneous control connections than any real household needs; extra ones are refused. */
    static final int MAX_CONNECTIONS = 8;
    /** Until pairing succeeds, a sender must keep talking (stops idle or half-open sockets holding threads). */
    static final int PRE_AUTH_TIMEOUT_MS = 30_000;
    /** While streaming, senders send POST /feedback every ~2 s; this much silence means they are gone. */
    static final int STREAMING_TIMEOUT_MS = 30_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    /** While a code is on screen the sender waits for a person to type it. */
    static final int CODE_ENTRY_TIMEOUT_MS = 120_000;
    /** Require Code guessing limits: codes per minute plus an escalating lockout after wrong codes (CodeGuard.java). */
    private final CodeGuard codeGuard = new CodeGuard();

    // The Mac opens a new connection after the user enters the displayed code.
    private InetAddress pendingPinSender;
    private PinPairing pendingPin;
    private long pendingPinDeadline;

    private synchronized boolean showPairingCode(InetAddress sender) {
        long now = System.nanoTime();
        if (codeGuard.lockRemaining(System.currentTimeMillis()) > 0) return false;
        if (pendingPin != null && now - pendingPinDeadline < 0)
            return NetPolicy.sameHost(sender, pendingPinSender);
        if (!codeGuard.allowCode(System.currentTimeMillis())) return false;
        pendingPin = new PinPairing(PinPairing.newCode(RANDOM), id.edPublic, RANDOM);
        pendingPinSender = sender;
        pendingPinDeadline = now + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(CODE_ENTRY_TIMEOUT_MS);
        listener.onShowCode(pendingPin.code());
        return true;
    }

    private synchronized PinPairing claimPairingCode(InetAddress sender) {
        if (pendingPin == null || System.nanoTime() - pendingPinDeadline >= 0
                || !NetPolicy.sameHost(sender, pendingPinSender)
                || codeGuard.lockRemaining(System.currentTimeMillis()) > 0) return null;
        PinPairing claimed = pendingPin;
        pendingPin = null;
        pendingPinSender = null;
        return claimed;
    }

    interface Listener {
        void onMirrorStarted(String sender);
        void onMirrorStopped();
        void onDirectMedia(DirectMedia media);
        /** Require Code: show this code on the TV (null = hide it). */
        void onShowCode(String code);
    }

    private final Identity id;
    private final Listener listener;
    private final Set<Connection> connections = Collections.newSetFromMap(new ConcurrentHashMap<Connection, Boolean>());
    private ServerSocket server;
    private volatile boolean running;
    /** The one connection whose mirroring is on screen; a new mirroring session takes over from it. */
    private final Object mirrorLock = new Object();
    private Connection mirrorOwner;

    AirPlayServer(Identity id, Listener listener) {
        this.id = id;
        this.listener = listener;
        id.loadCodeGuard(codeGuard);
    }

    void start() throws IOException {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new java.net.InetSocketAddress(PORT));
        running = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                while (running) {
                    try {
                        Socket s = server.accept();
                        if (!NetPolicy.allowed(s.getInetAddress(), NetPolicy.localSubnets())) {
                            // LAN only: e.g. a Tailscale peer. See NetPolicy.ALLOW_REMOTE_SENDERS.
                            Log.w(TAG, "refusing " + s.getInetAddress().getHostAddress() + ": not on this TV's local network");
                            try { s.close(); } catch (IOException ignored) { /* ignore: closing */ }
                            continue;
                        }
                        if (connections.size() >= MAX_CONNECTIONS) {
                            Log.w(TAG, "refusing " + s.getInetAddress().getHostAddress() + ": " + connections.size() + " connections already open");
                            try { s.close(); } catch (IOException ignored) { /* ignore: closing */ }
                            continue;
                        }
                        s.setTcpNoDelay(true);
                        s.setKeepAlive(true);
                        s.setSoTimeout(PRE_AUTH_TIMEOUT_MS);
                        Connection c = new Connection(s);
                        connections.add(c);
                        new Thread(c, "airplay-conn").start();
                    } catch (IOException e) {
                        if (running) Log.w(TAG, "accept failed", e);
                    }
                }
            }
        }, "airplay-accept");
        t.start();
        Log.i(TAG, "listening on " + PORT);
    }

    void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) { /* ignore: closing */ }
        disconnectAll();
    }

    private volatile InetAddress directSender;
    private volatile String lastStage = "Waiting for sender";

    boolean activeSession() {
        if (DirectMediaActivity.active()) return true;
        for (Connection c : connections)
            if (!c.closed && (!c.remote.isLoopbackAddress() || c.mirror != null || c.audio != null)) return true;
        return false;
    }

    /** Ends every session (used by Back on the mirroring screen). */
    void disconnectAll() {
        directSender = null;
        DirectMediaActivity.stop();
        for (Connection c : new ArrayList<>(connections)) c.close();
    }

    // -----------------------------------------------------------------------------------

    private final class Connection implements Runnable {
        private final Socket socket;
        private final InetAddress remote;
        private OutputStream out;

        // pairing (state machine and crypto in Pairing.java)
        private final Pairing pairing = new Pairing(id.edSeed, id.edPublic, RANDOM);
        private boolean authorized;
        private PinPairing pin;                 // Require Code: this connection's code pairing
        private byte[] pinPairedKey;            // key that entered the code on this connection
        private final FairPlay fairPlay = new FairPlay();

        // session
        private byte[] aesKey;   // FairPlay key hashed with the pairing secret
        private byte[] aesIv;
        private TimingClient timing;
        private volatile MirrorStream mirror;
        private volatile AudioStream audio;
        private volatile boolean closed;

        Connection(Socket s) {
            socket = s;
            remote = s.getInetAddress();
        }

        @Override public void run() {
            Log.i(TAG, "sender connected: " + remote.getHostAddress());
            try {
                InputStream in = new BufferedInputStream(socket.getInputStream());
                out = socket.getOutputStream();
                while (!closed) {
                    Rtsp.Request r = Rtsp.Request.read(in);
                    if (r == null) break;
                    if (!handle(r)) break;
                    updateTimeout();
                }
            } catch (SocketTimeoutException e) {
                if (!closed) Log.w(TAG, "sender went quiet (" + (pairing.verified() ? "no feedback while streaming" : "pairing not finished") + "); closing");
            } catch (IOException e) {
                if (!closed) Log.i(TAG, "connection ended: " + e.getMessage());
            } catch (Exception e) {
                Log.e(TAG, "connection error", e);
            } finally {
                close();
            }
        }

        /** Safe to call from any thread, any number of times. */
        synchronized void close() {
            if (closed) return;
            closed = true;
            hideCode();
            stopMirror();
            stopAudio();
            if (timing != null) { timing.stop(); timing = null; }
            try { socket.close(); } catch (IOException ignored) { /* ignore: closing */ }
            connections.remove(this);
            Log.i(TAG, "sender disconnected: " + remote.getHostAddress());
        }

        private void stopMirror() { stopMirror(true); }

        /** notify = false when this same connection is about to start a new mirror stream at once. */
        private synchronized void stopMirror(boolean notify) {
            if (mirror == null) return;
            mirror.stop();
            mirror = null;
            // Only the session on screen may take the screen down: a stale connection closing late
            // must not end a newer session (sender reconnected, or another device took over).
            synchronized (mirrorLock) {
                if (mirrorOwner == this && notify) {
                    mirrorOwner = null;
                    listener.onMirrorStopped();
                }
            }
        }

        private int mirrorPort;
        private String senderName, senderModel;

        private String senderLabel() {
            if (senderName != null) return senderName;
            if (senderModel != null) {
                if (senderModel.startsWith("iPhone")) return "iPhone";
                if (senderModel.startsWith("iPad")) return "iPad";
                if (senderModel.startsWith("Mac") || senderModel.startsWith("iMac")) return "Mac";
            }
            return "Device";
        }

        private String senderField(Object value, String fallback) {
            if (!(value instanceof String)) return fallback;
            String text = ((String) value).trim();
            if (text.isEmpty()) return fallback;
            return text.substring(0, Math.min(100, text.length()));
        }

        /** Starts this connection's mirror stream; a session from another connection is taken over and closed. */
        private void startMirror(long connId) throws IOException {
            Connection previous;
            synchronized (this) {
                if (closed) throw new IOException("session closed");
                final MirrorStream m = new MirrorStream(aesKey, connId, remote, new MirrorStream.EndListener() {
                    @Override public void onMirrorStreamEnded(MirrorStream s, String why) { mirrorDataEnded(s, why); }
                });
                mirrorPort = m.start();
                stopMirror(false);
                mirror = m;
                synchronized (mirrorLock) {
                    previous = mirrorOwner;
                    mirrorOwner = this;
                    listener.onMirrorStarted(senderLabel());
                }
            }
            if (previous != null && previous != this) {
                Log.i(TAG, "mirroring from " + remote.getHostAddress() + " takes over from " + previous.remote.getHostAddress());
                previous.close();
            }
        }

        /** The video data connection died on its own: end the whole session so no frozen screen is left. */
        private void mirrorDataEnded(MirrorStream s, String why) {
            synchronized (this) { if (mirror != s) return; }
            Log.w(TAG, "mirroring from " + remote.getHostAddress() + " ended (" + why + "); closing the session");
            close();
        }

        private synchronized void stopAudio() {
            if (audio != null) { audio.stop(); audio = null; }
        }

        private synchronized boolean streaming() { return mirror != null || audio != null; }

        /** Pre-auth: short timeout. Streaming: expect /feedback. Paired and idle: wait as long as the sender likes. */
        private void updateTimeout() throws IOException {
            boolean typingCode = pin != null && !pin.done();
            int t = typingCode ? CODE_ENTRY_TIMEOUT_MS : !authorized ? PRE_AUTH_TIMEOUT_MS : streaming() ? STREAMING_TIMEOUT_MS : 0;
            if (socket.getSoTimeout() != t) socket.setSoTimeout(t);
        }

        // ---- dispatch -----------------------------------------------------------------

        /** Handles one request and sends the reply. Returns false when the connection must close. */
        private boolean handle(Rtsp.Request r) throws Exception {
            String key = r.method + " " + r.path;
            if (!key.startsWith("POST /feedback")) Log.d(TAG, "<- " + key + " (" + r.body.length + " bytes)");
            Rtsp.Response res = new Rtsp.Response(r);
            String path = r.path.split("\\?", 2)[0];
            boolean directMedia = r.method.equals("POST") && path.equals("/play");
            boolean mediaControl = path.equals("/playback-info") || path.equals("/scrub")
                    || path.equals("/rate") || path.equals("/stop");
            if (directMedia) lastStage = "Direct media request";
            boolean needsAuth = directMedia || mediaControl || r.method.equals("SETUP") || r.method.equals("RECORD")
                    || (r.method.equals("POST") && r.path.equals("/fp-setup"));
            if (needsAuth && !authorized) {
                lastStage = directMedia ? "Direct media awaiting pairing" : "Awaiting pairing";
                Log.w(TAG, "refused " + key + " from " + remote.getHostAddress() + ": not paired");
                res.status(470, "Connection Authorization Required");
                res.send(out);
                return true;
            }
            if (mediaControl) {
                InetAddress sender = directSender;
                if (sender == null || !NetPolicy.sameHost(remote, sender))
                    res.status(404, "No Direct Media Session");
                else directControl(r, path, res);
                res.send(out);
                return true;
            }
            switch (r.method) {
                case "GET":
                    if (r.path.equals("/info") || r.path.equals("/server-info")) info(r, res);
                    else res.status(404, "Not Found");
                    break;
                case "POST":
                    if (r.path.equals("/pair-setup")) pairSetup(r, res);
                    else if (r.path.equals("/pair-verify")) pairVerify(r, res);
                    else if (r.path.equals("/fp-setup")) fpSetup(r, res);
                    else if (r.path.equals("/pair-pin-start")) pairPinStart(res);
                    else if (r.path.equals("/pair-setup-pin")) pairSetupPin(r, res);
                    else if (directMedia) {
                        DirectMedia media = DirectMedia.parse(r.body);
                        if (media == null) {
                            lastStage = "Unsupported media origin or format";
                            res.status(415, "Unsupported Media");
                        } else {
                            directSender = remote;
                            lastStage = "Direct media loading";
                            listener.onDirectMedia(media);
                        }
                    }
                    // /feedback, /audioMode and others just need a 200
                    break;
                case "OPTIONS":
                    res.header("Public", "SETUP, RECORD, FLUSH, TEARDOWN, OPTIONS, GET_PARAMETER, SET_PARAMETER");
                    break;
                case "SETUP":
                    lastStage = "Stream setup";
                    setup(r, res);
                    break;
                case "GET_PARAMETER":
                    String q = new String(r.body, StandardCharsets.UTF_8);
                    if (q.contains("volume")) {
                        res.body("text/parameters", "volume: 0.000000\r\n".getBytes(StandardCharsets.US_ASCII));
                    }
                    break;
                case "SET_PARAMETER":
                    setParameter(r);
                    break;
                case "RECORD":
                    lastStage = streaming() ? "Recording stream" : "Record without stream";
                    res.header("Audio-Latency", "11025");
                    res.header("Audio-Jack-Status", "connected; type=analog");
                    break;
                case "FLUSH":
                    if (audio != null) audio.flush();
                    break;
                case "TEARDOWN":
                    teardown(r);
                    break;
                default:
                    Log.i(TAG, "unhandled " + key);
            }
            res.send(out);
            return !res.close;
        }

        private void directControl(Rtsp.Request r, String path, Rtsp.Response res) {
            if (r.method.equals("GET") && path.equals("/playback-info")) {
                Map<String, Object> timeline = new LinkedHashMap<>();
                timeline.put("readyToPlay", DirectMediaActivity.ready());
                timeline.put("duration", DirectMediaActivity.duration());
                timeline.put("position", DirectMediaActivity.position());
                timeline.put("rate", DirectMediaActivity.rate());
                res.body("application/x-apple-binary-plist", BPlist.write(timeline));
            } else if (r.method.equals("GET") && path.equals("/scrub")) {
                String response = String.format(java.util.Locale.ROOT, "duration: %.6f\r\nposition: %.6f\r\n",
                        DirectMediaActivity.duration(), DirectMediaActivity.position());
                res.body("text/parameters", response.getBytes(StandardCharsets.US_ASCII));
            } else if (r.method.equals("POST") && path.equals("/stop")) {
                directSender = null;
                DirectMediaActivity.stop();
                lastStage = "Direct media stopped";
            } else if (r.method.equals("POST")) {
                String key = path.equals("/rate") ? "?value=" : "?position=";
                try {
                    int query = r.path.indexOf(key);
                    double value = query < 0 ? Double.NaN : Double.parseDouble(r.path.substring(query + key.length()));
                    if (!Double.isFinite(value) || value < 0 || path.equals("/rate") && value != 0 && value != 1)
                        res.status(400, "Invalid Playback Parameter");
                    else if (path.equals("/rate")) DirectMediaActivity.play(value == 1);
                    else if (path.equals("/scrub")) DirectMediaActivity.seek(value);
                    else res.status(405, "Method Not Allowed");
                } catch (NumberFormatException error) {
                    res.status(400, "Invalid Playback Parameter");
                }
            } else res.status(405, "Method Not Allowed");
        }

        // ---- handlers -----------------------------------------------------------------

        private void info(Rtsp.Request r, Rtsp.Response res) {
            if (remote.isLoopbackAddress() && r.protocol.startsWith("HTTP/")) {
                res.header("X-Haven-AirPlay-Session", activeSession() ? "active" : "idle");
                res.header("X-Haven-AirPlay-Stage", DirectMediaActivity.ready() ? "Direct media playing" : lastStage);
                res.header("Connection", "close");
                res.close = true;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            String ct = r.header("content-type");
            if (ct != null && ct.contains("x-apple-binary-plist")) {
                // First /info only asks for the TXT records.
                Object q = null;
                try {
                    Object root = BPlist.parse(r.body);
                    if (root instanceof Map) q = ((Map<?, ?>) root).get("qualifier");
                } catch (Exception e) {
                    Log.w(TAG, "/info: unreadable request plist: " + e.getMessage());
                }
                String which = (q instanceof List && !((List<?>) q).isEmpty()) ? String.valueOf(((List<?>) q).get(0)) : "";
                if (which.equals("txtAirPlay")) m.put("txtAirPlay", Identity.txtBytes(id.airplayTxt()));
                if (which.equals("txtRAOP")) m.put("txtRAOP", Identity.txtBytes(id.raopTxt()));
                res.body("application/x-apple-binary-plist", BPlist.write(m));
                return;
            }
            m.put("deviceID", id.deviceIdColons());
            m.put("macAddress", id.deviceIdColons());
            m.put("pk", id.edPublic);
            m.put("features", Identity.FEATURES);
            m.put("name", id.name);
            m.put("pi", id.pi);
            m.put("vv", 2L);
            m.put("statusFlags", (long) id.pairingFlags(68));
            m.put("keepAliveLowPower", true);
            m.put("sourceVersion", Identity.SOURCE_VERSION);
            m.put("keepAliveSendStatsAsBody", true);
            m.put("model", Identity.MODEL);
            m.put("initialVolume", 0.0);

            List<Object> latencies = new ArrayList<>();
            List<Object> formats = new ArrayList<>();
            for (long type : new long[]{100, 101}) {
                Map<String, Object> l = new LinkedHashMap<>();
                l.put("type", type);
                l.put("inputLatencyMicros", 0L);
                l.put("audioType", "default");
                l.put("outputLatencyMicros", false);
                latencies.add(l);
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("audioOutputFormats", 0x3fffffcL);
                f.put("type", type);
                f.put("audioInputFormats", 0x3fffffcL);
                formats.add(f);
            }
            m.put("audioLatencies", latencies);
            m.put("audioFormats", formats);

            Map<String, Object> display = new LinkedHashMap<>();
            display.put("uuid", "e0ff8a27-6738-3d56-8a16-cc53aacee925");
            display.put("widthPhysical", 0L);
            display.put("heightPhysical", 0L);
            display.put("width", 1920L);
            display.put("height", 1080L);
            display.put("widthPixels", 1920L);
            display.put("heightPixels", 1080L);
            display.put("rotation", false);
            display.put("refreshRate", 1.0 / 60.0);
            display.put("maxFPS", 30L);
            display.put("overscanned", false);
            display.put("features", 14L);
            List<Object> displays = new ArrayList<>();
            displays.add(display);
            m.put("displays", displays);
            res.body("application/x-apple-binary-plist", BPlist.write(m));
        }

        private void pairSetup(Rtsp.Request r, Rtsp.Response res) {
            try {
                res.body("application/octet-stream", pairing.pairSetup(r.body));
            } catch (Pairing.PairingException e) {
                Log.w(TAG, e.getMessage());
                res.status(400, "Bad Request");
            }
        }

        private void pairVerify(Rtsp.Request r, Rtsp.Response res) {
            authorized = false;
            try {
                byte[] reply = pairing.pairVerify(r.body);
                res.body("application/octet-stream", reply);
                if (pairing.verified() && id.requireCode) {
                    byte[] k = pairing.verifiedSenderKey();
                    boolean known = id.isAllowed(k) || (pinPairedKey != null && java.security.MessageDigest.isEqual(k, pinPairedKey));
                    if (!known) {
                        Log.w(TAG, "Require Code: " + remote.getHostAddress() + " hasn't entered the code yet; refusing");
                        res.body("application/octet-stream", new byte[0]);
                        res.status(470, "Connection Authorization Required");
                        // The Mac retries with PIN setup on this connection after 470. Playback stays blocked.
                        return;
                    }
                }
                if (pairing.verified()) {
                    authorized = true;
                    lastStage = "Sender paired";
                    Boolean same = pairing.setupKeyMatches();
                    Log.i(TAG, "pair-verify ok: " + remote.getHostAddress() + " proved its key "
                            + Identity.hex(pairing.verifiedSenderKey()).substring(0, 16) + "…"
                            + (same == null ? " (no pair-setup)" : ", pair-setup key matches: " + (same ? "yes" : "no")));
                } else {
                    Log.i(TAG, "pair-verify step 1 ok");
                }
            } catch (Pairing.PairingException e) {
                // Wrong signature, malformed message or out-of-order step: refuse and drop the connection.
                Log.w(TAG, "pairing refused for " + remote.getHostAddress() + ": " + e.getMessage());
                res.status(470, "Connection Authorization Required");
                res.close = true;
            }
        }

        // ---- Require Code (PinPairing.java has the protocol) ----

        private void pairPinStart(Rtsp.Response res) {
            if (!id.requireCode) { res.status(404, "Not Found"); return; }
            if (!showPairingCode(remote)) {
                Log.w(TAG, "Require Code: cannot issue a code for " + remote.getHostAddress());
                res.status(503, "Service Unavailable");
                return;
            }
            Log.i(TAG, "Require Code: code ready for " + remote.getHostAddress());
        }

        private void hideCode() {
            if (pin != null && !pin.done()) listener.onShowCode(null);
        }

        @SuppressWarnings("unchecked")
        private void pairSetupPin(Rtsp.Request r, Rtsp.Response res) {
            if (!id.requireCode) { res.status(470, "Connection Authorization Required"); return; }
            try {
                Object root = BPlist.parse(r.body);
                if (!(root instanceof Map)) throw new PinPairing.PinException("pair-setup-pin: not a dictionary");
                Map<String, Object> m = (Map<String, Object>) root;
                Map<String, Object> out = new LinkedHashMap<>();
                if (m.get("method") instanceof String && m.get("user") instanceof String) {
                    if (pin == null) pin = claimPairingCode(remote);
                    if (pin == null) { res.status(470, "Connection Authorization Required"); return; }
                    byte[][] sb = pin.start((String) m.get("method"), (String) m.get("user"));
                    out.put("pk", sb[1]);
                    out.put("salt", sb[0]);
                } else if (pin == null) {
                    res.status(470, "Connection Authorization Required");
                    return;
                } else if (m.get("pk") instanceof byte[] && m.get("proof") instanceof byte[]) {
                    out.put("proof", pin.verify((byte[]) m.get("pk"), (byte[]) m.get("proof")));
                } else if (m.get("epk") instanceof byte[] && m.get("authTag") instanceof byte[]) {
                    byte[][] ek = pin.exchangeKeys((byte[]) m.get("epk"), (byte[]) m.get("authTag"));
                    pinPairedKey = pin.senderKey();
                    id.allow(pinPairedKey);
                    codeGuard.succeeded();
                    id.saveCodeGuard(codeGuard);
                    listener.onShowCode(null);
                    Log.i(TAG, "Require Code: " + remote.getHostAddress() + " entered the code; device remembered ("
                            + id.allowedCount() + " in total)");
                    out.put("epk", ek[0]);
                    out.put("authTag", ek[1]);
                } else {
                    throw new PinPairing.PinException("pair-setup-pin: unknown message " + m.keySet());
                }
                res.body("application/x-apple-binary-plist", BPlist.write(out));
            } catch (PinPairing.PinException | IllegalArgumentException e) {
                // Wrong code or bad message: this code is spent; the sender asks for a new one.
                Log.w(TAG, "Require Code: " + remote.getHostAddress() + ": " + e.getMessage());
                if (pin != null) {
                    listener.onShowCode(null);
                    pin = null;
                    codeGuard.failed(System.currentTimeMillis());
                    id.saveCodeGuard(codeGuard);
                }
                res.status(470, "Connection Authorization Required");
            }
        }

        private void fpSetup(Rtsp.Request r, Rtsp.Response res) {
            byte[] b = r.body;
            byte[] reply = null;
            if (b.length >= 5) Log.i(TAG, "fp-setup version " + (b[4] & 0xff) + ", " + b.length + " bytes");
            if (b.length == 16) reply = fairPlay.setup(b);
            else if (b.length == 164) reply = fairPlay.handshake(b);
            if (reply == null) {
                res.status(b.length >= 5 && b[4] == 2 ? 501 : 400, "FairPlay not supported");
                return;
            }
            res.body("application/octet-stream", reply);
        }

        @SuppressWarnings("unchecked")
        private void setup(Rtsp.Request r, Rtsp.Response res) throws Exception {
            Object root;
            try {
                root = BPlist.parse(r.body);
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "SETUP: unreadable plist: " + e.getMessage());
                res.status(400, "Bad Request");
                return;
            }
            if (!(root instanceof Map)) { res.status(400, "Bad Request"); return; }
            Map<String, Object> req = (Map<String, Object>) root;
            senderName = senderField(req.get("name"), senderName);
            senderModel = senderField(req.get("model"), senderModel);
            Map<String, Object> reply = new LinkedHashMap<>();

            if (req.get("ekey") instanceof byte[] && req.get("eiv") instanceof byte[]) {
                byte[] key = fairPlay.decrypt((byte[]) req.get("ekey"));
                byte[] iv = (byte[]) req.get("eiv");
                byte[] secret = pairing.sharedSecret();          // non-null: SETUP is only reached once verified
                if (key == null || secret == null || iv.length != 16) {
                    Log.w(TAG, "SETUP: could not derive session keys (fairplay=" + (key != null) + ", iv=" + iv.length + ")");
                    res.status(400, "Bad Request");
                    return;
                }
                aesKey = first16(sha512(key, secret));
                aesIv = iv;
                Log.i(TAG, "session keys ready");

                if (timing == null) timing = new TimingClient();
                timing.expect(remote);
                Object tp = req.get("timingPort");
                if (tp instanceof Long) timing.start(remote, (int) (long) (Long) tp);
                reply.put("eventPort", 0L);
                reply.put("timingPort", (long) timing.localPort());
            }

            Object streams = req.get("streams");
            if (streams instanceof List) {
                List<Object> outStreams = new ArrayList<>();
                if (aesKey == null) {
                    Log.w(TAG, "SETUP: streams requested before session keys");
                    res.status(400, "Bad Request");
                    return;
                }
                for (Object o : (List<Object>) streams) {
                    if (!(o instanceof Map)) continue;
                    Map<String, Object> s = (Map<String, Object>) o;
                    long type = s.get("type") instanceof Long ? (Long) s.get("type") : -1;
                    if (type == 110) {
                        long connId = s.get("streamConnectionID") instanceof Long ? (Long) s.get("streamConnectionID") : 0;
                        startMirror(connId);
                        int port = mirrorPort;
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("dataPort", (long) port);
                        m.put("type", 110L);
                        outStreams.add(m);
                        lastStage = "Mirroring stream open";
                        Log.i(TAG, "mirror stream on port " + port);
                    } else if (type == 96) {
                        long ct = s.get("ct") instanceof Long ? (Long) s.get("ct") : 0;
                        long cport = s.get("controlPort") instanceof Long ? (Long) s.get("controlPort") : 0;
                        stopAudio();
                        AudioStream a = new AudioStream(aesKey, aesIv, (int) ct, remote, (int) cport);
                        int[] ports = a.start();
                        synchronized (this) { audio = a; }
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("dataPort", (long) ports[0]);
                        m.put("controlPort", (long) ports[1]);
                        m.put("type", 96L);
                        outStreams.add(m);
                        Log.i(TAG, "audio stream ct=" + ct + " on port " + ports[0]);
                    }
                }
                reply.put("streams", outStreams);
            }
            res.body("application/x-apple-binary-plist", BPlist.write(reply));
        }

        private void setParameter(Rtsp.Request r) {
            String ct = r.header("content-type");
            if (ct != null && ct.startsWith("text/parameters")) {
                String s = new String(r.body, StandardCharsets.UTF_8).trim();
                if (s.startsWith("volume:")) {
                    try {
                        float db = Float.parseFloat(s.substring(7).trim());
                        if (audio != null) audio.setVolumeDb(db);
                    } catch (NumberFormatException e) { Log.d(TAG, "Could not parse AirPlay volume (" + e.getClass().getSimpleName() + ")"); }
                }
            }
        }

        @SuppressWarnings("unchecked")
        private void teardown(Rtsp.Request r) {
            List<Object> streams = null;
            if (r.body.length > 0) {
                try {
                    Object root = BPlist.parse(r.body);
                    Object s = root instanceof Map ? ((Map<String, Object>) root).get("streams") : null;
                    if (s instanceof List) streams = (List<Object>) s;
                } catch (Exception e) {
                    Log.w(TAG, "TEARDOWN: unreadable plist (" + e.getMessage() + "); stopping everything");
                }
            }
            if (streams == null) {
                stopMirror();
                stopAudio();
                return;
            }
            for (Object o : streams) {
                if (!(o instanceof Map)) continue;
                Object t = ((Map<String, Object>) o).get("type");
                if (Long.valueOf(110).equals(t)) stopMirror();
                if (Long.valueOf(96).equals(t)) stopAudio();
            }
        }
    }

    // ---- helpers ----------------------------------------------------------------------

    static byte[] sha512(byte[]... parts) throws Exception { return Pairing.sha512(parts); }

    static byte[] first16(byte[] b) { return Pairing.first16(b); }
}
