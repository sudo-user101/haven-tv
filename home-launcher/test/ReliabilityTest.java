package com.homeswitch.launcher;

import com.homeswitch.reliability.CrashLog;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ReliabilityTest {
    public static void main(String[] args) throws Exception {
        launch();
        trimming();
        crashes();
        playback();
        malformed();
        System.out.println("ReliabilityTest passed");
    }

    private static void launch() {
        final List<String> tried = new ArrayList<>();
        final List<RuntimeException> errors = new ArrayList<>();
        check(LaunchOrder.open(new LaunchOrder.Resolver() {
            @Override public boolean item() { tried.add("item"); throw new SecurityException(); }
            @Override public boolean leanback() { tried.add("Leanback"); return false; }
            @Override public boolean launcher() { tried.add("launcher"); throw new IllegalStateException(); }
            @Override public boolean fallback() { tried.add("browser"); return true; }
            @Override public void failed(RuntimeException error) { errors.add(error); }
        }), "browser succeeds after app routes fail");
        check(tried.equals(Arrays.asList("item", "Leanback", "launcher", "browser")), "launch fallback order");
        check(errors.size() == 2, "log each error");
        check(LaunchOrder.open(new LaunchOrder.Resolver() {
            @Override public boolean item() { return true; }
            @Override public boolean leanback() { throw new AssertionError("ran after success"); }
            @Override public boolean launcher() { throw new AssertionError("ran after success"); }
            @Override public boolean fallback() { throw new AssertionError("ran after success"); }
            @Override public void failed(RuntimeException error) { throw new AssertionError(error); }
        }), "first successful launch short-circuits");
        check(!LaunchOrder.open(new LaunchOrder.Resolver() {
            @Override public boolean item() { return false; }
            @Override public boolean leanback() { return false; }
            @Override public boolean launcher() { return false; }
            @Override public boolean fallback() { return false; }
            @Override public void failed(RuntimeException error) { throw new AssertionError(error); }
        }), "exhaustion is reported");
    }

    private static void trimming() {
        long now = MetadataBudget.AGE * 2;
        Map<String, Long> dates = new HashMap<>();
        for (int i = 0; i < 405; i++) dates.put("item" + i, now - i);
        dates.put("expired", now - MetadataBudget.AGE - 1);
        dates.put("unknown", 0L);
        dates.put("future", now + 1);
        List<String> remove = MetadataBudget.evict(dates, now);
        check(remove.size() == 8 && remove.containsAll(Arrays.asList("expired", "unknown", "future", "item400", "item404")),
                "older entries and entries beyond the count limit are removed");
        check(!remove.contains("item399") && !remove.contains("item0"), "newest entries survive");
    }

    private static void crashes() throws Exception {
        File directory = Files.createTempDirectory("haven-crash-test").toFile();
        File file = new File(directory, "crashes.log");
        try {
            for (int i = 0; i < 23; i++) CrashLog.append(file, "crash " + i);
            List<String> records = CrashLog.read(file);
            check(records.size() == 20 && "crash 3".equals(records.get(0)) && "crash 22".equals(records.get(19)),
                    "only the latest 20 records survive");
            char[] multibyte = new char[3000];
            Arrays.fill(multibyte, '✓');
            String longLine = new String(multibyte);
            for (int i = 0; i < 20; i++) CrashLog.append(file, longLine + i);
            records = CrashLog.read(file);
            check(file.length() <= 64 * 1024 && records.size() == 7 && records.get(6).equals(longLine + 19),
                    "rotation counts UTF-8 bytes and keeps complete records");

            RuntimeException crash = new RuntimeException();
            StackTraceElement frame = new StackTraceElement("Example", "run", "Example.java", 5);
            StackTraceElement[] frames = new StackTraceElement[30];
            Arrays.fill(frames, frame);
            crash.setStackTrace(frames);
            String record = CrashLog.record(new Thread("example\nthread"), crash);
            check(record.split("\t").length == 21 && !record.contains("\n") && record.contains("example thread"),
                    "crash includes the thread and only the first 20 frames");
        } finally {
            Files.deleteIfExists(file.toPath());
            Files.deleteIfExists(new File(directory, "crashes.tmp").toPath());
            Files.deleteIfExists(directory.toPath());
        }
    }

    private static void playback() {
        PlaybackErrors errors = new PlaybackErrors();
        check(errors.failed(true) == PlaybackErrors.Step.RETRY, "first failure retries the original route");
        check(errors.failed(true) == PlaybackErrors.Step.ALTERNATE, "second failure switches routes");
        check(errors.failed(true) == PlaybackErrors.Step.EXHAUSTED, "third failure exhausts the item");
        errors.reset();
        check(errors.failed(false) == PlaybackErrors.Step.RETRY, "replacement resets the ladder");
        check(errors.failed(false) == PlaybackErrors.Step.EXHAUSTED, "native item without an alternate stops");
    }

    private static void malformed() {
        String page = "<script>owner subscriberCount";
        check("owner subscriberCount".equals(FeedFields.watchOwner(page, 8, 14)), "short watch page with subscriber count");
        check("owner subscriberCount".equals(FeedFields.watchOwner(page, 8, -1)), "short watch page without subscriber count");
        String search = "{\"contents\":[null,{\"channelRenderer\":{\"title\":7}},"
                + "{\"channelRenderer\":{\"channelId\":\"UCabcdefghijklmnopqrstuv\",\"title\":{\"simpleText\":\"Showmax\"}}}]}";
        List<ChannelSearch.Candidate> channels = ChannelSearch.extract(search);
        check(channels.size() == 1 && channels.get(0).title.equals("Showmax"), "malformed search result preserves valid siblings");
        check(ChannelSearch.nameMatch("Showmax", "Showmax Fan Club") <= 65, "popularity cannot promote a weak name match");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
