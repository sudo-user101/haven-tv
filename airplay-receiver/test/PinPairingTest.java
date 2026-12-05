package com.homeswitch.airplay;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * "Require Code" pairing (PinPairing.java): the GCM helper against the JDK's own AES-GCM, and the SRP-6a exchange
 * against a sender written here with JDK BigInteger/MessageDigest/Cipher. Runs on the Mac: ./scripts/test.sh
 */
public class PinPairingTest {

    static int pass;
    static final SecureRandom RND = new SecureRandom();

    public static void main(String[] a) throws Exception {
        gcm();
        srp();
        System.out.println("PinPairingTest: ALL PASSED (" + pass + " checks)");
    }

    // ---- GCM -------------------------------------------------------------------------------------------

    static void gcm() throws Exception {
        for (int i = 0; i < 300; i++) {
            byte[] key = new byte[16], iv = new byte[i % 3 == 0 ? 12 : 16];
            RND.nextBytes(key); RND.nextBytes(iv);
            byte[] plain = new byte[new int[]{0, 1, 15, 16, 17, 32, 33, 100}[i % 8]];
            RND.nextBytes(plain);
            Cipher j = Cipher.getInstance("AES/GCM/NoPadding");
            j.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            byte[] jdk = j.doFinal(plain);                                   // ciphertext ‖ tag
            byte[][] ours = PinPairing.Gcm.encrypt(key, iv, plain);
            check(Arrays.equals(PinPairing.concat(ours[0], ours[1]), jdk), "GCM matches the JDK (iv " + iv.length + ", " + plain.length + " B)");
            check(Arrays.equals(PinPairing.Gcm.decrypt(key, iv, ours[0], ours[1]), plain), "GCM round trip");
            if (plain.length > 0) {
                byte[] bad = ours[0].clone(); bad[0] ^= 1;
                check(PinPairing.Gcm.decrypt(key, iv, bad, ours[1]) == null, "GCM rejects a changed ciphertext");
            }
            byte[] badTag = ours[1].clone(); badTag[15] ^= 1;
            check(PinPairing.Gcm.decrypt(key, iv, ours[0], badTag) == null, "GCM rejects a changed tag");
        }
    }

    // ---- SRP + key exchange ----------------------------------------------------------------------------

    /** The sender's half, written from the protocol description with JDK classes only. */
    static final class Sender {
        final String user = "AA:BB:CC:DD:EE:FF";
        final byte[] edKey = new byte[32];
        BigInteger a, A;
        byte[] K, M1;
        Sender() { RND.nextBytes(edKey); byte[] ab = new byte[32]; RND.nextBytes(ab); a = new BigInteger(1, ab); A = PinPairing.G.modPow(a, PinPairing.N); }

        /** Computes M1 for the receiver's salt and B, using the code the user typed. */
        byte[] proof(byte[] salt, byte[] Bb, String code) {
            BigInteger N = PinPairing.N, g = PinPairing.G, B = new BigInteger(1, Bb);
            BigInteger k = new BigInteger(1, h("SHA-1", pad(N), pad(g)));
            BigInteger u = new BigInteger(1, h("SHA-1", pad(A), pad(B)));
            BigInteger x = new BigInteger(1, h("SHA-1", salt, h("SHA-1", (user + ":" + code).getBytes(StandardCharsets.UTF_8))));
            BigInteger S = B.subtract(k.multiply(g.modPow(x, N))).mod(N).modPow(a.add(u.multiply(x)), N);
            byte[] s = bytes(S);
            K = cat(h("SHA-1", s, new byte[]{0, 0, 0, 0}), h("SHA-1", s, new byte[]{0, 0, 0, 1}));
            byte[] hN = h("SHA-1", bytes(N)), hg = h("SHA-1", bytes(g)), x2 = new byte[20];
            for (int i = 0; i < 20; i++) x2[i] = (byte) (hN[i] ^ hg[i]);
            M1 = h("SHA-1", x2, h("SHA-1", user.getBytes(StandardCharsets.UTF_8)), bytes(new BigInteger(1, salt)), bytes(A), bytes(B), K);
            return M1;
        }

        boolean serverProofOk(byte[] m2) { return Arrays.equals(m2, h("SHA-1", bytes(A), M1, K)); }

        Cipher gcm(int mode, int ivBump, byte[] tagForDecrypt) throws Exception {
            byte[] key = Arrays.copyOf(h("SHA-512", "Pair-Setup-AES-Key".getBytes(), K), 16);
            byte[] iv = Arrays.copyOf(h("SHA-512", "Pair-Setup-AES-IV".getBytes(), K), 16);
            iv[15] += ivBump;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            return c;
        }

        byte[][] encryptedKey() throws Exception {
            byte[] out = gcm(Cipher.ENCRYPT_MODE, 1, null).doFinal(edKey);
            return new byte[][]{Arrays.copyOf(out, 32), Arrays.copyOfRange(out, 32, 48)};
        }

        byte[] decryptReceiverKey(byte[] epk, byte[] tag) throws Exception {
            return gcm(Cipher.DECRYPT_MODE, 2, null).doFinal(cat(epk, tag));
        }
    }

