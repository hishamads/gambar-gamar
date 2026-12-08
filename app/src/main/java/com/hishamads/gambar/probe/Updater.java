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
    /** آخر مرة تحرك فيها التحديث، عشان ما يعلق «شغّال» للأبد. */
    private static volatile long lastBeat;
    private static volatile String stage = "";

    /** تثبيت يدوي بمثبّت النظام العادي (لو جلسة التثبيت ما ردّت). */
    public static boolean manualInstall(Context c) {
        try {
            if (!downloaded(c)) return false;
            c.startActivity(new Intent(Intent.ACTION_INSTALL_PACKAGE).setData(ApkProvider.uri())
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true));
            return true;
        } catch (Throwable e) {
            try {
                c.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(ApkProvider.uri(), "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (Throwable e2) { return false; }
        }
    }

    public static boolean downloaded(Context c) { return ApkProvider.file(c).length() > 100000; }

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
        if (running && System.currentTimeMillis() - lastBeat < 90000) { l.update("التحديث شغّال… (" + stage + ")", -1, false); return; }
        running = true;
        lastBeat = System.currentTimeMillis();
        final Context c = ctx.getApplicationContext();
        final Listener wrap = (s, p, done) -> { lastBeat = System.currentTimeMillis(); stage = s; if (done) running = false; l.update(s, p, done); };
        new Thread(() -> run(c, ctx, wrap), "updater").start();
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
            if (latest <= cur) { l.update("✓ عندك آخر نسخة (" + cur + ")", 100, true); return; }
            if (apk == null) { l.update("✗ التحديث ما فيه ملف تطبيق", -1, true); return; }

            // 1) ننزّل الملف كامل أولاً
            java.io.File f = ApkProvider.file(c);
            HttpURLConnection d = open(apk);
            int code = d.getResponseCode();
            if (code != 200) throw new Exception("رد GitHub " + code + " على ملف التحديث");
            int total = d.getContentLength();
            try (InputStream in = d.getInputStream(); OutputStream o = new java.io.FileOutputStream(f)) {
                byte[] buf = new byte[65536]; int n; long done = 0; int last = -1;
                while ((n = in.read(buf)) > 0) {
                    o.write(buf, 0, n);
                    done += n;
                    int pct = total > 0 ? (int) (done * 100 / total) : -1;
                    if (pct != last) { last = pct; l.update("ينزّل النسخة " + latest + "…", pct, false); }
                }
            }
            if (total > 0 && f.length() != total) throw new Exception("التنزيل ما اكتمل، جرّب مرة ثانية");

            // 2) نثبّت بجلسة التثبيت، ولو ما ردّت خلال 12 ثانية نفتح مثبّت النظام العادي
            final boolean[] answered = {false};
            final int ver = latest;
            try {
                PackageInstaller pi = c.getPackageManager().getPackageInstaller();
                int sid = pi.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
                try (PackageInstaller.Session s = pi.openSession(sid)) {
                    try (InputStream in = new java.io.FileInputStream(f); OutputStream o = s.openWrite("update.apk", 0, f.length())) {
                        byte[] buf = new byte[65536]; int n;
                        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                        s.fsync(o);
                    }
                    c.registerReceiver(new BroadcastReceiver() {
                        @Override public void onReceive(Context x, Intent i) {
                            answered[0] = true;
                            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
                            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                                Intent conf = i.getParcelableExtra(Intent.EXTRA_INTENT);
                                try { if (conf != null) { conf.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); x.startActivity(conf); } }
                                catch (Throwable e) { manualInstall(x); }
                                l.update("اضغط «تثبيت» في النافذة اللي ظهرت", 100, true);
                                return;
                            }
                            try { x.unregisterReceiver(this); } catch (Throwable ignored) { }
                            if (st == PackageInstaller.STATUS_SUCCESS) l.update("✓ تم التحديث، يعيد التشغيل…", 100, true);
                            else if (manualInstall(x)) l.update("جلسة التثبيت رفضت، فتحت مثبّت النظام: اضغط «تثبيت»", 100, true);
                            else l.update("✗ ما تم التحديث: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), -1, true);
                        }
                    }, new IntentFilter(ACTION));
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? (1 << 25) : 0);
                    PendingIntent pend = PendingIntent.getBroadcast(c, sid, new Intent(ACTION).setPackage(c.getPackageName()), flags);
                    l.update("يثبّت النسخة " + ver + "…", 100, false);
                    s.commit(pend.getIntentSender());
                }
            } catch (Throwable e) {
                answered[0] = true;
                if (manualInstall(c)) l.update("فتحت مثبّت النظام: اضغط «تثبيت»", 100, true);
                else throw e;
            }
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (answered[0]) return;
                if (manualInstall(c)) l.update("التثبيت ما ردّ، فتحت مثبّت النظام: اضغط «تثبيت»", 100, true);
                else l.update("✗ التثبيت ما ردّ. اضغط «تثبيت يدوي»", -1, true);
            }, 12000);
        } catch (Throwable e) {
            String m = e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException || e instanceof java.net.SocketTimeoutException
                    ? "✗ ما فيه إنترنت. شغّل نقطة الاتصال في الجوال واتصل فيها من شبكة السيارة" : "✗ تعذّر التحديث: " + (e instanceof java.io.FileNotFoundException ? "الملف غير موجود على GitHub" : e.getMessage());
            l.update(m, -1, true);
        }
    }
}
