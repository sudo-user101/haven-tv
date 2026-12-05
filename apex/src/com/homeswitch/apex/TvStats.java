package com.homeswitch.apex;

import android.app.ActivityManager;
import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Live numbers about this TV box. Uses the helper shell when it's available, Android APIs otherwise. */
final class TvStats {

    // latest values (-1 = unknown)
    volatile float cpu = -1, temp = -1;
    volatile int thermalStatus = -1;
    volatile long memTotal, memAvail, swapTotal, swapFree;
    volatile long uptimeMs;
    volatile String ssid, wifiBand, lanIp, tailscaleIp;
    volatile int rssi = Integer.MIN_VALUE, linkMbps;
    volatile int internetMs = -1, dnsMs = -1;
    volatile long internetAt;
    final Map<String, Boolean> running = new HashMap<>();
    volatile boolean switchServiceOn;

    final Series cpuHist = new Series(60), memHist = new Series(60), tempHist = new Series(60);
    final Series pingHist = new Series(40);

    private long lastIdle = -1, lastTotal = -1, lastTempAt;
    private final Context ctx;

    TvStats(Context c) { ctx = c.getApplicationContext(); }

    /** A short rolling history for the sparklines. */
    static final class Series {
        final float[] v; int n;
        Series(int cap) { v = new float[cap]; }
        synchronized void add(float x) {
            if (n < v.length) v[n++] = x;
            else { System.arraycopy(v, 1, v, 0, v.length - 1); v[v.length - 1] = x; }
        }
        synchronized float[] snapshot() { float[] o = new float[n]; System.arraycopy(v, 0, o, 0, n); return o; }
    }

    /** Called every few seconds from a background thread. */
    void sample(AdbShell sh) {
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        memTotal = mi.totalMem;
        memAvail = mi.availMem;
        uptimeMs = SystemClock.elapsedRealtime();

        boolean wantTemp = System.currentTimeMillis() - lastTempAt > 10_000;
        String cmd = "grep '^cpu' /proc/stat; echo @@; grep -E '^Swap(Total|Free):' /proc/meminfo; echo @@; "
                + "pidof com.homeswitch.tv com.homeswitch.launcher com.homeswitch.airplay >/dev/null; "
                + "for p in com.homeswitch.tv com.homeswitch.launcher com.homeswitch.airplay; do pidof $p >/dev/null && echo $p; done; echo @@; "
                + (wantTemp ? "dumpsys thermalservice | grep -E 'Thermal Status|mName=' | head -12" : ":") + "; echo @@; "
                + "cat /proc/net/dev; echo @@; grep -E '^pgpg(in|out) ' /proc/vmstat";
        String o = sh.quiet(cmd, 6000);
        if (o != null) {
            String[] parts = o.split("@@");
            parseCpu(parts[0]);
            if (parts.length > 1) {
                Matcher m = Pattern.compile("(SwapTotal|SwapFree):\\s+(\\d+)").matcher(parts[1]);
                while (m.find()) {
                    long kb = Long.parseLong(m.group(2)) * 1024;
                    if (m.group(1).equals("SwapTotal")) swapTotal = kb; else swapFree = kb;
                }
            }
            if (parts.length > 2) {
                synchronized (running) {
                    for (String p : new String[]{"com.homeswitch.tv", "com.homeswitch.launcher", "com.homeswitch.airplay"})
                        running.put(p, parts[2].contains(p));
                }
            }
            if (wantTemp && parts.length > 3) parseThermal(parts[3]);
            long now = System.nanoTime();
            float secs = lastIoAt == 0 ? 0 : (now - lastIoAt) / 1e9f;
            lastIoAt = now;
            if (parts.length > 4) parseNet(parts[4], secs);
            if (parts.length > 5) parseDisk(parts[5], secs);
        }
        String a11y = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        switchServiceOn = a11y != null && a11y.contains("com.homeswitch.tv/");
        memHist.add(memTotal > 0 ? 100f * (memTotal - memAvail) / memTotal : 0);
        if (cpu >= 0) cpuHist.add(cpu);
        if (temp > 0 && wantTemp) tempHist.add(temp);
    }

    // ---- per-core CPU, network and storage throughput (Performance tab) -----------------

    volatile float[] cores = new float[0];
    private long[] coreIdle = new long[0], coreTotal = new long[0];
    volatile long netRx = -1, netTx = -1, rxTotal, txTotal;      // bytes/s and since boot
    volatile long diskRead = -1, diskWrite = -1, readTotal, writeTotal;
    volatile String diskName = "";
    final Series rxHist = new Series(60), txHist = new Series(60), readHist = new Series(60), writeHist = new Series(60);
    private long lastIoAt, lastRx = -1, lastTx, lastRd = -1, lastWr;

