package com.homeswitch.launcher;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/** Optional YouTube ad filtering for the launcher WebView. */
final class AdShield {
    static final String KEY = "youtube.blockAds";
    private static final String PLAYER = "/youtubei/v1/player";
    private static final String[] AD_FIELDS = {"adPlacements", "playerAds", "adSlots"};
    private final AtomicInteger blocked = new AtomicInteger();
    private volatile boolean enabled;

    static boolean enabled(Context context) { return AppPrefs.p(context).getBoolean(KEY, true); }
    void refresh(Context context) { enabled = enabled(context); }

    void count() { Log.i("HomeLauncher", "YouTube ad blocks=" + blocked.incrementAndGet()); }

    WebResourceResponse intercept(WebResourceRequest request) {
        if (!enabled) return null;
        Uri uri = request.getUrl();
        String host = uri.getHost();
        if (host == null) return null;
        host = host.toLowerCase(Locale.ROOT);
        String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
        boolean youtube = domain(host, "youtube.com") || domain(host, "youtube-nocookie.com");
        String query = uri.getQuery();
        if (domain(host, "doubleclick.net") || domain(host, "googlesyndication.com")
                || domain(host, "googleadservices.com") || path.contains("/ptracking")
                || path.contains("/get_midroll_") || path.contains("ad_break")
                || query != null && query.contains("ad_break")
                || youtube && (path.startsWith("/api/stats/ads") || path.startsWith("/pagead/")
                || path.equals("/api/stats/qoe") && query != null && query.contains("adformat"))) {
            count();
            return response("text/plain", 204, "No Content", new byte[0]);
        }
        // WebResourceRequest exposes no POST body. The page hook handles those responses.
        if (youtube && PLAYER.equals(path) && "GET".equals(request.getMethod())
                && "https".equals(uri.getScheme())) return playerResponse(request);
        return null;
    }

    private WebResourceResponse playerResponse(WebResourceRequest request) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(request.getUrl().toString()).openConnection();
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(3000);
            connection.setInstanceFollowRedirects(false);
            for (Map.Entry<String, String> header : request.getRequestHeaders().entrySet()) {
                if (!"Accept-Encoding".equalsIgnoreCase(header.getKey()))
                    connection.setRequestProperty(header.getKey(), header.getValue());
            }
            if (connection.getResponseCode() != 200) return null;
            JSONObject player = new JSONObject(new String(Net.readAll(connection.getInputStream()), StandardCharsets.UTF_8));
            boolean changed = false;
            for (String field : AD_FIELDS) if (player.remove(field) != null) changed = true;
            if (changed) count();
            Map<String, String> headers = new HashMap<>();
            for (String name : new String[]{"Access-Control-Allow-Origin", "Access-Control-Allow-Credentials", "Vary"}) {
                String value = connection.getHeaderField(name);
                if (value != null) headers.put(name, value);
            }
            return new WebResourceResponse("application/json", "UTF-8", 200, "OK", headers,
                    new ByteArrayInputStream(player.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ignored) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static boolean domain(String host, String root) {
        return host.equals(root) || host.endsWith("." + root);
    }

    private static WebResourceResponse response(String type, int status, String reason, byte[] body) {
        return new WebResourceResponse(type, "UTF-8", status, reason, Collections.<String, String>emptyMap(),
                new ByteArrayInputStream(body));
    }

    String installScript() {
        if (!enabled) return "";
        return "(function(){if(window.bedroomAdCheck){window.bedroomCleanPlayer();return;}"
                + "function clean(o){if(!o||typeof o!=='object')return o;var changed=false;"
                + "['adPlacements','playerAds','adSlots'].forEach(function(k){if(k in o){delete o[k];changed=true;}});"
                + "if(changed)Bridge.adBlocked();return o;}"
                + "function player(url){try{return new URL(url,location.href).pathname==='/youtubei/v1/player';}"
                + "catch(e){return false;}}"
                + "var fetch=window.fetch;if(fetch)window.fetch=function(input){"
                + "var result=fetch.apply(this,arguments);if(!player(input&&input.url||input))return result;"
                + "return result.then(function(r){return r.clone().json().then(function(o){"
                + "return new Response(JSON.stringify(clean(o)),{status:r.status,statusText:r.statusText,headers:r.headers});"
                + "}).catch(function(){return r;});});};"
                + "var proto=XMLHttpRequest.prototype,open=proto.open;"
                + "proto.open=function(method,url){var result=open.apply(this,arguments);if(!player(url))return result;"
                + "var xhr=this;['response','responseText'].forEach(function(k){"
                + "var get=Object.getOwnPropertyDescriptor(proto,k).get;"
                + "Object.defineProperty(xhr,k,{configurable:true,get:function(){var value=get.call(xhr);"
                + "if(xhr.readyState!==4)return value;try{return typeof value==='string'"
                + "?JSON.stringify(clean(JSON.parse(value))):clean(value);}catch(e){return value;}}});});return result;};"
                + "var style=document.createElement('style');"
                + "style.textContent='.ad-showing video{opacity:0!important}';"
                + "window.bedroomCleanPlayer=function(){clean(window.ytInitialPlayerResponse);"
                + "var parent=document.head||document.documentElement;"
                + "if(parent&&!style.parentNode)parent.appendChild(style);};"
                + "window.bedroomCleanPlayer();"
                + "var adSource='',contentSource='',skipped=false;"
                + "window.bedroomAdCheck=function(v){var p=document.getElementById('movie_player');"
                + "var src=v.currentSrc||v.src||'';"
                + "var ad=p&&p.classList.contains('ad-showing')||/[?&](?:oad|adformat)=|\\/pagead\\//i.test(src)"
                + "||(adSource&&src===adSource);if(!ad){contentSource=src;adSource='';skipped=false;return false;}"
                + "if(src&&src!==contentSource&&v.duration>0&&p&&p.classList.contains('ad-showing'))adSource=src;"
                + "v.muted=true;if(v.style.opacity!=='0')v.style.setProperty('opacity','0','important');"
                + "var button=document.querySelector('.ytp-ad-skip-button,.ytp-skip-ad-button');"
                + "if(button)button.click();else if(!v.seeking&&isFinite(v.duration)&&v.currentTime<v.duration-.1)"
                + "try{v.currentTime=v.duration;}catch(e){}"
                + "if(!skipped){Bridge.adBlocked();skipped=true;}return true;};})();";
    }
}
