package com.homeswitch.airplay;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * "Require Code" pairing (legacy AirPlay pair-setup-pin): the TV shows a 4-digit code, the sender types it,
 * and both sides prove they know it with SRP-6a; then they swap Ed25519 public keys under AES-GCM, so the
 * sender's key can be remembered as allowed. No Android dependencies (tested by test/PinPairingTest.java).
 *
 * Protocol as implemented by the open-source receiver UxPlay (lib/srp.c, lib/pairing.c, raop_handlers.h):
 * <pre>
 * POST /pair-pin-start                       → TV shows a new code
 * POST /pair-setup-pin {method:"pin", user}   ← {salt, pk = B}
 * POST /pair-setup-pin {pk = A, proof = M1}   ← {proof = M2}          (fails → 470)
 * POST /pair-setup-pin {epk, authTag}         ← {epk, authTag}        (sender's / TV's Ed25519 key, AES-GCM)
 * </pre>
 * SRP: SHA-1, RFC 5054 2048-bit group (g = 2), RFC 5054 padding for k and u, and Apple's variant session key
 * K = SHA1(S ‖ 00000000) ‖ SHA1(S ‖ 00000001) (40 bytes), used in M1 and M2.
 * GCM: key = SHA-512("Pair-Setup-AES-Key" ‖ K)[0..16], IV = SHA-512("Pair-Setup-AES-IV" ‖ K)[0..16] with its last
 * byte +1 to decrypt the sender's key and +2 to encrypt ours; 16-byte IV, no associated data, 16-byte tag.
 *
 * One code allows one attempt: any failure ends this pairing and the caller must show a new code.
 */
final class PinPairing {

    static final class PinException extends Exception {
        PinException(String m) { super(m); }
    }

    private enum Step { CODE_SHOWN, CHALLENGE_SENT, PROVEN, DONE, FAILED }

    static final BigInteger N = new BigInteger(
            "AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050A37329CBB4"
          + "A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50E8083969EDB767B0CF60"
          + "95179A163AB3661A05FBD5FAAAE82918A9962F0B93B855F97993EC975EEAA80D740ADBF4FF"
          + "747359D041D5C33EA71D281E446B14773BCA97B43A23FB801676BD207A436C6481F1D2B907"
          + "8717461A5B9D32E688F87748544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB37861"
          + "60279004E57AE6AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DB"
          + "FBB694B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73", 16);
    static final BigInteger G = BigInteger.valueOf(2);
    static final int N_LEN = 256;

    private final String code;
    private final byte[] ourEdPublic;
    private final SecureRandom random;
    private Step step = Step.CODE_SHOWN;

    private String user;
    private byte[] salt;
    private BigInteger v, b, B;
    private byte[] K;
    private byte[] senderKey;

    /** A fresh 4-digit code, uniformly random. */
    static String newCode(SecureRandom r) { return String.format(java.util.Locale.US, "%04d", r.nextInt(10_000)); }

    PinPairing(String code, byte[] ourEdPublic, SecureRandom random) {
        this.code = code;
        this.ourEdPublic = ourEdPublic.clone();
        this.random = random;
    }

    String code() { return code; }

    boolean done() { return step == Step.DONE; }

    /** The sender's Ed25519 public key, once pairing has completed. */
    byte[] senderKey() { return done() ? senderKey.clone() : null; }

    // ---- step 1: {method, user} → {salt, pk} -----------------------------------------------------------

    /** Returns {salt, B}. */
    byte[][] start(String method, String user) throws PinException {
        try {
            if (step != Step.CODE_SHOWN) throw new PinException("pair-setup-pin 1: unexpected (step " + step + ")");
            if (!"pin".equals(method)) throw new PinException("pair-setup-pin 1: method must be \"pin\", got " + method);
            if (user == null || user.isEmpty() || user.length() > 64) throw new PinException("pair-setup-pin 1: bad user");
            this.user = user;
            salt = new byte[16];
            do { random.nextBytes(salt); } while (salt[0] == 0);       // no leading zero: hashed as a number below
            BigInteger x = new BigInteger(1, sha1(salt, sha1((user + ":" + code).getBytes(StandardCharsets.UTF_8))));
            v = G.modPow(x, N);
            byte[] bb = new byte[32];
            random.nextBytes(bb);
            b = new BigInteger(1, bb);
            BigInteger k = new BigInteger(1, sha1(pad(N), pad(G)));
            B = k.multiply(v).add(G.modPow(b, N)).mod(N);
            step = Step.CHALLENGE_SENT;
            return new byte[][]{salt.clone(), strip(B)};
        } catch (PinException e) {
            step = Step.FAILED;
            throw e;
        }
    }

