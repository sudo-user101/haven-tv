package com.homeswitch.apex;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAKeyGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;

/**
 * "Apex Helper": a tiny from-scratch ADB client that talks to this TV's own adbd on
 * 127.0.0.1:5555. Ordinary apps can't trim other apps' caches, read the temperature or see
 * CPU use on Android 11 — the shell can. The first connection makes the TV ask
 * "Allow USB debugging?" once; tick "Always allow" and it's seamless after that.
 * Revoke any time: Developer options → Revoke USB debugging authorisations.
 */
final class AdbShell {
    private static final String TAG = "Apex";
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;
    private static final int VERSION = 0x01000000, MAX_DATA = 4096;
    private static final int AUTH_TOKEN = 1, AUTH_SIGNATURE = 2, AUTH_RSAPUBLICKEY = 3;

    enum State { UNKNOWN, CONNECTED, NEEDS_APPROVAL, UNAVAILABLE }

    private static AdbShell instance;
    static synchronized AdbShell get(Context c) {
        if (instance == null) instance = new AdbShell(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private KeyPair keys;
    private Socket sock;
    private DataInputStream in;
    private OutputStream out;
    private int nextId = 1;
    private volatile State state = State.UNKNOWN;
    private volatile long lastFail;

    private AdbShell(Context c) { ctx = c; }

    State state() { return state; }
    boolean ready() { return state == State.CONNECTED; }

    /** Runs a shell command and returns its output (stdout + stderr). Reconnects once if needed. */
    synchronized String run(String cmd, int timeoutMs) throws IOException {
        for (int attempt = 0; ; attempt++) {
            try {
                ensureConnected();
                return exec(cmd, timeoutMs);
            } catch (IOException e) {
                close();
                if (attempt >= 1 || state != State.CONNECTED) throw e;
            }
        }
    }

    /** Don't replay a mutation when the shell disconnects before returning its result. */
    synchronized String once(String cmd, int timeoutMs) {
        try {
            ensureConnected();
            return exec(cmd, timeoutMs);
        } catch (IOException e) {
            close();
            return null;
        }
    }

    synchronized AdbShell separateSession() throws IOException {
        loadKeys();
        AdbShell other = new AdbShell(ctx);
        other.keys = keys;
        return other;
    }

    /** Like run() but never throws; null when the helper isn't available. */
    String quiet(String cmd, int timeoutMs) {
        // Don't hammer adbd while the TV is waiting for the user to approve us.
        if (state == State.NEEDS_APPROVAL && System.currentTimeMillis() - lastFail < 20_000) return null;
        if (state == State.UNAVAILABLE && System.currentTimeMillis() - lastFail < 60_000) return null;
        try { return run(cmd, timeoutMs); } catch (IOException e) { return null; }
    }

    /** Try to connect (may show the approval prompt on the TV). Returns the resulting state. */
    State connect() {
        synchronized (this) {
            try { ensureConnected(); } catch (IOException e) { close(); }
        }
        return state;
    }

    // ---- connection --------------------------------------------------------------------

    private void ensureConnected() throws IOException {
        if (sock != null && sock.isConnected() && !sock.isClosed()) return;
        loadKeys();
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress("127.0.0.1", 5555), 2000);
        } catch (IOException e) {
            state = State.UNAVAILABLE;
            lastFail = System.currentTimeMillis();
            throw e;
        }
        s.setTcpNoDelay(true);
        s.setSoTimeout(8000);
        sock = s;
        in = new DataInputStream(s.getInputStream());
        out = s.getOutputStream();
        send(CNXN, VERSION, MAX_DATA, "host::\0".getBytes(StandardCharsets.UTF_8));
        boolean signed = false, offeredKey = false;
        while (true) {
            Msg m;
            try {
                m = read();
            } catch (SocketTimeoutException e) {
                if (offeredKey) { state = State.NEEDS_APPROVAL; lastFail = System.currentTimeMillis(); }
                throw e;
            }
            if (m.cmd == CNXN) {
                state = State.CONNECTED;
                Log.i(TAG, "helper connected");
                return;
            }
            if (m.cmd != AUTH || m.arg0 != AUTH_TOKEN) continue;
            if (!signed) {
                send(AUTH, AUTH_SIGNATURE, 0, sign(m.data));
                signed = true;
            } else if (!offeredKey) {
                // Not yet trusted: offer our public key; the TV shows "Allow USB debugging?"
                send(AUTH, AUTH_RSAPUBLICKEY, 0, publicKey());
                offeredKey = true;
                state = State.NEEDS_APPROVAL;
                sock.setSoTimeout(60_000);
                Log.i(TAG, "helper waiting for approval on the TV");
            } else {
                state = State.NEEDS_APPROVAL;
                lastFail = System.currentTimeMillis();
                throw new IOException("not approved");
            }
        }
    }

