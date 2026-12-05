package com.hishamads.gambar.probe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** الطقس الحالي من Open-Meteo (بدون مفتاح) حسب موقع السيارة. يحفظ آخر قراءة لوقت انقطاع الإنترنت. */
public final class Weather {
    public double temp = Double.NaN, hi = Double.NaN, lo = Double.NaN, wind = Double.NaN;
    public int code = -1, humidity = -1;
    public boolean isDay = true;
    public long at;
    public String place = "", error = "";

    public static Weather cached(Context c) {
        Weather w = new Weather();
        try { w.parse(new JSONObject(prefs(c).getString("weather", "{}"))); w.at = prefs(c).getLong("weatherAt", 0); w.place = prefs(c).getString("weatherPlace", ""); } catch (Throwable ignored) { }
        return w;
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("gambar", Context.MODE_PRIVATE); }

    @SuppressLint("MissingPermission")
    private static Location location(Context c) {
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        Location best = null;
        try {
            for (String p : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (Throwable ignored) { }
        return best;
    }

    /** يجيب الطقس الحالي (خيط خلفي). */
    public static Weather fetch(Context c) {
        Weather w = cached(c);
        Location l = location(c);
        if (l == null) { w.error = "no-location"; return w; }
        try {
            String u = String.format(Locale.ROOT,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m,is_day&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1",
                    l.getLatitude(), l.getLongitude());
            HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
            h.setConnectTimeout(10000);
            h.setReadTimeout(15000);
            String body;
            try (InputStream in = h.getInputStream(); ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
                byte[] b = new byte[8192]; int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                body = new String(bo.toByteArray(), StandardCharsets.UTF_8);
            }
            JSONObject j = new JSONObject(body);
            w = new Weather();
            w.parse(j);
            w.at = System.currentTimeMillis();
            try {
                android.location.Geocoder g = new android.location.Geocoder(c, new Locale("ar"));
                java.util.List<android.location.Address> a = g.getFromLocation(l.getLatitude(), l.getLongitude(), 1);
                if (a != null && !a.isEmpty()) w.place = a.get(0).getLocality() != null ? a.get(0).getLocality() : a.get(0).getAdminArea();
            } catch (Throwable ignored) { }
            if (w.place == null) w.place = "";
            prefs(c).edit().putString("weather", body).putLong("weatherAt", w.at).putString("weatherPlace", w.place).apply();
        } catch (Throwable e) {
            w.error = "net";
        }
        return w;
    }

    private void parse(JSONObject j) {
        JSONObject cur = j.optJSONObject("current");
        if (cur != null) {
            temp = cur.optDouble("temperature_2m", Double.NaN);
            humidity = cur.optInt("relative_humidity_2m", -1);
            code = cur.optInt("weather_code", -1);
            wind = cur.optDouble("wind_speed_10m", Double.NaN);
            isDay = cur.optInt("is_day", 1) == 1;
        }
        JSONObject d = j.optJSONObject("daily");
        if (d != null) {
            try { hi = d.getJSONArray("temperature_2m_max").getDouble(0); lo = d.getJSONArray("temperature_2m_min").getDouble(0); } catch (Throwable ignored) { }
        }
    }

    public String icon() {
        if (code < 0) return "🌡";
        if (code == 0) return isDay ? "☀️" : "🌙";
        if (code <= 2) return isDay ? "⛅" : "☁️";
        if (code == 3) return "☁️";
        if (code == 45 || code == 48) return "🌫";
        if (code <= 67 || (code >= 80 && code <= 82)) return "🌧";
        if (code <= 77 || code == 85 || code == 86) return "❄️";
        if (code >= 95) return "⛈";
        return "🌡";
    }

    public String text(boolean en) {
        if (code < 0) return "";
        if (code == 0) return en ? "Clear" : "صافي";
        if (code <= 2) return en ? "Partly cloudy" : "غائم جزئياً";
        if (code == 3) return en ? "Cloudy" : "غائم";
        if (code == 45 || code == 48) return en ? "Fog" : "ضباب";
        if (code <= 57) return en ? "Drizzle" : "رذاذ";
        if (code <= 67 || (code >= 80 && code <= 82)) return en ? "Rain" : "مطر";
        if (code <= 77 || code == 85 || code == 86) return en ? "Snow" : "ثلج";
        if (code >= 95) return en ? "Thunderstorm" : "عواصف رعدية";
        return "";
    }
}
