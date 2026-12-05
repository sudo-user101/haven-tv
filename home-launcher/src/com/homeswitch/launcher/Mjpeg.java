package com.homeswitch.launcher;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded multipart reader. The frame bytes are valid only during the callback. */
final class Mjpeg {
    interface Frame { boolean read(byte[] bytes, int length); }

    private static final int MAX_JPEG = 4 * 1024 * 1024;
    private static final Pattern BOUNDARY = Pattern.compile(
            "(?:^|;)\\s*boundary\\s*=\\s*(?:\"([^\"]+)\"|([^;\\s]+))", Pattern.CASE_INSENSITIVE);
    private final InputStream input;
    private final String boundary;
    private byte[] buffer = new byte[64 * 1024];
    private int size;

    Mjpeg(InputStream input, String boundary) {
        this.input = new BufferedInputStream(input);
        this.boundary = boundary;
    }

    static String boundary(String contentType) throws IOException {
        if (contentType != null && contentType.regionMatches(true, 0, "multipart/", 0, 10)) {
            Matcher match = BOUNDARY.matcher(contentType);
            if (match.find()) {
                String value = match.group(1) == null ? match.group(2) : match.group(1);
                if (value.length() <= 72 && value.matches("[ -~]+")) return value;
            }
        }
        throw new IOException("Missing camera multipart boundary");
    }

    void read(Frame frame) throws IOException {
        String marker = "--" + boundary;
        for (int lines = 0; ; lines++) {
            if (lines == 32) throw new IOException("Missing initial camera boundary");
            String line = line();
            if (line.equals(marker)) break;
            // Some cameras include the delimiter prefix in the boundary parameter.
            if (boundary.startsWith("--") && line.equals(boundary)) {
                marker = boundary;
                break;
            }
        }
        byte[] delimiter = ("\r\n" + marker).getBytes(StandardCharsets.US_ASCII);
        while (true) {
            int length = -1;
            for (int headers = 0; ; headers++) {
                String header = line();
                if (header.isEmpty()) break;
                if (headers == 31) throw new IOException("Too many camera part headers");
                if (header.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                    try { length = Integer.parseInt(header.substring(15).trim()); }
                    catch (NumberFormatException invalid) { throw new IOException("Invalid camera frame length"); }
                    if (length < 0 || length > MAX_JPEG) throw new IOException("Invalid camera frame length");
                }
            }
            size = 0;
            if (length >= 0) {
                while (size < length) append(readByte());
                if (jpeg(buffer, size) && !frame.read(buffer, size)) return;
                String next = line();
                if (next.isEmpty()) next = line();
                if (next.equals(marker + "--")) return;
                if (!next.equals(marker)) throw new IOException("Missing camera part boundary");
                continue;
            }
            int matched = 0;
            while (true) {
                int next = readByte();
                if (next == delimiter[matched]) {
                    if (++matched != delimiter.length) continue;
                    String ending = line();
                    if (!ending.isEmpty() && !"--".equals(ending))
                        throw new IOException("Invalid camera boundary ending");
                    if (jpeg(buffer, size) && !frame.read(buffer, size)) return;
                    if ("--".equals(ending)) return;
                    break;
                }
                for (int i = 0; i < matched; i++) append(delimiter[i]);
                matched = 0;
                if (next == delimiter[0]) matched = 1;
                else append(next);
            }
        }
    }

    private String line() throws IOException {
        StringBuilder line = new StringBuilder();
        int next;
        while ((next = readByte()) != '\n') {
            if (line.length() == 2048) throw new IOException("Camera part header is too large");
            line.append((char) next);
        }
        int end = line.length();
        if (end > 0 && line.charAt(end - 1) == '\r') line.setLength(end - 1);
        return line.toString().trim();
    }

    private int readByte() throws IOException {
        int next = input.read();
        if (next == -1) throw new IOException("Camera stream ended");
        return next;
    }

    private void append(int next) throws IOException {
        if (size == MAX_JPEG) throw new IOException("Camera frame is too large");
        if (size == buffer.length) buffer = Arrays.copyOf(buffer, buffer.length * 2);
        buffer[size++] = (byte) next;
    }

    private static boolean jpeg(byte[] bytes, int size) {
        return size >= 4 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8
                && bytes[size - 2] == (byte) 0xff && bytes[size - 1] == (byte) 0xd9;
    }

    static void snapshot(InputStream input, Frame frame) throws IOException {
        Mjpeg image = new Mjpeg(input, "");
        int next;
        while ((next = image.input.read()) != -1) image.append(next);
        if (jpeg(image.buffer, image.size)) frame.read(image.buffer, image.size);
    }
}