    // ---- step 2: {pk = A, proof = M1} → {proof = M2} -----------------------------------------------------

    byte[] verify(byte[] aBytes, byte[] m1) throws PinException {
        try {
            if (step != Step.CHALLENGE_SENT) throw new PinException("pair-setup-pin 2: unexpected (step " + step + ")");
            if (aBytes == null || m1 == null || m1.length != 20) throw new PinException("pair-setup-pin 2: bad proof size");
            BigInteger A = new BigInteger(1, aBytes);
            if (A.mod(N).signum() == 0 || strip(A).length > N_LEN) throw new PinException("pair-setup-pin 2: invalid A");
            BigInteger u = new BigInteger(1, sha1(pad(A), pad(B)));
            if (u.signum() == 0) throw new PinException("pair-setup-pin 2: invalid u");
            BigInteger S = A.multiply(v.modPow(u, N)).mod(N).modPow(b, N);
            byte[] s = strip(S);
            K = concat(sha1(s, new byte[]{0, 0, 0, 0}), sha1(s, new byte[]{0, 0, 0, 1}));
            byte[] hN = sha1(strip(N)), hG = sha1(strip(G));
            byte[] hx = new byte[20];
            for (int i = 0; i < 20; i++) hx[i] = (byte) (hN[i] ^ hG[i]);
            byte[] expected = sha1(hx, sha1(user.getBytes(StandardCharsets.UTF_8)), strip(new BigInteger(1, salt)), strip(A), strip(B), K);
            if (!MessageDigest.isEqual(expected, m1)) throw new PinException("pair-setup-pin 2: wrong code");
            step = Step.PROVEN;
            return sha1(strip(A), expected, K);
        } catch (PinException e) {
            fail();
            throw e;
        }
    }

    // ---- step 3: {epk, authTag} → {epk, authTag} --------------------------------------------------------

    /** Returns {encryptedOurKey, tag}; the sender's key is then available from senderKey(). */
    byte[][] exchangeKeys(byte[] epk, byte[] tag) throws PinException {
        try {
            if (step != Step.PROVEN) throw new PinException("pair-setup-pin 3: unexpected (step " + step + ")");
            if (epk == null || tag == null || epk.length != 32 || tag.length != 16) throw new PinException("pair-setup-pin 3: bad sizes");
            byte[] key = Arrays.copyOf(sha512("Pair-Setup-AES-Key".getBytes(StandardCharsets.US_ASCII), K), 16);
            byte[] iv = Arrays.copyOf(sha512("Pair-Setup-AES-IV".getBytes(StandardCharsets.US_ASCII), K), 16);
            iv[15]++;
            byte[] pk = Gcm.decrypt(key, iv, epk, tag);
            if (pk == null) throw new PinException("pair-setup-pin 3: sender key failed authentication");
            senderKey = pk;
            iv[15]++;
            byte[][] out = Gcm.encrypt(key, iv, ourEdPublic);
            step = Step.DONE;
            return out;
        } catch (PinException e) {
            fail();
            throw e;
        } catch (GeneralSecurityException e) {
            fail();
            throw new PinException("pair-setup-pin 3: " + e);
        }
    }

    private void fail() {
        step = Step.FAILED;
        if (K != null) Arrays.fill(K, (byte) 0);
        b = null;
    }

    // ---- helpers ---------------------------------------------------------------------------------------

    /** Big-endian, no leading zero bytes (OpenSSL BN_bn2bin). */
    static byte[] strip(BigInteger x) {
        byte[] r = x.toByteArray();
        int i = 0;
        while (i < r.length - 1 && r[i] == 0) i++;
        return Arrays.copyOfRange(r, i, r.length);
    }

    /** Left-padded with zeros to the length of N (RFC 5054). */
    static byte[] pad(BigInteger x) {
        byte[] s = strip(x), r = new byte[N_LEN];
        System.arraycopy(s, 0, r, N_LEN - s.length, s.length);
        return r;
    }

    static byte[] sha1(byte[]... parts) { return digest("SHA-1", parts); }

    static byte[] sha512(byte[]... parts) { return digest("SHA-512", parts); }

