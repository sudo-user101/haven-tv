package com.homeswitch.apex;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Environment;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Clean, the same way as Apex Activity Manager on the Mac: junk sorted into categories with a
 * safety label, everything listed for review, nothing removed without your say. Files go to
 * Apex's Trash first (put back any time); emptying the Trash is what deletes them for good.
 */
final class Cleaner {

    enum Safety { SAFE, CHECK_FIRST, PERMANENT }

    static final class Item {
        String path, name, detail;
        long size;
        boolean viaShell;       // lives in /data/local/tmp: only the helper can remove it
        boolean selected = true;
        String trashId;         // set for items in Apex's Trash
    }

    static final class Category {
        final String key, title, explanation;
        final Safety safety;
        final boolean defaultOn;
        final List<Item> items = new ArrayList<>();
        boolean enabled;
        boolean together;       // Android clears these all at once (app caches): no per-item choice

        Category(String key, String title, String explanation, Safety safety, boolean defaultOn) {
            this.key = key; this.title = title; this.explanation = explanation; this.safety = safety; this.defaultOn = defaultOn;
        }
        long size() { long s = 0; for (Item i : items) s += i.size; return s; }
        long chosenSize() {
            if (!enabled || key.equals(TRASH)) return 0;
            long s = 0;
            for (Item i : items) if (together || i.selected) s += i.size;
            return s;
        }
        int chosenCount() { int n = 0; if (enabled) for (Item i : items) if (together || i.selected) n++; return n; }
    }

    static final String CACHES = "caches", LOGS = "logs", DEVELOPER = "developer", LEFTOVERS = "leftovers",
            INSTALLERS = "installers", PREVIEWS = "previews", TRASH = "trash";
    static final String TRASH_DIR = ".ApexTrash";
    private static final long TRASH_KEEP_MS = 30L * 86_400_000L;

    final List<Category> cats = new ArrayList<>();
    volatile boolean scanning;
    volatile String scanningNow = "";
    volatile long scannedAt;

    private final Context ctx;
    Cleaner(Context c) { ctx = c.getApplicationContext(); }

    static File root() { return Environment.getExternalStorageDirectory(); }

    // ---- scan --------------------------------------------------------------------------

    void scan(AdbShell sh, List<Storage.AppSize> apps) {
        scanning = true;
        try {
            List<Category> out = new ArrayList<>();
            Category caches = new Category(CACHES, "Temporary app files",
                    "Copies apps make so they open faster. Apps simply make them again when they need them. Your sign-ins and settings stay.",
                    Safety.SAFE, true);
            caches.together = true;
            Category logs = new Category(LOGS, "App activity records",
                    "Notes apps keep about what they did, used for fixing problems. Nothing you made is in them.", Safety.SAFE, true);
            Category dev = new Category(DEVELOPER, "Software-building files",
                    "Only if you build or install apps from a computer: files pushed over ADB, screen dumps and debug files. Tools make them again.",
                    Safety.SAFE, true);
            Category left = new Category(LEFTOVERS, "Leftovers from deleted apps",
                    "Folders from apps you've already deleted. If you plan to reinstall one of them, keep its folder.", Safety.CHECK_FIRST, false);
            Category inst = new Category(INSTALLERS, "Old installers",
                    "Setup files (.apk) in Downloads and elsewhere. Once an app is installed you don't need them. Check there's none you want to keep.",
                    Safety.CHECK_FIRST, false);
            Category prev = new Category(PREVIEWS, "Re-creatable previews",
                    "Small preview pictures and recovered scraps the TV makes again by itself when it needs them.", Safety.SAFE, true);
            Category trash = new Category(TRASH, "Trash",
                    "Files you've already cleaned away. Emptying the Trash deletes them for good.", Safety.PERMANENT, false);

            scanningNow = caches.title;
            if (apps != null) for (Storage.AppSize a : apps) {
                if (a.cache < 64 * 1024) continue;
                Item i = new Item();
                i.path = "cache:" + a.pkg; i.name = a.label; i.detail = "Cache"; i.size = a.cache;
                caches.items.add(i);
            }
            sortBySize(caches.items);

            scanningNow = "files";
            if (Environment.isExternalStorageManager()) {
                walk(root(), 0, logs, inst, prev, dev);
                trashScan(trash);
                leftovers(left);
            }
            scanningNow = dev.title;
            developerShell(sh, dev);

            for (Category c : new Category[]{caches, logs, dev, left, inst, prev, trash}) sortBySize(c.items);
            out.add(caches); out.add(logs); out.add(dev); out.add(left); out.add(inst); out.add(prev); out.add(trash);
            synchronized (this) {
                for (Category nc : out) {
                    nc.enabled = nc.defaultOn && !nc.items.isEmpty();
                    for (Category oc : cats) if (oc.key.equals(nc.key)) {
                        nc.enabled = oc.enabled && !nc.items.isEmpty();
                        // keep per-item choices across rescans
                        for (Item ni : nc.items) for (Item oi : oc.items) if (oi.path.equals(ni.path)) ni.selected = oi.selected;
                    }
                }
                cats.clear();
                cats.addAll(out);
            }
            scannedAt = System.currentTimeMillis();
        } finally {
            scanning = false;
            scanningNow = "";
        }
    }

