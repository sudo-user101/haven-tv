package com.homeswitch.launcher;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

final class Launch {
    static boolean open(Context context, Intent item, String pkg, Intent fallback) {
        return open(context, item, pkg, fallback, null);
    }

    static boolean open(final Context context, final Intent item, final String pkg, final Intent fallback,
                        final Runnable itemOpened) {
        if ((MusicRules.PACKAGE.equals(pkg) || MusicRules.PACKAGE.equals(packageOf(item))
                || MusicRules.PACKAGE.equals(packageOf(fallback)))
                && MusicRules.privatePlayback(ModePrefs.get(context, AppPrefs.currentId(context)).active.id)) return false;
        final boolean[] itemStarted = {false};
        boolean opened = LaunchOrder.open(new LaunchOrder.Resolver() {
            @Override public boolean item() {
                itemStarted[0] = start(context, item);
                return itemStarted[0];
            }
            @Override public boolean leanback() {
                return pkg != null && start(context, context.getPackageManager().getLeanbackLaunchIntentForPackage(pkg));
            }
            @Override public boolean launcher() {
                return pkg != null && start(context, context.getPackageManager().getLaunchIntentForPackage(pkg));
            }
            @Override public boolean fallback() { return start(context, fallback); }
            @Override public void failed(RuntimeException error) {
                Log.w("HomeLauncher", "Launch route unavailable: " + error.getClass().getSimpleName());
            }
        });
        if (itemStarted[0] && itemOpened != null) itemOpened.run();
        return opened;
    }

    static Intent musicSong(Context context, String id) {
        if (!MusicRules.videoId(id)) return null;
        Intent song = new Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/watch?v=" + id))
                .setPackage(MusicRules.PACKAGE);
        android.content.pm.ResolveInfo match = context.getPackageManager().resolveActivity(song,
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        boolean resolved = match != null && match.activityInfo != null && match.activityInfo.exported
                && MusicRules.PACKAGE.equals(match.activityInfo.packageName);
        Log.i("HomeLauncher", "music deep link: " + (resolved ? "resolved" : "unresolved"));
        return resolved ? song : null;
    }

    static String packageOf(Intent intent) {
        if (intent == null) return null;
        if (intent.getPackage() != null) return intent.getPackage();
        return intent.getComponent() == null ? null : intent.getComponent().getPackageName();
    }

    static String label(Context context, String pkg) {
        try {
            return context.getPackageManager().getApplicationInfo(pkg, 0)
                    .loadLabel(context.getPackageManager()).toString();
        } catch (Exception ignored) {
            if ("com.google.android.youtube.tv".equals(pkg)) return "YouTube";
            if ("com.plexapp.android".equals(pkg)) return "Plex";
            return "app";
        }
    }

    static String notice(String name) { return "Couldn't open " + name; }

    static Intent browserFor(Uri uri) {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !"/watch".equals(uri.getPath())) return null;
        String host = uri.getHost();
        if (!"youtube.com".equalsIgnoreCase(host) && !"www.youtube.com".equalsIgnoreCase(host)) return null;
        Intent view = new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE);
        view.setSelector(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER));
        return view;
    }

    private static boolean start(Context context, Intent intent) {
        if (intent == null) return false;
        Intent launch = new Intent(intent);
        if (!(context instanceof android.app.Activity) || !context.getPackageName().equals(packageOf(intent)))
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(launch);
        return true;
    }
}
