package com.homeswitch.reliability;

import android.app.Application;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;

public class HavenApplication extends Application {
    private boolean crashedLastSession;

    @Override public void onCreate() {
        super.onCreate();
        final File marker = new File(getFilesDir(), "crashed");
        crashedLastSession = marker.exists();
        if (crashedLastSession) marker.delete();
        final File log = new File(getFilesDir(), "crashes.log");
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread thread, Throwable error) {
                try {
                    try (FileOutputStream out = new FileOutputStream(marker)) { out.write(1); }
                    String record = CrashLog.record(thread, error);
                    Log.e("HavenCrash", record.replace('\t', '\n'));
                    CrashLog.append(log, record);
                } catch (Throwable failure) {
                    Log.e("HavenCrash", "Could not record crash", failure);
                } finally {
                    if (previous != null) previous.uncaughtException(thread, error);
                }
            }
        });
    }

    public static boolean runningLow(int level) {
        return level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL
                || level >= TRIM_MEMORY_BACKGROUND;
    }

    public boolean crashedLastSession() { return crashedLastSession; }
}
