package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.util.AtomicFile;
import android.util.LruCache;
import android.widget.ImageView;

import com.homeswitch.ui.Glyph;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class LikedArtwork {
    private static final int EDGE = 128, MAX_COVER_BYTES = 24 * 1024;
    private static final long MAX_BYTES = 64L * 1024 * 1024, DAY = 86_400_000L;
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 20, TimeUnit.SECONDS,
            new ArrayBlockingQueue<Runnable>(32));
    private static final LruCache<String, Bitmap> previews = new LruCache<>(16);
    private static final LruCache<String, Long> failures = new LruCache<>(64);
    private static long diskBytes = -1;

    private LikedArtwork() { }

    static void prefetch(Context context, ShelfItem item) {
        request(context, item, null);
    }

    static void bind(ImageView view, ShelfItem item) {
        if (view.getTag() == item) return;
        view.setTag(item);
        view.setImageDrawable(new Glyph(Glyph.LISTENING_MODE, null));
        request(view.getContext(), item, view);
    }

    private static void request(Context context, final ShelfItem item, final ImageView view) {
        if (item == null || !item.music() || item.mix()) return;
        final Context app = context.getApplicationContext();
        try {
            worker.execute(new Runnable() {
                @Override public void run() {
                    try {
                        Bitmap image = load(app, item);
                        if (image != null && view != null) view.post(new Runnable() {
                            @Override public void run() {
                                if (view.getTag() == item) view.setImageBitmap(image);
                            }
                        });
                    } catch (IOException | RuntimeException error) {
                        android.util.Log.d("LikedArtwork", "Could not cache album cover", error);
                    }
                }
            });
        } catch (RejectedExecutionException ignored) {
            // A visible row can retry when it is bound again.
        }
    }

    private static Bitmap load(Context app, ShelfItem item) throws IOException {
        SongMatch.Upload song = new SongMatch.Upload(item.channelName, item.title, item.musicUploadTitle);
        if (song.artist == null || song.artist.trim().isEmpty() || song.title == null || song.title.trim().isEmpty()) return null;
        File directory = new File(app.getFilesDir(), "liked-artwork");
        if (!directory.isDirectory() && !directory.mkdirs()) return null;
        initializeSize(directory);
        File songAlias = alias(directory, "song:" + MusicArtwork.key(song.artist, song.title));
        String id = readAlias(directory, songAlias);
        if (id != null) return bitmap(directory, id);
        long now = System.currentTimeMillis();
        Long failedAt = failures.get(songAlias.getName());
        if (failedAt != null && now - failedAt < 60_000) return null;

        MusicArtwork.Release release = MusicArtwork.cachedRelease(app, item, item.musicUploadTitle);
        String releaseId = release == null ? null : release.id;
        File releaseAlias = alias(directory, releaseId);
        id = readAlias(directory, releaseAlias);
        if (id != null) {
            link(songAlias, id);
            trim(directory);
            return bitmap(directory, id);
        }

        if (Net.offline()) return null;
        failures.put(songAlias.getName(), now);
        String url = MusicArtwork.lookup(app, song.artist, song.title);
        if (url == null || !url.startsWith("https://")) return null;
        release = MusicArtwork.cachedRelease(app, item, item.musicUploadTitle);
        releaseAlias = alias(directory, release == null ? null : release.id);
        if (url.contains(".mzstatic.com/")) url = url.replace("600x600", "160x160");
        File urlAlias = alias(directory, "url:" + url);
        id = readAlias(directory, releaseAlias);
        if (id == null) id = readAlias(directory, urlAlias);
        if (id == null) {
            byte[] encoded = encode(Net.image(url));
            if (encoded == null) return null;
            id = digest(encoded);
            File image = cover(directory, id);
            if (!image.isFile()) write(image, encoded);
        }
        link(releaseAlias, id);
        link(urlAlias, id);
        link(songAlias, id);
        trim(directory);
        return bitmap(directory, id);
    }

    private static byte[] encode(byte[] source) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(source, 0, source.length, bounds);
        if (bounds.outWidth < 1 || bounds.outHeight < 1) return null;
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= EDGE) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap decoded = BitmapFactory.decodeByteArray(source, 0, source.length, options);
        if (decoded == null) return null;
        Bitmap thumb = Bitmap.createScaledBitmap(decoded, EDGE, EDGE, true);
        if (thumb != decoded) decoded.recycle();
        try {
            Bitmap.CompressFormat format = Build.VERSION.SDK_INT >= 30
                    ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
            ByteArrayOutputStream out = new ByteArrayOutputStream(MAX_COVER_BYTES);
            for (int quality = 80; quality >= 50; quality -= 10) {
                out.reset();
                if (!thumb.compress(format, quality, out)) return null;
                if (out.size() <= MAX_COVER_BYTES) return out.toByteArray();
            }
            return null;
        } finally {
            thumb.recycle();
        }
    }

    private static File alias(File directory, String key) {
        return key == null || key.isEmpty() ? null
                : new File(directory, digest(key.getBytes(StandardCharsets.UTF_8)) + ".ref");
    }

    private static File cover(File directory, String id) { return new File(directory, id + ".webp"); }

    private static String readAlias(File directory, File ref) throws IOException {
        if (ref == null || !ref.isFile()) return null;
        String id = new String(new AtomicFile(ref).readFully(), StandardCharsets.US_ASCII);
        if (!id.matches("[a-f0-9]{64}") || !cover(directory, id).isFile()) return null;
        touch(ref);
        return id;
    }

    private static Bitmap bitmap(File directory, String id) {
        File image = cover(directory, id);
        touch(image);
        Bitmap result = previews.get(id);
        if (result == null) {
            result = BitmapFactory.decodeFile(image.getPath());
            if (result != null) previews.put(id, result);
        }
        return result;
    }

    private static void touch(File file) {
        long now = System.currentTimeMillis();
        if (now - file.lastModified() > DAY) file.setLastModified(now);
    }

    private static void link(File file, String id) throws IOException {
        if (file != null) write(file, id.getBytes(StandardCharsets.US_ASCII));
    }

    private static void write(File file, byte[] data) throws IOException {
        long old = file.length();
        AtomicFile atomic = new AtomicFile(file);
        FileOutputStream out = atomic.startWrite();
        try {
            out.write(data);
            atomic.finishWrite(out);
            diskBytes += file.length() - old;
        } catch (IOException error) {
            atomic.failWrite(out);
            throw error;
        }
    }

    private static void initializeSize(File directory) {
        if (diskBytes >= 0) return;
        diskBytes = 0;
        File[] files = directory.listFiles();
        if (files != null) for (File file : files) diskBytes += file.length();
        trim(directory);
    }

    private static void trim(File directory) {
        if (diskBytes <= MAX_BYTES) return;
        File[] files = directory.listFiles();
        if (files == null) return;
        Arrays.sort(files, new Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
        });
        for (File file : files) {
            long bytes = file.length();
            if (file.delete()) diskBytes -= bytes;
            if (diskBytes <= MAX_BYTES - 1024 * 1024) return;
        }
    }

    private static String digest(byte[] bytes) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                hex.append(Character.forDigit((value & 0xff) >>> 4, 16));
                hex.append(Character.forDigit(value & 15, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
}