    private String exec(String cmd, int timeoutMs) throws IOException {
        int local = nextId++;
        if (nextId > 0x7fff0000) nextId = 1;
        sock.setSoTimeout(Math.max(timeoutMs, 2000));
        send(OPEN, local, 0, ("shell:" + cmd + "\0").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int remote = 0;
        while (true) {
            Msg m = read();
            if (m.arg1 != local) continue;          // stray message from an earlier stream
            if (m.cmd == OKAY) {
                remote = m.arg0;
            } else if (m.cmd == WRTE) {
                remote = m.arg0;
                buf.write(m.data);
                send(OKAY, local, remote, null);
            } else if (m.cmd == CLSE) {
                if (remote != 0) send(CLSE, local, remote, null);
                return new String(buf.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }

    synchronized void close() {
        try { if (sock != null) sock.close(); } catch (IOException ignored) { /* ignore: closing */ }
        sock = null; in = null; out = null;
    }

    // ---- wire format -------------------------------------------------------------------

    private static final class Msg { int cmd, arg0, arg1; byte[] data; }

    private void send(int cmd, int arg0, int arg1, byte[] data) throws IOException {
        int len = data == null ? 0 : data.length, sum = 0;
        if (data != null) for (byte b : data) sum += b & 0xff;
        ByteBuffer h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(cmd).putInt(arg0).putInt(arg1).putInt(len).putInt(sum).putInt(~cmd);
        out.write(h.array());
        if (len > 0) out.write(data);
        out.flush();
    }

    private Msg read() throws IOException {
        byte[] hb = new byte[24];
        in.readFully(hb);
        ByteBuffer h = ByteBuffer.wrap(hb).order(ByteOrder.LITTLE_ENDIAN);
        Msg m = new Msg();
        m.cmd = h.getInt(); m.arg0 = h.getInt(); m.arg1 = h.getInt();
        int len = h.getInt();
        if (len < 0 || len > 1 << 20) throw new IOException("bad adb packet");
        m.data = new byte[len];
        in.readFully(m.data);
        return m;
    }

    // ---- keys --------------------------------------------------------------------------

    private void loadKeys() throws IOException {
        if (keys != null) return;
        File priv = new File(ctx.getFilesDir(), "adbkey"), pub = new File(ctx.getFilesDir(), "adbkey.pub");
        try {
            KeyFactory kf = KeyFactory.getInstance("RSA");
            if (priv.exists() && pub.exists()) {
                keys = new KeyPair(kf.generatePublic(new X509EncodedKeySpec(readFile(pub))),
                        kf.generatePrivate(new PKCS8EncodedKeySpec(readFile(priv))));
                return;
            }
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(new RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4));
            keys = g.generateKeyPair();
            writeFile(priv, keys.getPrivate().getEncoded());
            writeFile(pub, keys.getPublic().getEncoded());
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("key setup failed", e);
        }
    }

    /** adbd checks RSA PKCS#1 v1.5 over a SHA-1 DigestInfo where the 20-byte token *is* the digest. */
    private byte[] sign(byte[] token) {
        RSAPrivateKey k = (RSAPrivateKey) keys.getPrivate();
        int n = 256;
        byte[] prefix = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};
        byte[] em = new byte[n];
        int tLen = prefix.length + token.length;
        em[0] = 0; em[1] = 1;
        for (int i = 2; i < n - tLen - 1; i++) em[i] = (byte) 0xff;
        em[n - tLen - 1] = 0;
        System.arraycopy(prefix, 0, em, n - tLen, prefix.length);
        System.arraycopy(token, 0, em, n - token.length, token.length);
        BigInteger s = new BigInteger(1, em).modPow(k.getPrivateExponent(), k.getModulus());
        return fixed(s, n, false);
    }

    /** Android's adb public key format: base64 of {words, n0inv, n[], rr[], e} little-endian + " name". */
    private byte[] publicKey() {
        RSAPublicKey k = (RSAPublicKey) keys.getPublic();
        BigInteger n = k.getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = n.mod(r32).modInverse(r32).negate().mod(r32);
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(n);
        ByteBuffer b = ByteBuffer.allocate(4 + 4 + 256 + 256 + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(64).putInt(n0inv.intValue());
        b.put(fixed(n, 256, true)).put(fixed(rr, 256, true));
        b.putInt(k.getPublicExponent().intValue());
        String s = Base64.encodeToString(b.array(), Base64.NO_WRAP) + " Apex@BedroomTV\0";
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] fixed(BigInteger v, int len, boolean littleEndian) {
        byte[] raw = v.toByteArray(), outb = new byte[len];
        int copy = Math.min(raw.length, len);
        System.arraycopy(raw, raw.length - copy, outb, len - copy, copy);
        if (littleEndian) for (int i = 0; i < len / 2; i++) { byte t = outb[i]; outb[i] = outb[len - 1 - i]; outb[len - 1 - i] = t; }
        return outb;
    }

    private static byte[] readFile(File f) throws IOException {
        try (FileInputStream s = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            new DataInputStream(s).readFully(b);
            return b;
        }
    }

    private static void writeFile(File f, byte[] b) throws IOException {
        try (FileOutputStream s = new FileOutputStream(f)) { s.write(b); }
    }

    /** Shell-quote a single argument. */
    static String q(String s) { return "'" + s.replace("'", "'\\''") + "'"; }
}
