package com.homeswitch.airplay;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Hardware H.264 decoding onto the mirroring screen's Surface.
 * Frames that arrive before the screen is ready are held (from the last codec config),
 * so the first keyframe is never lost.
 */
final class VideoRenderer {

    interface SizeListener { void onVideoSize(int width, int height); }

    private static final VideoRenderer INSTANCE = new VideoRenderer();
    static VideoRenderer get() { return INSTANCE; }

    private Surface surface;
    private SizeListener sizeListener;
    private MediaCodec codec;
    private byte[] sps, pps;
    private final ArrayDeque<byte[]> held = new ArrayDeque<>();
    private final ArrayDeque<Long> heldPts = new ArrayDeque<>();

    /** Frames are shown this long after their timeline position, which absorbs Wi-Fi bursts. */
    private static final long LATENCY_NS = 70_000_000L;
    private static final long MAX_LATENCY_NS = 160_000_000L;
    private long anchorRemoteNs = -1, anchorLocalNs, extraNs;
    private Thread drain;

    synchronized void setSurface(Surface s, SizeListener l) {
        surface = s;
        sizeListener = l;
        if (s == null) { releaseCodec(); return; }
        if (sps != null) {
            createCodec();
            while (!held.isEmpty()) queue(held.poll(), heldPts.poll());
        }
    }

    synchronized void onCodecConfig(byte[] newSps, byte[] newPps) {
        boolean changed = sps == null || !Arrays.equals(sps, newSps) || !Arrays.equals(pps, newPps);
        sps = newSps;
        pps = newPps;
        held.clear();
        heldPts.clear();
        if (changed && surface != null) {
            releaseCodec();
            createCodec();
        }
    }

    // ---- decoder error recovery ----
    /** After a decoder failure, frames are dropped until the next keyframe (IDR) so the picture never smears. */
    private boolean needKeyframe, skipHoldingFrames;
    private int recoveries;
    private long recoveryWindowStart;
    private static final int MAX_RECOVERIES = 5;              // per minute; beyond that, give up until the next session
    private static final long RECOVERY_WINDOW_MS = 60_000L;

    synchronized void onFrame(byte[] frame, long ptsNs) {
        if (codec == null) {
            if (surface != null && sps != null && recoveryAllowed()) {
                Log.w(AirPlayServer.TAG, "video decoder missing; recreating");
                createCodec();
                needKeyframe = true;
            }
            if (codec == null) {
                if (!skipHoldingFrames && held.size() < 240) { held.add(frame); heldPts.add(ptsNs); }
                return;
            }
        }
        if (needKeyframe) {
            if (!containsIdr(frame)) return;
            needKeyframe = false;
            Log.i(AirPlayServer.TAG, "video decoder recovered at keyframe");
        }
        queue(frame, ptsNs);
    }

