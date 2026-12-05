package com.homeswitch.apex;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import com.homeswitch.apps.AppsPress;

import java.util.UUID;

/** Forwards the ADB shell's button event with Apex's launcher CONTROL permission. */
public final class AppsButtonActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        long pressedAt = SystemClock.elapsedRealtime();
        finish();
        overridePendingTransition(0, 0);
        try {
            Log.i("Apex", "All Apps button forwarding to Home Switch");
            sendBroadcast(new Intent(AppsPress.REQUEST).setPackage("com.homeswitch.tv")
                    .putExtra(AppsPress.ID, UUID.randomUUID().toString())
                    .putExtra(AppsPress.TIME, pressedAt)
                    .putExtra(AppsPress.INPUT_TIME, getIntent().getLongExtra(AppsPress.INPUT_TIME, pressedAt))
                    .putExtra(AppsPress.SOURCE, "watcher"), AppsPress.CONTROL);
        } catch (RuntimeException e) {
            Log.w("Apex", "Could not open All Apps", e);
        }
    }
}
