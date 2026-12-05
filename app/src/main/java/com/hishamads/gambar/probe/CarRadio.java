package com.hishamads.gambar.probe;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.IBinder;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * راديو السيارة عن طريق خدمة الراديو في النظام (IRadioAidlInterface).
 * ما نعرف أي تطبيق يقدّم الخدمة ولا أسماء دوالها، فنجرّب خدمات الشركة واحدة واحدة
 * ونقارن وصف الواجهة، ونختار الدوال بأسمائها.
 */
public class CarRadio {
    private static final String ITF = "com.zhonghong.mediaaidl.radio.IRadioAidlInterface";
    private final Context ctx;
    private Object svc;
    private final List<Method> methods = new ArrayList<>();
    public volatile String info = "راديو: …";
    public String where = "";
    private boolean searching;
    private int tried;

    public CarRadio(Context c) { ctx = c.getApplicationContext(); }

    public boolean ready() { return svc != null; }

    public void connect() {
        if (svc != null || searching) return;
        searching = true;
        Deque<ComponentName> q = new ArrayDeque<>();
        PackageManager pm = ctx.getPackageManager();
        for (PackageInfo pi : pm.getInstalledPackages(PackageManager.GET_SERVICES)) {
            String p = pi.packageName;
            if (!(p.startsWith("com.zhonghong") || p.startsWith("com.yftech") || p.contains("radio") || p.contains("media"))) continue;
            if (pi.services == null) continue;
            for (ServiceInfo s : pi.services) {
                String n = s.name.toLowerCase(Locale.ROOT);
                // نبدأ بالخدمات اللي اسمها يدل على الراديو أو الوسائط.
                if (n.contains("radio")) q.addFirst(new ComponentName(p, s.name));
                else if (n.contains("media") || n.contains("music") || p.startsWith("com.zhonghong")) q.addLast(new ComponentName(p, s.name));
            }
        }
        info = "راديو: يدوّر في " + q.size() + " خدمة";
        tryNext(q);
    }

    private void tryNext(Deque<ComponentName> q) {
        ComponentName cn = q.pollFirst();
        if (cn == null) { searching = false; info = "راديو ✗ ما لقيت خدمة الراديو — " + tried; return; }
        tried++;
        info = "راديو: يجرّب " + cn.getClassName().replaceAll(".*\\.", "") + " (باقي " + q.size() + ")";
        final boolean[] done = {false};
        ServiceConnection sc = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n, IBinder b) {
                if (done[0]) return;
                done[0] = true;
                String d = "";
                try { d = b.getInterfaceDescriptor(); } catch (Throwable ignored) { }
                if (ITF.equals(d) && setup(n.getPackageName(), b)) { where = n.getClassName(); searching = false; return; }
                try { ctx.unbindService(this); } catch (Throwable ignored) { }
                tryNext(q);
            }
            @Override public void onServiceDisconnected(ComponentName n) { svc = null; info = "راديو: انقطع"; }
        };
        boolean ok = false;
        try { ok = ctx.bindService(new Intent().setComponent(cn), sc, Context.BIND_AUTO_CREATE); } catch (Throwable ignored) { }
        if (!ok) { done[0] = true; tryNext(q); return; }
        // بعض الخدمات ما ترد أبداً: بعد ثانيتين ننتقل للي بعدها.
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (done[0]) return;
            done[0] = true;
            try { ctx.unbindService(sc); } catch (Throwable ignored) { }
            tryNext(q);
        }, 2000);
    }

    private boolean setup(String pkg, IBinder b) {
        for (String p : new String[]{pkg, "com.zhonghong.launcher"}) {
            try {
                ClassLoader cl = ctx.createPackageContext(p, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY).getClassLoader();
                Class<?> itf = cl.loadClass(ITF);
                svc = cl.loadClass(ITF + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
                methods.clear();
                StringBuilder sb = new StringBuilder();
                for (Method m : itf.getDeclaredMethods()) {
                    methods.add(m);
                    sb.append(m.getName()).append('(');
                    Class<?>[] ps = m.getParameterTypes();
                    for (int i = 0; i < ps.length; i++) sb.append(i > 0 ? "," : "").append(ps[i].getSimpleName());
                    sb.append(") ");
                }
                info = "راديو ✓ " + sb.toString().trim();
                return true;
            } catch (Throwable e) {
                info = "راديو ✗ " + (e.getCause() != null ? e.getCause() : e).getClass().getSimpleName();
            }
        }
        return false;
    }

    /** كل الدوال، للعرض في نافذة التفاصيل. */
    public String methodList() { return info; }

    /** أول دالة بدون مدخلات اسمها يحتوي أحد الكلمات. */
    private Method find(int args, String... keys) {
        for (String k : keys)
            for (Method m : methods) {
                String n = m.getName().toLowerCase(Locale.ROOT);
                if (n.contains(k) && m.getParameterTypes().length == args && !n.startsWith("register") && !n.startsWith("unregister")) return m;
            }
        return null;
    }

    private Object call(Method m, Object... a) {
        if (svc == null || m == null) return null;
        try { return m.invoke(svc, a); } catch (Throwable e) { info = "راديو ✗ " + m.getName(); return null; }
    }

    public boolean next() { connect(); Method m = find(0, "seekup", "nextstation", "seeknext", "next", "tuneup", "stepup"); call(m); return m != null; }
    public boolean prev() { connect(); Method m = find(0, "seekdown", "prevstation", "seekprev", "prev", "pre", "tunedown", "stepdown"); call(m); return m != null; }
    public boolean scan() { connect(); Method m = find(0, "scan", "search", "autostore", "auto"); call(m); return m != null; }

    public boolean toggle(boolean pause) {
        connect();
        Method m = pause ? find(0, "pause", "stop", "mute", "close") : find(0, "play", "resume", "open", "start", "unmute");
        if (m == null) m = find(0, "playpause", "toggle");
        call(m);
        return m != null;
    }

    public boolean switchBand() {
        connect();
        Method m = find(0, "switchband", "changeband", "nextband", "band");
        if (m != null) { call(m); return true; }
        Method set = find(1, "setband");
        if (set == null) return false;
        int cur = band();
        call(set, cur == 0 ? 1 : 0);
        return true;
    }

    /** التردد الحالي كما يرجعه النظام (رقم خام)، أو ‎-1. */
    public int freq() {
        Method m = find(0, "getcurfreq", "getcurrentfreq", "getfreq", "freq");
        Object o = call(m);
        return o instanceof Number ? ((Number) o).intValue() : -1;
    }

    public int band() {
        Method m = find(0, "getcurband", "getband", "band");
        if (m != null && m.getName().toLowerCase(Locale.ROOT).startsWith("get")) {
            Object o = call(m);
            if (o instanceof Number) return ((Number) o).intValue();
        }
        return -1;
    }

    /** يحوّل الرقم الخام لنص مثل «FM 98.4» أو «AM 1080». */
    public String freqText() {
        int f = freq();
        if (f <= 0) return "";
        if (f >= 8750 && f <= 10800) return String.format(Locale.ROOT, "FM %.1f", f / 100.0);
        if (f >= 87500 && f <= 108000) return String.format(Locale.ROOT, "FM %.1f", f / 1000.0);
        if (f >= 875 && f <= 1080) return String.format(Locale.ROOT, "FM %.1f", f / 10.0);
        if (f >= 520 && f <= 1720) return "AM " + f;
        return String.valueOf(f);
    }
}
