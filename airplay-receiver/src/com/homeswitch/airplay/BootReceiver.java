package com.homeswitch.airplay;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Starts the receiver at boot, and on demand via the START action (used from ADB). Other actions are ignored. */
public class BootReceiver extends BroadcastReceiver {
    static final String START = "com.homeswitch.airplay.START";

    @Override public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !START.equals(a)) {
            Log.w(AirPlayServer.TAG, "ignored unexpected broadcast: " + a);
            return;
        }
        if (START.equals(a) && i.getBooleanExtra("apexHealthCheck", false) && ReceiverService.activeSession()) return;
        if (c.getSharedPreferences("identity", Context.MODE_PRIVATE).getBoolean("enabled", true)) ReceiverService.start(c);
    }
}
