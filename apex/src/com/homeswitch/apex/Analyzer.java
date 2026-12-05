package com.homeswitch.apex;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Analyze: what uses the TV's storage, folder by folder, largest first (like the Mac app). */
final class Analyzer {
    static final String OLD_DOWNLOADS = "old-downloads", APPS = "apps";
    static final long OLD_MS = 90L * 86_400_000L;

    static final class Entry {
        String path, name, note;
        long size;
        boolean dir;
    }

    /** The starting points: shared storage, its folders, and Old Downloads (90 days+). */
    static List<Entry> roots() {
        List<Entry> out = children(Cleaner.root());
        long old = 0;
        File dl = new File(Cleaner.root(), "Download");
        long now = System.currentTimeMillis();
        File[] fs = dl.listFiles();
        if (fs != null) for (File f : fs) if (now - f.lastModified() > OLD_MS) old += f.isDirectory() ? sizeOf(f) : f.length();
        Entry e = new Entry();
        e.path = OLD_DOWNLOADS; e.name = "Old Downloads (90 days+)"; e.note = "Downloaded more than 3 months ago"; e.size = old; e.dir = true;
        out.add(0, e);
        return out;
    }

    static List<Entry> oldDownloads() {
        List<Entry> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        File[] fs = new File(Cleaner.root(), "Download").listFiles();
        if (fs != null) for (File f : fs) if (now - f.lastModified() > OLD_MS) out.add(entry(f));
        sort(out);
        return out;
    }

    static List<Entry> children(File dir) {
        List<Entry> out = new ArrayList<>();
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) {
            if (f.getName().equals(Cleaner.TRASH_DIR) || f.getName().equals(".nomedia")) continue;
            out.add(entry(f));
        }
        sort(out);
        return out;
    }

    private static Entry entry(File f) {
        Entry e = new Entry();
        e.path = f.getPath();
        e.name = f.getName();
        e.dir = f.isDirectory();
        e.size = e.dir ? sizeOf(f) : f.length();
        if (e.dir && (f.getName().equals("data") || f.getName().equals("obb")) && f.getParentFile() != null
                && f.getParentFile().getName().equals("Android")) e.note = "Android keeps this private to each app";
        else e.note = e.dir ? null : Watch.ago(f.lastModified());
        return e;
    }

    private static void sort(List<Entry> l) {
        Collections.sort(l, new Comparator<Entry>() { @Override public int compare(Entry a, Entry b) { return Long.compare(b.size, a.size); } });
    }

    static long sizeOf(File f) {
        if (!f.isDirectory()) return f.length();
        long s = 0;
        File[] fs = f.listFiles();
        if (fs != null) for (File c : fs) s += c.isDirectory() ? sizeOf(c) : c.length();
        return s;
    }

    static void deleteTree(File f) {
        if (f.isDirectory()) { File[] fs = f.listFiles(); if (fs != null) for (File c : fs) deleteTree(c); }
        f.delete();
    }
}
