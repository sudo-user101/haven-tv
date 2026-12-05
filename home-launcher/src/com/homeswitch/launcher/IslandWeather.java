package com.homeswitch.launcher;

import com.homeswitch.ui.Glyph;

import org.json.JSONArray;
import org.json.JSONObject;

final class IslandWeather {
    static final long REFRESH_MS = 30 * 60_000L;
    private static final long INTERVAL = 15 * IslandInfoRules.MINUTE;
    final String temperature;
    final int glyph;
    final long rainStart, rainEnd;

    IslandWeather(JSONObject weather, long now) throws Exception {
        JSONObject current = weather.getJSONObject("current");
        temperature = Math.round(current.getDouble("temperature_2m")) + "°";
        int code = current.getInt("weather_code");
        glyph = code >= 95 ? Glyph.STORM : code >= 51 ? Glyph.RAIN : code > 1 ? Glyph.CLOUD
                : current.optInt("is_day", 1) == 1 ? Glyph.SUN : Glyph.MOON;
        JSONObject forecast = weather.optJSONObject("minutely_15");
        if (forecast == null) {
            rainStart = rainEnd = -1;
            return;
        }
        JSONArray times = forecast.getJSONArray("time");
        JSONArray rain = forecast.getJSONArray("precipitation");
        int count = Math.min(times.length(), rain.length());
        long[] ends = new long[count];
        double[] precipitation = new double[count];
        for (int i = 0; i < count; i++) {
            ends[i] = 1000 * times.getLong(i);
            precipitation[i] = rain.optDouble(i, Double.NaN);
        }
        boolean raining = current.optDouble("precipitation", 0) > 0 || code >= 51 && code <= 67
                || code >= 80 && code <= 82 || code >= 95;
        rainStart = IslandInfoRules.rainOnset(now, raining, INTERVAL, ends, precipitation);
        rainEnd = rainStart > 0 ? IslandInfoRules.rainEnd(rainStart, INTERVAL, ends, precipitation) : -1;
    }

    static JSONObject locate(String city) throws Exception {
        return new JSONObject(Net.get("https://geocoding-api.open-meteo.com/v1/search?count=1&name="
                + Net.enc(city), null)).getJSONArray("results").getJSONObject(0);
    }

    static JSONObject fetch(float latitude, float longitude, boolean rain) throws Exception {
        String url = "https://api.open-meteo.com/v1/forecast?latitude=" + latitude + "&longitude=" + longitude
                + "&timeformat=unixtime&current=temperature_2m,weather_code,is_day";
        if (rain) url += ",precipitation&minutely_15=precipitation&forecast_minutely_15=9";
        JSONObject data = new JSONObject(Net.get(url, null));
        new IslandWeather(data, System.currentTimeMillis());
        return data;
    }
}
