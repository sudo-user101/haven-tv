package com.homeswitch.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

import com.homeswitch.performance.PerformanceLink;

import java.io.File;

/** Signature-only access to Home's idle state and regenerable artwork. */
public final class ApexReceiver extends BroadcastReceiver {
    private static boolean quiet(Context c) {
        PowerManager power = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return power != null && (!power.isInteractive() || HomeActivity.apexIdle);
    }

    @Override public void onReceive(final Context c, Intent i) {
        if (!isOrderedBroadcast()) return;
        if (PerformanceLink.HOME_IDLE.equals(i.getAction())) {
            if (HomeActivity.apexQuietDock()) setResultCode(Activity.RESULT_OK);
            return;
        }
        if (PerformanceLink.HOME_TRIM.equals(i.getAction())) {
            String result = HomeActivity.apexTrimRenderer();
            if (result != null) {
                setResultCode(Activity.RESULT_OK);
                setResultData(result);
            }
            return;
        }
        if ("com.homeswitch.launcher.APEX_IDLE".equals(i.getAction())) {
            if (HomeActivity.apexIdle) setResultCode(Activity.RESULT_OK);
            return;
        }
        if (!"com.homeswitch.launcher.APEX_TRIM_ARTWORK".equals(i.getAction()) || !quiet(c)) return;
        final PendingResult work = goAsync();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final File files = c.getFilesDir();
                    long before = files.getUsableSpace();
                    if (before >= ArtworkStorage.MIN_FREE) return;
                    if (!ArtworkStorage.trim(files, new java.util.function.BooleanSupplier() {
                        @Override public boolean getAsBoolean() { return quiet(c); }
                    })) return;
                    work.setResultData(before + "," + files.getUsableSpace());
                    work.setResultCode(Activity.RESULT_OK);
                } finally {
                    work.finish();
                }
            }
        }, "apex-artwork-trim").start();
    }
}