    private void parseNet(String s, float secs) {
        long rx = 0, tx = 0;
        for (String line : s.split("\n")) {
            int c = line.indexOf(':');
            if (c < 0) continue;
            String ifc = line.substring(0, c).trim();
            if (ifc.equals("lo") || ifc.startsWith("dummy")) continue;
            String[] f = line.substring(c + 1).trim().split("\\s+");
            if (f.length < 9) continue;
            try { rx += Long.parseLong(f[0]); tx += Long.parseLong(f[8]); } catch (NumberFormatException e) { android.util.Log.d("Apex", "Could not parse network byte counters", e); }
        }
        rxTotal = rx; txTotal = tx;
        if (lastRx >= 0 && secs > 0.2f) {
            netRx = Math.max(0, (long) ((rx - lastRx) / secs));
            netTx = Math.max(0, (long) ((tx - lastTx) / secs));
            rxHist.add(netRx); txHist.add(netTx);
        }
        lastRx = rx; lastTx = tx;
    }

    /** Storage reads/writes from /proc/vmstat (KB paged in/out): /proc/diskstats is closed on this box. */
    private void parseDisk(String s, float secs) {
        long rd = -1, wr = -1;
        for (String line : s.split("\n")) {
            String[] f = line.trim().split("\\s+");
            if (f.length < 2) continue;
            try {
                if (f[0].equals("pgpgin")) rd = Long.parseLong(f[1]) * 1024;
                else if (f[0].equals("pgpgout")) wr = Long.parseLong(f[1]) * 1024;
            } catch (NumberFormatException e) { android.util.Log.d("Apex", "Could not parse paging counters", e); }
        }
        if (rd < 0 || wr < 0) return;
        diskName = "storage"; readTotal = rd; writeTotal = wr;
        if (lastRd >= 0 && secs > 0.2f) {
            diskRead = Math.max(0, (long) ((rd - lastRd) / secs));
            diskWrite = Math.max(0, (long) ((wr - lastWr) / secs));
            readHist.add(diskRead); writeHist.add(diskWrite);
        }
        lastRd = rd; lastWr = wr;
    }

    private void parseCpu(String text) {
        String[] lines = text.trim().split("\n");
        int n = Math.max(0, lines.length - 1);
        if (coreIdle.length != n) { coreIdle = new long[n]; coreTotal = new long[n]; cores = new float[n]; }
        float[] nc = new float[n];
        for (int k = 1; k <= n; k++) {
            String[] f = lines[k].trim().split("\\s+");
            if (f.length < 8) continue;
            long t = 0;
            for (int i = 1; i < f.length; i++) try { t += Long.parseLong(f[i]); } catch (NumberFormatException e) { android.util.Log.d("Apex", "Could not parse CPU counters", e); }
            long id = Long.parseLong(f[4]) + Long.parseLong(f[5]);
            int j = k - 1;
            if (coreTotal[j] > 0 && t > coreTotal[j]) nc[j] = Math.max(0, Math.min(100, 100f * (1f - (float) (id - coreIdle[j]) / (t - coreTotal[j]))));
            coreIdle[j] = id; coreTotal[j] = t;
        }
        cores = nc;
        if (lines.length > 0) parseCpuTotal(lines[0]);
    }

    private void parseCpuTotal(String line) {
        String[] f = line.trim().split("\\s+");
        if (f.length < 8 || !f[0].equals("cpu")) return;
        long total = 0;
        for (int i = 1; i < f.length; i++) try { total += Long.parseLong(f[i]); } catch (NumberFormatException e) { android.util.Log.d("Apex", "Could not parse total CPU time", e); }
        long idle = Long.parseLong(f[4]) + Long.parseLong(f[5]);   // idle + iowait
        if (lastTotal > 0 && total > lastTotal) {
            cpu = Math.max(0, Math.min(100, 100f * (1f - (float) (idle - lastIdle) / (total - lastTotal))));
        }
        lastIdle = idle; lastTotal = total;
    }

    private void parseThermal(String s) {
        lastTempAt = System.currentTimeMillis();
        Matcher st = Pattern.compile("Thermal Status: (\\d+)").matcher(s);
        if (st.find()) thermalStatus = Integer.parseInt(st.group(1));
        // "Current temperatures from HAL" lines come after the cached ones; keep the last SoC reading.
        Matcher m = Pattern.compile("Temperature\\{mValue=([0-9.]+), mType=0").matcher(s);
        float t = -1;
        while (m.find()) t = Float.parseFloat(m.group(1));
        if (t > 0) temp = t;
    }

