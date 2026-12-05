package com.homeswitch.tv;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import com.homeswitch.performance.PerformanceLink;

import java.util.ArrayList;
import java.util.List;

/** Settings from the launcher (signature-protected): Control Center options, or the profile list. */
public class ConfigReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (PerformanceLink.SWITCH_IDLE.equals(i.getAction()) || PerformanceLink.SWITCH_TRIM.equals(i.getAction())) {
            if (!isOrderedBroadcast() || !HomeKeyService.quiet(c)) return;
            if (PerformanceLink.SWITCH_TRIM.equals(i.getAction())) {
                int before = SwitcherActivity.cacheBytes();
                SwitcherActivity.trimCaches(true);
                int after = SwitcherActivity.cacheBytes();
                android.util.Log.i("HomeSwitch", "UI cache trim bytes " + before + " to " + after);
                setResultData("UI cache bytes " + before + " → " + after);
            }
            setResultCode(Activity.RESULT_OK);
            return;
        }
        if ("com.homeswitch.tv.APEX_RECENTS".equals(i.getAction())) {
            if (!isOrderedBroadcast()) return;
            List<String> recents = new ArrayList<>(2);
            PackageManager pm = c.getPackageManager();
            for (String pkg : HomeKeyService.load(c.getSharedPreferences(HomeKeyService.PREFS, Context.MODE_PRIVATE))) {
                if (HomeKeyService.launchIntent(pm, pkg) != null) recents.add(pkg);
                if (recents.size() == 2) break;
            }
            setResultData(String.join(",", recents));
            setResultCode(Activity.RESULT_OK);
            return;
        }
        if ("com.homeswitch.tv.STATUS".equals(i.getAction())) { Notices.update(c, i); return; }
        if ("com.homeswitch.tv.PROFILES".equals(i.getAction())) {
            c.getSharedPreferences("profiles", Context.MODE_PRIVATE).edit()
                    .putString("list", i.getStringExtra("profiles"))
                    .putString("current", i.getStringExtra("current"))
                    .apply();
            return;
        }
        c.getSharedPreferences("cc", Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", i.getBooleanExtra("cc_enabled", true))
                .putInt("holdMs", i.getIntExtra("cc_hold_ms", 2000))
                .apply();
    }
}
