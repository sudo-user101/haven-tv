package com.homeswitch.tv;

import com.homeswitch.reliability.HavenApplication;

public final class SwitchApplication extends HavenApplication {
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level == TRIM_MEMORY_RUNNING_MODERATE || runningLow(level)) SwitcherActivity.trimCaches(false);
    }
}
