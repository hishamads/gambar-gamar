package com.hishamads.gambar.probe;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** يحدّث التطبيق من آخر نسخة في GitHub ويثبّتها. يشتغل في خيط خلفي ويبلّغ بالحالة والنسبة. */
public final class Updater {

    public interface Listener {
        /** pct: ‎-1 = بدون نسبة. done = انتهى (نجح أو فشل). */
        void update(String status, int pct, boolean done);
    }

    private static final String RELEASES = "https://api.github.com/repos/hishamads/gambar-gamar/releases/latest";
    private static final String ACTION = "com.hishamads.gambar.probe.UPDATE_RESULT";
    private static volatile boolean running;

    /** يرجّع رقم آخر نسخة على GitHub (من التحويلة، بدون حد طلبات)، أو ‎-1. يُستدعى من خيط خلفي. */
    public static int latestVersion() {
        try {
            HttpURLConnection r = open("https://github.com/hishamads/gambar-gamar/releases/latest");
            r.setInstanceFollowRedirects(false);
            String loc = r.getHeaderField("Location");
            r.disconnect();
            if (loc != null && loc.contains("/tag/")) return Integer.parseInt(loc.substring(loc.lastIndexOf('/') + 1).replaceAll("\\D+", ""));
        } catch (Throwable ignored) { }
        return -1;
    }

    public static void start(Context ctx, Listener l) {
        if (running) { l.update("التحديث شغّال…", -1, false); return; }
        running = true;
        final Context c = ctx.getApplicationContext();
        new Thread(() -> { try { run(c, ctx, l); } finally { } }, "updater").start();
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "gambar-gamar");
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        return c;
    }

    private static void run(Context c, Context act, Listener l) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !c.getPackageManager().canRequestPackageInstalls()) {
                l.update("اسمح لقمر قنبر بتثبيت التحديثات من الصفحة اللي ظهرت، ثم ارجع واضغط «تحديث» مرة ثانية", -1, true);
                act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                running = false;
                return;
            }
            l.update("أبحث عن تحديث…", -1, false);
            // نعرف آخر نسخة من تحويلة github.com (بدون حد طلبات)، ولو فشلت نرجع لـ API.
            int latest = -1;
            String apk = null;
            try {
                HttpURLConnection r = open("https://github.com/hishamads/gambar-gamar/releases/latest");
                r.setInstanceFollowRedirects(false);
                String loc = r.getHeaderField("Location");
                r.disconnect();
                if (loc != null && loc.contains("/tag/")) {
                    String tag = loc.substring(loc.lastIndexOf('/') + 1);
                    latest = Integer.parseInt(tag.replaceAll("\\D+", ""));
                    apk = "https://github.com/hishamads/gambar-gamar/releases/download/" + tag + "/gambar-probe.apk";
                }
            } catch (Throwable ignored) { }
            if (latest < 0) {
                HttpURLConnection h = open(RELEASES);
                h.setRequestProperty("Accept", "application/vnd.github+json");
                int code = h.getResponseCode();
                if (code == 403 || code == 429) throw new Exception("GitHub رفض الطلب مؤقتاً (كثرة طلبات من نفس الشبكة). جرّب بعد ساعة");
                if (code != 200) throw new Exception("رد GitHub " + code);
                String body;
                try (InputStream in = h.getInputStream(); ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    body = new String(bo.toByteArray(), StandardCharsets.UTF_8);
                }
                JSONObject j = new JSONObject(body);
                latest = Integer.parseInt(j.getString("tag_name").replaceAll("\\D+", ""));
                JSONArray as = j.getJSONArray("assets");
                for (int k = 0; k < as.length(); k++) if (as.getJSONObject(k).getString("name").endsWith(".apk")) { apk = as.getJSONObject(k).getString("browser_download_url"); break; }
            }
            int cur = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
            if (latest <= cur) { l.update("✓ عندك آخر نسخة (" + cur + ")", 100, true); running = false; return; }
            if (apk == null) { l.update("✗ التحديث ما فيه ملف تطبيق", -1, true); running = false; return; }

            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            int sid = pi.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
            try (PackageInstaller.Session s = pi.openSession(sid)) {
                HttpURLConnection d = open(apk);
                int total = d.getContentLength();
                try (InputStream in = d.getInputStream(); OutputStream o = s.openWrite("update.apk", 0, total > 0 ? total : -1)) {
                    byte[] buf = new byte[65536]; int n; long done = 0; int last = -1;
                    while ((n = in.read(buf)) > 0) {
                        o.write(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) (done * 100 / total) : -1;
                        if (pct != last) { last = pct; l.update("ينزّل النسخة " + latest + "…", pct, false); }
                    }
                    s.fsync(o);
                }
                c.registerReceiver(new BroadcastReceiver() {
                    @Override public void onReceive(Context x, Intent i) {
                        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
                        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                            Intent conf = i.getParcelableExtra(Intent.EXTRA_INTENT);
                            if (conf != null) { conf.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); x.startActivity(conf); }
                            l.update("اضغط «تثبيت» في النافذة اللي ظهرت", 100, false);
                            return;
                        }
                        try { x.unregisterReceiver(this); } catch (Throwable ignored) { }
                        running = false;
                        if (st == PackageInstaller.STATUS_SUCCESS) l.update("✓ تم التحديث، يعيد التشغيل…", 100, true);
                        else l.update("✗ ما تم التحديث: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), -1, true);
                    }
                }, new IntentFilter(ACTION));
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? (1 << 25) : 0);
                PendingIntent pend = PendingIntent.getBroadcast(c, sid, new Intent(ACTION).setPackage(c.getPackageName()), flags);
                l.update("يثبّت النسخة " + latest + "… الشاشة بترجع لحالها", 100, false);
                s.commit(pend.getIntentSender());
            }
        } catch (Throwable e) {
            running = false;
            String m = e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException || e instanceof java.net.SocketTimeoutException
                    ? "✗ ما فيه إنترنت. شغّل نقطة الاتصال في الجوال واتصل فيها من شبكة السيارة" : "✗ تعذّر التحديث: " + (e instanceof java.io.FileNotFoundException ? "الملف غير موجود على GitHub" : e.getMessage());
            l.update(m, -1, true);
        }
    }
}
