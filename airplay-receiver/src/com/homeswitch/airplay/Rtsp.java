package com.homeswitch.airplay;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * RTSP/HTTP-style messages on the AirPlay control connection. No Android dependencies
 * (tested on the Mac by test/RtspTest.java). Malformed input raises {@link IOException},
 * which ends that connection only.
 */
final class Rtsp {

    private Rtsp() { }

    static final String SOURCE_VERSION = "220.68";
    static final int MAX_LINE = 8192;
    static final int MAX_HEADERS = 64;
    static final int MAX_BODY = 4 * 1024 * 1024;

    /** One request. */
    static final class Request {
        String method, path, protocol;
        final Map<String, String> headers = new LinkedHashMap<>();
        byte[] body = new byte[0];

        String header(String name) { return headers.get(name.toLowerCase(Locale.ROOT)); }

        /** Reads one request; null at a clean end of stream. */
        static Request read(InputStream in) throws IOException {
            String line = readLine(in);
            if (line == null) return null;
            int blanks = 0;
            while (line.isEmpty()) {          // tolerate stray blank lines, but not forever
                if (++blanks > 16) throw new IOException("too many blank lines");
                line = readLine(in);
                if (line == null) return null;
            }
            String[] parts = line.split(" ");
            if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty()) throw new IOException("bad request line: " + clip(line));
            Request r = new Request();
            r.method = parts[0];
            r.path = parts[1];
            r.protocol = parts[2];
            if (!r.protocol.startsWith("RTSP/") && !r.protocol.startsWith("HTTP/")) throw new IOException("bad protocol: " + clip(r.protocol));
            String h;
            int count = 0;
            while ((h = readLine(in)) != null && !h.isEmpty()) {
                if (++count > MAX_HEADERS) throw new IOException("too many headers");
                int c = h.indexOf(':');
                if (c > 0) r.headers.put(h.substring(0, c).trim().toLowerCase(Locale.ROOT), h.substring(c + 1).trim());
            }
            if (h == null) return null;       // stream ended inside the headers
            String cl = r.header("content-length");
            int len;
            try {
                len = cl == null ? 0 : Integer.parseInt(cl);
            } catch (NumberFormatException e) {
                throw new IOException("bad content-length " + clip(cl));
            }
            if (len < 0 || len > MAX_BODY) throw new IOException("bad content-length " + len);
            r.body = new byte[len];
            int got = 0;
            while (got < len) {
                int n = in.read(r.body, got, len - got);
                if (n < 0) return null;
                got += n;
            }
            return r;
        }

        private static String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) != -1) {
                if (c == '\n') break;
                if (c != '\r') b.write(c);
                if (b.size() > MAX_LINE) throw new IOException("header line too long");
            }
            if (c == -1 && b.size() == 0) return null;
            return b.toString("UTF-8");
        }

        private static String clip(String s) { return s == null ? "null" : s.length() > 80 ? s.substring(0, 80) + "…" : s; }
    }

    /** One response, sent with the request's protocol and CSeq. */
    static final class Response {
        private final Request req;
        int code = 200;
        String reason = "OK";
        private final Map<String, String> headers = new LinkedHashMap<>();
        byte[] body = new byte[0];
        /** Close the connection after sending this response. */
        boolean close;

        Response(Request req) { this.req = req; }

        void status(int c, String r) { code = c; reason = r; }

        void header(String k, String v) { headers.put(k, v); }

        String header(String k) { return headers.get(k); }

        void body(String type, byte[] b) { headers.put("Content-Type", type); body = b; }

        byte[] encode() {
            StringBuilder sb = new StringBuilder();
            String proto = req.protocol != null && req.protocol.startsWith("HTTP") ? req.protocol : "RTSP/1.0";
            sb.append(proto).append(' ').append(code).append(' ').append(reason).append("\r\n");
            String cseq = req.header("cseq");
            if (cseq != null && cseq.matches("\\d{1,10}")) sb.append("CSeq: ").append(cseq).append("\r\n");
            sb.append("Server: AirTunes/").append(SOURCE_VERSION).append("\r\n");
            for (Map.Entry<String, String> e : headers.entrySet()) sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            sb.append("Content-Length: ").append(body.length).append("\r\n\r\n");
            byte[] head = sb.toString().getBytes(StandardCharsets.UTF_8);
            byte[] all = new byte[head.length + body.length];
            System.arraycopy(head, 0, all, 0, head.length);
            System.arraycopy(body, 0, all, head.length, body.length);
            return all;
        }

        void send(OutputStream out) throws IOException {
            out.write(encode());
            out.flush();
        }
    }
}
