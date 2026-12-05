package com.homeswitch.reliability;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class CrashLog {
    static final int MAX_BYTES = 64 * 1024;
    private static final int MAX_RECORDS = 20;

    private CrashLog() {}

    public static String record(Thread thread, Throwable error) {
        StringBuilder out = new StringBuilder(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(new Date()))
                .append(" [").append(singleLine(thread.getName())).append("] ").append(error.getClass().getName());
        StackTraceElement[] frames = error.getStackTrace();
        for (int i = 0; i < Math.min(20, frames.length); i++) out.append("\tat ").append(singleLine(frames[i].toString()));
        return out.toString();
    }

    private static String singleLine(String text) {
        return text.substring(0, Math.min(text.length(), 400)).replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
    }

    public static synchronized void append(File file, String record) throws IOException {
        List<String> records = read(file);
        records.add(record);
        int bytes = 0;
        int first = records.size();
        while (first > 0 && records.size() - first < MAX_RECORDS) {
            int size = records.get(first - 1).getBytes(StandardCharsets.UTF_8).length + 1;
            if (bytes + size > MAX_BYTES) break;
            bytes += size;
            --first;
        }
        File pending = new File(file.getParentFile(), "crashes.tmp");
        try (FileOutputStream out = new FileOutputStream(pending)) {
            for (int i = first; i < records.size(); i++) {
                out.write(records.get(i).getBytes(StandardCharsets.UTF_8));
                out.write('\n');
            }
            out.getFD().sync();
        }
        if (!pending.renameTo(file)) throw new IOException("Could not rotate crash log");
    }

    public static synchronized List<String> read(File file) throws IOException {
        if (!file.isFile() || file.length() > MAX_BYTES) return new ArrayList<>();
        return Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
    }
}
