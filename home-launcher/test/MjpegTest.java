package com.homeswitch.launcher;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class MjpegTest {
    public static void main(String[] args) throws IOException {
        final byte[] first = {(byte) 0xff, (byte) 0xd8, 10, 13, 10, '-', (byte) 0xff, (byte) 0xd9};
        final byte[] second = {(byte) 0xff, (byte) 0xd8, 42, (byte) 0xff, (byte) 0xd9};
        ByteArrayOutputStream sample = new ByteArrayOutputStream();
        sample.write("--camera\r\nContent-Type: image/jpeg\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        sample.write(first);
        sample.write("\r\n--camera\r\nContent-Type: image/jpeg\r\nContent-Length: 5\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        sample.write(second);
        sample.write("\r\n--camera--\r\n".getBytes(StandardCharsets.US_ASCII));
        final List<byte[]> frames = new ArrayList<>();
        ByteArrayInputStream input = new ByteArrayInputStream(sample.toByteArray()) {
            @Override public synchronized int read(byte[] bytes, int offset, int length) {
                return super.read(bytes, offset, Math.min(2, length));
            }
        };
        new Mjpeg(input, Mjpeg.boundary("multipart/x-mixed-replace; boundary=\"camera\"")).read(new Mjpeg.Frame() {
            @Override public boolean read(byte[] bytes, int length) {
                frames.add(Arrays.copyOf(bytes, length));
                return true;
            }
        });
        if (frames.size() != 2 || !Arrays.equals(first, frames.get(0)) || !Arrays.equals(second, frames.get(1)))
            throw new AssertionError("Camera frame boundaries");
        System.out.println("MJPEG multipart parser passed.");
    }
}
