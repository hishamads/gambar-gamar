package com.hishamads.gambar.probe;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * التحكم بأغاني البلوتوث عن طريق خدمة البلوتوث في السيارة (IBtCtrlInterface).
 * أسماء الدوال غير معروفة مسبقاً، فنختارها بالاسم (next / prev / play / pause).
 */
public class BtMusic {
    private static final String ITF = "com.zhonghong.bluetooth.aidl.IBtCtrlInterface";
    private final Context ctx;
    private Object svc;
    private Method mNext, mPrev, mToggle, mPlay, mPause;
    public volatile String info = "BT: …";
    /** كل دوال خدمة البلوتوث (للتشخيص). */
    public volatile String allMethods = "";
    private boolean binding;

    public BtMusic(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    public void connect() {
        if (svc != null || binding) return;
        binding = true;
        try {
            Intent i = new Intent().setComponent(new ComponentName("com.zhonghong.bluetooth", "com.zhonghong.bluetooth.service.BtService"));
            boolean ok = ctx.bindService(i, new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) { setup(b); binding = false; }
                @Override public void onServiceDisconnected(ComponentName n) { svc = null; binding = false; info = "BT: انقطع"; }
            }, Context.BIND_AUTO_CREATE);
            if (!ok) { info = "BT: رفض الاتصال"; binding = false; }
        } catch (Throwable e) { info = "BT: " + e.getClass().getSimpleName(); binding = false; }
    }

    private void setup(IBinder b) {
        for (String pkg : new String[]{"com.zhonghong.bluetooth", "com.zhonghong.launcher"}) {
            try {
                ClassLoader cl = ctx.createPackageContext(pkg, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY).getClassLoader();
                Class<?> itf = cl.loadClass(ITF);
                svc = cl.loadClass(ITF + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
                List<String> music = new ArrayList<>();
                StringBuilder all = new StringBuilder();
                for (Method m : itf.getDeclaredMethods()) {
                    all.append(m.getName()).append('(');
                    Class<?>[] ps = m.getParameterTypes();
                    for (int i = 0; i < ps.length; i++) all.append(i > 0 ? "," : "").append(ps[i].getSimpleName());
                    all.append(")→").append(m.getReturnType().getSimpleName()).append('\n');
                }
                allMethods = all.toString();
                for (Method m : itf.getMethods()) {
                    String n = m.getName().toLowerCase(Locale.ROOT);
                    boolean noArg = m.getParameterTypes().length == 0;
                    if (n.contains("music") || n.contains("avrcp") || n.contains("play") || n.contains("next") || n.contains("prev") || n.contains("pause"))
                        music.add(m.getName() + (noArg ? "" : "(" + m.getParameterTypes().length + ")"));
                    if (!noArg || n.startsWith("get") || n.startsWith("is") || n.startsWith("set") || n.contains("call") || n.contains("dial")) continue;
                    if (n.contains("next") && mNext == null) mNext = m;
                    else if ((n.contains("prev") || n.contains("last") || n.contains("pre")) && mPrev == null) mPrev = m;
                    else if ((n.contains("playpause") || n.contains("toggle") || n.contains("play_pause")) && mToggle == null) mToggle = m;
                    else if (n.contains("pause") && mPause == null) mPause = m;
                    else if (n.contains("play") && mPlay == null) mPlay = m;
                }
                info = "BT ✓ " + (music.isEmpty() ? "لا دوال" : android.text.TextUtils.join(" ", music));
                return;
            } catch (Throwable e) {
                info = "BT ✗ " + pkg + ": " + (e.getCause() != null ? e.getCause() : e).getClass().getSimpleName();
            }
        }
    }

    private boolean call(Method m) {
        if (svc == null || m == null) return false;
        try { m.invoke(svc); return true; } catch (Throwable e) { info = "BT ✗ " + m.getName() + ": " + (e.getCause() != null ? e.getCause() : e).getClass().getSimpleName(); return false; }
    }

    private Method mName;
    private boolean nameLooked;

    /** اسم الجوال المتصل ببلوتوث السيارة، لو الخدمة تعطيه. */
    public String deviceName() {
        if (svc == null) { connect(); return ""; }
        if (!nameLooked) {
            nameLooked = true;
            try {
                for (Method m : svc.getClass().getMethods()) {
                    String n = m.getName().toLowerCase(Locale.ROOT);
                    if (m.getParameterTypes().length == 0 && m.getReturnType() == String.class && n.startsWith("get")
                            && (n.contains("connect") || n.contains("remote") || n.contains("device")) && n.contains("name")) { mName = m; break; }
                }
            } catch (Throwable ignored) { }
        }
        if (mName != null) {
            try { Object o = mName.invoke(svc); if (o != null && !o.toString().trim().isEmpty()) return o.toString().trim(); } catch (Throwable ignored) { }
        }
        android.bluetooth.BluetoothDevice d = connectedDevice();
        return d != null && d.getName() != null ? d.getName() : "";
    }

    /** الجهاز المتصل حالياً من بلوتوث أندرويد (لو السيارة تستخدمه). */
    public android.bluetooth.BluetoothDevice connectedDevice() {
        for (android.bluetooth.BluetoothDevice d : paired()) {
            try { if ((Boolean) d.getClass().getMethod("isConnected").invoke(d)) return d; } catch (Throwable ignored) { }
        }
        return null;
    }

    /** الأجهزة المربوطة بالسيارة. */
    public java.util.List<android.bluetooth.BluetoothDevice> paired() {
        java.util.List<android.bluetooth.BluetoothDevice> r = new java.util.ArrayList<>();
        try {
            android.bluetooth.BluetoothAdapter a = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (a != null && a.getBondedDevices() != null) r.addAll(a.getBondedDevices());
        } catch (Throwable ignored) { }
        return r;
    }

    /** يطلب من خدمة بلوتوث السيارة الاتصال بجهاز (بعنوانه). يرجع false لو ما لقى أمر مناسب. */
    public boolean connectTo(String address) {
        connect();
        if (svc == null) return false;
        try {
            for (Method m : svc.getClass().getMethods()) {
                String n = m.getName().toLowerCase(Locale.ROOT);
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 1 && p[0] == String.class && n.contains("connect") && !n.contains("dis") && !n.contains("is")) {
                    m.invoke(svc, address);
                    info = "BT ✓ " + m.getName() + "(" + address + ")";
                    return true;
                }
            }
        } catch (Throwable e) { info = "BT ✗ connect: " + (e.getCause() != null ? e.getCause() : e).getClass().getSimpleName(); }
        return false;
    }

    public boolean next() { connect(); return call(mNext); }
    public boolean prev() { connect(); return call(mPrev); }
    /** paused = الحالة المطلوبة بعد الضغط. */
    public boolean playPause(boolean pause) {
        connect();
        if (mToggle != null) return call(mToggle);
        return call(pause ? mPause : mPlay);
    }
}