    /** Network details: cheap, called every few seconds too. */
    void sampleNetwork() {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo wi = wm.getConnectionInfo();
            if (wi != null && wi.getNetworkId() != -1) {
                String s = wi.getSSID();
                ssid = s == null || s.contains("unknown ssid") ? "Wi-Fi" : s.replace("\"", "");
                rssi = wi.getRssi();
                linkMbps = wi.getLinkSpeed();
                int f = wi.getFrequency();
                wifiBand = f > 4900 ? "5 GHz" : f > 0 ? "2.4 GHz" : null;
            } else {
                ssid = null; rssi = Integer.MIN_VALUE;
            }
        } catch (Exception e) { android.util.Log.d("Apex", "Could not read Wi-Fi state", e); }
        String lan = null, ts = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address)) continue;
                    String ip = a.getHostAddress();
                    if (ip.startsWith("100.") && isCgnat(ip)) ts = ip;
                    else if (lan == null || ni.getName().startsWith("wlan") || ni.getName().startsWith("eth")) lan = ip;
                }
            }
        } catch (Exception e) { android.util.Log.d("Apex", "Could not enumerate network interfaces", e); }
        lanIp = lan; tailscaleIp = ts;
    }

    /** This TV's Tailscale address right now (null when Tailscale is off). */
    String tailscaleIpNow() { sampleNetwork(); return tailscaleIp; }

    private static boolean isCgnat(String ip) {   // 100.64.0.0/10 = Tailscale's range
        try { int b = Integer.parseInt(ip.split("\\.")[1]); return b >= 64 && b <= 127; } catch (Exception e) { return false; }
    }

    /** Internet round trip (TCP connect to Cloudflare) and DNS lookup time. Every ~30 s. */
    void sampleInternet() {
        internetAt = System.currentTimeMillis();
        long t0 = System.nanoTime();
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("1.1.1.1", 443), 3000);
            internetMs = (int) ((System.nanoTime() - t0) / 1_000_000);
            pingHist.add(internetMs);
        } catch (Exception e) { internetMs = -2; }
        t0 = System.nanoTime();
        try {
            InetAddress.getAllByName("probe-" + (System.currentTimeMillis() % 100000) + ".google.com"); // uncached name
        } catch (Exception e) { android.util.Log.d("Apex", "DNS timing probe failed", e); }
        dnsMs = (int) ((System.nanoTime() - t0) / 1_000_000);
    }

    boolean isRunning(String pkg) { synchronized (running) { Boolean b = running.get(pkg); return b != null && b; } }

    static String model() { return Build.MANUFACTURER + " " + Build.MODEL; }

    // ---- running apps (Activity page) ---------------------------------------------------

    static final class Proc {
        String pkg; long rssBytes; float cpu; int count;
    }

    /** Running app packages with their memory and CPU, biggest first. Needs the helper. */
    static List<Proc> apps(AdbShell sh) {
        String o = sh.quiet("ps -A -o USER,RSS,NAME; echo @@; top -b -n 1 -q -m 40 -o %CPU,NAME", 8000);
        List<Proc> list = new ArrayList<>();
        if (o == null) return list;
        String[] parts = o.split("@@");
        Map<String, Proc> by = new HashMap<>();
        for (String line : parts[0].split("\n")) {
            String[] f = line.trim().split("\\s+");
            if (f.length < 3 || !f[0].startsWith("u0_a")) continue;
            String pkg = f[2].split(":")[0];
            if (!pkg.contains(".")) continue;
            Proc p = by.get(pkg);
            if (p == null) { p = new Proc(); p.pkg = pkg; by.put(pkg, p); }
            try { p.rssBytes += Long.parseLong(f[1]) * 1024; } catch (NumberFormatException e) { android.util.Log.d("Apex", "Could not parse process memory usage", e); }
            p.count++;
        }
        if (parts.length > 1) for (String line : parts[1].split("\n")) {
            String[] f = line.trim().split("\\s+");
            if (f.length < 2) continue;
            Proc p = by.get(f[1].split(":")[0]);
            if (p != null) try { p.cpu += Float.parseFloat(f[0]); } catch (NumberFormatException e) { android.util.Log.d("Apex", "Could not parse process CPU usage", e); }
        }
        list.addAll(by.values());
        Collections.sort(list, new java.util.Comparator<Proc>() { @Override public int compare(Proc a, Proc b) { return Long.compare(b.rssBytes, a.rssBytes); } });
        return list;
    }
}
