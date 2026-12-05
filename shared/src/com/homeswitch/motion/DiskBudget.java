package com.homeswitch.motion;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public final class DiskBudget {
    private DiskBudget() {}

    public static void trim(File root, long limit, File keep) {
        trim(root, limit, keep, null);
    }

    public static synchronized boolean trim(File root, long limit, File keep, java.util.function.BooleanSupplier allowed) {
        if (allowed != null && !allowed.getAsBoolean()) return false;
        List<File> files = new ArrayList<>();
        collect(root, files);
        long bytes = 0;
        for (File file : files) bytes += file.length();
        if (bytes <= limit) return true;
        Collections.sort(files, new Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
        });
        for (File file : files) {
            if (bytes <= limit) break;
            if (allowed != null && !allowed.getAsBoolean()) return true;
            if (file.equals(keep)) continue;
            long size = file.length();
            if (file.delete()) bytes -= size;
        }
        return true;
    }

    private static void collect(File dir, List<File> files) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File file : children) {
            if (file.isDirectory()) collect(file, files);
            else if (!file.getName().endsWith(".tmp")) files.add(file);
        }
    }
}
