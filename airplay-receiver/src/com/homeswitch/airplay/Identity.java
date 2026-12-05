package com.homeswitch.airplay;

import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** The receiver's persistent identity: name, device id, pairing key, and advertised records. */
final class Identity {

    static final String MODEL = "AppleTV3,2";
    static final String SOURCE_VERSION = Rtsp.SOURCE_VERSION;
    /** Same feature set as UxPlay's legacy-pairing mirroring receiver. */
    static final long FEATURES = 0x5A7FFEF7L;

    final String name;
    final byte[] deviceId = new byte[6];
    final byte[] edSeed = new byte[32];
    final byte[] edPublic;
    final String pi;
    /** "Require Code": senders must enter a code shown on the TV the first time (Settings → AirPlay). */
    final boolean requireCode;
    private final SharedPreferences prefs;

    Identity(Context c) {
        SharedPreferences p = c.getSharedPreferences("identity", Context.MODE_PRIVATE);
        if (!p.contains("seed")) {
            SecureRandom r = new SecureRandom();
            byte[] seed = new byte[32];
            byte[] id = new byte[6];
            r.nextBytes(seed);
            r.nextBytes(id);
            id[0] = (byte) ((id[0] & 0xFE) | 0x02); // locally administered, unicast
            p.edit().putString("seed", hex(seed)).putString("id", hex(id))
                    .putString("pi", UUID.randomUUID().toString()).apply();
        }
        System.arraycopy(unhex(p.getString("seed", "")), 0, edSeed, 0, 32);
        System.arraycopy(unhex(p.getString("id", "")), 0, deviceId, 0, 6);
        pi = p.getString("pi", "");
        name = p.getString("name", "Bedroom TV");
        edPublic = Curve25519.edPublic(edSeed);
        requireCode = p.getBoolean("requireCode", false);
        prefs = p;
    }

    // ---- devices that have entered the code (Ed25519 public keys, hex) ----

    synchronized boolean isAllowed(byte[] senderKey) {
        return senderKey != null && prefs.getStringSet("allowedKeys", new java.util.HashSet<String>()).contains(hex(senderKey));
    }

    synchronized void allow(byte[] senderKey) {
        java.util.Set<String> s = new java.util.HashSet<>(prefs.getStringSet("allowedKeys", new java.util.HashSet<String>()));
        s.add(hex(senderKey));
        prefs.edit().putStringSet("allowedKeys", s).commit();
    }

    synchronized int allowedCount() { return prefs.getStringSet("allowedKeys", new java.util.HashSet<String>()).size(); }

    // ---- Require Code lockout (CodeGuard), kept across receiver restarts ----

    synchronized void loadCodeGuard(CodeGuard g) {
        g.restore(prefs.getLong("codeFailures", 0), prefs.getLong("codeLockedUntil", 0), System.currentTimeMillis());
    }

    synchronized void saveCodeGuard(CodeGuard g) {
        long[] s = g.state();
        prefs.edit().putLong("codeFailures", s[0]).putLong("codeLockedUntil", s[1]).apply();
    }

    String deviceIdColons() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            if (i > 0) sb.append(':');
            sb.append(String.format("%02X", deviceId[i] & 0xff));
        }
        return sb.toString();
    }

    String features() {
        return String.format("0x%X,0x%X", FEATURES & 0xFFFFFFFFL, FEATURES >>> 32);
    }

    private static final int PIN_REQUIRED = 0x08;

    int pairingFlags(int base) { return requireCode ? base | PIN_REQUIRED : base; }

    Map<String, String> airplayTxt() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("deviceid", deviceIdColons());
        m.put("features", features());
        m.put("pw", requireCode ? "true" : "false");
        m.put("flags", "0x" + Integer.toHexString(pairingFlags(0x04)));
        m.put("model", MODEL);
        m.put("pk", hex(edPublic));
        m.put("pi", pi);
        m.put("srcvers", SOURCE_VERSION);
        m.put("vv", "2");
        return m;
    }

    Map<String, String> raopTxt() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("ch", "2");
        m.put("cn", "0,1,2,3");
        m.put("da", "true");
        m.put("et", "0,3,5");
        m.put("vv", "2");
        m.put("ft", features());
        m.put("am", MODEL);
        m.put("md", "0,1,2");
        m.put("rhd", "5.6.0.0");
        m.put("pw", requireCode ? "true" : "false");
        m.put("sr", "44100");
        m.put("ss", "16");
        m.put("sv", "false");
        m.put("tp", "UDP");
        m.put("txtvers", "1");
        m.put("sf", requireCode ? "0x8c" : "0x4");      // 0x8 = code required
        m.put("vs", SOURCE_VERSION);
        m.put("vn", "65537");
        m.put("pk", hex(edPublic));
        return m;
    }

    String raopName() {
        return hex(deviceId).toUpperCase() + "@" + name;
    }

    /** DNS TXT wire format, used inside the /info reply. */
    static byte[] txtBytes(Map<String, String> m) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (Map.Entry<String, String> e : m.entrySet()) {
            byte[] kv = (e.getKey() + "=" + e.getValue()).getBytes(StandardCharsets.UTF_8);
            out.write(kv.length);
            out.write(kv, 0, kv.length);
        }
        return out.toByteArray();
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    static byte[] unhex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return out;
    }
}
