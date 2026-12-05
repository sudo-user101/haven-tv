package com.homeswitch.airplay;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Process;
import android.util.Log;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Mirroring audio: RTP over UDP, each payload AES-128-CBC encrypted (whole blocks only,
 * fresh IV per packet), codec AAC-ELD 44.1 kHz stereo (480 samples ≈ 10.9 ms per packet).
 *
 * Packets go into a small jitter buffer indexed by RTP sequence number. A dedicated
 * audio thread plays them strictly in order; a missing packet triggers a resend request
 * to the sender, and is skipped only if it hasn't arrived in time.
 */
final class AudioStream {

    private static final int CT_AAC_ELD = 8;
    private static final int RING = 1024;          // slots, indexed by seq & (RING-1)
    private static final int PREFILL = 4;          // packets buffered before playback (~44 ms)
    private static final int MAX_WAIT = 10;        // packets to wait for a missing one (~110 ms)
    /** Audio queued in the output beyond this is dropped a packet at a time, so sound can't drift behind the picture. */
    private static final int MAX_OUTPUT_MS = 150;

    private final byte[] key, iv;
    private final int ct;
    private final InetAddress remote;
    private final int remoteControlPort;

    private DatagramSocket data, control;
    private volatile boolean running = true;
    private MediaCodec codec;
    private AudioTrack track;
    private volatile float volume = 1f;

    // jitter buffer (guarded by `this`)
    private final byte[][] slots = new byte[RING][];
    private final int[] slotSeq = new int[RING];
    private int nextSeq = -1;     // next sequence number to play, -1 = not synced
    private int newestSeq = -1;
    private int buffered = 0;
    private boolean started = false;
    private int requestedUpTo = -1;
    private int controlSeq = 0;

    // stats
    private int statLost, statResent, statLate, statTrimmed, statOutputTrimmed;
    private volatile int statForeign;   // packets from an address other than the paired sender (dropped)
    /** PCM frames handed to the AudioTrack (written by the play thread; reset on flush). */
    private volatile long framesWritten;

    AudioStream(byte[] key, byte[] iv, int ct, InetAddress remote, int remoteControlPort) {
        this.key = key;
        this.iv = iv;
        this.ct = ct;
        this.remote = remote;
        this.remoteControlPort = remoteControlPort;
    }

    int[] start() throws Exception {
        try {
            data = new DatagramSocket(0);
            control = new DatagramSocket(0);
            data.setReceiveBufferSize(512 * 1024);
            control.setReceiveBufferSize(256 * 1024);
            if (ct == CT_AAC_ELD) {
                setupDecoder();
                thread("airplay-audio-play", new Runnable() { @Override public void run() { playLoop(); } });
            } else {
                Log.w(AirPlayServer.TAG, "audio codec ct=" + ct + " not supported yet (only AAC-ELD for mirroring)");
            }
        } catch (Exception e) {
            // Don't leak sockets, the codec or the track if the decoder can't start.
            running = false;
            if (data != null) data.close();
            if (control != null) control.close();
            try { if (codec != null) codec.release(); } catch (Exception releaseError) { Log.d("AirPlayRx", "Could not release audio codec", releaseError); }
            try { if (track != null) track.release(); } catch (Exception releaseError) { Log.d("AirPlayRx", "Could not release audio track", releaseError); }
            throw e;
        }
        thread("airplay-audio-rx", new Runnable() { @Override public void run() { receive(data, false); } });
        thread("airplay-audio-ctl", new Runnable() { @Override public void run() { receive(control, true); } });
        return new int[]{data.getLocalPort(), control.getLocalPort()};
    }

    private static void thread(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        running = false;
        if (data != null) data.close();
        if (control != null) control.close();
        synchronized (this) { notifyAll(); }
    }

    void flush() {
        synchronized (this) {
            for (int i = 0; i < RING; i++) slots[i] = null;
            nextSeq = -1;
            newestSeq = -1;
            buffered = 0;
            started = false;
            requestedUpTo = -1;
            notifyAll();
        }
        AudioTrack t = track;
        if (t != null) {
            try { t.pause(); t.flush(); } catch (Exception e) { Log.d(AirPlayServer.TAG, "audio flush: " + e); }
        }
        framesWritten = 0;
    }

