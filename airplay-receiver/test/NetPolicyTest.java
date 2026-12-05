package com.homeswitch.airplay;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Who may connect (NetPolicy.java): LAN only, no Tailscale, data channels only from the paired sender. */
public class NetPolicyTest {

    static int pass;

    public static void main(String[] a) throws Exception {
        check(!NetPolicy.ALLOW_REMOTE_SENDERS, "remote (Tailscale) senders are off by default");

        List<NetPolicy.Prefix> lan = Arrays.asList(
                new NetPolicy.Prefix(ip("192.168.50.100"), 24),
                new NetPolicy.Prefix(ip("2001:db8:1:2::50"), 64));      // a global IPv6 prefix handed out on the LAN

        // allowed
        check(NetPolicy.allowed(ip("192.168.50.102"), lan), "Mac on the same Wi-Fi subnet");
        check(NetPolicy.allowed(ip("192.168.50.1"), lan), "router on the subnet");
        check(NetPolicy.allowed(ip("2001:db8:1:2::abcd"), lan), "iPhone using a global IPv6 address on the same LAN");
        check(NetPolicy.allowed(ip("fe80::1c2b:3cff:fe4d:5e6f"), lan), "IPv6 link-local");
        check(NetPolicy.allowed(ip("169.254.10.20"), lan), "IPv4 link-local");
        check(NetPolicy.allowed(ip("127.0.0.1"), lan), "loopback");
        check(NetPolicy.allowed(mapped("192.168.50.102"), lan), "IPv4-mapped IPv6 form of a LAN address");
        check(mapped("1.2.3.4") instanceof java.net.Inet6Address, "test helper really builds an IPv6-mapped address");

        // refused
        check(!NetPolicy.allowed(ip("100.64.12.34"), lan), "Tailscale IPv4 (100.64/10)");
        check(!NetPolicy.allowed(ip("100.100.100.100"), lan), "Tailscale MagicDNS address");
        check(!NetPolicy.allowed(ip("fd7a:115c:a1e0::1234"), lan), "Tailscale IPv6");
        check(!NetPolicy.allowed(mapped("100.64.12.34"), lan), "Tailscale in IPv4-mapped form");
        check(!NetPolicy.allowed(ip("172.16.1.5"), lan), "another subnet (outside /24)");
        check(!NetPolicy.allowed(ip("192.168.1.5"), lan), "private address not on any TV subnet");
        check(!NetPolicy.allowed(ip("8.8.8.8"), lan), "public internet address");
        check(!NetPolicy.allowed(ip("2001:db8:9::1"), lan), "IPv6 outside the LAN prefix");
        check(!NetPolicy.allowed(null, lan), "no address");
        check(!NetPolicy.allowed(ip("192.168.50.102"), Collections.<NetPolicy.Prefix>emptyList()),
                "no interface information: fail closed (only loopback/link-local)");

        // a Tailscale interface address must never become a "local subnet"
        List<NetPolicy.Prefix> withTs = Arrays.asList(new NetPolicy.Prefix(ip("100.64.12.34"), 10));
        check(NetPolicy.allowed(ip("100.80.1.1"), withTs) == false, "a 100.64/10 prefix still refuses tailnet peers");

        // prefix edge cases
        NetPolicy.Prefix odd = new NetPolicy.Prefix(ip("10.1.2.3"), 20);
        check(odd.contains(ip("10.1.15.255")) && !odd.contains(ip("10.1.16.0")), "/20 boundary");
        check(!new NetPolicy.Prefix(ip("10.0.0.1"), 24).contains(ip("::1")), "IPv4 prefix never matches IPv6");

        // tailscale ranges
        check(NetPolicy.isTailscale(ip("100.64.0.0")) && NetPolicy.isTailscale(ip("100.127.255.255")), "100.64/10 edges");
        check(!NetPolicy.isTailscale(ip("100.63.255.255")) && !NetPolicy.isTailscale(ip("100.128.0.0")), "just outside 100.64/10");

        // sameHost: data channels only from the paired sender
        check(NetPolicy.sameHost(ip("192.168.50.102"), ip("192.168.50.102")), "same IPv4");
        check(NetPolicy.sameHost(mapped("192.168.50.102"), ip("192.168.50.102")), "mapped vs plain IPv4");
        check(NetPolicy.sameHost(ip("fe80::1%1"), ip("fe80::1%2")), "IPv6 scope id ignored");
        check(!NetPolicy.sameHost(ip("192.168.50.103"), ip("192.168.50.102")), "another LAN device is not the sender");
        check(!NetPolicy.sameHost(null, ip("192.168.50.102")) && !NetPolicy.sameHost(ip("192.168.50.102"), null), "null never matches");

        // this machine's real interfaces load without throwing and exclude tailnet ranges
        for (NetPolicy.Prefix p : NetPolicy.localSubnets()) {
            check(!NetPolicy.isTailscale(InetAddress.getByAddress(p.net)), "local subnets never include Tailscale: " + p);
        }
        pass++;
        System.out.println("NetPolicyTest: ALL PASSED (" + pass + " checks)");
    }

    static InetAddress ip(String s) throws Exception { return InetAddress.getByName(s); }

    /** ::ffff:a.b.c.d as a real Inet6Address (getByName would silently turn it into IPv4; Android sockets may not). */
    static InetAddress mapped(String v4) throws Exception {
        byte[] b = new byte[16], x = InetAddress.getByName(v4).getAddress();
        b[10] = (byte) 0xff; b[11] = (byte) 0xff;
        System.arraycopy(x, 0, b, 12, 4);
        return java.net.Inet6Address.getByAddress(null, b, -1);
    }

    static void check(boolean ok, String what) {
        if (!ok) { System.out.println("FAIL: " + what); System.exit(1); }
        pass++;
    }
}
