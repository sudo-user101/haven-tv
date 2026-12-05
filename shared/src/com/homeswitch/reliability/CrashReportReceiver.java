package com.homeswitch.reliability;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.util.List;

public final class CrashReportReceiver extends BroadcastReceiver {
    public static final String ACTION = "com.homeswitch.haven.CRASH_REPORT";
    public static final String CONTROL = "com.homeswitch.permission.CONTROL";

    @Override public void onReceive(Context context, Intent intent) {
        if (!ACTION.equals(intent.getAction()) || !isOrderedBroadcast()) return;
        try {
            List<String> records = CrashLog.read(new File(context.getFilesDir(), "crashes.log"));
            if (records.isEmpty()) return;
            setResultData(android.text.TextUtils.join("\n", records));
        } catch (IOException error) {
            Log.w("HavenCrash", "Could not read crash log", error);
        }
    }
}
