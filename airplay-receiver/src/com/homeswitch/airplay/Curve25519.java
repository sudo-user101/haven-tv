package com.homeswitch.airplay;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * X25519 key agreement and Ed25519 signing, written for this app (no Android or JDK
 * provider needed: Android 11 has neither). Field arithmetic follows the public-domain
 * TweetNaCl design: numbers mod 2^255-19 held as 16 limbs of 16 bits in longs.
 * Verified on the Mac against the JDK's own X25519/Ed25519 (see test/CryptoTest.java).
 */
final class Curve25519 {

    private Curve25519() { }

    // ---- field element helpers -------------------------------------------------------

    private static long[] gf(long... init) {
        long[] r = new long[16];
        System.arraycopy(init, 0, r, 0, init.length);
        return r;
    }

    private static final long[] GF0 = gf();
    private static final long[] GF1 = gf(1);
    private static final long[] C121665 = gf(0xDB41, 1);
    private static final long[] D2 = gf(0xf159, 0x26b2, 0x9b94, 0xebd6, 0xb156, 0x8283, 0x149a, 0x00e0,
            0xd130, 0xeef3, 0x80f2, 0x198e, 0xfce7, 0x56df, 0xd9dc, 0x2406);
    private static final long[] X = gf(0xd51a, 0x8f25, 0x2d60, 0xc956, 0xa7b2, 0x9525, 0xc760, 0x692c,
            0xdc5c, 0xfdd6, 0xe231, 0xc0a4, 0x53fe, 0xcd6e, 0x36d3, 0x2169);
    private static final long[] Y = gf(0x6658, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666,
            0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666, 0x6666);

    private static final long[] L = {0xed, 0xd3, 0xf5, 0x5c, 0x1a, 0x63, 0x12, 0x58, 0xd6, 0x9c, 0xf7, 0xa2,
            0xde, 0xf9, 0xde, 0x14, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x10};

    private static void set(long[] r, long[] a) { System.arraycopy(a, 0, r, 0, 16); }

    private static void car(long[] o) {
        for (int i = 0; i < 16; i++) {
            o[i] += (1L << 16);
            long c = o[i] >> 16;
            if (i < 15) o[i + 1] += c - 1;
            else o[0] += 38 * (c - 1);
            o[i] -= c << 16;
        }
    }

    private static void sel(long[] p, long[] q, int b) {
        long c = ~(b - 1L);
        for (int i = 0; i < 16; i++) {
            long t = c & (p[i] ^ q[i]);
            p[i] ^= t;
            q[i] ^= t;
        }
    }

    private static void pack25519(byte[] o, int off, long[] n) {
        long[] m = gf(), t = gf();
        set(t, n);
        car(t); car(t); car(t);
        for (int j = 0; j < 2; j++) {
            m[0] = t[0] - 0xffed;
            for (int i = 1; i < 15; i++) {
                m[i] = t[i] - 0xffff - ((m[i - 1] >> 16) & 1);
                m[i - 1] &= 0xffff;
            }
            m[15] = t[15] - 0x7fff - ((m[14] >> 16) & 1);
            int b = (int) ((m[15] >> 16) & 1);
            m[14] &= 0xffff;
            sel(t, m, 1 - b);
        }
        for (int i = 0; i < 16; i++) {
            o[off + 2 * i] = (byte) (t[i] & 0xff);
            o[off + 2 * i + 1] = (byte) ((t[i] >> 8) & 0xff);
        }
    }

    private static void unpack25519(long[] o, byte[] n) {
        for (int i = 0; i < 16; i++) o[i] = (n[2 * i] & 0xff) + ((long) (n[2 * i + 1] & 0xff) << 8);
        o[15] &= 0x7fff;
    }

    private static int par25519(long[] a) {
        byte[] d = new byte[32];
        pack25519(d, 0, a);
        return d[0] & 1;
    }

    private static void add(long[] o, long[] a, long[] b) { for (int i = 0; i < 16; i++) o[i] = a[i] + b[i]; }

    private static void sub(long[] o, long[] a, long[] b) { for (int i = 0; i < 16; i++) o[i] = a[i] - b[i]; }

    private static void mul(long[] o, long[] a, long[] b) {
        long[] t = new long[31];
        for (int i = 0; i < 16; i++) for (int j = 0; j < 16; j++) t[i + j] += a[i] * b[j];
        for (int i = 0; i < 15; i++) t[i] += 38 * t[i + 16];
        System.arraycopy(t, 0, o, 0, 16);
        car(o); car(o);
    }

    private static void sq(long[] o, long[] a) { mul(o, a, a); }

    private static void inv25519(long[] o, long[] in) {
        long[] c = gf();
        set(c, in);
        for (int a = 253; a >= 0; a--) {
            sq(c, c);
            if (a != 2 && a != 4) mul(c, c, in);
        }
        set(o, c);
    }

    // ---- X25519 ----------------------------------------------------------------------