    static void srp() throws Exception {
        byte[] tvKey = new byte[32];
        RND.nextBytes(tvKey);

        // 1. Correct code: both proofs check out, keys are exchanged both ways.
        for (int i = 0; i < 10; i++) {
            String code = PinPairing.newCode(RND);
            check(code.matches("\\d{4}"), "code is 4 digits");
            PinPairing p = new PinPairing(code, tvKey, RND);
            Sender s = new Sender();
            byte[][] sb = p.start("pin", s.user);
            check(sb[0].length == 16 && sb[1].length <= 256, "salt and B sizes");
            byte[] m2 = p.verify(PinPairing.strip(s.A), s.proof(sb[0], sb[1], code));
            check(s.serverProofOk(m2), "sender accepts the TV's proof");
            byte[][] ek = s.encryptedKey();
            byte[][] reply = p.exchangeKeys(ek[0], ek[1]);
            check(p.done() && Arrays.equals(p.senderKey(), s.edKey), "TV learns the sender's key");
            check(Arrays.equals(s.decryptReceiverKey(reply[0], reply[1]), tvKey), "sender learns the TV's key");
        }

        // 2. Wrong code → refused at step 2, and that pairing is over (one attempt per code).
        {
            PinPairing p = new PinPairing("1234", tvKey, RND);
            Sender s = new Sender();
            byte[][] sb = p.start("pin", s.user);
            refused(() -> p.verify(PinPairing.strip(s.A), s.proof(sb[0], sb[1], "1235")), "wrong code");
            refused(() -> p.verify(PinPairing.strip(s.A), s.proof(sb[0], sb[1], "1234")), "right code after a wrong one (needs a new code)");
            check(!p.done() && p.senderKey() == null, "no key after failure");
        }

        // 3. Malformed / hostile values.
        {
            PinPairing p = new PinPairing("0000", tvKey, RND);
            refused(() -> p.start("password", "x"), "method other than pin");
        }
        for (BigInteger badA : new BigInteger[]{BigInteger.ZERO, PinPairing.N, PinPairing.N.shiftLeft(1)}) {
            PinPairing p = new PinPairing("0000", tvKey, RND);
            p.start("pin", "u");
            refused(() -> p.verify(PinPairing.strip(badA), new byte[20]), "A = " + (badA.signum() == 0 ? "0" : "multiple of N"));
        }
        {
            PinPairing p = new PinPairing("0000", tvKey, RND);
            p.start("pin", "u");
            refused(() -> p.verify(new byte[]{1}, new byte[19]), "short proof");
        }
        // 4. Out of order.
        {
            PinPairing p = new PinPairing("0000", tvKey, RND);
            refused(() -> p.verify(new byte[]{5}, new byte[20]), "step 2 before step 1");
            PinPairing q = new PinPairing("0000", tvKey, RND);
            refused(() -> q.exchangeKeys(new byte[32], new byte[16]), "step 3 before step 2");
            PinPairing r = new PinPairing("0000", tvKey, RND);
            Sender s = new Sender();
            r.start("pin", s.user);
            refused(() -> r.start("pin", s.user), "step 1 twice");
        }
        // 5. Step 3 with a tampered key or tag → refused, no key stored.
        for (int which = 0; which < 2; which++) {
            String code = "4321";
            PinPairing p = new PinPairing(code, tvKey, RND);
            Sender s = new Sender();
            byte[][] sb = p.start("pin", s.user);
            p.verify(PinPairing.strip(s.A), s.proof(sb[0], sb[1], code));
            byte[][] ek = s.encryptedKey();
            ek[which][3] ^= 1;
            refused(() -> p.exchangeKeys(ek[0], ek[1]), "tampered step 3 (" + (which == 0 ? "key" : "tag") + ")");
            check(p.senderKey() == null, "no key stored after tampering");
        }
    }

    interface Call { Object run() throws Exception; }

    static void refused(Call c, String what) {
        try { c.run(); check(false, "accepted: " + what); }
        catch (PinPairing.PinException e) { pass++; }
        catch (Exception e) { check(false, what + ": wrong failure " + e); }
    }

    static byte[] h(String alg, byte[]... parts) {
        try { MessageDigest md = MessageDigest.getInstance(alg); for (byte[] p : parts) md.update(p); return md.digest(); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    static byte[] bytes(BigInteger x) {
        byte[] r = x.toByteArray();
        return r.length > 1 && r[0] == 0 ? Arrays.copyOfRange(r, 1, r.length) : r;
    }

    static byte[] pad(BigInteger x) {
        byte[] s = bytes(x), r = new byte[256];
        System.arraycopy(s, 0, r, 256 - s.length, s.length);
        return r;
    }

    static byte[] cat(byte[]... parts) {
        int n = 0; for (byte[] p : parts) n += p.length;
        byte[] r = new byte[n]; int o = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, r, o, p.length); o += p.length; }
        return r;
    }

    static void check(boolean ok, String what) {
        if (!ok) { System.out.println("FAILED: " + what); System.exit(1); }
        pass++;
    }
}