    private int walked;

    private void walk(File dir, int depth, Category logs, Category inst, Category prev, Category dev) {
        if (depth == 0) walked = 0;
        File[] fs = dir.listFiles();
        if (fs == null || depth > 10) return;
        boolean logDir = dir.getName().toLowerCase(Locale.ROOT).matches("logs?|crash(es|logs)?|tombstones");
        for (File f : fs) {
            if (++walked > 80_000) return;
            String n = f.getName(), lower = n.toLowerCase(Locale.ROOT);
            if (f.isDirectory()) {
                if (depth == 0 && (n.equals("Android") || n.equals(TRASH_DIR))) continue;
                if (n.equals(".thumbnails") || n.equals("LOST.DIR")) { add(prev, f, n.equals("LOST.DIR") ? "Recovered scraps" : "Picture previews"); continue; }
                if (depth == 0 && n.equals("bugreports")) { add(dev, f, "Bug reports"); continue; }
                walk(f, depth + 1, logs, inst, prev, dev);
                continue;
            }
            if (n.startsWith(".trashed-")) continue;   // Android's own trash: listed under Trash
            if (lower.endsWith(".apk") || lower.endsWith(".apks") || lower.endsWith(".xapk")) {
                Item i = add(inst, f, null);
                i.detail = installerDetail(f);
            } else if (lower.endsWith(".log") || lower.matches(".*\\.log\\.\\d+") || lower.endsWith(".trace")
                    || lower.endsWith(".tmp") || lower.endsWith(".temp") || n.startsWith(".pending-") || (logDir && lower.endsWith(".txt"))) {
                add(logs, f, parentLabel(f));
            } else if (depth == 0 && (lower.equals("window_dump.xml") || lower.equals("ui.xml") || lower.endsWith(".hprof"))) {
                add(dev, f, lower.endsWith(".hprof") ? "Memory dump" : "Screen layout dump");
            }
        }
    }

    private Item add(Category c, File f, String detail) {
        Item i = new Item();
        i.path = f.getPath();
        i.name = f.getName();
        i.detail = detail == null ? parentLabel(f) : detail;
        i.size = f.isDirectory() ? Analyzer.sizeOf(f) : f.length();
        c.items.add(i);
        return i;
    }

    private String installerDetail(File apk) {
        String when = "In " + parentLabel(apk) + " · " + Watch.ago(apk.lastModified());
        PackageManager pm = ctx.getPackageManager();
        try {
            PackageInfo a = pm.getPackageArchiveInfo(apk.getPath(), 0);
            if (a == null) return when;
            try {
                PackageInfo i = pm.getPackageInfo(a.packageName, PackageManager.MATCH_DISABLED_COMPONENTS);
                return when + (i.getLongVersionCode() >= a.getLongVersionCode() ? " · already installed" : " · newer than installed");
            } catch (PackageManager.NameNotFoundException e) {
                return when + " · not installed";
            }
        } catch (Exception e) {
            return when;
        }
    }

    private void leftovers(Category left) {
        PackageManager pm = ctx.getPackageManager();
        File media = new File(root(), "Android/media");
        File[] ms = media.listFiles();
        if (ms != null) for (File d : ms) if (d.isDirectory() && !installed(pm, d.getName())) add(left, d, "App media folder · Android/media");
        File[] top = root().listFiles();
        if (top != null) for (File d : top) {
            String n = d.getName();
            if (d.isDirectory() && n.matches("[a-zA-Z][\\w]*(\\.[a-zA-Z_][\\w]*){2,}") && !installed(pm, n)) add(left, d, "App folder in storage");
        }
    }

