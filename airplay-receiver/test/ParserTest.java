package com.homeswitch.airplay;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Malformed and hostile input for the two parsers that see network data before pairing:
 * the binary plist reader (BPlist) and the RTSP request reader (Rtsp). Runs on the Mac.
 */
public class ParserTest {

    static int pass;

    public static void main(String[] a) throws Exception {
        bplist();
        rtsp();
        System.out.println("ParserTest: ALL PASSED (" + pass + " checks)");
    }

    // ---- binary plist ---------------------------------------------------------------------

    static void bplist() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("qualifier", List.of("txtAirPlay"));
        m.put("streams", List.of(Map.of("type", 110L, "streamConnectionID", -38292113927163L)));
        m.put("ekey", new byte[72]);
        m.put("name", "a string that is definitely longer than fifteen characters");
        m.put("rate", 0.5);
        byte[] good = BPlist.write(m);
        check(BPlist.parse(good) instanceof Map, "valid plist parses");
        pass++;

        // Fuzz: random byte changes, truncations and extensions must either parse or throw
        // IllegalArgumentException — never another exception, an Error or a hang.
        Random r = new Random(7);
        long t0 = System.nanoTime();
        for (int i = 0; i < 50_000; i++) {
            byte[] f = good.clone();
            int edits = 1 + r.nextInt(6);
            for (int e = 0; e < edits; e++) f[8 + r.nextInt(f.length - 8)] = (byte) r.nextInt(256);
            if (r.nextInt(10) == 0) f = java.util.Arrays.copyOf(f, 40 + r.nextInt(f.length - 40));
            mustBeSafe(f, "fuzz #" + i);
        }
        check((System.nanoTime() - t0) / 1_000_000 < 20_000, "fuzzing finished quickly");
        pass += 50_001;

        // Fan-out bomb: object k is an array of 14 references to object k+1, 12 levels deep (14^12 visits).
        {
            int levels = 12;
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.writeBytes("bplist00".getBytes(StandardCharsets.US_ASCII));
            int[] offs = new int[levels + 1];
            for (int k = 0; k < levels; k++) {
                offs[k] = o.size();
                o.write(0xA0 | 14);
                for (int j = 0; j < 14; j++) o.write(k + 1);
            }
            offs[levels] = o.size();
            o.write(0x09);                                 // true
            int table = o.size();
            for (int off : offs) o.write(off);             // 1-byte offsets
            byte[] tr = new byte[32];
            tr[6] = 1; tr[7] = 1; tr[15] = (byte) (levels + 1); tr[31] = (byte) table;
            o.writeBytes(tr);
            long s = System.nanoTime();
            expectIAE(o.toByteArray(), "fan-out bomb");
            check((System.nanoTime() - s) / 1_000_000 < 2000, "fan-out bomb rejected quickly");
            pass++;
        }

        // Data object claiming 2^31-1 bytes: rejected without allocating.
        {
            byte[] p = plistWithObject(new byte[]{0x4F, 0x12, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
            expectIAE(p, "huge data length");
        }
        // Array claiming a million entries in a tiny buffer.
        expectIAE(plistWithObject(new byte[]{(byte) 0xAF, 0x12, 0x00, 0x0F, 0x42, 0x40}), "huge array length");
        // String running past the end.
        expectIAE(plistWithObject(new byte[]{0x5E, 'a', 'b'}), "string past end");
        // Integer with an impossible size.
        expectIAE(plistWithObject(new byte[]{0x17, 1, 2, 3}), "int size 2^7");
        // Bad trailer fields.
        byte[] t = good.clone(); t[t.length - 32 + 6] = 0; expectIAE(t, "offset size 0");
        t = good.clone(); t[t.length - 32 + 7] = 9; expectIAE(t, "ref size 9");
        t = good.clone(); t[t.length - 1] = (byte) 0xFF; t[t.length - 2] = (byte) 0xFF; expectIAE(t, "table offset past end");
        t = good.clone(); t[t.length - 32 + 15] = (byte) 0xF0; t[t.length - 32 + 14] = 0x7F; expectIAE(t, "object count too large");
        t = good.clone(); t[t.length - 32 + 23] = (byte) 0xFE; expectIAE(t, "top object out of range");
        expectIAE(new byte[39], "too short");
        expectIAE("bplist01aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa".getBytes(), "wrong magic");
        expectIAE(null, "null");

        // Round trip still exact after hardening.
        Map<?, ?> back = (Map<?, ?>) BPlist.parse(good);
        check(back.get("name").equals(m.get("name")) && ((byte[]) back.get("ekey")).length == 72
                && ((Map<?, ?>) ((List<?>) back.get("streams")).get(0)).get("streamConnectionID").equals(-38292113927163L),
                "round trip intact");
        pass++;
    }

    /** A plist whose only object is the given raw bytes. */
    static byte[] plistWithObject(byte[] obj) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes("bplist00".getBytes(StandardCharsets.US_ASCII));
        o.writeBytes(obj);
        int table = o.size();
        o.write(8);
        byte[] tr = new byte[32];
        tr[6] = 1; tr[7] = 1; tr[15] = 1; tr[31] = (byte) table;
        o.writeBytes(tr);
        return o.toByteArray();
    }

