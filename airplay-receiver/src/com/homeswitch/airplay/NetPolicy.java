package com.homeswitch.airplay;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Who may talk to the receiver. No Android dependencies (tested by test/NetPolicyTest.java).
 *
 * <p><b>LAN only (default).</b> A control connection is accepted only from a device on the same local
 * network as one of the TV's own non-VPN interfaces (same subnet), or from link-local / loopback addresses.
 * Connections arriving over Tailscale (100.64.0.0/10, fd7a:115c:a1e0::/48, tun/tailscale interfaces) or from
 * anywhere else are refused. This matches how AirPlay discovery works anyway (mDNS does not cross networks)
 * and closes the tailnet exposure in HAVEN_SECURITY_AUDIT.md (SEC-7).
 *
 * <p><b>Remote AirPlay</b> (over Tailscale) is a deferred feature. To allow it, set
 * {@link #ALLOW_REMOTE_SENDERS} to true and rebuild; pairing (and Require Code, if on) still applies.
 *
 * <p>Data channels (mirror TCP, audio and timing UDP) additionally accept only the address that completed
 * pairing on the control connection: see {@link #sameHost}.
 */
final class NetPolicy {

    /** Deliberately a build-time switch: remote AirPlay over Tailscale is not a supported feature yet. */
    static final boolean ALLOW_REMOTE_SENDERS = false;

    private NetPolicy() { }

    /** A local subnet: address + prefix length. */
    static final class Prefix {
        final byte[] net;
        final int bits;
        Prefix(InetAddress a, int bits) { this.net = canonical(a).getAddress(); this.bits = bits; }
        boolean contains(InetAddress x) {
            byte[] b = canonical(x).getAddress();
            if (b.length != net.length || bits < 0 || bits > b.length * 8) return false;
            int full = bits / 8, rest = bits % 8;
            for (int i = 0; i < full; i++) if (b[i] != net[i]) return false;
            if (rest == 0) return true;
            int mask = (0xff << (8 - rest)) & 0xff;
            return (b[full] & mask) == (net[full] & mask);
        }
        @Override public String toString() {
            try { return InetAddress.getByAddress(net).getHostAddress() + "/" + bits; } catch (UnknownHostException e) { return "?"; }
        }
    }

    /** Decides for one remote address, given the TV's local (non-VPN) subnets. */
    static boolean allowed(InetAddress remote, List<Prefix> localSubnets) {
        if (remote == null) return false;
        if (ALLOW_REMOTE_SENDERS) return true;
        InetAddress r = canonical(remote);
        if (r.isLoopbackAddress() || r.isLinkLocalAddress()) return true;
        if (isTailscale(r)) return false;
        for (Prefix p : localSubnets) if (p.contains(r)) return true;
        return false;
    }

    /** Tailscale's address ranges: CGNAT 100.64.0.0/10 and its IPv6 ULA fd7a:115c:a1e0::/48. */
    static boolean isTailscale(InetAddress a) {
        byte[] b = canonical(a).getAddress();
        if (b.length == 4) return (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 0x40;
        return (b[0] & 0xff) == 0xfd && (b[1] & 0xff) == 0x7a && (b[2] & 0xff) == 0x11
                && (b[3] & 0xff) == 0x5c && (b[4] & 0xff) == 0xa1 && (b[5] & 0xff) == 0xe0;
    }

    /** Same device? Compares addresses, treating ::ffff:a.b.c.d as a.b.c.d and ignoring IPv6 scope ids. */
    static boolean sameHost(InetAddress a, InetAddress b) {
        if (a == null || b == null) return false;
        return Arrays.equals(canonical(a).getAddress(), canonical(b).getAddress());
    }

    /** IPv4-mapped IPv6 addresses become plain IPv4. */
    static InetAddress canonical(InetAddress a) {
        if (a instanceof Inet6Address) {
            byte[] b = a.getAddress();
            boolean mapped = true;
            for (int i = 0; i < 10; i++) if (b[i] != 0) { mapped = false; break; }
            if (mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
                try { return InetAddress.getByAddress(Arrays.copyOfRange(b, 12, 16)); } catch (UnknownHostException ignored) { /* A four-byte IPv4 address is always a valid length. */ }
            }
        }
        return a;
    }

    /** The TV's own subnets, skipping VPN interfaces (Tailscale) so a tailnet peer never counts as local. */
    static List<Prefix> localSubnets() {
        List<Prefix> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp()) continue;
                String n = ni.getName() == null ? "" : ni.getName().toLowerCase(java.util.Locale.US);
                if (n.startsWith("tun") || n.startsWith("tailscale") || n.startsWith("utun") || n.startsWith("ppp")) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    if (a == null || a.isLoopbackAddress() || isTailscale(a)) continue;
                    int bits = ia.getNetworkPrefixLength();
                    if (a instanceof Inet4Address && (bits < 8 || bits > 32)) continue;   // never "the whole internet"
                    if (a instanceof Inet6Address && (bits < 16 || bits > 128)) continue;
                    out.add(new Prefix(a, bits));
                }
            }
        } catch (Exception ignored) {
            // No interface list: only loopback/link-local senders get through, which fails closed.
        }
        return out;
    }
}