    private boolean recoveryAllowed() {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - recoveryWindowStart > RECOVERY_WINDOW_MS) { recoveryWindowStart = now; recoveries = 0; }
        if (recoveries >= MAX_RECOVERIES) return false;
        recoveries++;
        return true;
    }

    /** Called with the lock held when the decoder throws: rebuild it from the last SPS/PPS. */
    private void recover(Exception e) {
        Log.w(AirPlayServer.TAG, "video decoder failed (" + e + "); restarting it");
        releaseCodec();
        if (surface != null && sps != null && recoveryAllowed()) {
            createCodec();
            needKeyframe = true;
        } else if (recoveries >= MAX_RECOVERIES) {
            Log.e(AirPlayServer.TAG, "video decoder keeps failing; giving up for this session");
        }
    }

    /** True if an Annex-B frame (start codes) contains an IDR slice (NAL type 5). */
    static boolean containsIdr(byte[] f) {
        for (int i = 0; i + 4 < f.length; i++) {
            if (f[i] == 0 && f[i + 1] == 0 && f[i + 2] == 1 && (f[i + 3] & 0x1f) == 5) return true;
        }
        return false;
    }

    synchronized void trimMemory() {
        held.clear();
        heldPts.clear();
        skipHoldingFrames = true;
        if (codec == null) needKeyframe = true;
    }

    synchronized void reset() {
        releaseCodec();
        sps = null;
        pps = null;
        held.clear();
        heldPts.clear();
        anchorRemoteNs = -1;
        extraNs = 0;
        needKeyframe = skipHoldingFrames = false;
        recoveries = 0;
    }

    private MediaFormat format(boolean realtimeHints) {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1920, 1080);
        f.setByteBuffer("csd-0", ByteBuffer.wrap(MirrorStream.concat(MirrorStream.START, sps)));
        f.setByteBuffer("csd-1", ByteBuffer.wrap(MirrorStream.concat(MirrorStream.START, pps)));
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024);
        f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
        if (realtimeHints) {
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);           // real-time: decode each frame as soon as it arrives
            f.setInteger(MediaFormat.KEY_OPERATING_RATE, 60);
        }
        return f;
    }

    private void createCodec() {
        try {
            MediaCodec made;
            try {
                made = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
                made.configure(format(true), surface, null, 0);
            } catch (Exception hintsRejected) {               // some decoders refuse the hints: plain settings then
                Log.w(AirPlayServer.TAG, "decoder refused real-time hints (" + hintsRejected + "); using defaults");
                made = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
                made.configure(format(false), surface, null, 0);
            }
            final MediaCodec c = made;
            c.start();
            codec = c;
            drain = new Thread(new Runnable() {
                @Override public void run() { drainLoop(c); }
            }, "airplay-video-out");
            drain.start();
            Log.i(AirPlayServer.TAG, "video decoder started: " + c.getName());
        } catch (Exception e) {
            Log.e(AirPlayServer.TAG, "video decoder failed", e);
            codec = null;
        }
    }

    // ---- decoder latency, logged every 300 frames (time from handing a frame in to it coming out) ----
    private final java.util.HashMap<Long, Long> queuedAt = new java.util.HashMap<>();
    private long latSumNs, latMaxNs;
    private int latCount;

    private void noteQueued(long ptsUs) {
        synchronized (queuedAt) {
            if (queuedAt.size() > 120) queuedAt.clear();
            queuedAt.put(ptsUs, System.nanoTime());
        }
    }

    private void noteDecoded(long ptsUs) {
        Long t0;
        synchronized (queuedAt) { t0 = queuedAt.remove(ptsUs); }
        if (t0 == null) return;
        long d = System.nanoTime() - t0;
        latSumNs += d;
        latMaxNs = Math.max(latMaxNs, d);
        if (++latCount == 300) {
            Log.i(AirPlayServer.TAG, "video decode latency: avg " + latSumNs / latCount / 1_000_000 + " ms, max " + latMaxNs / 1_000_000 + " ms");
            latSumNs = latMaxNs = 0;
            latCount = 0;
        }
    }

    private void queue(byte[] frame, long ptsNs) {
        try {
            int idx = codec.dequeueInputBuffer(100_000);
            if (idx < 0) { Log.w(AirPlayServer.TAG, "decoder busy, frame dropped"); return; }
            ByteBuffer buf = codec.getInputBuffer(idx);
            buf.clear();
            if (frame.length > buf.capacity()) { codec.queueInputBuffer(idx, 0, 0, 0, 0); return; }
            buf.put(frame);
            codec.queueInputBuffer(idx, 0, frame.length, ptsNs / 1000, 0);
            noteQueued(ptsNs / 1000);
        } catch (IllegalStateException e) {   // includes MediaCodec.CodecException
            recover(e);
        }
    }

    private void drainLoop(MediaCodec c) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            int idx;
            try {
                idx = c.dequeueOutputBuffer(info, 50_000);
            } catch (IllegalStateException e) {
                synchronized (this) {
                    // Released by us (normal), or the decoder hit an error: then rebuild it.
                    if (codec == c) recover(e);
                }
                return;
            }
            if (idx >= 0) {
                // Show each frame as soon as it's decoded. (Holding frames to smooth timing overflowed the
                // display queue at 60 fps from a Mac and stalled the decoder: black screen.)
                noteDecoded(info.presentationTimeUs);
                try { c.releaseOutputBuffer(idx, true); }
                catch (IllegalStateException e) { return; }
            } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat f = c.getOutputFormat();
                int w = f.getInteger(MediaFormat.KEY_WIDTH), h = f.getInteger(MediaFormat.KEY_HEIGHT);
                if (f.containsKey("crop-right") && f.containsKey("crop-left")) {
                    w = f.getInteger("crop-right") - f.getInteger("crop-left") + 1;
                    h = f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1;
                }
                Log.i(AirPlayServer.TAG, "video size " + w + "x" + h);
                SizeListener l = sizeListener;
                if (l != null) l.onVideoSize(w, h);
            }
            synchronized (this) { if (codec != c) return; }
        }
    }

    /**
     * Maps the sender's frame time onto our clock: anchor on the first frame, then show
     * each frame LATENCY after its place on the sender's timeline. Late frames nudge the
     * latency up a little (never above MAX); a big jump (pause, new stream) re-anchors.
     */
    private long presentAt(long remoteNs) {
        long now = System.nanoTime();
        if (anchorRemoteNs < 0) { anchorRemoteNs = remoteNs; anchorLocalNs = now; }
        long target = anchorLocalNs + (remoteNs - anchorRemoteNs) + LATENCY_NS + extraNs;
        if (target - now > 1_000_000_000L || now - target > 500_000_000L) {
            anchorRemoteNs = remoteNs;
            anchorLocalNs = now;
            target = now + LATENCY_NS + extraNs;
        } else if (target < now) {
            if (extraNs < MAX_LATENCY_NS - LATENCY_NS) extraNs += 4_000_000L; // arrived late: add a little headroom
            target = now;
        }
        return target;
    }

    private void releaseCodec() {
        MediaCodec c = codec;
        codec = null;
        if (c != null) {
            try { c.stop(); } catch (Exception e) { Log.d("AirPlayRx", "Could not stop video codec", e); }
            try { c.release(); } catch (Exception e) { Log.d("AirPlayRx", "Could not release video codec", e); }
        }
    }
}
