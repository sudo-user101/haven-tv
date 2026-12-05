package com.homeswitch.airplay;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.XECPublicKey;
import java.security.spec.NamedParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.security.spec.XECPublicKeySpec;
import java.util.Arrays;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AirPlay legacy pair-verify, receiver side (Pairing.java) against a simulated sender that uses
 * only the JDK's own X25519, Ed25519 and AES — independent of the receiver's crypto code.
 * Runs on the Mac: ./scripts/test.sh
 */
public class PairingTest {

    static int pass;
    static final SecureRandom RND = new SecureRandom();
    static final byte[] ED_X509_PREFIX = HexFormat.of().parseHex("302a300506032b6570032100");

    /** A sender (iPhone/Mac stand-in) built on JDK crypto. */
    static final class Sender {
        final KeyPair ed, x;
        final byte[] edRaw, xRaw;
        Cipher ctr;          // pair-verify stream, kept across the two steps like a real sender
        byte[] secret, receiverX;

        Sender() throws Exception {
            ed = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            x = KeyPairGenerator.getInstance("X25519").generateKeyPair();
            byte[] enc = ed.getPublic().getEncoded();
            edRaw = Arrays.copyOfRange(enc, enc.length - 32, enc.length);
            xRaw = le32(((XECPublicKey) x.getPublic()).getU());
        }

        byte[] step1() { return cat(new byte[]{1, 0, 0, 0}, xRaw, edRaw); }

        /** Processes the receiver's step-1 reply; returns false if the receiver's signature is wrong. */
        boolean readReply(byte[] reply, byte[] receiverEdPublic) throws Exception {
            check(reply.length == 96, "step 1 reply is 96 bytes");
            receiverX = Arrays.copyOfRange(reply, 0, 32);
            KeyAgreement ka = KeyAgreement.getInstance("X25519");
            ka.init(x.getPrivate());
            ka.doPhase(KeyFactory.getInstance("XDH").generatePublic(
                    new XECPublicKeySpec(NamedParameterSpec.X25519, new BigInteger(1, rev(receiverX)))), true);
            secret = ka.generateSecret();
            ctr = Cipher.getInstance("AES/CTR/NoPadding");
            ctr.init(Cipher.DECRYPT_MODE, new SecretKeySpec(kdf("Pair-Verify-AES-Key"), "AES"),
                    new IvParameterSpec(kdf("Pair-Verify-AES-IV")));
            byte[] receiverSig = ctr.update(Arrays.copyOfRange(reply, 32, 96));
            Signature v = Signature.getInstance("Ed25519");
            v.initVerify(edKey(receiverEdPublic));
            v.update(cat(receiverX, xRaw));
            return v.verify(receiverSig);
        }

        /** The correct step 2: sign senderX ‖ receiverX, encrypt with the continued CTR stream. */
        byte[] step2() throws Exception { return step2With(ed, cat(xRaw, receiverX), true); }

        byte[] step2With(KeyPair signer, byte[] message, boolean continueStream) throws Exception {
            Signature s = Signature.getInstance("Ed25519");
            s.initSign(signer.getPrivate());
            s.update(message);
            byte[] sig = s.sign();
            Cipher c = ctr;
            if (!continueStream) {
                c = Cipher.getInstance("AES/CTR/NoPadding");
                c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(kdf("Pair-Verify-AES-Key"), "AES"),
                        new IvParameterSpec(kdf("Pair-Verify-AES-IV")));
            }
            return cat(new byte[]{0, 0, 0, 0}, c.update(sig));
        }

