package com.homeswitch.airplay;

import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.NamedParameterSpec;
import java.security.spec.XECPrivateKeySpec;
import java.security.spec.XECPublicKeySpec;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import javax.crypto.KeyAgreement;

/** Runs on the Mac only: checks our crypto and plist code against the JDK and plutil. */
public class CryptoTest {

    public static void main(String[] a) throws Exception {
        SecureRandom rnd = new SecureRandom();
        HexFormat hex = HexFormat.of();
        int pass = 0;

        // RFC 7748 X25519 test vector
        byte[] k = hex.parseHex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4");
        byte[] u = hex.parseHex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c");
        check(hex.formatHex(Curve25519.x25519(k, u)).equals("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552"), "X25519 RFC 7748 vector");
        pass++;

        // RFC 8032 Ed25519 test 1 (empty message)
        byte[] seed = hex.parseHex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60");
        byte[] pk = Curve25519.edPublic(seed);
        check(hex.formatHex(pk).equals("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"), "Ed25519 RFC 8032 public key");
        byte[] sig = Curve25519.edSign(new byte[0], seed, pk);
        check(hex.formatHex(sig).equals("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"), "Ed25519 RFC 8032 signature");
        pass++;

        // Random comparisons against the JDK
        KeyFactory xkf = KeyFactory.getInstance("XDH");
        KeyFactory ekf = KeyFactory.getInstance("Ed25519");
        for (int i = 0; i < 200; i++) {
            byte[] s1 = new byte[32], s2 = new byte[32];
            rnd.nextBytes(s1); rnd.nextBytes(s2);
            byte[] p2 = Curve25519.x25519Public(s2);
            byte[] ours = Curve25519.x25519(s1, p2);
            PrivateKey priv = xkf.generatePrivate(new XECPrivateKeySpec(NamedParameterSpec.X25519, s1));
            byte[] rev = p2.clone();
            for (int j = 0; j < 16; j++) { byte t = rev[j]; rev[j] = rev[31 - j]; rev[31 - j] = t; }
            PublicKey pub = xkf.generatePublic(new XECPublicKeySpec(NamedParameterSpec.X25519, new BigInteger(1, rev)));
            KeyAgreement ka = KeyAgreement.getInstance("X25519");
            ka.init(priv);
            ka.doPhase(pub, true);
            check(Arrays.equals(ours, ka.generateSecret()), "X25519 vs JDK #" + i);

            byte[] msg = new byte[64];
            rnd.nextBytes(msg);
            byte[] epk = Curve25519.edPublic(s1);
            byte[] esig = Curve25519.edSign(msg, s1, epk);
            Signature js = Signature.getInstance("Ed25519");
            js.initSign(ekf.generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, s1)));
            js.update(msg);
            check(Arrays.equals(esig, js.sign()), "Ed25519 vs JDK #" + i);
        }
        pass += 400;

        // ---- Ed25519 verification ----
        // RFC 8032 §7.1 tests 1-3 (and the signatures we produce for them)
        String[][] rfc = {
            {"d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", "",
             "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"},
            {"3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c", "72",
             "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"},
            {"fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025", "af82",
             "6291d657deec24024827e69c3abe01a30ce548a284743a445e3680d7db5ac3ac18ff9b538d16f290ae67f760984dc6594a7c15e9716ed28dc027beceea1ec40a"},
        };
        for (String[] v : rfc) {
            byte[] vpk = hex.parseHex(v[0]), vmsg = hex.parseHex(v[1]), vsig = hex.parseHex(v[2]);
            check(Curve25519.edVerify(vsig, vmsg, vpk), "Ed25519 verify RFC 8032 vector " + v[0].substring(0, 8));
            byte[] bad = vsig.clone(); bad[5] ^= 1;
            check(!Curve25519.edVerify(bad, vmsg, vpk), "Ed25519 rejects flipped R bit (RFC vector)");
            pass += 2;
        }
        // JDK-made signatures verify; any change to message, signature or key is rejected
        Signature jsign = Signature.getInstance("Ed25519");
        for (int i = 0; i < 200; i++) {
            byte[] s1 = new byte[32];
            rnd.nextBytes(s1);
            byte[] epk = Curve25519.edPublic(s1);
            byte[] msg = new byte[1 + rnd.nextInt(128)];
            rnd.nextBytes(msg);
            jsign.initSign(ekf.generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, s1)));
            jsign.update(msg);
            byte[] jsig = jsign.sign();
            check(Curve25519.edVerify(jsig, msg, epk), "verify JDK signature #" + i);
            byte[] m2 = msg.clone(); m2[rnd.nextInt(m2.length)] ^= (byte) (1 << rnd.nextInt(8));
            check(!Curve25519.edVerify(jsig, m2, epk), "reject changed message #" + i);
            byte[] sg2 = jsig.clone(); sg2[rnd.nextInt(64)] ^= (byte) (1 << rnd.nextInt(8));
            check(!Curve25519.edVerify(sg2, msg, epk), "reject changed signature #" + i);
            byte[] other = Curve25519.edPublic(hex.parseHex(String.format("%064x", i + 1)));
            check(!Curve25519.edVerify(jsig, msg, other), "reject other key #" + i);
            pass += 4;
        }
        // Non-canonical S (S + L) must be rejected, as RFC 8032 and the JDK require
        {
            byte[] msg = "bedroom tv".getBytes();
            byte[] sg = Curve25519.edSign(msg, seed, pk);
            BigInteger L = BigInteger.ONE.shiftLeft(252).add(new BigInteger("27742317777372353535851937790883648493"));
            byte[] sLe = Arrays.copyOfRange(sg, 32, 64);
            BigInteger S = new BigInteger(1, reverse(sLe)).add(L);
            byte[] sPlusL = reverse(leftPad(S.toByteArray(), 32));
            byte[] mal = sg.clone();
            System.arraycopy(sPlusL, 0, mal, 32, 32);
            check(Curve25519.edVerify(sg, msg, pk), "canonical signature verifies");
            check(!Curve25519.edVerify(mal, msg, pk), "reject non-canonical S (S+L)");
            // Wrong lengths / nulls
            check(!Curve25519.edVerify(Arrays.copyOf(sg, 63), msg, pk), "reject 63-byte signature");
            check(!Curve25519.edVerify(sg, msg, Arrays.copyOf(pk, 31)), "reject 31-byte key");
            check(!Curve25519.edVerify(null, msg, pk) && !Curve25519.edVerify(sg, null, pk) && !Curve25519.edVerify(sg, msg, null), "reject nulls");
            // A key that is not a curve point is rejected (y = 2 has no matching x on edwards25519)
            byte[] notPoint = new byte[32]; notPoint[0] = 2;
            check(!Curve25519.edVerify(sg, msg, notPoint), "reject off-curve public key");
            pass += 6;
        }

        // Binary plist round trip, and cross-check with macOS plutil
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", "Bedroom TV");
        m.put("features", 0x5A7FFEE6L);
        m.put("big", 0x1E5A7FFEE6L);
        m.put("neg", -5L);
        m.put("rate", 0.016666666666666666);
        m.put("ok", true);
        m.put("pk", hex.parseHex("00ff10203040"));
        m.put("list", List.of(1L, "two", Map.of("x", 300L)));
        m.put("long", "a string that is definitely longer than fifteen characters");
        byte[] bp = BPlist.write(m);
        Object back = BPlist.parse(bp);
        check(back instanceof Map && ((Map<?, ?>) back).get("name").equals("Bedroom TV")
                && ((Map<?, ?>) back).get("big").equals(0x1E5A7FFEE6L)
                && ((Map<?, ?>) back).get("neg").equals(-5L)
                && Arrays.equals((byte[]) ((Map<?, ?>) back).get("pk"), hex.parseHex("00ff10203040")), "bplist round trip");
        if (!hasPlutil()) {
            // Linux / CI: plutil is macOS-only. The round trip above still ran; the cross-check is skipped, not faked.
            System.out.println("CryptoTest: plutil not found, skipping the 2 macOS plutil cross-checks");
            System.out.println("ALL PASSED (" + pass + " checks)");
            return;
        }
        Path f = Files.createTempFile("bp", ".plist");
        Files.write(f, bp);
        Process p = new ProcessBuilder("plutil", "-lint", f.toString()).redirectErrorStream(true).start();
        String lint = new String(p.getInputStream().readAllBytes()).trim();
        check(p.waitFor() == 0, "plutil lint: " + lint);
        // plutil-made binary plist parsed by us
        Path xml = Files.createTempFile("bp", ".xml");
        Files.writeString(xml, "<?xml version=\"1.0\"?><plist version=\"1.0\"><dict><key>streams</key><array><dict><key>type</key><integer>110</integer><key>streamConnectionID</key><integer>-3829211392716353123</integer></dict></array><key>ekey</key><data>AAECAw==</data></dict></plist>");
        new ProcessBuilder("plutil", "-convert", "binary1", xml.toString()).start().waitFor();
        Map<?, ?> parsed = (Map<?, ?>) BPlist.parse(Files.readAllBytes(xml));
        Map<?, ?> s0 = (Map<?, ?>) ((List<?>) parsed.get("streams")).get(0);
        check(s0.get("type").equals(110L) && s0.get("streamConnectionID").equals(-3829211392716353123L)
                && Arrays.equals((byte[]) parsed.get("ekey"), new byte[]{0, 1, 2, 3}), "parse plutil output");
        pass += 3;
        System.out.println("ALL PASSED (" + pass + " checks)");
    }

    static boolean hasPlutil() {
        for (String d : System.getenv().getOrDefault("PATH", "").split(java.io.File.pathSeparator)) {
            if (new java.io.File(d, "plutil").canExecute()) return true;
        }
        return false;
    }

    static byte[] reverse(byte[] b) {
        byte[] r = new byte[b.length];
        for (int i = 0; i < b.length; i++) r[i] = b[b.length - 1 - i];
        return r;
    }

    /** Big-endian magnitude padded/trimmed to n bytes. */
    static byte[] leftPad(byte[] b, int n) {
        byte[] r = new byte[n];
        int copy = Math.min(b.length, n);
        System.arraycopy(b, b.length - copy, r, n - copy, copy);
        return r;
    }

    static void check(boolean ok, String what) {
        if (!ok) { System.out.println("FAILED: " + what); System.exit(1); }
    }
}
