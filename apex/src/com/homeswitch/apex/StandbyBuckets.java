package com.homeswitch.apex;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class StandbyBuckets {
    static Set<String> restricted(Context c) {
        return new HashSet<>(Performance.prefs(c).getStringSet("restricted", Collections.<String>emptySet()));
    }

    static List<ApplicationInfo> apps(final PackageManager pm) {
        List<ApplicationInfo> apps = new ArrayList<>();
        for (ApplicationInfo app : pm.getInstalledApplications(0)) {
            if (!eligible(app)) continue;
            apps.add(app);
        }
        Collections.sort(apps, new Comparator<ApplicationInfo>() {
            @Override public int compare(ApplicationInfo a, ApplicationInfo b) {
                return a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString());
            }
        });
        return apps;
    }

    private static boolean eligible(ApplicationInfo app) {
        return app.uid >= 10_000 && app.uid <= 19_999 && !app.packageName.startsWith("com.homeswitch.");
    }

    static synchronized String set(Context c, AdbShell sh, String pkg, boolean restrict) {
        try {
            if (!eligible(c.getPackageManager().getApplicationInfo(pkg, 0))) return "App cannot change standby bucket";
        } catch (PackageManager.NameNotFoundException e) {
            return "App is no longer installed";
        }
        if (!Performance.probe(c, sh)) return "Needs network ADB";
        String before = bucket(sh, pkg);
        if (before == null) return "Could not read Android’s standby bucket";
        String target = restrict ? "restricted" : "active";
        String output = Performance.mutate(sh, "am set-standby-bucket --user 0 " + AdbShell.q(pkg) + " " + target, 5000);
        String after = bucket(sh, pkg);
        boolean verified = target.equals(after);
        if (verified) {
            Set<String> restricted = restricted(c);
            if (restrict) restricted.add(pkg); else restricted.remove(pkg);
            SharedPreferences p = Performance.prefs(c);
            p.edit().putStringSet("restricted", restricted).apply();
        }
        Performance.log(c, "Standby bucket for " + pkg, Performance.outcome(output) + " · "
                + before + " → " + (after == null ? "unavailable" : after));
        return verified ? (restrict ? "Restricted" : "Active") : "Android did not confirm " + target;
    }

    private static String bucket(AdbShell sh, String pkg) {
        String value = Performance.dump(sh, "am get-standby-bucket --user 0 " + AdbShell.q(pkg));
        if (value == null) return null;
        switch (value) {
            case "5": return "exempted";
            case "10": return "active";
            case "20": return "working set";
            case "30": return "frequent";
            case "40": return "rare";
            case "45": return "restricted";
            case "50": return "never";
            default: return null;
        }
    }
}
