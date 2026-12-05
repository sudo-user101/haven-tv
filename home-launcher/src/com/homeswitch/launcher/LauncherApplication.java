package com.homeswitch.launcher;

import com.homeswitch.reliability.HavenApplication;
import com.homeswitch.ui.Glyph;

public final class LauncherApplication extends HavenApplication {
    @Override public void onCreate() {
        super.onCreate();
        Net.init(this);
        AppPrefs.syncProfiles(this);
        MetadataPrefs.trimAsync(this);
        ArtworkStorage.trimIfLow(new java.io.File(getFilesDir(), "img"));
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level == TRIM_MEMORY_RUNNING_MODERATE || runningLow(level)) trimCaches(this);
    }

    static void trimCaches(android.content.Context context) {
        Images.get(context).trimMemory(2);
        IslandCache.trimMemory();
        Glyph.trimCache();
        Net.trimMemory();
    }
}