    private static byte[] digest(String alg, byte[]... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance(alg);
            for (byte[] p : parts) md.update(p);
            return md.digest();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    /**
     * AES-128-GCM with any IV length (AirPlay uses 16 bytes; not every Android provider accepts that),
     * no associated data, 128-bit tag. Built on AES/ECB; checked against the JDK's GCM in PinPairingTest.
     */
    static final class Gcm {
        private Gcm() { }

        static byte[][] encrypt(byte[] key, byte[] iv, byte[] plain) throws GeneralSecurityException {
            Cipher aes = aes(key);
            long[] h = toLongs(aes.doFinal(new byte[16]));
            byte[] j0 = j0(h, iv);
            byte[] ct = ctr(aes, j0, plain);
            return new byte[][]{ct, tag(aes, h, j0, ct)};
        }

        /** Null if the tag does not match. */
        static byte[] decrypt(byte[] key, byte[] iv, byte[] ct, byte[] tag) throws GeneralSecurityException {
            Cipher aes = aes(key);
            long[] h = toLongs(aes.doFinal(new byte[16]));
            byte[] j0 = j0(h, iv);
            if (!MessageDigest.isEqual(tag(aes, h, j0, ct), tag)) return null;
            return ctr(aes, j0, ct);
        }

        private static Cipher aes(byte[] key) throws GeneralSecurityException {
            Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
            return c;
        }

        private static byte[] j0(long[] h, byte[] iv) {
            if (iv.length == 12) {
                byte[] j = Arrays.copyOf(iv, 16);
                j[15] = 1;
                return j;
            }
            long[] y = new long[2];
            ghashBlocks(y, h, iv);
            xorBlock(y, 0, (long) iv.length * 8);
            gmul(y, h);
            return toBytes(y);
        }

        private static byte[] ctr(Cipher aes, byte[] j0, byte[] in) throws GeneralSecurityException {
            byte[] counter = j0.clone(), out = new byte[in.length];
            for (int off = 0; off < in.length; off += 16) {
                inc32(counter);
                byte[] ks = aes.doFinal(counter);
                for (int i = 0; i < 16 && off + i < in.length; i++) out[off + i] = (byte) (in[off + i] ^ ks[i]);
            }
            return out;
        }

        private static byte[] tag(Cipher aes, long[] h, byte[] j0, byte[] ct) throws GeneralSecurityException {
            long[] y = new long[2];
            ghashBlocks(y, h, ct);
            xorBlock(y, 0, (long) ct.length * 8);   // len(A) = 0, len(C) in bits
            gmul(y, h);
            byte[] s = toBytes(y), e = aes.doFinal(j0);
            for (int i = 0; i < 16; i++) s[i] ^= e[i];
            return s;
        }

        private static void ghashBlocks(long[] y, long[] h, byte[] data) {
            for (int off = 0; off < data.length; off += 16) {
                byte[] blk = new byte[16];
                System.arraycopy(data, off, blk, 0, Math.min(16, data.length - off));
                long[] x = toLongs(blk);
                y[0] ^= x[0];
                y[1] ^= x[1];
                gmul(y, h);
            }
        }

        private static void xorBlock(long[] y, long hi, long lo) { y[0] ^= hi; y[1] ^= lo; }

        /** y = y · h in GF(2^128) (GCM bit order). */
        private static void gmul(long[] y, long[] h) {
            long zh = 0, zl = 0, vh = h[0], vl = h[1];
            for (int i = 0; i < 128; i++) {
                long bit = i < 64 ? (y[0] >>> (63 - i)) & 1 : (y[1] >>> (127 - i)) & 1;
                if (bit != 0) { zh ^= vh; zl ^= vl; }
                boolean lsb = (vl & 1) != 0;
                vl = (vl >>> 1) | (vh << 63);
                vh >>>= 1;
                if (lsb) vh ^= 0xE100000000000000L;
            }
            y[0] = zh;
            y[1] = zl;
        }

        private static void inc32(byte[] c) {
            for (int i = 15; i >= 12; i--) if (++c[i] != 0) break;
        }

        private static long[] toLongs(byte[] b) {
            long hi = 0, lo = 0;
            for (int i = 0; i < 8; i++) hi = (hi << 8) | (b[i] & 0xff);
            for (int i = 8; i < 16; i++) lo = (lo << 8) | (b[i] & 0xff);
            return new long[]{hi, lo};
        }

        private static byte[] toBytes(long[] y) {
            byte[] b = new byte[16];
            for (int i = 0; i < 8; i++) b[i] = (byte) (y[0] >>> (56 - 8 * i));
            for (int i = 0; i < 8; i++) b[8 + i] = (byte) (y[1] >>> (56 - 8 * i));
            return b;
        }
    }
}
