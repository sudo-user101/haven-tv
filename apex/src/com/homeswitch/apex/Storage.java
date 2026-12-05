package com.homeswitch.apex;

import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.app.usage.ExternalStorageStats;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.os.Process;
import android.os.StatFs;
import android.os.storage.StorageManager;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** What's using the TV's storage, what can safely go, and the clean-up itself. */
final class Storage {

    static final long LARGE_FILE = 25L << 20;

    static final class AppSize {
        String pkg, label;
        long app, data, cache;
        boolean system, enabled;
        long total() { return app + data; }   // data already includes cache
    }

    // ---- results of the last scan ------------------------------------------------------
    volatile long total, free;
    volatile long apps, data, cache, media;     // -1 = unknown (no usage access)
    volatile boolean usageAccess, filesAccess;
    final List<AppSize> appList = new ArrayList<>();
    volatile long scannedAt;
    volatile boolean scanning;

    private final Context ctx;
    Storage(Context c) { ctx = c.getApplicationContext(); }

    static long[] freeTotal() {
        StatFs s = new StatFs(Environment.getDataDirectory().getPath());
        return new long[]{s.getAvailableBytes(), s.getTotalBytes()};
    }

    // ---- scan --------------------------------------------------------------------------

    /** App sizes (needs usage access) and whether Apex may read shared storage. Junk lives in Cleaner. */
    void scan(AdbShell sh) {
        scanning = true;
        try {
            long[] ft = freeTotal();
            free = ft[0]; total = ft[1];
            List<AppSize> list = scanApps();
            filesAccess = Environment.isExternalStorageManager();
            synchronized (this) { appList.clear(); appList.addAll(list); }
            scannedAt = System.currentTimeMillis();
        } finally {
            scanning = false;
        }
    }

    synchronized void trimMemory() {
        appList.clear();
        scannedAt = 0;
    }

    private List<AppSize> scanApps() {
        List<AppSize> list = new ArrayList<>();
        PackageManager pm = ctx.getPackageManager();
        StorageStatsManager ssm = (StorageStatsManager) ctx.getSystemService(Context.STORAGE_STATS_SERVICE);
        long sa = 0, sd = 0, sc = 0;
        usageAccess = true;
        for (ApplicationInfo ai : pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)) {
            AppSize a = new AppSize();
            a.pkg = ai.packageName;
            a.system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            a.enabled = ai.enabled;
            try {
                StorageStats st = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, ai.packageName, Process.myUserHandle());
                a.app = st.getAppBytes(); a.data = st.getDataBytes(); a.cache = st.getCacheBytes();
            } catch (SecurityException e) {
                usageAccess = false;
                break;
            } catch (Exception e) {
                continue;
            }
            a.label = String.valueOf(pm.getApplicationLabel(ai));
            // System apps' code lives on the read-only system partition unless updated.
            if (a.system && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0) a.app = 0;
            sa += a.app; sd += a.data - a.cache; sc += a.cache;
            list.add(a);
        }
        if (!usageAccess) { apps = data = cache = media = -1; list.clear(); return list; }
        apps = sa; data = sd; cache = sc;
        try {
            ExternalStorageStats ex = ssm.queryExternalStatsForUser(StorageManager.UUID_DEFAULT, Process.myUserHandle());
            media = ex.getTotalBytes();
        } catch (Exception e) { media = -1; }
        Collections.sort(list, new java.util.Comparator<AppSize>() { @Override public int compare(AppSize a, AppSize b) { return Long.compare(b.total(), a.total()); } });
        return list;
    }

    // ---- history -----------------------------------------------------------------------

    static void record(Context c, long freed, boolean auto) {
        prefs(c).edit().putLong("clean_at", System.currentTimeMillis()).putLong("clean_freed", freed)
                .putBoolean("clean_auto", auto).apply();
    }

    static boolean autoClean(Context c) { return prefs(c).getBoolean("auto_clean", true); }
    static void setAutoClean(Context c, boolean on) { prefs(c).edit().putBoolean("auto_clean", on).apply(); }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("apex", Context.MODE_PRIVATE); }

    static String size(long b) {
        if (b < 0) return "—";
        if (b < 1024 * 1024) return Math.max(0, b / 1024) + " KB";
        if (b < 1024L * 1024 * 1024) return (b >> 20) + " MB";
        return String.format(Locale.US, "%.1f GB", b / (1024.0 * 1024 * 1024));
    }
}
