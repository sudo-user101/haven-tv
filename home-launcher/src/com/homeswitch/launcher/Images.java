package com.homeswitch.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.concurrent.Semaphore;
import android.app.ActivityManager;

/** Loads images over HTTP with a disk cache and a small memory cache. */
final class Images {

    interface Callback { void onLoaded(Bitmap b); }
    interface StillCallback { void onLoaded(Bitmap bitmap, String source); }

    private static Images instance;
    static synchronized Images get(Context c) {
        if (instance == null) instance = new Images(c.getApplicationContext());
        return instance;
    }

    private final File dir;
    private final android.content.SharedPreferences appPrefs;
    private static final long DISK_CAP = ArtworkStorage.IMAGES_CAP;
    private final Semaphore downloads = new Semaphore(2);
    private final int displayWidth, displayHeight;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> memory;
    private final java.util.concurrent.ExecutorService cachedStills =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Object backdropDecode = new Object();
    private String decodedPath;
    private volatile java.lang.ref.WeakReference<Bitmap> decodedStill = new java.lang.ref.WeakReference<>(null);
    private final java.util.Set<String> prefetching = java.util.Collections.newSetFromMap(
            new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    private final LruCache<String, Bitmap> portraits = new LruCache<>(12);

    Bitmap portrait(String url) { return url == null ? null : portraits.get(url); }

    private static String portraitKey(String url, int size) { return size + "|" + url; }

    /** Called on the metadata worker. Keep portraits separate from full-screen artwork. */
    void prefetchPortrait(String url, int size) {
        if (url != null) loadPortraitBitmap(url, url, size);
    }

    private final java.util.Map<String, java.util.List<Callback>> portraitLoads = new java.util.HashMap<>();

    // Portraits requested by the focus warm-up and the sheet share one fetch and decode.
    void loadPortrait(final String url, final int size, final Callback callback) {
        if (url == null) { callback.onLoaded(null); return; }
        final String key = portraitKey(url, size);
        Bitmap cached = portraits.get(key);
        if (cached != null) { callback.onLoaded(cached); return; }
        java.util.List<Callback> waiting = portraitLoads.get(key);
        if (waiting != null) { waiting.add(callback); return; }
        waiting = new java.util.ArrayList<>();
        waiting.add(callback);
        portraitLoads.put(key, waiting);
        Workers.NETWORK.execute(new Runnable() { @Override public void run() {
            final Bitmap bitmap = loadPortraitBitmap(url, key, size);
            main.post(new Runnable() { @Override public void run() {
                java.util.List<Callback> callbacks = portraitLoads.remove(key);
                if (callbacks != null) for (Callback listener : callbacks) listener.onLoaded(bitmap);
            } });
        } });
    }

    /** Stream the cover and downsample before decoding, without saving a full-size image. */
    void loadCircleArtwork(final String url, final int size, final Callback callback) {
        Workers.NETWORK.execute(new Runnable() { @Override public void run() {
            Bitmap decoded = null;
            try {
                byte[] bytes = Net.image(url);
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                if (sample(options, size, size))
                    decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            } catch (java.io.IOException ignored) { }
            final Bitmap bitmap = decoded == null ? null : circleBitmap(decoded, size);
            main.post(new Runnable() { @Override public void run() { callback.onLoaded(bitmap); } });
        } });
    }

    private Bitmap loadPortraitBitmap(String url, String key, int size) {
        Bitmap cached = portraits.get(key);
        if (cached != null) return cached;
        Bitmap b = fetch(url, false, size * 2, size * 2);
        if (b == null) return null;
        Bitmap result = circleBitmap(b, size);
        if (!Workers.lowPower()) portraits.put(key, result);
        return result;
    }

    private static Bitmap circleBitmap(Bitmap b, int size) {
        int side = Math.min(b.getWidth(), b.getHeight());
        Bitmap square = Bitmap.createBitmap(b, (b.getWidth() - side) / 2, (b.getHeight() - side) / 2, side, side);
        Bitmap result = Bitmap.createScaledBitmap(square, size, size, true);
        if (square != b && square != result) square.recycle();
        if (b != result) b.recycle();
        return result;
    }

    private Images(Context c) {
        appPrefs = c.getSharedPreferences("apps", Context.MODE_PRIVATE);
        ActivityManager activity = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        memory = new LruCache<String, Bitmap>(activity.getMemoryClass() * 1024 * 1024 / 8) {
            @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getByteCount(); }
        };
        displayWidth = c.getResources().getDisplayMetrics().widthPixels;
        displayHeight = c.getResources().getDisplayMetrics().heightPixels;
        dir = new File(c.getApplicationInfo().dataDir, "files/img");
    }

