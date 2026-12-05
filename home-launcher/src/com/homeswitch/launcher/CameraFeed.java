package com.homeswitch.launcher;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.SystemClock;
import java.io.IOException;

/** Three small buffers at most: the displayed frame, a pending frame and a reusable buffer. */
final class CameraFeed implements Runnable, Mjpeg.Frame {
    interface Listener { void frame(Bitmap image); }

    private final Handler handler;
    private final HomeAssistant server;
    private final String camera;
    private final Listener listener;
    private final java.util.concurrent.Future<?> worker;
    private Bitmap displayed, pending, spare;
    private long nextFrame;
    private volatile boolean closed;
    private final Runnable deliver = new Runnable() {
        @Override public void run() {
            synchronized (CameraFeed.this) {
                if (closed || pending == null) return;
                spare = displayed;
                displayed = pending;
                pending = null;
                listener.frame(displayed);
            }
        }
    };

    CameraFeed(Handler handler, HomeAssistant server, String camera, Listener listener) {
        this.handler = handler;
        this.server = server;
        this.camera = camera;
        this.listener = listener;
        worker = Workers.NETWORK.submit(this);
    }

    @Override public void run() {
        try { server.camera(camera, true, this); }
        catch (IOException ignored) { }
        int failures = 0;
        while (!closed) {
            long started = SystemClock.uptimeMillis();
            try { server.camera(camera, false, this); failures = 0; }
            catch (IOException ignored) { failures++; }
            long delay = failures == 0 ? 700 : Backoff.delayAfter(failures, 1_000, 15_000);
            try { Thread.sleep(Math.max(0, started + delay - SystemClock.uptimeMillis())); }
            catch (InterruptedException ignored) { return; }
        }
    }

    @Override public boolean read(byte[] bytes, int length) {
        if (closed) return false;
        long now = SystemClock.uptimeMillis();
        if (now < nextFrame) return true;
        nextFrame = now + 167;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return true;
        int largest = Math.max(options.outWidth, options.outHeight);
        options.inSampleSize = 1;
        while (largest / options.inSampleSize > 510) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        options.inMutable = true;
        synchronized (this) {
            if (closed) return false;
            if (pending != null) return true;
            options.inBitmap = spare;
            spare = null;
        }
        Bitmap decoded;
        try { decoded = BitmapFactory.decodeByteArray(bytes, 0, length, options); }
        catch (IllegalArgumentException incompatible) {
            options.inBitmap = null;
            decoded = BitmapFactory.decodeByteArray(bytes, 0, length, options);
        }
        if (decoded == null) return true;
        synchronized (this) {
            if (closed) return false;
            pending = decoded;
            handler.post(deliver);
        }
        return true;
    }

    void close() {
        synchronized (this) {
            closed = true;
            handler.removeCallbacks(deliver);
            displayed = pending = spare = null;
        }
        worker.cancel(true);
        server.cancel();
    }
}