    private static boolean installed(PackageManager pm, String pkg) {
        try { pm.getPackageInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS | PackageManager.MATCH_UNINSTALLED_PACKAGES); return true; }
        catch (Exception e) { return false; }
    }

    /** /data/local/tmp belongs to the shell: listed and removed through the helper. */
    private void developerShell(AdbShell sh, Category dev) {
        String o = sh.quiet("cd /data/local/tmp && for f in * .[!.]*; do [ -e \"$f\" ] && du -sk \"$f\"; done", 8000);
        if (o == null) return;
        for (String line : o.split("\n")) {
            String[] p = line.trim().split("\t", 2);
            if (p.length < 2) continue;
            String name = p[1].trim();
            if (name.isEmpty() || name.contains("/") || name.equals("apex-config.json")) continue;
            Item i = new Item();
            i.path = "/data/local/tmp/" + name;
            i.name = name;
            i.detail = "Pushed over ADB · /data/local/tmp";
            try { i.size = Long.parseLong(p[0].trim()) * 1024; } catch (NumberFormatException e) { continue; }
            i.viaShell = true;
            dev.items.add(i);
        }
    }

    private static String parentLabel(File f) {
        String p = f.getParent() == null ? "" : f.getParent();
        String r = root().getPath();
        if (p.equals(r)) return "Storage";
        return p.startsWith(r + "/") ? p.substring(r.length() + 1) : p;
    }

    private static void sortBySize(List<Item> l) {
        Collections.sort(l, new Comparator<Item>() { @Override public int compare(Item a, Item b) { return Long.compare(b.size, a.size); } });
    }

    // ---- clean -------------------------------------------------------------------------

    static final class Result { long freed, trashed; int count; boolean cachesNeedHelper, cachesQueued; }

    /** Clears caches, moves chosen files to the Trash, removes ADB leftovers. */
    Result clean(AdbShell sh) {
        Result r = new Result();
        long before = Storage.freeTotal()[0];
        List<Category> todo = new ArrayList<>();
        synchronized (this) { for (Category c : cats) if (c.enabled && !c.key.equals(TRASH)) todo.add(c); }
        for (Category c : todo) {
            if (c.key.equals(CACHES)) {
                r.cachesQueued = Performance.queueTrim(ctx, sh, "clean_caches", "Android app-cache trim");
                r.cachesNeedHelper = !r.cachesQueued;
                continue;
            }
            for (Item i : c.items) {
                if (!i.selected) continue;
                if (i.viaShell) {
                    if (i.path.startsWith("/data/local/tmp/") && !i.path.contains("..")
                            && sh.quiet("rm -rf " + AdbShell.q(i.path), 15_000) != null) r.count++;
                } else if (toTrash(new File(i.path))) {
                    r.trashed += i.size;
                    r.count++;
                }
            }
        }
        r.freed = Math.max(0, Storage.freeTotal()[0] - before);
        Storage.record(ctx, r.freed, false);
        return r;
    }

    // ---- Apex's Trash ------------------------------------------------------------------

    private SharedPreferences tp() { return ctx.getSharedPreferences("trash", Context.MODE_PRIVATE); }

    /** Moves a file or folder into /sdcard/.ApexTrash (same drive: instant) and remembers where it came from. */
    boolean toTrash(File f) {
        try {
            String r = root().getCanonicalPath() + "/";
            String p = f.getCanonicalPath();
            if (!p.startsWith(r) || p.startsWith(r + "Android/data") || p.startsWith(r + "Android/obb") || p.startsWith(r + TRASH_DIR)) return false;
            File base = new File(root(), TRASH_DIR);
            if (!base.exists()) { base.mkdirs(); new File(base, ".nomedia").createNewFile(); }
            String id = Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1296), 36);
            File box = new File(base, id);
            box.mkdirs();
            long size = f.isDirectory() ? Analyzer.sizeOf(f) : f.length();
            if (!f.renameTo(new File(box, f.getName()))) { box.delete(); return false; }
            JSONObject o = new JSONObject();
            o.put("orig", p); o.put("name", f.getName()); o.put("size", size); o.put("at", System.currentTimeMillis());
            tp().edit().putString(id, o.toString()).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void trashScan(Category trash) {
        File base = new File(root(), TRASH_DIR);
        long now = System.currentTimeMillis();
        SharedPreferences sp = tp();
        File[] boxes = base.listFiles();
        if (boxes != null) for (File box : boxes) {
            if (!box.isDirectory()) continue;
            String id = box.getName();
            JSONObject o = null;
            try { o = new JSONObject(sp.getString(id, "{}")); } catch (Exception e) { android.util.Log.d("Apex", "Could not read saved app cleanup data (" + e.getClass().getSimpleName() + ")"); }
            long at = o == null ? box.lastModified() : o.optLong("at", box.lastModified());
            if (now - at > TRASH_KEEP_MS) { Analyzer.deleteTree(box); sp.edit().remove(id).apply(); continue; }   // 30 days, like a bin
            File[] inside = box.listFiles();
            if (inside == null || inside.length == 0) { box.delete(); sp.edit().remove(id).apply(); continue; }
            Item i = new Item();
            i.path = inside[0].getPath();
            i.name = inside[0].getName();
            String orig = o == null ? "" : o.optString("orig", "");
            i.detail = "From " + (orig.isEmpty() ? "?" : parentLabel(new File(orig))) + " · " + Watch.ago(at);
            i.size = o != null && o.optLong("size", -1) >= 0 ? o.optLong("size") : Analyzer.sizeOf(inside[0]);
            i.trashId = id;
            trash.items.add(i);
        }
        // Android's own media trash (".trashed-…" files from Photos and file managers)
        findTrashed(root(), 0, trash);
    }

    private void findTrashed(File dir, int depth, Category trash) {
        File[] fs = dir.listFiles();
        if (fs == null || depth > 6) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                if (depth == 0 && (f.getName().equals("Android") || f.getName().equals(TRASH_DIR))) continue;
                findTrashed(f, depth + 1, trash);
            } else if (f.getName().startsWith(".trashed-")) {
                Item i = new Item();
                i.path = f.getPath();
                i.name = f.getName().replaceFirst("^\\.trashed-\\d+-", "");
                i.detail = "Android's trash · " + parentLabel(f);
                i.size = f.length();
                trash.items.add(i);
            }
        }
    }

    /** Put a trashed item back where it was. */
    boolean putBack(Item i) {
        if (i.trashId == null) return false;
        try {
            JSONObject o = new JSONObject(tp().getString(i.trashId, "{}"));
            File dest = new File(o.getString("orig"));
            if (dest.exists()) return false;
            dest.getParentFile().mkdirs();
            if (!new File(i.path).renameTo(dest)) return false;
            new File(root(), TRASH_DIR + "/" + i.trashId).delete();
            tp().edit().remove(i.trashId).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Empties the Trash for good. Returns bytes freed. */
    long emptyTrash() {
        long before = Storage.freeTotal()[0];
        List<Item> items = new ArrayList<>();
        synchronized (this) { for (Category c : cats) if (c.key.equals(TRASH)) items.addAll(c.items); }
        for (Item i : items) deleteForGood(i);
        return Math.max(0, Storage.freeTotal()[0] - before);
    }

    void deleteForGood(Item i) {
        File f = new File(i.path);
        if (!f.getPath().startsWith(root().getPath() + "/")) return;
        Analyzer.deleteTree(f);
        if (i.trashId != null) {
            new File(root(), TRASH_DIR + "/" + i.trashId).delete();
            tp().edit().remove(i.trashId).apply();
        }
    }

    // ---- helpers for the UI ------------------------------------------------------------

    synchronized long safeSize() {
        long s = 0;
        for (Category c : cats) if (c.safety == Safety.SAFE) s += c.size();
        return s;
    }

    synchronized long chosenSize() { long s = 0; for (Category c : cats) s += c.chosenSize(); return s; }
    synchronized int chosenCount() { int n = 0; for (Category c : cats) if (!c.key.equals(TRASH)) n += c.chosenCount(); return n; }

    synchronized Category get(String key) { for (Category c : cats) if (c.key.equals(key)) return c; return null; }

    /** Old trash ids that no longer exist on disk are dropped. */
    void tidyIndex() {
        SharedPreferences sp = tp();
        SharedPreferences.Editor e = sp.edit();
        for (Iterator<String> it = sp.getAll().keySet().iterator(); it.hasNext(); ) {
            String id = it.next();
            if (!new File(root(), TRASH_DIR + "/" + id).exists()) e.remove(id);
        }
        e.apply();
    }
}
