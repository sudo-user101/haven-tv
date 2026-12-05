package com.homeswitch.launcher;

import android.webkit.CookieManager;
import android.webkit.ValueCallback;

/** CookieManager is the launcher WebView's cookie jar, independent of the YouTube Music app. */
final class MusicCookies {
    private static final String[] URLS = {
            "https://youtube.com", "https://www.youtube.com", "https://www.youtube.com/embed/",
            "https://m.youtube.com", "https://music.youtube.com", "https://www.youtube-nocookie.com",
            "https://google.com", "https://www.google.com", "https://accounts.google.com"
    };

    interface Ready { void onChecked(boolean clean, boolean cleared); }

    static void verify(final String id, final Ready ready) {
        final CookieManager cookies = CookieManager.getInstance();
        try {
            if (!hasAccountCookies(cookies, id)) {
                ready.onChecked(true, false);
                return;
            }
            cookies.removeAllCookies(new ValueCallback<Boolean>() {
                @Override public void onReceiveValue(Boolean removed) {
                    boolean clean;
                    try { clean = !hasAccountCookies(cookies, id); }
                    catch (RuntimeException e) { clean = false; }
                    if (clean) android.util.Log.i("HomeLauncher", "music private: cookies cleared");
                    ready.onChecked(clean, clean);
                }
            });
        } catch (RuntimeException e) {
            ready.onChecked(false, false);
        }
    }

    private static boolean hasAccountCookies(CookieManager cookies, String id) {
        if (MusicRules.accountCookies(cookies.getCookie("https://www.youtube.com/embed/" + id))
                || MusicRules.accountCookies(cookies.getCookie("https://www.youtube-nocookie.com/embed/" + id)))
            return true;
        for (String url : URLS) if (MusicRules.accountCookies(cookies.getCookie(url))) return true;
        return false;
    }
}