    /** Backdrop images are decoded as RGB_565 to halve memory on this 2 GB box. */
    void loadStill(final String url, final String fallback, final StillCallback callback) {
        if (url == null) { callback.onLoaded(null, null); return; }
        // The focused tile can use its cached art even while every network worker is busy.
        cachedStills.execute(new Runnable() {
            @Override public void run() {
                Bitmap bitmap = cachedStill(url);
                if (bitmap != null) {
                    postStill(callback, bitmap, url);
                    return;
                }
                if (fallback != null) {
                    bitmap = cachedStill(fallback);
                    if (bitmap != null) {
                        postStill(callback, bitmap, fallback);
                        return;
                    }
                }
                if (url.startsWith("/") && fallback == null) {
                    postStill(callback, null, url);
                    return;
                }
                Workers.NETWORK.execute(new Runnable() {
                    @Override public void run() {
                        Bitmap primary = fetch(url, true, displayWidth, displayHeight);
                        if (primary == null && fallback != null) {
                            postStill(callback, fetch(fallback, true, displayWidth, displayHeight), fallback);
                        } else postStill(callback, primary, url);
                    }
                });
            }
        });
    }

    private Bitmap cachedStill(String url) {
        File f = url.startsWith("/") ? new File(url) : file(url);
        if (!f.isFile()) return null;
        Bitmap bitmap = decodeStill(f);
        if (bitmap != null && !url.startsWith("/")) f.setLastModified(System.currentTimeMillis());
        return bitmap;
    }

    private void postStill(final StillCallback callback, final Bitmap bitmap, final String source) {
        main.post(new Runnable() { @Override public void run() { callback.onLoaded(bitmap, source); } });
    }

    void load(final String url, final Callback cb) {
        if (url == null) { cb.onLoaded(null); return; }
        final String key = "argb:" + url;
        Bitmap m = memory.get(key);
        if (m != null) { cb.onLoaded(m); return; }
        Workers.NETWORK.execute(new Runnable() {
            @Override public void run() {
                final Bitmap b = fetch(url, false, displayWidth, displayHeight);
                if (b != null && !Workers.lowPower()) memory.put(key, b);
                main.post(new Runnable() { @Override public void run() { cb.onLoaded(b); } });
            }
        });
    }

    void loadCardPoster(final String url, final int height, final Callback callback) {
        loadCard(url, height * 2 / 3, height, callback);
    }

    void loadCard(final String url, final int width, final int height, final Callback callback) {
        final String key = "card:" + width + ":" + height + ":" + url;
        Bitmap cached = memory.get(key);
        if (cached != null) { callback.onLoaded(cached); return; }
        Workers.NETWORK.execute(new Runnable() {
            @Override public void run() {
                final Bitmap bitmap = fetch(url, false, width, height);
                if (bitmap != null && !Workers.lowPower()) memory.put(key, bitmap);
                main.post(new Runnable() {
                    @Override public void run() { callback.onLoaded(bitmap); }
                });
            }
        });
    }

    void loadSmall(final String url, final int size, final Callback callback) {
        final String key = "small:" + size + ":" + url;
        final Bitmap cached = memory.get(key);
        if (cached != null) {
            main.post(new Runnable() { @Override public void run() { callback.onLoaded(cached); } });
            return;
        }
        Workers.bulk(new Runnable() { @Override public void run() {
            final Bitmap bitmap = fetch(url, false, size, size);
            if (bitmap != null && !Workers.lowPower()) memory.put(key, bitmap);
            main.post(new Runnable() { @Override public void run() { callback.onLoaded(bitmap); } });
        } });
    }

    void prefetch(final String url, boolean nextItem) {
        if (url == null || !prefetching.add(url)) return;
        Runnable fetch = new Runnable() {
            @Override public void run() {
                try { cachedFile(url); }
                finally { prefetching.remove(url); }
            }
        };
        if (nextItem) Workers.NETWORK.execute(fetch);
        else Workers.bulk(fetch);
    }

    private Bitmap fetch(String url, boolean opaque, int maxWidth, int maxHeight) {
        File f = cachedFile(url);
        if (f == null) return null;
        return opaque ? decodeStill(f) : decode(f, false, maxWidth, maxHeight);
    }

    private File cachedFile(String url) {
        File f = url.startsWith("/") ? new File(url) : file(url);   // trending art is already on the TV
        if (!f.exists() && (url.startsWith("/") || !download(url, f))) return null;
        // Mark as used, so trim() only ever removes pictures nothing has shown for 14 days —
        // artwork on screen survives however long the TV stays offline.
        if (!url.startsWith("/")) f.setLastModified(System.currentTimeMillis());
        return f;
    }

    private Bitmap decodeStill(File file) {
        synchronized (backdropDecode) {
            Bitmap cached = decodedStill.get();
            if (cached != null && file.getPath().equals(decodedPath)) return cached;
            Bitmap next = decode(file, true, Math.min(displayWidth, 1920), Math.min(displayHeight, 1080));
            if (next != null && !Workers.lowPower()) {
                decodedStill = new java.lang.ref.WeakReference<>(next);
                decodedPath = file.getPath();
            }
            return next;
        }
    }

