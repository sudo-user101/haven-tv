package com.homeswitch.launcher;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.InterruptedIOException;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Workers {
    static final ExecutorService PLAYER_INFO = Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
        @Override public Thread newThread(final Runnable task) {
            return new Thread(new Runnable() { @Override public void run() {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                task.run();
            } }, "HavenPlayerInfo");
        }
    });
    static final ExecutorService IO = Executors.newFixedThreadPool(2);
    static final ExecutorService MUSIC_VIDEO = Executors.newSingleThreadExecutor();
    static final ExecutorService NETWORK = Executors.newFixedThreadPool(3);
    static final ExecutorService TRAILERS = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ArrayDeque<Runnable> BULK = new ArrayDeque<>();
    private static final ThreadLocal<Boolean> IS_BULK = new ThreadLocal<>();
    private static final Object ACTIVITY = new Object();
    private static volatile long keysUntil;
    private static volatile boolean preview, lowPower;
    private static boolean running;

    private static final Runnable DRAIN = new Runnable() {
        @Override public void run() {
            if (running || BULK.isEmpty()) return;
            if (preview || lowPower) return;
            long remaining = keysUntil - SystemClock.uptimeMillis();
            if (remaining > 0) {
                MAIN.postDelayed(this, remaining);
                return;
            }
            final Runnable next = BULK.removeFirst();
            running = true;
            NETWORK.execute(new Runnable() {
                @Override public void run() {
                    IS_BULK.set(true);
                    try { next.run(); }
                    finally {
                        IS_BULK.remove();
                        MAIN.post(new Runnable() {
                            @Override public void run() {
                                running = false;
                                DRAIN.run();
                            }
                        });
                    }
                }
            });
        }
    };

    private Workers() {}

    static void bulk(final Runnable task) {
        MAIN.post(new Runnable() {
            @Override public void run() {
                BULK.addLast(task);
                MAIN.removeCallbacks(DRAIN);
                DRAIN.run();
            }
        });
    }

    static boolean interactive() { return SystemClock.uptimeMillis() < keysUntil; }

    static void keyPressed() { keysUntil = SystemClock.uptimeMillis() + 3000; }

    static void preview(boolean active) {
        synchronized (ACTIVITY) {
            preview = active;
            ACTIVITY.notifyAll();
        }
        if (!active) {
            MAIN.removeCallbacks(DRAIN);
            MAIN.post(DRAIN);
        }
    }

    static boolean lowPower() { return lowPower; }

    static void lowPower(boolean active) {
        synchronized (ACTIVITY) {
            lowPower = active;
            ACTIVITY.notifyAll();
        }
        MAIN.removeCallbacks(DRAIN);
        if (!active) MAIN.post(DRAIN);
    }

    // Let an in-flight response finish, then park workers before opening another connection.
    static void waitForNetworkWindow() throws InterruptedIOException { waitForWindow(true); }

    static void waitForBulkWindow() throws InterruptedIOException {
        if (IS_BULK.get() != null) waitForWindow(false);
    }

    private static void waitForWindow(boolean openingConnection) throws InterruptedIOException {
        boolean bulk = IS_BULK.get() != null;
        synchronized (ACTIVITY) {
            while (true) {
                boolean parked = (openingConnection && lowPower) || (bulk && preview);
                long remaining = bulk ? keysUntil - SystemClock.uptimeMillis() : 0;
                if (!parked && remaining <= 0) return;
                if (Looper.myLooper() == Looper.getMainLooper()) throw new InterruptedIOException("Network paused");
                try { ACTIVITY.wait(parked ? 0 : remaining); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException();
                }
            }
        }
    }
}