    /** How much audio (ms) has been written but not yet played: the output's share of the latency. */
    private int outputQueuedMs() {
        AudioTrack t = track;
        if (t == null) return 0;
        long played = t.getPlaybackHeadPosition() & 0xffffffffL;
        long queued = framesWritten - played;
        return queued <= 0 ? 0 : (int) (queued * 1000 / 44100);
    }

    /** AirPlay volume: 0 dB is full, -30 dB is quietest, -144 means mute. */
    void setVolumeDb(float db) {
        volume = db <= -30f ? 0f : (float) Math.pow(10, db / 20.0);
        AudioTrack t = track;
        if (t != null) t.setVolume(volume);
    }

    private void setupDecoder() throws Exception {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 2);
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectELD);
        f.setByteBuffer("csd-0", ByteBuffer.wrap(new byte[]{(byte) 0xF8, (byte) 0xE8, 0x50, 0x00}));
        codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        codec.configure(f, null, null, 0);
        codec.start();
        int min = AudioTrack.getMinBufferSize(44100, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int size = Math.max(min * 2, 480 * 4 * 8); // ~170 ms on this box; outputQueuedMs() keeps it from filling up
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(44100)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build();
        track.setVolume(volume);
        Log.i(AirPlayServer.TAG, "audio decoder " + codec.getName() + ", track buffer " + size + " B (min " + min + ")");
    }

    // ---- network side ------------------------------------------------------------------

    private void receive(DatagramSocket sock, boolean isControl) {
        byte[] buf = new byte[2048];
        try {
            Cipher cbc = Cipher.getInstance("AES/CBC/NoPadding");
            SecretKeySpec k = new SecretKeySpec(key, "AES");
            IvParameterSpec v = new IvParameterSpec(iv);
            while (running) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                sock.receive(p);
                if (!NetPolicy.sameHost(p.getAddress(), remote)) { statForeign++; continue; }   // only the paired sender (SEC-12)
                int len = p.getLength();
                int type = buf[1] & 0x7f;
                if (!isControl && type == 0x60) {
                    enqueue(buf, 0, len, cbc, k, v, false);
                } else if (isControl && type == 0x56 && len >= 4 + 12) {
                    enqueue(buf, 4, len - 4, cbc, k, v, true); // resent packet, original RTP at offset 4
                }
            }
        } catch (Exception e) {
            if (running) Log.i(AirPlayServer.TAG, "audio socket ended: " + e.getMessage());
        }
    }

    private void enqueue(byte[] buf, int off, int len, Cipher cbc, SecretKeySpec k, IvParameterSpec v, boolean resent)
            throws Exception {
        if (len <= 12) return;
        int seq = ((buf[off + 2] & 0xff) << 8) | (buf[off + 3] & 0xff);
        int payloadLen = len - 12;
        byte[] frame = new byte[payloadLen];
        int enc = payloadLen / 16 * 16;
        cbc.init(Cipher.DECRYPT_MODE, k, v);
        if (enc > 0) cbc.doFinal(buf, off + 12, enc, frame, 0);
        System.arraycopy(buf, off + 12 + enc, frame, enc, payloadLen - enc);

        synchronized (this) {
            if (nextSeq < 0) {
                nextSeq = seq;
                newestSeq = seq;
                Log.i(AirPlayServer.TAG, "audio packets arriving");
            }
            int ahead = diff(seq, nextSeq);
            if (ahead < 0) { statLate++; return; }                 // already played or skipped
            if (ahead >= RING - 1) {                                 // big jump (after a pause): resync
                for (int i = 0; i < RING; i++) slots[i] = null;
                buffered = 0;
                nextSeq = seq;
                newestSeq = seq;
                ahead = 0;
            }
            int s = seq & (RING - 1);
            if (slots[s] == null) buffered++;
            slots[s] = frame;
            slotSeq[s] = seq;
            if (diff(seq, newestSeq) > 0) newestSeq = seq;
            if (resent) statResent++;
            notifyAll();
        }
    }

    /** Ask the sender to resend [first, first+count). */
    private void requestResend(int first, int count) {
        if (remoteControlPort <= 0) return;
        byte[] p = new byte[8];
        int ours = controlSeq++;
        p[0] = (byte) 0x80;
        p[1] = (byte) 0xD5;
        p[2] = (byte) (ours >> 8);
        p[3] = (byte) ours;
        p[4] = (byte) (first >> 8);
        p[5] = (byte) first;
        p[6] = (byte) (count >> 8);
        p[7] = (byte) count;
        try { control.send(new DatagramPacket(p, p.length, remote, remoteControlPort)); } catch (Exception e) { Log.d("AirPlayRx", "Could not request retransmission", e); }
    }

    /** 16-bit wrap-aware a - b. */
    private static int diff(int a, int b) {
        int d = (a - b) & 0xffff;
        return d >= 0x8000 ? d - 0x10000 : d;
    }

    // ---- playback side -----------------------------------------------------------------

    private void playLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long lastStats = System.currentTimeMillis();
        try {
            while (running) {
                byte[] frame = null;
                int outMs = started ? outputQueuedMs() : 0;
                synchronized (this) {
                    if (nextSeq < 0 || (!started && buffered < PREFILL)) {
                        wait(20);
                        continue;
                    }
                    started = true;
                    int s = nextSeq & (RING - 1);
                    boolean jitterFull = buffered > PREFILL * 4;
                    boolean outputFull = outMs > MAX_OUTPUT_MS && buffered > 0;
                    if ((jitterFull || outputFull) && slots[s] != null && slotSeq[s] == nextSeq) {
                        // Sound is falling behind (sender's clock a hair fast, or a Wi-Fi burst filled the output):
                        // drop one 11 ms packet to pull the delay back.
                        slots[s] = null;
                        buffered--;
                        nextSeq = (nextSeq + 1) & 0xffff;
                        if (outputFull) statOutputTrimmed++; else statTrimmed++;
                        continue;
                    }
                    if (slots[s] != null && slotSeq[s] == nextSeq) {
                        frame = slots[s];
                        slots[s] = null;
                        buffered--;
                        nextSeq = (nextSeq + 1) & 0xffff;
                    } else if (buffered == 0) {
                        started = false;                           // ran dry: refill before resuming, no stutter
                        wait(20);
                        continue;
                    } else {
                        int behind = diff(newestSeq, nextSeq);
                        if (behind >= MAX_WAIT) {                  // gave it long enough: skip it
                            statLost++;
                            nextSeq = (nextSeq + 1) & 0xffff;
                            continue;
                        }
                        if (requestedUpTo < 0 || diff(nextSeq, requestedUpTo) > 0) {
                            int count = 1;                         // request the whole gap once
                            while (count < behind && slots[(nextSeq + count) & (RING - 1)] == null) count++;
                            requestResend(nextSeq, count);
                            requestedUpTo = (nextSeq + count - 1) & 0xffff;
                        }
                        wait(3);
                        continue;
                    }
                }
                decodeAndPlay(frame, info);

                long now = System.currentTimeMillis();
                if (now - lastStats > 10_000) {
                    lastStats = now;
                    Log.i(AirPlayServer.TAG, "audio: buffered=" + buffered + " lost=" + statLost + " resent=" + statResent
                            + " late=" + statLate + " foreign=" + statForeign + " trimmed=" + statTrimmed + "+" + statOutputTrimmed
                            + " output=" + outputQueuedMs() + "ms underruns=" + track.getUnderrunCount());
                }
            }
        } catch (InterruptedException e) {
            Log.d("AirPlayRx", "Audio playback thread interrupted", e);
        } catch (Exception e) {
            Log.e(AirPlayServer.TAG, "audio playback error", e);
        } finally {
            try { codec.stop(); codec.release(); } catch (Exception e) { Log.d("AirPlayRx", "Could not stop or release audio codec", e); }
            try { track.stop(); track.release(); } catch (Exception e) { Log.d("AirPlayRx", "Could not stop or release audio track", e); }
        }
    }

    private void decodeAndPlay(byte[] frame, MediaCodec.BufferInfo info) {
        int in = codec.dequeueInputBuffer(50_000);         // wait rather than drop
        if (in >= 0) {
            ByteBuffer b = codec.getInputBuffer(in);
            b.clear();
            b.put(frame);
            codec.queueInputBuffer(in, 0, frame.length, 0, 0);
        }
        int out;
        while ((out = codec.dequeueOutputBuffer(info, 2_000)) >= 0) {
            if (info.size > 0) {
                ByteBuffer pcm = codec.getOutputBuffer(out);
                byte[] chunk = new byte[info.size];
                pcm.position(info.offset);
                pcm.get(chunk);
                int n = track.write(chunk, 0, chunk.length);       // blocks: paces playback in real time
                if (n > 0) framesWritten += n / 4;
                if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) track.play();
            }
            codec.releaseOutputBuffer(out, false);
        }
    }
}