        byte[] kdf(String salt) throws Exception {
            MessageDigest md = MessageDigest.getInstance("SHA-512");
            md.update(salt.getBytes("US-ASCII"));
            md.update(secret);
            return Arrays.copyOf(md.digest(), 16);
        }
    }

    public static void main(String[] a) throws Exception {
        byte[] seed = new byte[32];
        RND.nextBytes(seed);
        byte[] pub = Curve25519.edPublic(seed);

        // 1. A correct handshake succeeds, both sides agree on the secret, and the receiver's signature is valid.
        for (int i = 0; i < 20; i++) {
            Pairing p = new Pairing(seed, pub, RND);
            Sender s = new Sender();
            check(Arrays.equals(p.pairSetup(s.edRaw), pub), "pair-setup returns the receiver key");
            byte[] reply = p.pairVerify(s.step1());
            check(p.state() == Pairing.State.VERIFY_STARTED && !p.verified() && p.sharedSecret() == null,
                    "after step 1: started, not verified, no secret");
            check(s.readReply(reply, pub), "sender accepts the receiver's signature (JDK Ed25519)");
            check(p.pairVerify(s.step2()).length == 0, "step 2 reply is empty");
            check(p.verified(), "verified after a correct step 2");
            check(Arrays.equals(p.sharedSecret(), s.secret), "both sides derive the same secret");
            check(Arrays.equals(p.verifiedSenderKey(), s.edRaw), "verified key is the sender's");
            check(Boolean.TRUE.equals(p.setupKeyMatches()), "pair-setup key matches");
            pass += 8;
        }

        // 2. pair-setup skipped (key from mDNS): still works, match is unknown.
        {
            Pairing p = new Pairing(seed, pub, RND);
            Sender s = new Sender();
            s.readReply(p.pairVerify(s.step1()), pub);
            p.pairVerify(s.step2());
            check(p.verified() && p.setupKeyMatches() == null, "works without pair-setup");
            pass++;
        }
        // pair-setup with a different key than pair-verify: verification still decides; mismatch reported.
        {
            Pairing p = new Pairing(seed, pub, RND);
            Sender s = new Sender(), other = new Sender();
            p.pairSetup(other.edRaw);
            s.readReply(p.pairVerify(s.step1()), pub);
            p.pairVerify(s.step2());
            check(p.verified() && Boolean.FALSE.equals(p.setupKeyMatches()), "pair-setup key mismatch is reported");
            pass++;
        }

        // 3. Signature made by a different key than the one announced in step 1 → rejected.
        rejectStep2("signed by another key", new Step2() {
            public byte[] make(Sender s) throws Exception { return s.step2With(new Sender().ed, cat(s.xRaw, s.receiverX), true); }
        });
        // 4. Signature over the wrong message order (receiverX ‖ senderX) → rejected.
        rejectStep2("wrong message order", new Step2() {
            public byte[] make(Sender s) throws Exception { return s.step2With(s.ed, cat(s.receiverX, s.xRaw), true); }
        });
        // 5. Encrypted with a fresh CTR stream instead of the continued one → rejected.
        rejectStep2("fresh CTR stream", new Step2() {
            public byte[] make(Sender s) throws Exception { return s.step2With(s.ed, cat(s.xRaw, s.receiverX), false); }
        });
        // 6. Any single bit flipped in the encrypted signature → rejected.
        for (int bit = 0; bit < 64 * 8; bit += 37) {
            final int b = bit;
            rejectStep2("bit " + b + " flipped", new Step2() {
                public byte[] make(Sender s) throws Exception { byte[] m = s.step2(); m[4 + b / 8] ^= (byte) (1 << (b % 8)); return m; }
            });
        }
        // 7. All-zero signature → rejected.
        rejectStep2("all-zero signature", new Step2() { public byte[] make(Sender s) { return new byte[68]; } });

        // 8. Step 2 without step 1, and wrong sizes.
        {
            Pairing p = new Pairing(seed, pub, RND);
            expectRefused(p, cat(new byte[]{0, 0, 0, 0}, new byte[64]), "step 2 before step 1");
            check(p.state() == Pairing.State.FAILED, "failed state after out-of-order step");
            pass++;
            for (int n : new int[]{0, 1, 3, 4, 36, 67, 69, 200}) {
                byte[] m = new byte[n];
                if (n > 0) m[0] = 1;
                expectRefused(new Pairing(seed, pub, RND), m, "step 1 of " + n + " bytes");
            }
            expectRefused(new Pairing(seed, pub, RND), null, "null body");
            byte[] two = new byte[68]; two[0] = 2;
            expectRefused(new Pairing(seed, pub, RND), two, "unknown step 2");
            for (int n : new int[]{4, 67, 69, 132}) {
                Pairing q = new Pairing(seed, pub, RND);
                Sender s = new Sender();
                s.readReply(q.pairVerify(s.step1()), pub);
                expectRefused(q, new byte[n], "step 2 of " + n + " bytes");
            }
        }

        // 9. Low-order X25519 points (all-zero secret) are refused at step 1.
        for (String u : new String[]{"0000000000000000000000000000000000000000000000000000000000000000",
                "0100000000000000000000000000000000000000000000000000000000000000",
                "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800"}) {
            byte[] m = cat(new byte[]{1, 0, 0, 0}, HexFormat.of().parseHex(u), new Sender().edRaw);
            expectRefused(new Pairing(seed, pub, RND), m, "low-order point " + u.substring(0, 8));
        }

        // 10. Replays: a valid step 2 from one session is useless in another, and can't be repeated.
        {
            Pairing p1 = new Pairing(seed, pub, RND), p2 = new Pairing(seed, pub, RND);
            Sender s = new Sender();
            s.readReply(p1.pairVerify(s.step1()), pub);
            byte[] good = s.step2();
            p2.pairVerify(s.step1());                  // same sender keys, new receiver key → new secret
            expectRefused(p2, good, "step 2 replayed into another session");
            p1.pairVerify(good);
            check(p1.verified(), "original session verifies");
            expectRefused(p1, good, "step 2 repeated after success");
            check(!p1.verified() && p1.sharedSecret() == null, "repeat drops the verified state");
            pass += 2;
        }

        // 11. After a failure, a fresh step 1 starts over and can succeed (senders retry).
        {
            Pairing p = new Pairing(seed, pub, RND);
            Sender bad = new Sender();
            p.pairVerify(bad.step1());
            expectRefused(p, new byte[68], "bad step 2");
            Sender s = new Sender();
            s.readReply(p.pairVerify(s.step1()), pub);
            p.pairVerify(s.step2());
            check(p.verified(), "retry after failure succeeds");
            pass++;
        }

        // 12. pair-setup with the wrong size is refused.
        for (int n : new int[]{0, 31, 33, 64}) {
            try { new Pairing(seed, pub, RND).pairSetup(new byte[n]); check(false, "pair-setup " + n + " bytes accepted"); }
            catch (Pairing.PairingException e) { pass++; }
        }

        System.out.println("PairingTest: ALL PASSED (" + pass + " checks)");
    }

    interface Step2 { byte[] make(Sender s) throws Exception; }

    static void rejectStep2(String what, Step2 f) throws Exception {
        byte[] seed = new byte[32];
        RND.nextBytes(seed);
        byte[] pub = Curve25519.edPublic(seed);
        Pairing p = new Pairing(seed, pub, RND);
        Sender s = new Sender();
        check(s.readReply(p.pairVerify(s.step1()), pub), "step 1 ok before: " + what);
        expectRefused(p, f.make(s), what);
        check(!p.verified() && p.sharedSecret() == null && p.state() == Pairing.State.FAILED, "no secret after: " + what);
        pass += 2;
    }

    static void expectRefused(Pairing p, byte[] msg, String what) {
        try {
            p.pairVerify(msg);
            check(false, "accepted but should be refused: " + what);
        } catch (Pairing.PairingException e) {
            pass++;
        } catch (Exception e) {
            check(false, "wrong exception for " + what + ": " + e);
        }
    }

    static PublicKey edKey(byte[] raw) throws Exception {
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(cat(ED_X509_PREFIX, raw)));
    }

    static byte[] le32(BigInteger v) {
        byte[] be = v.toByteArray(), out = new byte[32];
        for (int i = 0; i < 32 && i < be.length; i++) out[i] = be[be.length - 1 - i];
        return out;
    }

    static byte[] rev(byte[] b) {
        byte[] r = b.clone();
        for (int i = 0; i < r.length / 2; i++) { byte t = r[i]; r[i] = r[r.length - 1 - i]; r[r.length - 1 - i] = t; }
        return r;
    }

    static byte[] cat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] r = new byte[n];
        int o = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, r, o, p.length); o += p.length; }
        return r;
    }

    static void check(boolean ok, String what) {
        if (!ok) { System.out.println("FAILED: " + what); System.exit(1); }
    }
}