    private Bitmap decode(File f, boolean opaque, int maxWidth, int maxHeight) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = opaque ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (!sample(o, maxWidth, maxHeight)) return null;
        Bitmap bitmap = BitmapFactory.decodeFile(f.getPath(), o);
        if (!opaque || bitmap == null || bitmap.getConfig() == Bitmap.Config.RGB_565) return bitmap;
        Bitmap rgb = bitmap.copy(Bitmap.Config.RGB_565, false);
        bitmap.recycle();
        return rgb;
    }

    private static boolean sample(BitmapFactory.Options options, int maxWidth, int maxHeight) {
        if (options.outWidth <= 0 || options.outHeight <= 0 || maxWidth <= 0 || maxHeight <= 0) return false;
        int sample = 1;
        while (options.outWidth > (long) maxWidth * sample || options.outHeight > (long) maxHeight * sample) sample *= 2;
        options.inJustDecodeBounds = false;
        options.inSampleSize = sample;
        return true;
    }

    private boolean download(String url, File f) {
        try { downloads.acquire(); }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        File tmp = null;
        try {
            if (ArtworkStorage.low(dir)) return false;
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return false;
            byte[] b = Net.image(url);
            if (ArtworkStorage.low(dir)) return false;
            // Keep only real pictures (not an error page or a cut-off download).
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(b, 0, b.length, o);
            if (b.length < 100 || o.outWidth <= 0 || o.outHeight <= 0) {
                android.util.Log.w("HomeLauncher", "image skipped (not a picture, " + b.length + " B): " + url);
                return false;
            }
            tmp = File.createTempFile("image-", ".tmp", dir);
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(b); }
            boolean saved = tmp.renameTo(f) || f.isFile();
            if (saved) com.homeswitch.motion.DiskBudget.trim(dir, DISK_CAP, f);
            return saved;
        } catch (Exception e) {
            if (!Net.offline()) android.util.Log.d("HomeLauncher", "Image download failed (" + e.getClass().getSimpleName() + ")");
            return false;
        } finally {
            if (tmp != null) tmp.delete();
            downloads.release();
        }
    }

    private File file(String url) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest(url.getBytes("UTF-8"))) sb.append(String.format("%02x", x & 0xff));
            return new File(dir, sb.toString());
        } catch (Exception e) {
            return new File(dir, Integer.toHexString(url.hashCode()));
        }
    }

    void rememberBackdrop(final String url) {
        Workers.IO.execute(new Runnable() { @Override public void run() {
            File f = url.startsWith("/") ? new File(url) : file(url);
            if (f.isFile() && !f.getPath().equals(appPrefs.getString("lastBackdrop", null))) {
                appPrefs.edit().putString("lastBackdrop", f.getPath()).apply();
            }
        } });
    }

    void restoreBackdrop(final StillCallback callback) {
        cachedStills.execute(new Runnable() {
            @Override public void run() {
                String path = appPrefs.getString("lastBackdrop", null);
                postStill(callback, path == null ? null : decodeStill(new File(path)), path);
            }
        });
    }

    String cacheStats() {
        Bitmap still = decodedStill.get();
        return "imageCacheBytes=" + memory.size() + "/" + memory.maxSize()
                + " portraitCacheBytes=" + portraitCacheBytes()
                + " decodedStillBytes=" + (still == null ? 0 : still.getAllocationByteCount());
    }

    private int portraitCacheBytes() {
        int bytes = 0;
        for (Bitmap bitmap : portraits.snapshot().values()) bytes += bitmap.getAllocationByteCount();
        return bytes;
    }

    void trimMemory() { trimMemory(4); }

    void trimMemory(int divisor) {
        // Trim on the worker so a decode in flight cannot block the UI.
        Workers.IO.execute(new Runnable() {
            @Override public void run() {
                synchronized (backdropDecode) {
                    decodedStill.clear();
                    decodedPath = null;
                }
            }
        });
        memory.trimToSize(memory.maxSize() / divisor);
        portraits.evictAll();
    }

    /** Drop old cache files so the box's storage never fills up. */
    void trim() {
        Workers.IO.execute(new Runnable() {
            @Override public void run() {
                File[] fs = dir.listFiles();
                if (fs == null) return;
                long cutoff = System.currentTimeMillis() - 14L * 24 * 3600 * 1000;
                String saved = appPrefs.getString("lastBackdrop", null);
                File keep = saved == null ? null : new File(saved);
                for (File f : fs) if (!f.equals(keep) && !f.getName().endsWith(".tmp") && f.lastModified() < cutoff) f.delete();
                com.homeswitch.motion.DiskBudget.trim(dir, ArtworkStorage.low(dir) ? DISK_CAP / 2 : DISK_CAP, keep);
            }
        });
    }
}
