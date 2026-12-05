package com.homeswitch.airplay;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Apple binary property list ("bplist00") reader and writer.
 * Values: Map<String,Object>, List<Object>, String, Long, Double, Boolean, byte[].
 */
final class BPlist {

    private BPlist() { }

    // ---- reading ---------------------------------------------------------------------

    /** Upper bound on objects decoded per plist (shared references count each time they are visited). */
    static final int MAX_DECODED = 10_000;

    /**
     * Parses untrusted input. Every offset and length is checked against the buffer, and the total
     * work is capped, so malformed or hostile data raises IllegalArgumentException instead of
     * reading out of bounds, allocating huge arrays or looping exponentially.
     */
    static Object parse(byte[] d) {
        if (d == null || d.length < 40 || !new String(d, 0, 8, StandardCharsets.US_ASCII).equals("bplist00")) {
            throw new IllegalArgumentException("not a binary plist");
        }
        int t = d.length - 32;
        int offsetSize = d[t + 6] & 0xff;
        int refSize = d[t + 7] & 0xff;
        long numObjects = readUInt(d, t + 8, 8);
        long top = readUInt(d, t + 16, 8);
        long tableOffset = readUInt(d, t + 24, 8);
        if (offsetSize < 1 || offsetSize > 8 || refSize < 1 || refSize > 8) throw new IllegalArgumentException("bad plist sizes");
        if (numObjects < 1 || numObjects > t || top < 0 || top >= numObjects) throw new IllegalArgumentException("bad plist object count");
        if (tableOffset < 8 || tableOffset + numObjects * offsetSize > t) throw new IllegalArgumentException("bad plist offset table");
        return new Reader(d, t, offsetSize, refSize, (int) numObjects, (int) tableOffset).read((int) top, 0);
    }

    private static long readUInt(byte[] d, int off, int n) {
        long v = 0;
        for (int i = 0; i < n; i++) v = (v << 8) | (d[off + i] & 0xff);
        return v;
    }

    private static final class Reader {
        final byte[] d;
        final int end;              // start of the trailer: object data and table lie before it
        final int offsetSize, refSize, numObjects, tableOffset;
        int decoded;

        Reader(byte[] d, int end, int offsetSize, int refSize, int numObjects, int tableOffset) {
            this.d = d; this.end = end; this.offsetSize = offsetSize; this.refSize = refSize;
            this.numObjects = numObjects; this.tableOffset = tableOffset;
        }

        /** Throws unless [off, off+n) lies inside the object area. */
        void need(long off, long n) {
            if (off < 8 || n < 0 || off + n > end) throw new IllegalArgumentException("plist data out of range");
        }

        long uint(long off, int n) {
            need(off, n);
            return readUInt(d, (int) off, n);
        }

        int ref(long off) {
            long r = uint(off, refSize);
            if (r < 0 || r >= numObjects) throw new IllegalArgumentException("bad plist ref");
            return (int) r;
        }

        Object read(int index, int depth) {
            if (index < 0 || index >= numObjects || depth > 32) throw new IllegalArgumentException("bad plist ref");
            if (++decoded > MAX_DECODED) throw new IllegalArgumentException("plist too complex");
            long offL = readUInt(d, tableOffset + index * offsetSize, offsetSize);
            need(offL, 1);
            int off = (int) offL;
            int marker = d[off] & 0xff;
            int type = marker >> 4, info = marker & 0xf;
            switch (type) {
                case 0x0:
                    if (info == 0x8) return Boolean.FALSE;
                    if (info == 0x9) return Boolean.TRUE;
                    return null;
                case 0x1: {
                    if (info > 4) throw new IllegalArgumentException("bad plist int");
                    int n = 1 << info;
                    if (n == 16) return uint(off + 9, 8); // 128-bit: low 64 bits
                    return uint(off + 1, n);          // 8-byte values are already signed two's complement
                }
                case 0x2:
                    if (info == 2) return (double) Float.intBitsToFloat((int) uint(off + 1, 4));
                    if (info == 3) return Double.longBitsToDouble(uint(off + 1, 8));
                    throw new IllegalArgumentException("bad plist real");
                case 0x3:
                    return Double.longBitsToDouble(uint(off + 1, 8));
                case 0x4: {
                    int[] lp = length(off, info, 1);
                    byte[] out = new byte[lp[0]];
                    System.arraycopy(d, lp[1], out, 0, lp[0]);
                    return out;
                }
                case 0x5: {
                    int[] lp = length(off, info, 1);
                    return new String(d, lp[1], lp[0], StandardCharsets.US_ASCII);
                }
                case 0x6: {
                    int[] lp = length(off, info, 2);
                    return new String(d, lp[1], lp[0] * 2, StandardCharsets.UTF_16BE);
                }
                case 0x8:
                    return uint(off + 1, info + 1);
                case 0xA: {
                    int[] lp = length(off, info, refSize);
                    List<Object> list = new ArrayList<>();
                    for (int i = 0; i < lp[0]; i++) list.add(read(ref(lp[1] + (long) i * refSize), depth + 1));
                    return list;
                }
                case 0xD: {
                    int[] lp = length(off, info, 2L * refSize);
                    Map<String, Object> map = new LinkedHashMap<>();
                    int n = lp[0];
                    for (int i = 0; i < n; i++) {
                        Object k = read(ref(lp[1] + (long) i * refSize), depth + 1);
                        Object v = read(ref(lp[1] + (long) (n + i) * refSize), depth + 1);
                        map.put(String.valueOf(k), v);
                    }
                    return map;
                }
                default:
                    throw new IllegalArgumentException("unsupported plist type " + type);
            }
        }

