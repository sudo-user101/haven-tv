package com.homeswitch.launcher;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.ThumbnailUtils;

import com.homeswitch.motion.DiskBudget;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

final class ArtworkStorage {
    static Bitmap decodeCircle(File file, int diameter) {
        if (file == null) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        int side = Math.min(options.outWidth, options.outHeight);
        while (side / options.inSampleSize / 2 >= diameter) options.inSampleSize *= 2;
        Bitmap source = BitmapFactory.decodeFile(file.getPath(), options);
        if (source == null) return null;
        Bitmap thumbnail = ThumbnailUtils.extractThumbnail(source, diameter, diameter);
        if (thumbnail != source) source.recycle();
        return thumbnail;
    }

    static final long IMAGES_CAP = 80L * 1024 * 1024;
    static final long TRENDING_CAP = 160L * 1024 * 1024;
    static final long MIN_FREE = 300L * 1024 * 1024;
    private static long lastTrim;

    static synchronized boolean low(File cache) {
        File parent = cache.getParentFile();
        if (parent == null || !parent.isDirectory() || parent.getUsableSpace() >= MIN_FREE) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastTrim == 0 || now - lastTrim >= 30_000) {
            lastTrim = now;
            final File files = cache.getParentFile();
            Workers.IO.execute(new Runnable() {
                @Override public void run() {
                    trim(files, null);
                }
            });
        }
        return true;
    }

    static boolean trim(File files, java.util.function.BooleanSupplier allowed) {
        boolean images = DiskBudget.trim(new File(files, "img"), IMAGES_CAP / 2, null, allowed);
        boolean trending = DiskBudget.trim(new File(files, "trending"), TRENDING_CAP / 2, null, allowed);
        return images || trending;
    }

    /** Write an owned artwork copy. Saved titles live outside the evictable artwork caches. */
    static String saveWatchlistImage(File dir, String filename, String url, int maxWidth) {
        if (url == null) return null;
        File destination = new File(dir, filename);
        try {
            byte[] data = Net.image(url);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 1;
            while (bounds.outWidth / options.inSampleSize / 2 >= maxWidth) options.inSampleSize *= 2;
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (bitmap == null) return null;
            Bitmap saved = bitmap;
            try {
                if (bitmap.getWidth() > maxWidth) {
                    int height = Math.max(1, Math.round(bitmap.getHeight() * maxWidth / (float) bitmap.getWidth()));
                    saved = Bitmap.createScaledBitmap(bitmap, maxWidth, height, true);
                }
                try (FileOutputStream out = new FileOutputStream(destination)) {
                    if (!saved.compress(Bitmap.CompressFormat.JPEG, 86, out)) throw new IOException("JPEG encode failed");
                }
                return filename;
            } finally {
                if (saved != bitmap) saved.recycle();
                bitmap.recycle();
            }
        } catch (IOException | RuntimeException e) {
            destination.delete();
            return null;
        }
    }

    static void trimIfLow(File cache) { low(cache); }
}
