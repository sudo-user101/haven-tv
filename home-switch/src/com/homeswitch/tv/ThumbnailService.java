package com.homeswitch.tv;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.hardware.HardwareBuffer;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.ResultReceiver;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Keeps screenshot readback and its graphics context out of the accessibility process. */
public class ThumbnailService extends Service {
    private static final String TAG = "HomeSwitch";
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final long THUMBNAIL_CAP = 24L * 1024 * 1024;
    private static int pending;
    private static int instances;
    private boolean destroyed;
    private final Messenger messenger = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override public void handleMessage(Message message) {
            Bundle data = message.getData();
            data.setClassLoader(ThumbnailService.class.getClassLoader());   // app loader: also finds the ResultReceiver subclass
            final HardwareBuffer buffer = data.getParcelable("buffer");
            final ResultReceiver result = data.getParcelable("result");
            final String pkg = data.getString("package");
            final int colorSpace = data.getInt("colorSpace");
            if (destroyed) {
                buffer.close();
                result.send(0, null);
                return;
            }
            pending++;
            IO.execute(new Runnable() {
                @Override public void run() {
                    try {
                        saveThumbnail(buffer, pkg, colorSpace);
                    } catch (Throwable t) {
                        Log.w(TAG, "Could not save screenshot thumbnail", t);
                    } finally {
                        main.post(new Runnable() {
                            @Override public void run() {
                                pending--;
                                result.send(0, null);
                                stopIfIdle();
                            }
                        });
                    }
                }
            });
        }
    });

    @Override public void onCreate() {
        super.onCreate();
        instances++;
    }

    @Override public IBinder onBind(Intent intent) {
        return messenger.getBinder();
    }

    @Override public void onDestroy() {
        destroyed = true;
        instances--;
        super.onDestroy();
        stopIfIdle();
    }

    private void stopIfIdle() {
        if (instances == 0 && pending == 0) {
            stopSelf();
            Process.killProcess(Process.myPid());
        }
    }

    private void saveThumbnail(HardwareBuffer buffer, String pkg, int colorSpace) throws Exception {
        Bitmap hw = null, sw = null, small = null;
        try {
            File target = HomeKeyService.thumbFile(this, pkg);
            File cache = target.getParentFile();
            if (getFilesDir().getUsableSpace() < 300L * 1024 * 1024) {
                com.homeswitch.motion.DiskBudget.trim(cache, THUMBNAIL_CAP / 2, null);
                return;
            }
            ColorSpace.Named[] spaces = ColorSpace.Named.values();
            ColorSpace space = colorSpace >= 0 && colorSpace < spaces.length
                    ? ColorSpace.get(spaces[colorSpace]) : null;
            hw = Bitmap.wrapHardwareBuffer(buffer, space);
            if (hw == null) return;
            sw = hw.copy(Bitmap.Config.ARGB_8888, false);
            hw.recycle();
            hw = null;
            if (sw == null) return;
            float density = getResources().getDisplayMetrics().density;
            small = Bitmap.createScaledBitmap(sw, Math.round(SwitcherActivity.CARD_W * density),
                    Math.round(SwitcherActivity.CARD_H * density), true);
            if (sw != small) {
                sw.recycle();
                sw = null;
            }
            boolean blank = isBlank(small);
            if (!blank) {
                save(small, target);
                com.homeswitch.motion.DiskBudget.trim(cache, THUMBNAIL_CAP, target);
            }
            Log.i(TAG, (blank ? "thumb skipped (blank) " : "thumb saved ") + pkg);
        } finally {
            if (small != null && small != sw) small.recycle();
            if (sw != null) sw.recycle();
            if (hw != null) hw.recycle();
            buffer.close();
        }
    }

    /** Video playback on this box captures as empty/flat; those frames are discarded. */
    static boolean isBlank(Bitmap b) {
        int min = 255, max = 0, opaque = 0, n = 0;
        for (int y = 0; y < 9; y++) {
            for (int x = 0; x < 16; x++) {
                int p = b.getPixel(x * (b.getWidth() - 1) / 15, y * (b.getHeight() - 1) / 8);
                if ((p >>> 24) > 200) opaque++;
                int l = (((p >> 16) & 0xff) * 3 + ((p >> 8) & 0xff) * 6 + (p & 0xff)) / 10;
                min = Math.min(min, l);
                max = Math.max(max, l);
                n++;
            }
        }
        return opaque < n / 2 || max - min < 14;
    }

    private static void save(Bitmap bitmap, File file) throws Exception {
        File tmp = new File(file.getPath() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)) return;
            }
            if (!tmp.renameTo(file)) Log.d(TAG, "Could not replace screenshot thumbnail");
            else com.homeswitch.motion.DiskBudget.trim(file.getParentFile(), 10L * 1024 * 1024, file);
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }
}
