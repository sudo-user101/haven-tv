package com.homeswitch.airplay;

import android.util.Log;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The screen-mirroring data connection. Each packet has a 128-byte header followed by
 * a payload: type 0 = encrypted H.264 frame (AES-CTR, one continuous stream),
 * type 1 = SPS/PPS codec config (plain), others are reports/heartbeats.
 */
final class MirrorStream {

    /** Told once if the stream ends on its own (sender gone, network lost, bad data) — not after stop(). */
    interface EndListener { void onMirrorStreamEnded(MirrorStream s, String why); }

    /** The sender must connect to the data port within this time after SETUP. */
    static final int ACCEPT_TIMEOUT_MS = 10_000;

    private final byte[] aesKey;
    private final long connectionId;
    /** The paired sender: only it may connect to the data port (SEC-12). */
    private final java.net.InetAddress sender;
    private final EndListener endListener;
    private volatile ServerSocket server;
    private volatile Socket socket;
    private volatile boolean running = true;

    MirrorStream(byte[] aesKey, long connectionId, java.net.InetAddress sender, EndListener endListener) {
        this.aesKey = aesKey;
        this.connectionId = connectionId;
        this.sender = sender;
        this.endListener = endListener;
    }

    /** Waits for the paired sender; connections from other addresses are closed and waiting continues. */
    private Socket acceptSender() throws IOException {
        long deadline = System.currentTimeMillis() + ACCEPT_TIMEOUT_MS;
        while (true) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) throw new java.net.SocketTimeoutException("sender never connected");
            server.setSoTimeout((int) left);
            Socket s = server.accept();
            if (NetPolicy.sameHost(s.getInetAddress(), sender)) return s;
            Log.w(AirPlayServer.TAG, "mirror data port: refused " + s.getInetAddress().getHostAddress() + " (not the paired sender)");
            try { s.close(); } catch (IOException ignored) { /* ignore: closing */ }
        }
    }

    int start() throws IOException {
        server = new ServerSocket(0);
        server.setSoTimeout(ACCEPT_TIMEOUT_MS);
        new Thread(new Runnable() {
            @Override public void run() { loop(); }
        }, "airplay-mirror").start();
        return server.getLocalPort();
    }

    void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) { /* ignore: closing */ }
        try { if (socket != null) socket.close(); } catch (IOException ignored) { /* ignore: closing */ }
        VideoRenderer.get().reset();
    }

    private void loop() {
        String why = "ended";
        try {
            socket = acceptSender();
            server.close();
            if (!running) { socket.close(); return; }
            Log.i(AirPlayServer.TAG, "mirror data connected");
            Cipher ctr = cipher();
            DataInputStream in = new DataInputStream(socket.getInputStream());
            byte[] header = new byte[128];
            byte[] pendingConfig = null;
            long frames = 0;
            while (running) {
                in.readFully(header);
                int size = le32(header, 0);
                if (size < 0 || size > 16 * 1024 * 1024) throw new IOException("bad payload size " + size);
                byte[] payload = new byte[size];
                in.readFully(payload);
                int type = header[4] & 0xff;
                if (type == 0) {
                    byte[] plain = ctr.update(payload);
                    if (plain == null) continue;
                    if (!lengthsToStartCodes(plain)) {
                        Log.w(AirPlayServer.TAG, "bad NAL layout in frame " + frames);
                        continue;
                    }
                    byte[] frame = plain;
                    if (pendingConfig != null) {
                        frame = concat(pendingConfig, plain);
                        pendingConfig = null;
                    }
                    long raw = le64(header, 8); // upper 32 bits seconds, lower 32 bits fraction
                    long ptsNs = (raw >>> 32) * 1_000_000_000L + (((raw & 0xffffffffL) * 1_000_000_000L) >>> 32);
                    VideoRenderer.get().onFrame(frame, ptsNs);
                    if (++frames % 300 == 1) Log.i(AirPlayServer.TAG, "mirror frames: " + frames);
                } else if (type == 1) {
                    byte[][] sp = parseSpsPps(payload);
                    if (sp != null) {
                        VideoRenderer.get().onCodecConfig(sp[0], sp[1]);
                        pendingConfig = concat(concat(START, sp[0]), concat(START, sp[1]));
                        Log.i(AirPlayServer.TAG, "codec config: sps " + sp[0].length + " B, pps " + sp[1].length + " B, "
                                + (int) Float.intBitsToFloat(le32(header, 56)) + "x" + (int) Float.intBitsToFloat(le32(header, 60)));
                    }
                }
            }
            why = "stopped";
        } catch (java.net.SocketTimeoutException e) {
            // Only accept() has a timeout: a still screen may send no video for a long time, and a vanished
            // sender is detected on the control connection (it stops sending /feedback).
            why = "sender never connected to the data port";
        } catch (java.io.EOFException e) {
            why = "sender closed the data connection";
        } catch (IOException e) {
            why = "data connection lost: " + e.getMessage();
        } catch (Exception e) {
            why = "error: " + e;
            Log.e(AirPlayServer.TAG, "mirror stream error", e);
        } finally {
            try { Socket s = socket; if (s != null) s.close(); } catch (IOException ignored) { /* ignore: closing */ }
            try { ServerSocket ss = server; if (ss != null) ss.close(); } catch (IOException ignored) { /* ignore: closing */ }
        }
        if (running) {
            running = false;
            Log.w(AirPlayServer.TAG, "mirror stream ended: " + why);
            if (endListener != null) endListener.onMirrorStreamEnded(this, why);
        }
    }

    private Cipher cipher() throws Exception {
        String id = Long.toUnsignedString(connectionId);
        byte[] key = AirPlayServer.first16(AirPlayServer.sha512(("AirPlayStreamKey" + id).getBytes(StandardCharsets.US_ASCII), aesKey));
        byte[] iv = AirPlayServer.first16(AirPlayServer.sha512(("AirPlayStreamIV" + id).getBytes(StandardCharsets.US_ASCII), aesKey));
        Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return c;
    }

    static final byte[] START = {0, 0, 0, 1};

    /** AirPlay frames use 4-byte big-endian NAL lengths; Android decoders want start codes. */
    private static boolean lengthsToStartCodes(byte[] b) {
        int i = 0;
        while (i + 4 <= b.length) {
            int len = ((b[i] & 0xff) << 24) | ((b[i + 1] & 0xff) << 16) | ((b[i + 2] & 0xff) << 8) | (b[i + 3] & 0xff);
            if (len < 0 || len > b.length - i - 4) return false;
            b[i] = 0; b[i + 1] = 0; b[i + 2] = 0; b[i + 3] = 1;
            i += 4 + len;
        }
        return i == b.length;
    }

    /** avcC-style record: SPS length at 6, SPS at 8; PPS length at sps+9, PPS at sps+11. */
    private static byte[][] parseSpsPps(byte[] p) {
        if (p.length < 8) return null;
        int spsLen = ((p[6] & 0xff) << 8) | (p[7] & 0xff);
        if (8 + spsLen + 3 > p.length) return null;
        int ppsLen = ((p[spsLen + 9] & 0xff) << 8) | (p[spsLen + 10] & 0xff);
        if (spsLen + 11 + ppsLen > p.length) return null;
        byte[] sps = new byte[spsLen], pps = new byte[ppsLen];
        System.arraycopy(p, 8, sps, 0, spsLen);
        System.arraycopy(p, spsLen + 11, pps, 0, ppsLen);
        return new byte[][]{sps, pps};
    }

    private static int le32(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8) | ((b[o + 2] & 0xff) << 16) | ((b[o + 3] & 0xff) << 24);
    }

    private static long le64(byte[] b, int o) {
        return (le32(b, o) & 0xffffffffL) | ((long) le32(b, o + 4) << 32);
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }
}
