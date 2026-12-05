package com.homeswitch.airplay;

import android.util.Log;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketException;

/**
 * Minimal AirPlay timing (NTP-style) exchange: every 3 s we send a timing request to
 * the sender's timing port, and we answer any timing requests the sender sends us.
 */
final class TimingClient {

    private static final long NTP_EPOCH_OFFSET = 2208988800L;

    private final DatagramSocket socket;
    private volatile boolean running = true;
    private volatile InetAddress remote;
    private volatile int remotePort;

    TimingClient() throws SocketException {
        socket = new DatagramSocket(0);
        Thread rx = new Thread(new Runnable() {
            @Override public void run() { receiveLoop(); }
        }, "airplay-timing-rx");
        rx.setDaemon(true);
        rx.start();
    }

    int localPort() { return socket.getLocalPort(); }

    private boolean sending;

    /** The paired sender; timing packets from any other address are ignored. */
    void expect(InetAddress addr) { if (remote == null) remote = addr; }

    /** Starts (once) sending timing requests to the sender; later calls only update the target. */
    synchronized void start(InetAddress addr, int port) {
        remote = addr;
        remotePort = port;
        if (sending || !running) return;
        sending = true;
        Thread tx = new Thread(new Runnable() {
            @Override public void run() { sendLoop(); }
        }, "airplay-timing-tx");
        tx.setDaemon(true);
        tx.start();
    }

    void stop() {
        running = false;
        socket.close();
    }

    private void sendLoop() {
        byte[] req = new byte[32];
        req[0] = (byte) 0x80;
        req[1] = (byte) 0xd2;
        req[3] = 0x07;
        while (running) {
            try {
                putNtp(req, 24, System.currentTimeMillis());
                socket.send(new DatagramPacket(req, req.length, remote, remotePort));
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                if (running) Log.d(AirPlayServer.TAG, "timing send: " + e.getMessage());
                try { Thread.sleep(3000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private void receiveLoop() {
        byte[] buf = new byte[128];
        while (running) {
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                socket.receive(p);
                if (!NetPolicy.sameHost(p.getAddress(), remote)) continue;   // only the paired sender (SEC-12)
                if (p.getLength() >= 32 && (buf[1] & 0x7f) == 0x52) {
                    // Sender asked us for the time: answer with a timing reply.
                    long now = System.currentTimeMillis();
                    byte[] res = new byte[32];
                    res[0] = (byte) 0x80;
                    res[1] = (byte) 0xd3;
                    res[3] = 0x07;
                    System.arraycopy(buf, 24, res, 8, 8);
                    putNtp(res, 16, now);
                    putNtp(res, 24, now);
                    socket.send(new DatagramPacket(res, res.length, p.getAddress(), p.getPort()));
                }
                // Replies to our requests (0xd3) need no action: we play frames as they arrive.
            } catch (Exception e) {
                if (!running) return;
                Log.d(AirPlayServer.TAG, "timing receive: " + e.getMessage());
            }
        }
    }

    private static void putNtp(byte[] b, int off, long ms) {
        long secs = ms / 1000 + NTP_EPOCH_OFFSET;
        long frac = ((ms % 1000) << 32) / 1000;
        for (int i = 0; i < 4; i++) b[off + i] = (byte) (secs >>> (24 - 8 * i));
        for (int i = 0; i < 4; i++) b[off + 4 + i] = (byte) (frac >>> (24 - 8 * i));
    }
}