    static void mustBeSafe(byte[] d, String what) {
        try {
            BPlist.parse(d);
        } catch (IllegalArgumentException e) {
            // expected for most mutations
        } catch (Throwable e) {
            check(false, what + ": " + e);
        }
    }

    static void expectIAE(byte[] d, String what) {
        try {
            BPlist.parse(d);
            check(false, "accepted: " + what);
        } catch (IllegalArgumentException e) {
            pass++;
        } catch (Throwable e) {
            check(false, what + ": wrong failure " + e);
        }
    }

    // ---- RTSP -----------------------------------------------------------------------------

    static void rtsp() throws Exception {
        Rtsp.Request r = read("POST /pair-verify RTSP/1.0\r\nCSeq: 3\r\nContent-Length: 4\r\nX-Apple-Thing: a:b\r\n\r\nabcd");
        check(r.method.equals("POST") && r.path.equals("/pair-verify") && r.body.length == 4
                && r.header("CSEQ").equals("3") && r.header("x-apple-thing").equals("a:b"), "valid request");
        pass++;
        // Stray blank lines before a request are fine (seen from some senders between requests).
        check(read("\r\n\r\nGET /info RTSP/1.0\r\n\r\n").path.equals("/info"), "leading blank lines");
        check(read("") == null, "clean end of stream");
        check(read("POST /x RTSP/1.0\r\nContent-Length: 10\r\n\r\nabc") == null, "truncated body = end of stream");
        check(read("POST /x RTSP/1.0\r\nCSeq: 1\r\n") == null, "stream ends inside headers");
        pass += 4;

        expectIOE("POST /x RTSP/1.0\r\nContent-Length: ten\r\n\r\n", "non-numeric content-length");
        expectIOE("POST /x RTSP/1.0\r\nContent-Length: -1\r\n\r\n", "negative content-length");
        expectIOE("POST /x RTSP/1.0\r\nContent-Length: 99999999999\r\n\r\n", "overflowing content-length");
        expectIOE("POST /x RTSP/1.0\r\nContent-Length: " + (Rtsp.MAX_BODY + 1) + "\r\n\r\n", "body too large");
        expectIOE("GARBAGE\r\n\r\n", "one-word request line");
        expectIOE("GET /info SIP/2.0\r\n\r\n", "unknown protocol");
        expectIOE("GET /info RTSP/1.0 extra\r\n\r\n", "four-part request line");
        expectIOE("GET /" + "a".repeat(Rtsp.MAX_LINE + 10) + " RTSP/1.0\r\n\r\n", "line too long");
        StringBuilder many = new StringBuilder("GET /info RTSP/1.0\r\n");
        for (int i = 0; i <= Rtsp.MAX_HEADERS; i++) many.append("X-").append(i).append(": y\r\n");
        expectIOE(many.append("\r\n").toString(), "too many headers");
        expectIOE("\r\n".repeat(40) + "GET /info RTSP/1.0\r\n\r\n", "endless blank lines");

        // Responses: CSeq echoed only when numeric; HTTP requests get HTTP replies.
        Rtsp.Response res = new Rtsp.Response(read("GET /info RTSP/1.0\r\nCSeq: 12\r\n\r\n"));
        res.body("application/octet-stream", new byte[]{1, 2, 3});
        String enc = new String(res.encode(), StandardCharsets.ISO_8859_1);
        check(enc.startsWith("RTSP/1.0 200 OK\r\nCSeq: 12\r\n") && enc.contains("Content-Length: 3\r\n\r\n"), "RTSP response");
        Rtsp.Response bad = new Rtsp.Response(read("GET /info HTTP/1.1\r\nCSeq: 1; evil\r\n\r\n"));
        bad.status(470, "Connection Authorization Required");
        String e2 = new String(bad.encode(), StandardCharsets.ISO_8859_1);
        check(e2.startsWith("HTTP/1.1 470 ") && !e2.contains("evil"), "HTTP reply, odd CSeq not echoed");
        pass += 2;
    }

    static Rtsp.Request read(String s) throws IOException {
        return Rtsp.Request.read(new ByteArrayInputStream(s.getBytes(StandardCharsets.ISO_8859_1)));
    }

    static void expectIOE(String s, String what) {
        try {
            read(s);
            check(false, "accepted: " + what);
        } catch (IOException e) {
            pass++;
        } catch (Throwable e) {
            check(false, what + ": wrong failure " + e);
        }
    }

    static void check(boolean ok, String what) {
        if (!ok) { System.out.println("FAILED: " + what); System.exit(1); }
    }
}