    /** X25519(scalar, point): both 32 bytes little-endian; returns the 32-byte shared/public value. */
    static byte[] x25519(byte[] scalar, byte[] point) {
        byte[] z = scalar.clone();
        z[31] = (byte) ((z[31] & 127) | 64);
        z[0] &= (byte) 248;
        long[] x = gf();
        unpack25519(x, point);
        long[] a = gf(), b = gf(), c = gf(), d = gf(), e = gf(), f = gf();
        set(b, x);
        a[0] = 1;
        d[0] = 1;
        for (int i = 254; i >= 0; --i) {
            int r = ((z[i >>> 3] & 0xff) >>> (i & 7)) & 1;
            sel(a, b, r); sel(c, d, r);
            add(e, a, c); sub(a, a, c); add(c, b, d); sub(b, b, d);
            sq(d, e); sq(f, a); mul(a, c, a); mul(c, b, e);
            add(e, a, c); sub(a, a, c); sq(b, a); sub(c, d, f);
            mul(a, c, C121665); add(a, a, d); mul(c, c, a); mul(a, d, f);
            mul(d, b, x); sq(b, e);
            sel(a, b, r); sel(c, d, r);
        }
        inv25519(c, c);
        mul(a, a, c);
        byte[] out = new byte[32];
        pack25519(out, 0, a);
        return out;
    }

    static byte[] x25519Public(byte[] scalar) {
        byte[] nine = new byte[32];
        nine[0] = 9;
        return x25519(scalar, nine);
    }

    // ---- Ed25519 ---------------------------------------------------------------------

    private static void edAdd(long[][] p, long[][] q) {
        long[] a = gf(), b = gf(), c = gf(), d = gf(), t = gf(), e = gf(), f = gf(), g = gf(), h = gf();
        sub(a, p[1], p[0]); sub(t, q[1], q[0]); mul(a, a, t);
        add(b, p[0], p[1]); add(t, q[0], q[1]); mul(b, b, t);
        mul(c, p[3], q[3]); mul(c, c, D2);
        mul(d, p[2], q[2]); add(d, d, d);
        sub(e, b, a); sub(f, d, c); add(g, d, c); add(h, b, a);
        mul(p[0], e, f); mul(p[1], h, g); mul(p[2], g, f); mul(p[3], e, h);
    }

    private static void cswap(long[][] p, long[][] q, int b) {
        for (int i = 0; i < 4; i++) sel(p[i], q[i], b);
    }

    private static void edPack(byte[] r, int off, long[][] p) {
        long[] tx = gf(), ty = gf(), zi = gf();
        inv25519(zi, p[2]);
        mul(tx, p[0], zi);
        mul(ty, p[1], zi);
        pack25519(r, off, ty);
        r[off + 31] ^= (byte) (par25519(tx) << 7);
    }

    private static void scalarmult(long[][] p, long[][] q, byte[] s) {
        set(p[0], GF0); set(p[1], GF1); set(p[2], GF1); set(p[3], GF0);
        for (int i = 255; i >= 0; --i) {
            int b = ((s[i >>> 3] & 0xff) >>> (i & 7)) & 1;
            cswap(p, q, b);
            edAdd(q, p);
            edAdd(p, p);
            cswap(p, q, b);
        }
    }

    private static void scalarbase(long[][] p, byte[] s) {
        long[][] q = {gf(), gf(), gf(), gf()};
        set(q[0], X); set(q[1], Y); set(q[2], GF1); mul(q[3], X, Y);
        scalarmult(p, q, s);
    }

    private static void modL(byte[] r, int off, long[] x) {
        long carry;
        int i, j;
        for (i = 63; i >= 32; --i) {
            carry = 0;
            for (j = i - 32; j < i - 12; ++j) {
                x[j] += carry - 16 * x[i] * L[j - (i - 32)];
                carry = (x[j] + 128) >> 8;
                x[j] -= carry << 8;
            }
            x[j] += carry;
            x[i] = 0;
        }
        carry = 0;
        for (j = 0; j < 32; j++) {
            x[j] += carry - (x[31] >> 4) * L[j];
            carry = x[j] >> 8;
            x[j] &= 255;
        }
        for (j = 0; j < 32; j++) x[j] -= carry * L[j];
        for (i = 0; i < 32; i++) {
            x[i + 1] += x[i] >> 8;
            r[off + i] = (byte) (x[i] & 255);
        }
    }

    private static byte[] reduce(byte[] h64) {
        long[] x = new long[64];
        for (int i = 0; i < 64; i++) x[i] = h64[i] & 0xff;
        byte[] r = new byte[32];
        modL(r, 0, x);
        return r;
    }

    private static byte[] sha512(byte[]... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-512");
            for (byte[] p : parts) md.update(p);
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] clampedHash(byte[] seed) {
        byte[] d = sha512(seed);
        d[0] &= (byte) 248;
        d[31] &= 127;
        d[31] |= 64;
        return d;
    }

    /** Ed25519 public key (32 bytes) for a 32-byte private seed. */
    static byte[] edPublic(byte[] seed) {
        byte[] d = clampedHash(seed);
        long[][] p = {gf(), gf(), gf(), gf()};
        scalarbase(p, d);
        byte[] pk = new byte[32];
        edPack(pk, 0, p);
        return pk;
    }

