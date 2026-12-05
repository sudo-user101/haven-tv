package com.homeswitch.tv;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/** What Control Center lists under Notifications: Bedroom TV's own notices + Android's. */
final class Notices {

    static final class Item {
        String title, text, when;
        Drawable icon;
        int progress = -1, color = 0xFF0A84FF;
        long at;
        Runnable open;
    }

    /** From the launcher / Apex (signature-protected STATUS broadcast). */
    static void update(Context c, Intent i) {
        String key = i.getStringExtra("key");
        if (key == null) return;
        SharedPreferences p = c.getSharedPreferences("notices", Context.MODE_PRIVATE);
        try {
            JSONObject all = new JSONObject(p.getString("all", "{}"));
            if (i.getBooleanExtra("clear", false)) {
                all.remove(key);
            } else {
                JSONObject o = new JSONObject();
                o.put("title", i.getStringExtra("title"));
                o.put("text", i.getStringExtra("text"));
                o.put("progress", i.getIntExtra("progress", -1));
                o.put("color", i.getIntExtra("color", 0xFF0A84FF));
                o.put("pkg", i.getStringExtra("pkg"));
                o.put("source", i.getStringExtra("source"));
                JSONObject old = all.optJSONObject(key);
                // Progress updates keep their original time so the list doesn't reshuffle.
                o.put("at", old != null && o.optInt("progress") >= 0 ? old.optLong("at") : System.currentTimeMillis());
                all.put(key, o);
            }
            p.edit().putString("all", all.toString()).apply();
            // Alerts from Bedroom TV apps (e.g. Apex: a server is down) also pop out of the pill.
            if (!i.getBooleanExtra("clear", false) && i.getIntExtra("progress", -1) < 0 && !"Home".equals(i.getStringExtra("source")))
                toPill(c, i.getStringExtra("pkg"), i.getStringExtra("title"), i.getStringExtra("text"));
        } catch (Exception e) { android.util.Log.d("HomeSwitch", "Could not save or display notice (" + e.getClass().getSimpleName() + ")"); }
    }

    /** Show a notification in the home screen's clock pill (signature-protected broadcast). */
    static void toPill(Context c, String pkg, String title, String text) {
        c.sendBroadcast(new Intent("com.homeswitch.launcher.NOTICE").setPackage("com.homeswitch.launcher")
                .putExtra("pkg", pkg).putExtra("title", title).putExtra("text", text), "com.homeswitch.permission.CONTROL");
    }

    static List<Item> all(final Context c) {
        List<Item> out = new ArrayList<>();
        PackageManager pm = c.getPackageManager();
        try {
            JSONObject all = new JSONObject(c.getSharedPreferences("notices", Context.MODE_PRIVATE).getString("all", "{}"));
            for (Iterator<String> k = all.keys(); k.hasNext(); ) {
                JSONObject o = all.getJSONObject(k.next());
                // A stale progress notice (sender stopped updating for an hour) is dropped.
                if (o.optInt("progress", -1) >= 0 && System.currentTimeMillis() - o.optLong("at") > 6 * 3600_000L) continue;
                Item it = new Item();
                it.title = o.optString("title");
                it.text = o.optString("text", null);
                it.progress = o.optInt("progress", -1);
                it.color = o.optInt("color", 0xFF0A84FF);
                it.at = o.optLong("at");
                final String pkg = o.optString("pkg", "");
                if (!pkg.isEmpty()) {
                    try { it.icon = pm.getApplicationIcon(pkg); } catch (Exception e) { android.util.Log.d("HomeSwitch", "Could not load saved notice icon (" + e.getClass().getSimpleName() + ")"); }
                    final Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg) != null
                            ? pm.getLeanbackLaunchIntentForPackage(pkg) : pm.getLaunchIntentForPackage(pkg);
                    if (launch != null) it.open = new Runnable() {
                        @Override public void run() { c.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                    };
                }
                if (it.icon == null) it.icon = new Glyph(Glyph.HOUSE, Glyph.BLUE);
                out.add(it);
            }
        } catch (Exception e) { android.util.Log.d("HomeSwitch", "Could not read saved notices (" + e.getClass().getSimpleName() + ")"); }

        for (StatusBarNotification sbn : MediaListener.active()) {
            Notification n = sbn.getNotification();
            if (n == null || sbn.getPackageName().equals(c.getPackageName())) continue;
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
            Bundle x = n.extras;
            if (x == null || x.containsKey(Notification.EXTRA_MEDIA_SESSION)) continue;   // Now Playing covers media
            CharSequence title = x.getCharSequence(Notification.EXTRA_TITLE), text = x.getCharSequence(Notification.EXTRA_TEXT);
            if (title == null || title.toString().trim().isEmpty()) continue;
            Item it = new Item();
            it.title = title.toString();
            it.text = text == null ? null : text.toString();
            it.at = sbn.getPostTime();
            int max = x.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
            if (max > 0) it.progress = x.getInt(Notification.EXTRA_PROGRESS, 0) * 100 / max;
            try { it.icon = pm.getApplicationIcon(sbn.getPackageName()); } catch (Exception e) { android.util.Log.d("HomeSwitch", "Could not load active notice icon (" + e.getClass().getSimpleName() + ")"); }
            final PendingIntent pi = n.contentIntent;
            if (pi != null) it.open = new Runnable() { @Override public void run() { try { pi.send(); } catch (Exception e) { android.util.Log.d("HomeSwitch", "Could not open active notification (" + e.getClass().getSimpleName() + ")"); } } };
            out.add(it);
        }
        Collections.sort(out, new Comparator<Item>() { @Override public int compare(Item a, Item b) { return Long.compare(b.at, a.at); } });
        for (Item it : out) it.when = ago(it.at);
        return out;
    }

    private static String ago(long t) {
        long s = (System.currentTimeMillis() - t) / 1000;
        if (s < 60) return "now";
        if (s < 3600) return (s / 60) + "m";
        if (s < 86400) return (s / 3600) + "h";
        return (s / 86400) + "d";
    }
}
