package com.homeswitch.airplay;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.DatagramSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Connection-lifecycle checks against the real receiver on the TV (roadmap 1.4). A simulated sender
 * pairs, runs the FairPlay handshake, and sets up a mirroring stream, but never sends real video:
 * the TV briefly shows the black mirroring screen. Uses adb to watch the screen and thread counts.
 *
 *   java -cp <classes> com.homeswitch.airplay.LifecycleProbe <tv-ip> <adb-serial>
 */
public class LifecycleProbe {

    static String host, serial;
    static int pass;

    public static void main(String[] a) throws Exception {
        host = a[0];
        serial = a[1];
        // This probe opens the mirroring screen repeatedly: never run it over something being watched.
        String front = adb("dumpsys window | grep -m1 mCurrentFocus");
        if (!front.contains("com.homeswitch.launcher/") && !(a.length > 2 && a[2].equals("--force"))) {
            System.out.println("Not running: the TV is showing " + front.trim() + ".\n"
                    + "This probe takes over the screen for ~4 minutes. Run it when the home screen is idle, or add --force.");
            System.exit(2);
        }
        String pid = adb("pidof com.homeswitch.airplay").trim();
        check(!pid.isEmpty(), "receiver is running");
        int threads0 = threads(pid);
        log("receiver pid " + pid + ", " + threads0 + " threads at start");

        // A. Video data connection dies → the session ends and the mirroring screen closes.
        {
            Session s = Session.open();
            Socket data = s.startMirror(1);
            waitFor(true, 6000, "A: mirroring screen opens");
            data.close();
            check(s.c.closedWithin(5000), "A: control connection closed after the data stream died");
            waitFor(false, 6000, "A: mirroring screen closes after the data stream died");
        }

        // B. A second sender takes over: the first is disconnected, the screen stays up for the second.
        {
            Session s1 = Session.open();
            Socket d1 = s1.startMirror(11);
            waitFor(true, 6000, "B: first sender mirroring");
            Session s2 = Session.open();
            Socket d2 = s2.startMirror(22);
            check(s1.c.closedWithin(5000), "B: first sender disconnected by the takeover");
            Thread.sleep(2500);
            check(mirroring(), "B: screen stayed up for the second sender (old session didn't close it)");
            s2.c.request("TEARDOWN", "rtsp://probe/1", new byte[0]);
            waitFor(false, 6000, "B: screen closes on the new sender's TEARDOWN");
            d1.close(); d2.close(); s2.c.close();
        }

        // C. Sender goes silent while mirroring (no /feedback) → closed after ~30 s, screen closes.
        {
            Session s = Session.open();
            Socket d = s.startMirror(33);
            waitFor(true, 6000, "C: mirroring");
            long t0 = System.currentTimeMillis();
            check(s.c.closedWithin(40_000), "C: silent sender closed by the streaming timeout");
            long took = System.currentTimeMillis() - t0;
            check(took > 25_000, "C: not closed early (" + took + " ms)");
            waitFor(false, 6000, "C: mirroring screen closed after the timeout");
            d.close();
        }

        // C2. A sender that keeps sending /feedback is NOT timed out.
        {
            Session s = Session.open();
            Socket d = s.startMirror(44);
            waitFor(true, 6000, "C2: mirroring");
            for (int i = 0; i < 20; i++) {                 // 40 s of heartbeats
                check(s.c.post("/feedback", new byte[0]).code == 200, "C2: feedback answered");
                Thread.sleep(2000);
            }
            check(mirroring(), "C2: still mirroring after 40 s with feedback");
            s.c.request("TEARDOWN", "rtsp://probe/1", new byte[0]);
            waitFor(false, 6000, "C2: closes on TEARDOWN");
            d.close(); s.c.close();
        }

        // D. Connected but never pairs → closed after ~30 s.
        {
            LiveProbe.Conn c = new LiveProbe.Conn(host);
            long t0 = System.currentTimeMillis();
            check(c.closedWithin(40_000) && System.currentTimeMillis() - t0 > 25_000, "D: unpaired idle connection closed after ~30 s");
        }

        // E. Connection cap: 8 open connections; the 9th is closed immediately; the receiver recovers.
        {
            List<LiveProbe.Conn> held = new ArrayList<>();
            for (int i = 0; i < 8; i++) held.add(new LiveProbe.Conn(host));
            Thread.sleep(500);
            LiveProbe.Conn ninth = new LiveProbe.Conn(host);
            check(ninth.closedWithin(3000), "E: 9th connection refused");
            for (LiveProbe.Conn c : held) c.close();
            Thread.sleep(1500);
            LiveProbe.Conn after = new LiveProbe.Conn(host);
            check(after.request("GET", "/info", new byte[0]).code == 200, "E: serving again after the others closed");
            after.close();
        }

        // F. Two batches of ten full sessions (pair, FairPlay, SETUP, mirror, TEARDOWN). Android adds its own
        //    graphics/Binder threads the first time the mirroring screen is shown, so the leak check is:
        //    (1) only the accept thread of ours remains, and (2) the total doesn't grow between batches.
        int[] totals = new int[2];
        for (int batch = 0; batch < 2; batch++) {
            for (int i = 0; i < 10; i++) {
                Session s = Session.open();
                Socket d = s.startMirror(100 + i);
                Thread.sleep(800);
                s.c.request("TEARDOWN", "rtsp://probe/1", new byte[0]);
                d.close();
                s.c.close();
            }
            waitFor(false, 8000, "F: screen closed after batch " + (batch + 1));
            Thread.sleep(3000);
            totals[batch] = threads(pid);
            String ours = adb("for t in /proc/" + pid + "/task/*; do cat $t/comm; done | grep '^airplay-'").trim();
            check(ours.equals("airplay-accept"), "F: only airplay-accept left after batch " + (batch + 1) + ", found: " + ours.replace('\n', ' '));
        }
        String pid2 = adb("pidof com.homeswitch.airplay").trim();
        check(pid.equals(pid2), "receiver never crashed or restarted (pid " + pid + " → " + pid2 + ")");
        log("threads: " + threads0 + " at start, " + totals[0] + " after batch 1, " + totals[1] + " after batch 2");
        check(totals[1] <= totals[0] + 1, "F: no thread growth between batches (" + totals[0] + " → " + totals[1] + ")");

        System.out.println("LifecycleProbe against " + host + ": ALL PASSED (" + pass + " checks)");
    }