        /** Returns {count, startOfContent}, checking that count * unit bytes fit in the buffer. */
        int[] length(int off, int info, long unit) {
            long count, start;
            if (info != 0xf) {
                count = info;
                start = off + 1;
            } else {
                need(off + 1, 1);
                int m = d[off + 1] & 0xff;
                if ((m >> 4) != 0x1 || (m & 0xf) > 3) throw new IllegalArgumentException("bad plist length");
                int n = 1 << (m & 0xf);
                count = uint(off + 2, n);
                start = off + 2 + n;
            }
            if (count < 0 || count > Integer.MAX_VALUE / 2) throw new IllegalArgumentException("bad plist length");
            need(start, count * unit);
            return new int[]{(int) count, (int) start};
        }
    }

    // ---- writing ---------------------------------------------------------------------

    static byte[] write(Object root) {
        List<Object> objects = new ArrayList<>();
        flatten(root, objects);
        int n = objects.size();
        int refSize = n < 256 ? 1 : 2;

        // Second pass: assign the same indices in the same order while encoding.
        int[] counter = {0};
        List<byte[]> encoded = new ArrayList<>();
        for (int i = 0; i < n; i++) encoded.add(null);
        encode(root, encoded, counter, refSize);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("bplist00".getBytes(StandardCharsets.US_ASCII), 0, 8);
        long[] offsets = new long[n];
        for (int i = 0; i < n; i++) {
            offsets[i] = out.size();
            byte[] b = encoded.get(i);
            out.write(b, 0, b.length);
        }
        long tableOffset = out.size();
        int offsetSize = tableOffset < 0x100 ? 1 : tableOffset < 0x10000 ? 2 : 4;
        for (long o : offsets) writeUInt(out, o, offsetSize);
        byte[] trailer = new byte[32];
        trailer[6] = (byte) offsetSize;
        trailer[7] = (byte) refSize;
        putLong(trailer, 8, n);
        putLong(trailer, 16, 0);
        putLong(trailer, 24, tableOffset);
        out.write(trailer, 0, 32);
        return out.toByteArray();
    }

    private static void flatten(Object o, List<Object> objects) {
        objects.add(o);
        if (o instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) o;
            for (Object k : m.keySet()) flatten(String.valueOf(k), objects);
            for (Object v : m.values()) flatten(v, objects);
        } else if (o instanceof List) {
            for (Object v : (List<?>) o) flatten(v, objects);
        }
    }

    private static int encode(Object o, List<byte[]> encoded, int[] counter, int refSize) {
        int index = counter[0]++;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        if (o instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) o;
            int[] keyRefs = new int[m.size()], valRefs = new int[m.size()];
            int i = 0;
            for (Object k : m.keySet()) keyRefs[i++] = encode(String.valueOf(k), encoded, counter, refSize);
            i = 0;
            for (Object v : m.values()) valRefs[i++] = encode(v, encoded, counter, refSize);
            marker(b, 0xD, m.size());
            for (int r : keyRefs) writeUInt(b, r, refSize);
            for (int r : valRefs) writeUInt(b, r, refSize);
        } else if (o instanceof List) {
            List<?> l = (List<?>) o;
            int[] refs = new int[l.size()];
            for (int i = 0; i < l.size(); i++) refs[i] = encode(l.get(i), encoded, counter, refSize);
            marker(b, 0xA, l.size());
            for (int r : refs) writeUInt(b, r, refSize);
        } else if (o instanceof Boolean) {
            b.write((Boolean) o ? 0x09 : 0x08);
        } else if (o instanceof Integer || o instanceof Long || o instanceof Short) {
            writeInt(b, ((Number) o).longValue());
        } else if (o instanceof Double || o instanceof Float) {
            b.write(0x23);
            byte[] x = new byte[8];
            putLong(x, 0, Double.doubleToLongBits(((Number) o).doubleValue()));
            b.write(x, 0, 8);
        } else if (o instanceof byte[]) {
            byte[] data = (byte[]) o;
            marker(b, 0x4, data.length);
            b.write(data, 0, data.length);
        } else {
            String s = String.valueOf(o);
            boolean ascii = true;
            for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 0x7f) { ascii = false; break; }
            if (ascii) {
                marker(b, 0x5, s.length());
                byte[] x = s.getBytes(StandardCharsets.US_ASCII);
                b.write(x, 0, x.length);
            } else {
                marker(b, 0x6, s.length());
                byte[] x = s.getBytes(StandardCharsets.UTF_16BE);
                b.write(x, 0, x.length);
            }
        }
        encoded.set(index, b.toByteArray());
        return index;
    }

    private static void marker(ByteArrayOutputStream b, int type, int len) {
        if (len < 15) {
            b.write((type << 4) | len);
        } else {
            b.write((type << 4) | 0xf);
            writeInt(b, len);
        }
    }

    private static void writeInt(ByteArrayOutputStream b, long v) {
        if (v >= 0 && v < 0x100) { b.write(0x10); writeUInt(b, v, 1); }
        else if (v >= 0 && v < 0x10000) { b.write(0x11); writeUInt(b, v, 2); }
        else if (v >= 0 && v < 0x100000000L) { b.write(0x12); writeUInt(b, v, 4); }
        else { b.write(0x13); writeUInt(b, v, 8); }
    }

    private static void writeUInt(ByteArrayOutputStream b, long v, int n) {
        for (int i = n - 1; i >= 0; i--) b.write((int) ((v >>> (8 * i)) & 0xff));
    }

    private static void putLong(byte[] x, int off, long v) {
        for (int i = 0; i < 8; i++) x[off + i] = (byte) (v >>> (56 - 8 * i));
    }
}
