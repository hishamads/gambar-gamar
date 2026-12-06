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
    private ClassLoader loader;

    // ---------- استكشاف: الأحداث اللي ترسلها خدمة البلوتوث، وثوابت الأوامر ----------
    private static final String CB = "com.zhonghong.bluetooth.aidl.IBtDataCallback";
    public final java.util.LinkedList<String> events = new java.util.LinkedList<>();

    /** نسجّل مستمع لكل الأنواع 0..40، ونحفظ آخر الأحداث (رقم النوع والنصوص) عشان نعرف المفاتيح. */
    private void listen(ClassLoader cl) {
        try {
            android.os.Binder cb = new android.os.Binder() {
                @Override protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) {
                    if (code == INTERFACE_TRANSACTION) { if (reply != null) reply.writeString(CB); return true; }
                    if (code >= FIRST_CALL_TRANSACTION && code <= LAST_CALL_TRANSACTION) {
                        StringBuilder e = new StringBuilder("#").append(code).append(' ');
                        try {
                            data.enforceInterface(CB);
                            int pos = data.dataPosition();
                            try { e.append(data.readInt()); String a = data.readString(), c = data.readString(); e.append(" | ").append(a).append(" | ").append(c); }
                            catch (Throwable x) { data.setDataPosition(pos); e.append("raw ").append(data.dataAvail()); }
                        } catch (Throwable ignored) { }
                        synchronized (events) { events.addFirst(e.toString()); while (events.size() > 40) events.removeLast(); }
                        onEvent(e.toString());
                        if (reply != null) reply.writeNoException();
                        return true;
                    }
                    try { return super.onTransact(code, data, reply, flags); } catch (Throwable x) { return false; }
                }
            };
            Object cbi = cl.loadClass(CB + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, cb);
            Method reg = svc.getClass().getMethod("registerCallback", int.class, cl.loadClass(CB));
            for (int t = 0; t <= 40; t++) { try { reg.invoke(svc, t, cbi); } catch (Throwable ignored) { } }
        } catch (Throwable e) { synchronized (events) { events.add("listen ✗ " + e); } }
    }

    /** ثوابت أصناف البلوتوث (أسماء الأوامر والمفاتيح) من تطبيق البلوتوث والواجهة. */
    @SuppressWarnings("deprecation")
    public String constants() {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        java.util.regex.Pattern want = java.util.regex.Pattern.compile("(?i).*(MUSIC|PLAY|PAUSE|NEXT|PREV|NAME|CONN|DEVICE|A2DP|AVRCP|CMD|KEY|SONG|TITLE|ARTIST|STATE|STATUS|ID3|MEDIA).*");
        for (String pkg : new String[]{"com.zhonghong.bluetooth", "com.zhonghong.launcher"}) {
            try {
                android.content.pm.ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
                ClassLoader cl = ctx.createPackageContext(pkg, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY).getClassLoader();
                dalvik.system.DexFile df = new dalvik.system.DexFile(ai.sourceDir);
                java.util.Enumeration<String> en = df.entries();
                while (en.hasMoreElements()) {
                    String c = en.nextElement();
                    if (!c.startsWith("com.zhonghong") || !c.toLowerCase(Locale.ROOT).contains("bt") && !c.toLowerCase(Locale.ROOT).contains("bluetooth")) continue;
                    try {
                        Class<?> k = Class.forName(c, false, cl);
                        for (java.lang.reflect.Field fl : k.getDeclaredFields()) {
                            int mod = fl.getModifiers();
                            if (!java.lang.reflect.Modifier.isStatic(mod) || !java.lang.reflect.Modifier.isFinal(mod)) continue;
                            if (fl.getType() != int.class && fl.getType() != String.class) continue;
                            if (!want.matcher(fl.getName()).matches()) continue;
                            fl.setAccessible(true);
                            sb.append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(fl.getName()).append('=').append(fl.get(null)).append('\n');
                            if (++n >= 400) return sb.toString();
                        }
                    } catch (Throwable ignored) { }
                }
            } catch (Throwable e) { sb.append(pkg).append(" ✗ ").append(e.getClass().getSimpleName()).append('\n'); }
        }
        return sb.toString();
    }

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
                loader = cl;
                listen(cl);
                // نطلب من الخدمة ترسل أحداث الأغاني، ومعلومات الأغنية الحالية وحالتها.
                cmd(ZH_REGISTER_PLAY_CALLBACK); cmd(ZH_REQUEST_ID3); cmd(ZH_REQUEST_PLAY_STATE);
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
        String cd = get("getConnectDevice");
        if (!cd.isEmpty() && !cd.equals("null")) {
            if (cd.trim().startsWith("{")) { String n = pick(cd, "name", "deviceName", "remoteName", "value0"); if (!n.isEmpty()) return n; }
            else if (cd.trim().startsWith("[")) {
                try { org.json.JSONObject o = new org.json.JSONArray(cd).getJSONObject(0); String n = o.optString("name", o.optString("deviceName", "")); if (!n.isEmpty()) return n; } catch (Throwable ignored) { }
            } else return cd.trim();
        }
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
    /** الأجهزة المربوطة من خدمة السيارة: [اسم، عنوان]. */
    public java.util.List<String[]> zhDevices() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        String raw = get("getDevices");
        try {
            org.json.JSONArray a = raw.trim().startsWith("[") ? new org.json.JSONArray(raw)
                    : new org.json.JSONObject(raw).optJSONArray(new org.json.JSONObject(raw).keys().next());
            for (int i = 0; a != null && i < a.length(); i++) {
                Object o = a.get(i);
                if (o instanceof org.json.JSONObject) {
                    org.json.JSONObject j = (org.json.JSONObject) o;
                    String name = j.optString("name", j.optString("deviceName", j.optString("remoteName", "")));
                    String addr = j.optString("address", j.optString("addr", j.optString("mac", j.optString("deviceAddress", ""))));
                    if (!addr.isEmpty() || !name.isEmpty()) out.add(new String[]{name.isEmpty() ? addr : name, addr});
                } else out.add(new String[]{o.toString(), o.toString()});
            }
        } catch (Throwable ignored) { }
        return out;
    }

    /** عنوان الجهاز المتصل الحالي (لو الخدمة تعطيه). */
    public String connectedAddress() {
        String cd = get("getConnectDevice");
        if (cd.trim().startsWith("{")) return pick(cd, "address", "addr", "mac", "deviceAddress");
        return "";
    }

    public boolean connectTo(String address) {
        connect();
        if (svc == null) return false;
        // أمر الاتصال من خدمة السيارة: CMD_CONNECT = 7، ومعه عنوان الجهاز.
        try {
            svc.getClass().getMethod("setCmd", int.class, String.class, String.class).invoke(svc, 7, address, "");
            info = "BT ✓ CMD_CONNECT " + address;
            return true;
        } catch (Throwable ignored) { }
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

    // ---------- أوامر خدمة البلوتوث في السيارة (ZHConstant) ----------
    static final int ZH_NEXT = 17, ZH_PREV = 18, ZH_PLAY = 19, ZH_PAUSE = 20, ZH_REQUEST_ID3 = 24, ZH_REQUEST_PLAY_STATE = 25, ZH_REGISTER_PLAY_CALLBACK = 32;
    public volatile String title = "", artist = "", album = "";
    public volatile int playState = -1;

    /** setCmd(رقم، "", "") */
    public boolean cmd(int c) {
        if (svc == null) { connect(); return false; }
        try { svc.getClass().getMethod("setCmd", int.class, String.class, String.class).invoke(svc, c, "", ""); return true; }
        catch (Throwable e) { info = "BT ✗ setCmd " + c + ": " + (e.getCause() != null ? e.getCause() : e).getClass().getSimpleName(); return false; }
    }

    /** getValue(مفتاح، "") */
    public String get(String key) {
        if (svc == null) { connect(); return ""; }
        try { Object o = svc.getClass().getMethod("getValue", String.class, String.class).invoke(svc, key, ""); return o == null ? "" : o.toString(); }
        catch (Throwable e) { return ""; }
    }

    /** كل القيم المعروفة، للتشخيص. */
    public String values() {
        StringBuilder sb = new StringBuilder();
        for (String k : new String[]{"getConnectDevice", "getConnectState", "getA2dpState", "getPlayState", "getId3Info", "getName", "getDevices", "getCallState", "getEnableState"})
            sb.append(k).append(" = ").append(get(k)).append('\n');
        return sb.toString();
    }

    private static String pick(String json, String... keys) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            for (String k : keys) if (o.has(k) && !o.isNull(k)) { String v = o.optString(k, ""); if (!v.isEmpty()) return v; }
        } catch (Throwable ignored) { }
        return "";
    }

    /** الأحداث تجي بصيغة JSON مثل {"event":"onId3InfoChanged","value0":...}. */
    private void onEvent(String e) {
        int i = e.indexOf('{');
        if (i < 0) return;
        String js = e.substring(i, e.lastIndexOf('}') + 1);
        String ev = pick(js, "event");
        if (ev.equals("onId3InfoChanged")) {
            String v0 = pick(js, "value0");
            if (v0.startsWith("{")) { title = pick(v0, "title", "name", "songName"); artist = pick(v0, "artist", "singer"); album = pick(v0, "album"); }
            else { title = v0; artist = pick(js, "value1"); album = pick(js, "value2"); }
        } else if (ev.equals("onPlayStateChanged")) {
            try { playState = Integer.parseInt(pick(js, "value0")); } catch (Throwable ignored) { }
        }
    }

    public boolean next() { if (cmd(ZH_NEXT)) return true; return call(mNext); }
    public boolean prev() { if (cmd(ZH_PREV)) return true; return call(mPrev); }
    /** paused = الحالة المطلوبة بعد الضغط. */
    public boolean playPause(boolean pause) {
        if (cmd(pause ? ZH_PAUSE : ZH_PLAY)) return true;
        if (mToggle != null) return call(mToggle);
        return call(pause ? mPause : mPlay);
    }
}
