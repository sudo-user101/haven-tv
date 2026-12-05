package com.homeswitch.airplay;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Arrays;

/**
 * Talks to a real, running receiver on the TV and checks its pairing rules end to end.
 * Not part of scripts/test.sh (needs the TV). Usage, after ./scripts/test.sh-style compile:
 *   java -cp <classes> com.homeswitch.airplay.LiveProbe <tv-ip>
 * Uses PairingTest.Sender (JDK crypto) as the client. It never streams anything to the screen.
 */
public class LiveProbe {

    static int pass;

    public static void main(String[] a) throws Exception {
        if (a.length == 0) throw new IllegalArgumentException("Pass your receiver address");
        String host = a[0];

        // 1. Correct pairing → 200 on both steps; the receiver's signature verifies with its advertised key.
        try (Conn c = new Conn(host)) {
            PairingTest.Sender s = new PairingTest.Sender();
            Reply setup = c.post("/pair-setup", s.edRaw);
            check(setup.code == 200 && setup.body.length == 32, "pair-setup returns a 32-byte key");
            Reply r1 = c.post("/pair-verify", s.step1());
            check(r1.code == 200 && r1.body.length == 96, "pair-verify 1 → 96 bytes");
            check(s.readReply(r1.body, setup.body), "receiver's signature is valid");
            Reply r2 = c.post("/pair-verify", s.step2());
            check(r2.code == 200, "valid pair-verify 2 accepted (got " + r2.code + ")");
            // After pairing, fp-setup is allowed (16-byte FairPlay phase-1 request, mode 0).
            byte[] fp = {0x46, 0x50, 0x4c, 0x59, 0x03, 0x01, 0x01, 0, 0, 0, 0, 0x04, 0x02, 0x00, 0x00, (byte) 0xbb};
            Reply f = c.post("/fp-setup", fp);
            check(f.code == 200 && f.body.length == 142, "fp-setup allowed after pairing (got " + f.code + ", " + f.body.length + " B)");
        }

        // 2. Forged signature (another key) → 470 and the connection is closed.
        try (Conn c = new Conn(host)) {
            PairingTest.Sender s = new PairingTest.Sender();
            Reply info = c.post("/pair-setup", s.edRaw);
            Reply r1 = c.post("/pair-verify", s.step1());
            s.readReply(r1.body, info.body);
            KeyPair other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            Reply r2 = c.post("/pair-verify", s.step2With(other, PairingTest.cat(s.xRaw, s.receiverX), true));
            check(r2.code == 470, "forged signature refused with 470 (got " + r2.code + ")");
            check(c.closedByPeer(), "connection closed after a forged signature");
        }

        // 3. Garbage step 2 → 470 + close.
        try (Conn c = new Conn(host)) {
            PairingTest.Sender s = new PairingTest.Sender();
            c.post("/pair-verify", s.step1());
            byte[] junk = new byte[68];
            Reply r2 = c.post("/pair-verify", junk);
            check(r2.code == 470 && c.closedByPeer(), "all-zero step 2 refused and closed");
        }

        // 4. No pairing at all: fp-setup and SETUP are refused, /info still works.
        try (Conn c = new Conn(host)) {
            Reply info = c.request("GET", "/info", new byte[0]);
            check(info.code == 200, "GET /info works without pairing");
            byte[] fp = {0x46, 0x50, 0x4c, 0x59, 0x03, 0x01, 0x01, 0, 0, 0, 0, 0x04, 0x02, 0x00, 0x00, (byte) 0xbb};
            check(c.post("/fp-setup", fp).code == 470, "fp-setup refused before pairing");
            check(c.request("SETUP", "rtsp://x/1", new byte[0]).code == 470, "SETUP refused before pairing");
        }

        // 5. Malformed request: the receiver drops this connection but keeps serving others.
        try (Conn c = new Conn(host)) {
            c.raw("POST /pair-verify RTSP/1.0\r\nContent-Length: banana\r\n\r\n");
            check(c.closedByPeer(), "bad Content-Length closes the connection");
        }
        try (Conn c = new Conn(host)) {
            check(c.request("GET", "/info", new byte[0]).code == 200, "receiver still serving after bad input");
        }

        System.out.println("LiveProbe against " + host + ": ALL PASSED (" + pass + " checks)");
    }

    static final class Reply { int code; byte[] body = new byte[0]; }

    static final class Conn implements AutoCloseable {
        final Socket s;
        final InputStream in;
        final OutputStream out;
        int cseq;

        Conn(String host) throws Exception {
            s = new Socket(host, AirPlayServerPort.PORT);
            s.setSoTimeout(8000);
            in = new BufferedInputStream(s.getInputStream());
            out = s.getOutputStream();
        }

        Reply post(String path, byte[] body) throws Exception { return request("POST", path, body); }

        Reply request(String method, String path, byte[] body) throws Exception {
            String head = method + " " + path + " RTSP/1.0\r\nCSeq: " + (++cseq)
                    + "\r\nContent-Type: application/octet-stream\r\nContent-Length: " + body.length + "\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
            Rtsp.Request res = readResponse();
            Reply r = new Reply();
            r.code = Integer.parseInt(res.path);   // status line "RTSP/1.0 200 OK" parsed as method/path/protocol
            r.body = res.body;
            return r;
        }

        void raw(String text) throws Exception { out.write(text.getBytes(StandardCharsets.US_ASCII)); out.flush(); }

        private Rtsp.Request readResponse() throws Exception {
            // Responses look like requests to the parser except for the 3-word status line, so read it by hand.
            StringBuilder line = new StringBuilder();
            int ch;
            while ((ch = in.read()) != -1 && ch != '\n') if (ch != '\r') line.append((char) ch);
            if (ch == -1) throw new java.io.EOFException("closed");
            String[] p = line.toString().split(" ", 3);
            String fake = "X " + p[1] + " RTSP/1.0\r\n";
            java.io.SequenceInputStream seq = new java.io.SequenceInputStream(
                    new java.io.ByteArrayInputStream(fake.getBytes(StandardCharsets.US_ASCII)), in);
            return Rtsp.Request.read(seq);
        }

        /** True if the receiver closes this connection within ms (false if it is still open then). */
        boolean closedWithin(int ms) {
            try {
                s.setSoTimeout(ms);
                return in.read() == -1;
            } catch (java.net.SocketTimeoutException e) {
                return false;
            } catch (Exception e) {
                return true;            // reset by peer
            }
        }

        boolean closedByPeer() {
            try { return in.read() == -1; } catch (Exception e) { return true; }
        }

        @Override public void close() throws Exception { s.close(); }
    }

    static final class AirPlayServerPort { static final int PORT = 7000; }

    static void check(boolean ok, String what) {
        if (!ok) { System.out.println("FAILED: " + what); System.exit(1); }
        pass++;
    }
}
