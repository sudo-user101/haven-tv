package com.homeswitch.airplay;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** AirPlay On/Off and TV name, sent from the Settings app (signature-protected). Restarts the receiver. */
public class ConfigReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        boolean enabled = i.getBooleanExtra("enabled", true);
        String name = i.getStringExtra("name");
        android.content.SharedPreferences.Editor e = c.getSharedPreferences("identity", Context.MODE_PRIVATE).edit();
        if (name != null && !name.trim().isEmpty()) e.putString("name", name.trim());
        if (i.hasExtra("requireCode")) e.putBoolean("requireCode", i.getBooleanExtra("requireCode", false));
        if (i.getBooleanExtra("forgetDevices", false)) e.remove("allowedKeys");
        e.putBoolean("enabled", enabled).commit();
        c.stopService(new Intent(c, ReceiverService.class));
        if (enabled) ReceiverService.start(c);
    }
}
