package com.homeswitch.airplay;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Legacy (non-HomeKit) AirPlay pairing for one control connection: pair-setup and the two
 * pair-verify steps. No Android dependencies, so it is tested on the Mac (test/PairingTest.java).
 *
 * <pre>
 * pair-setup     sender → 32-byte Ed25519 public key;  receiver ← its Ed25519 public key
 * pair-verify 1  sender → 01 00 00 00 | senderX25519[32] | senderEd25519[32]
 *                receiver ← receiverX25519[32] | AES-CTR(sign_receiver(receiverX ‖ senderX))[64]
 * pair-verify 2  sender → 00 00 00 00 | AES-CTR(sign_sender(senderX ‖ receiverX))[64]
 *                (same CTR stream, continued after the receiver's 64 bytes)
 * </pre>
 * AES key/IV = first 16 bytes of SHA-512("Pair-Verify-AES-Key" | "Pair-Verify-AES-IV" ‖ shared secret).
 * This matches the open-source receivers RPiPlay and UxPlay (lib/pairing.c). See docs/TECHNICAL_AUDIT.md §4.
 *
 * Only after step 2 verifies is {@link #verified()} true and {@link #sharedSecret()} available.
 */
final class Pairing {

    enum State { IDLE, VERIFY_STARTED, VERIFIED, FAILED }

    /** Why a message was refused; used for the reply and the log. */
    static final class PairingException extends Exception {
        PairingException(String m) { super(m); }
    }

    static final int KEY = 32, SIG = 64;
    private static final byte[] SALT_KEY = "Pair-Verify-AES-Key".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] SALT_IV = "Pair-Verify-AES-IV".getBytes(StandardCharsets.US_ASCII);

    private final byte[] ourEdSeed, ourEdPublic;
    private final SecureRandom random;

    private State state = State.IDLE;
    private byte[] setupKey;            // sender's Ed25519 key from pair-setup (optional step)
    private byte[] theirEd, theirX, ourX, secret;

    Pairing(byte[] ourEdSeed, byte[] ourEdPublic, SecureRandom random) {
        this.ourEdSeed = ourEdSeed.clone();
        this.ourEdPublic = ourEdPublic.clone();
        this.random = random;
    }

    State state() { return state; }

    boolean verified() { return state == State.VERIFIED; }

    /** The X25519 shared secret, only once pair-verify has succeeded. */
    byte[] sharedSecret() { return verified() ? secret.clone() : null; }

    /** The sender's Ed25519 key that was verified (for logging / future allow-lists). */
    byte[] verifiedSenderKey() { return verified() ? theirEd.clone() : null; }

    /** Null if pair-setup was skipped; otherwise whether its key equals the one verified in pair-verify. */
    Boolean setupKeyMatches() {
        if (setupKey == null || theirEd == null) return null;
        return MessageDigest.isEqual(setupKey, theirEd);
    }

    // ---- pair-setup ---------------------------------------------------------------------

    byte[] pairSetup(byte[] body) throws PairingException {
        if (body == null || body.length != KEY) throw new PairingException("pair-setup: expected 32 bytes, got " + len(body));
        setupKey = body.clone();
        return ourEdPublic.clone();
    }

    // ---- pair-verify --------------------------------------------------------------------

    /** Dispatches on the first byte: 1 = step 1, 0 = step 2. Any failure leaves the session FAILED. */
    byte[] pairVerify(byte[] body) throws PairingException {
        try {
            if (body == null || body.length < 4) throw new PairingException("pair-verify: short message (" + len(body) + " bytes)");
            if (body[0] == 1) return step1(body);
            if (body[0] == 0) return step2(body);
            throw new PairingException("pair-verify: unknown step " + (body[0] & 0xff));
        } catch (PairingException e) {
            fail();
            throw e;
        } catch (GeneralSecurityException e) {
            fail();
            throw new PairingException("pair-verify: crypto failure: " + e.getMessage());
        }
    }

    private byte[] step1(byte[] b) throws PairingException, GeneralSecurityException {
        if (b.length != 4 + KEY + KEY) throw new PairingException("pair-verify 1: expected 68 bytes, got " + b.length);
        // A new step 1 always starts a fresh handshake (senders retry after errors).
        clear();
        theirX = slice(b, 4, KEY);
        theirEd = slice(b, 4 + KEY, KEY);
        byte[] ourPriv = new byte[KEY];
        random.nextBytes(ourPriv);
        ourX = Curve25519.x25519Public(ourPriv);
        secret = Curve25519.x25519(ourPriv, theirX);
        java.util.Arrays.fill(ourPriv, (byte) 0);
        if (allZero(secret)) throw new PairingException("pair-verify 1: sender's X25519 key is a low-order point");

        byte[] sig = Curve25519.edSign(concat(ourX, theirX), ourEdSeed, ourEdPublic);
        byte[] encSig = cipher(Cipher.ENCRYPT_MODE).doFinal(sig);
        state = State.VERIFY_STARTED;
        return concat(ourX, encSig);
    }

    private byte[] step2(byte[] b) throws PairingException, GeneralSecurityException {
        if (state != State.VERIFY_STARTED) throw new PairingException("pair-verify 2: no step 1 in progress (state " + state + ")");
        if (b.length != 4 + SIG) throw new PairingException("pair-verify 2: expected 68 bytes, got " + b.length);
        Cipher ctr = cipher(Cipher.DECRYPT_MODE);
        ctr.update(new byte[SIG]);                       // skip the keystream used for our own signature
        byte[] theirSig = ctr.doFinal(b, 4, SIG);
        if (!Curve25519.edVerify(theirSig, concat(theirX, ourX), theirEd)) {
            throw new PairingException("pair-verify 2: sender signature is invalid");
        }
        state = State.VERIFIED;
        return new byte[0];
    }

    private Cipher cipher(int mode) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
        c.init(mode, new SecretKeySpec(first16(sha512(SALT_KEY, secret)), "AES"),
                new IvParameterSpec(first16(sha512(SALT_IV, secret))));
        return c;
    }

    private void fail() {
        clear();
        state = State.FAILED;
    }

    private void clear() {
        if (secret != null) java.util.Arrays.fill(secret, (byte) 0);
        secret = null;
        theirX = theirEd = ourX = null;
        state = State.IDLE;
    }

    // ---- helpers ------------------------------------------------------------------------

    static byte[] sha512(byte[]... parts) throws GeneralSecurityException {
        MessageDigest md = MessageDigest.getInstance("SHA-512");
        for (byte[] p : parts) md.update(p);
        return md.digest();
    }

    static byte[] first16(byte[] b) {
        byte[] r = new byte[16];
        System.arraycopy(b, 0, r, 0, 16);
        return r;
    }

    private static byte[] slice(byte[] b, int off, int n) {
        byte[] r = new byte[n];
        System.arraycopy(b, off, r, 0, n);
        return r;
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static boolean allZero(byte[] b) {
        int acc = 0;
        for (byte x : b) acc |= x;
        return acc == 0;
    }

    private static String len(byte[] b) { return b == null ? "null" : String.valueOf(b.length); }
}