    // ---- Ed25519 verification (TweetNaCl crypto_sign_open, plus RFC 8032's S < L rule) ----

    private static final long[] D = gf(0x78a3, 0x1359, 0x4dca, 0x75eb, 0xd8ab, 0x4141, 0x0a4d, 0x0070,
            0xe898, 0x7779, 0x4079, 0x8cc7, 0xfe73, 0x2b6f, 0x6cee, 0x5203);
    private static final long[] SQRTM1 = gf(0xa0b0, 0x4a0e, 0x1b27, 0xc4ee, 0xe478, 0xad2f, 0x1806, 0x2f43,
            0xd7a7, 0x3dfb, 0x0099, 0x2b4d, 0xdf0b, 0x4fc1, 0x2480, 0x2b83);

    private static void pow2523(long[] o, long[] in) {
        long[] c = gf();
        set(c, in);
        for (int a = 250; a >= 0; a--) {
            sq(c, c);
            if (a != 1) mul(c, c, in);
        }
        set(o, c);
    }

    private static boolean neq25519(long[] a, long[] b) {
        byte[] c = new byte[32], d = new byte[32];
        pack25519(c, 0, a);
        pack25519(d, 0, b);
        return !MessageDigest.isEqual(c, d);
    }

    /** Decodes a public key into -A (negated, as verification needs). False if it is not a curve point. */
    private static boolean unpackNeg(long[][] r, byte[] p) {
        long[] t = gf(), chk = gf(), num = gf(), den = gf(), den2 = gf(), den4 = gf(), den6 = gf();
        set(r[2], GF1);
        unpack25519(r[1], p);
        sq(num, r[1]);
        mul(den, num, D);
        sub(num, num, r[2]);
        add(den, r[2], den);
        sq(den2, den);
        sq(den4, den2);
        mul(den6, den4, den2);
        mul(t, den6, num);
        mul(t, t, den);
        pow2523(t, t);
        mul(t, t, num);
        mul(t, t, den);
        mul(t, t, den);
        mul(r[0], t, den);
        sq(chk, r[0]);
        mul(chk, chk, den);
        if (neq25519(chk, num)) mul(r[0], r[0], SQRTM1);
        sq(chk, r[0]);
        mul(chk, chk, den);
        if (neq25519(chk, num)) return false;
        if (par25519(r[0]) == ((p[31] & 0xff) >> 7)) sub(r[0], GF0, r[0]);
        mul(r[3], r[0], r[1]);
        return true;
    }

    /** True if the 32-byte little-endian scalar is below the group order L (canonical S). */
    private static boolean scalarBelowL(byte[] s, int off) {
        for (int i = 31; i >= 0; i--) {
            int a = s[off + i] & 0xff, b = (int) L[i];
            if (a < b) return true;
            if (a > b) return false;
        }
        return false; // equal to L
    }

    /**
     * Ed25519 signature check: true only if sig (64 bytes) is a valid signature of msg by pk (32 bytes).
     * Rejects wrong lengths, public keys that are not curve points, and non-canonical S (S >= L).
     */
    static boolean edVerify(byte[] sig, byte[] msg, byte[] pk) {
        if (sig == null || msg == null || pk == null || sig.length != 64 || pk.length != 32) return false;
        if (!scalarBelowL(sig, 32)) return false;
        long[][] q = {gf(), gf(), gf(), gf()};
        if (!unpackNeg(q, pk)) return false;
        byte[] rEnc = new byte[32], s = new byte[32];
        System.arraycopy(sig, 0, rEnc, 0, 32);
        System.arraycopy(sig, 32, s, 0, 32);
        byte[] h = reduce(sha512(rEnc, pk, msg));
        long[][] p = {gf(), gf(), gf(), gf()};
        scalarmult(p, q, h);            // p = h * (-A)
        long[][] sb = {gf(), gf(), gf(), gf()};
        scalarbase(sb, s);              // sb = S * B
        edAdd(p, sb);                   // p = S*B - h*A, which must equal R
        byte[] t = new byte[32];
        edPack(t, 0, p);
        return MessageDigest.isEqual(t, rEnc);
    }

    /** Ed25519 signature (64 bytes) of msg with the given seed and its public key. */
    static byte[] edSign(byte[] msg, byte[] seed, byte[] pk) {
        byte[] d = clampedHash(seed);
        byte[] prefix = new byte[32];
        System.arraycopy(d, 32, prefix, 0, 32);
        byte[] r = reduce(sha512(prefix, msg));
        long[][] p = {gf(), gf(), gf(), gf()};
        scalarbase(p, r);
        byte[] sig = new byte[64];
        edPack(sig, 0, p);
        byte[] rEnc = new byte[32];
        System.arraycopy(sig, 0, rEnc, 0, 32);
        byte[] h = reduce(sha512(rEnc, pk, msg));
        long[] x = new long[64];
        for (int i = 0; i < 32; i++) x[i] = r[i] & 0xff;
        for (int i = 0; i < 32; i++) for (int j = 0; j < 32; j++) x[i + j] += (long) (h[i] & 0xff) * (d[j] & 0xff);
        modL(sig, 32, x);
        return sig;
    }
}