    /** One simulated sender: paired, FairPlay done, session keys set. */
    static final class Session {
        final LiveProbe.Conn c;
        final DatagramSocket timing = new DatagramSocket(0);

        private Session(LiveProbe.Conn c) throws Exception { this.c = c; }

        static Session open() throws Exception {
            Session s = new Session(new LiveProbe.Conn(host));
            s.c.s.setSoTimeout(45_000);
            PairingTest.Sender p = new PairingTest.Sender();
            LiveProbe.Reply k = s.c.post("/pair-setup", p.edRaw);
            p.readReply(s.c.post("/pair-verify", p.step1()).body, k.body);
            check(s.c.post("/pair-verify", p.step2()).code == 200, "paired");
            byte[] fp1 = {0x46, 0x50, 0x4c, 0x59, 0x03, 0x01, 0x01, 0, 0, 0, 0, 0x04, 0x02, 0x00, 0x00, (byte) 0xbb};
            check(s.c.post("/fp-setup", fp1).code == 200, "fp-setup 1");
            byte[] fp2 = new byte[164];
            System.arraycopy(fp1, 0, fp2, 0, 6);
            fp2[4] = 3;
            check(s.c.post("/fp-setup", fp2).code == 200, "fp-setup 2");
            Map<String, Object> keys = new LinkedHashMap<>();
            keys.put("ekey", new byte[72]);
            keys.put("eiv", new byte[16]);
            keys.put("timingPort", (long) s.timing.getLocalPort());
            check(s.c.request("SETUP", "rtsp://probe/1", BPlist.write(keys)).code == 200, "SETUP keys");
            return s;
        }

        /** SETUP a mirror stream and connect to its data port. */
        Socket startMirror(long connId) throws Exception {
            Map<String, Object> st = new LinkedHashMap<>();
            st.put("type", 110L);
            st.put("streamConnectionID", connId);
            List<Object> streams = new ArrayList<>();
            streams.add(st);
            Map<String, Object> req = new LinkedHashMap<>();
            req.put("streams", streams);
            LiveProbe.Reply r = c.request("SETUP", "rtsp://probe/1", BPlist.write(req));
            check(r.code == 200, "SETUP mirror");
            Map<?, ?> reply = (Map<?, ?>) BPlist.parse(r.body);
            long port = (Long) ((Map<?, ?>) ((List<?>) reply.get("streams")).get(0)).get("dataPort");
            return new Socket(host, (int) port);
        }
    }

    static boolean mirroring() throws Exception { return adb("dumpsys window | grep -m1 mCurrentFocus").contains("MirrorActivity"); }

    static void waitFor(boolean want, long ms, String what) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (mirroring() == want) { pass++; return; }
            Thread.sleep(300);
        }
        check(false, what);
    }

    static int threads(String pid) throws Exception { return Integer.parseInt(adb("ls /proc/" + pid + "/task | wc -l").trim()); }

    static String adb(String cmd) throws Exception {
        Process p = new ProcessBuilder("adb", "-s", serial, "shell", cmd).redirectErrorStream(true).start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
        }
        p.waitFor();
        return sb.toString();
    }

    static void log(String s) { System.out.println("  " + s); }

    static void check(boolean ok, String what) {
        if (!ok) { System.out.println("FAILED: " + what); System.exit(1); }
        pass++;
    }
}
