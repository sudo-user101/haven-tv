package com.homeswitch.apex;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import com.homeswitch.performance.PerformanceLink;

import java.io.IOException;

public final class PerformanceService extends Service {
    private static final String CHANNEL = "performance";
    private HandlerThread checks, maintenance, diagnostics, airPlayThread;
    private Handler checkHandler, maintenanceHandler, diagnosticHandler, airPlayHandler;
    private final Handler mainHandler = new Handler(android.os.Looper.getMainLooper());
    private AdbShell sh;
    private TelevisionPerformance television;
    private AirPlayWatch airPlay;
    private int queuedRendererSamples;
    private final BroadcastReceiver rendererEvents = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            final String event = i.getStringExtra("event");
            if (event == null || !event.matches("preview-(web|native)|full-enter|second-(native-)?(create|destroy)|recycle-(before|after)")) return;
            final long at = i.getLongExtra("at", SystemClock.elapsedRealtime());
            if (queuedRendererSamples >= 8) {
                Log.i("Apex", "renderer event=" + event + " atMs=" + at + " pid=unknown pssKb=unknown queue=busy");
                return;
            }
            queuedRendererSamples++;
            diagnosticHandler.post(new Runnable() {
                @Override public void run() {
                    try { television.logRendererEvent(event, at); }
                    catch (RuntimeException e) {
                        Log.i("Apex", "renderer event=" + event + " atMs=" + at + " pid=unknown pssKb=unknown");
                    } finally { mainHandler.post(new Runnable() {
                        @Override public void run() { queuedRendererSamples--; }
                    }); }
                }
            });
        }
    };
    private volatile boolean running;

    private final Runnable checkAirPlay = new Runnable() {
        @Override public void run() {
            if (!running) return;
            try {
                airPlay.whitelist();
                airPlay.sample();
            } catch (RuntimeException e) {
                Log.w("Apex", "AirPlay check failed", e);
            }
        }
    };

    static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, PerformanceService.class));
        } catch (IllegalStateException e) {
            Log.w("Apex", "Android deferred the performance service", e);
        }
    }

    private final BroadcastReceiver triggers = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) {
                checkHandler.post(new Runnable() {
                    @Override public void run() {
                        checkHandler.removeCallbacks(check);
                        television.screenOff();
                    }
                });
            }
            if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) {
                checkHandler.post(new Runnable() {
                    @Override public void run() {
                        checkHandler.removeCallbacks(check);
                        check.run();
                    }
                });
            }
            if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())
                    || (i.getData() != null && Performance.HAVEN.contains(i.getData().getSchemeSpecificPart()))) {
                requestMaintenance();
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Apex performance", NotificationManager.IMPORTANCE_LOW));
        startForeground(402, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("Apex performance")
                .setContentText("Monitoring Haven and waiting for quiet maintenance periods")
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, ApexActivity.class),
                        PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true).build());
        running = true;
        sh = AdbShell.get(this);
        television = new TelevisionPerformance(getApplicationContext(), sh);
        checks = new HandlerThread("apex-performance");
        checks.start();
        checkHandler = new Handler(checks.getLooper());
        diagnostics = new HandlerThread("apex-diagnostics");
        diagnostics.start();
        diagnosticHandler = new Handler(diagnostics.getLooper());
        airPlayThread = new HandlerThread("apex-airplay");
        airPlayThread.start();
        airPlayHandler = new Handler(airPlayThread.getLooper());
        airPlay = new AirPlayWatch(getApplicationContext(), sh, airPlayHandler);
        airPlayHandler.post(new Runnable() {
            @Override public void run() {
                if (!running) return;
                try { airPlay.whitelist(); }
                catch (RuntimeException e) { Log.w("Apex", "AirPlay whitelist check failed", e); }
            }
        });
        registerReceiver(rendererEvents, new IntentFilter(PerformanceLink.RENDERER_EVENT),
                "com.homeswitch.permission.CONTROL", null);
        maintenance = new HandlerThread("apex-maintenance");
        maintenance.start();
        maintenanceHandler = new Handler(maintenance.getLooper());
        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        screen.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(triggers, screen);
        IntentFilter packages = new IntentFilter(Intent.ACTION_PACKAGE_REPLACED);
        packages.addDataScheme("package");
        registerReceiver(triggers, packages);
        checkHandler.post(check);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        requestMaintenance();
        return START_STICKY;
    }

    private void requestMaintenance() {
        maintenanceHandler.removeCallbacks(maintain);
        maintenanceHandler.post(maintain);
    }

    private final Runnable maintain = new Runnable() {
        @Override public void run() {
            if (!running) return;
            AdbShell session = null;
            try {
                Context app = getApplicationContext();
                if (!Performance.probe(app, sh)) return;
                session = sh.separateSession();
                new Performance(app, session).maintain();
            } catch (IOException | RuntimeException e) {
                Log.w("Apex", "Performance maintenance failed", e);
            } finally {
                if (session != null) session.close();
            }
        }
    };

    private final Runnable check = new Runnable() {
        @Override public void run() {
            if (!running) return;
            Context app = getApplicationContext();
            if (Performance.screenOff(app)) return;
            long next = SystemClock.uptimeMillis() + Performance.MINUTE;
            try {
                if (Performance.probe(app, sh)) {
                    if (television.untilNextSample() == 0) airPlayHandler.post(checkAirPlay);
                    television.sampleIfDue();
                    next = Math.min(next, SystemClock.uptimeMillis() + television.untilNextSample());
                    new MemoryGuard(app, sh).check();
                }
            } catch (RuntimeException e) {
                Log.w("Apex", "Performance check failed", e);
            } finally {
                if (running && !Performance.screenOff(app)) checkHandler.postAtTime(this, next);
            }
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onDestroy() {
        running = false;
        unregisterReceiver(triggers);
        unregisterReceiver(rendererEvents);
        diagnostics.quit();
        diagnostics.interrupt();
        airPlayThread.quit();
        airPlayThread.interrupt();
        checks.quit();
        maintenance.quit();
        checks.interrupt();
        maintenance.interrupt();
        super.onDestroy();
    }
}
