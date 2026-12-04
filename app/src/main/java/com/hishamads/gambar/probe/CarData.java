package com.hishamads.gambar.probe;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.util.SparseArray;

import java.lang.reflect.Field;
import java.util.Locale;

/**
 * يقرأ حالة السيارة من خدمة CAN (قراءة فقط، بدون أي أمر للسيارة).
 * الأرقام من الاختبار الموجّه، وموثّقة في docs/can-map.md.
 */
public class CarData {

    public interface Listener { void onCarChanged(CarData d); }

    private static final String CB = "com.zhonghong.cancommon.ICanDataCallback";

    public volatile boolean connected;
    public volatile boolean right, left, hazard, brake, doorOpen, ventOn;
    public volatile int window = -1, sunroof = -1;
    /** P / R / N / D أو "" لو غير معروف. */
    public volatile String gear = "";
    /** القيم الخام للقير (مؤقتاً، لضبط قيمة D وR أثناء القيادة). */
    public volatile String gearRaw = "";
    private volatile int raw824 = -1, raw792 = -1, raw854 = -1;

    /** كل رسائل السيارة (آخر قيمة لكل رقم)، للبحث عن الإطارات. */
    public final java.util.concurrent.ConcurrentHashMap<Integer, byte[]> all = new java.util.concurrent.ConcurrentHashMap<>();
    /** ضغط الإطارات psi وحرارتها °م: أمامي يسار، أمامي يمين، خلفي يسار، خلفي يمين. NaN = غير معروف. */
    public final double[] tireP = {Double.NaN, Double.NaN, Double.NaN, Double.NaN};
    public final double[] tireT = {Double.NaN, Double.NaN, Double.NaN, Double.NaN};
    private volatile String mapP, mapT;

    /** يقرأ ربط الإطارات المحفوظ من الإعدادات ويطبقه على آخر القيم. */
    public void reloadMaps() {
        android.content.SharedPreferences p = ctx.getSharedPreferences("gambar", Context.MODE_PRIVATE);
        mapP = p.getString("tireMapP", "");
        mapT = p.getString("tireMapT", "");
        for (java.util.Map.Entry<Integer, byte[]> e : all.entrySet()) tires(e.getKey(), e.getValue());
        lastSig = "";
        notifyIfChanged();
    }

    private void tires(int msg, byte[] d) {
        double[] v = CanFinder.decode(mapP, CanFinder.PRESS, msg, d);
        if (v != null) System.arraycopy(v, 0, tireP, 0, Math.min(4, v.length));
        v = CanFinder.decode(mapT, CanFinder.TEMP, msg, d);
        if (v != null) System.arraycopy(v, 0, tireT, 0, Math.min(4, v.length));
    }

    private final Context ctx;
    private final Handler bg;
    private final Listener listener;
    private Object iface;
    private Binder callback;
    private String lastSig = "";
    private volatile long blinkR, blinkL;

    public CarData(Context ctx, Handler bg, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.bg = bg;
        this.listener = listener;
    }

    public void start() {
        try {
            Intent i = new Intent("com.zhonghong.intent.action.can").setPackage("com.zhonghong.can");
            ctx.bindService(i, new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) { bg.post(() -> setup(b)); }
                @Override public void onServiceDisconnected(ComponentName n) { connected = false; iface = null; notifyIfChanged(); }
            }, Context.BIND_AUTO_CREATE);
        } catch (Throwable ignored) { }
    }

    private void setup(IBinder b) {
        try {
            ClassLoader cl = ctx.createPackageContext("com.zhonghong.launcher",
                    Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY).getClassLoader();
            iface = cl.loadClass("com.zhonghong.cancommon.ICanInterface$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            callback = new Binder() {
                @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                    if (code == INTERFACE_TRANSACTION) { if (reply != null) reply.writeString(CB); return true; }
                    if (code >= FIRST_CALL_TRANSACTION && code <= LAST_CALL_TRANSACTION) {
                        try { data.enforceInterface(CB); final int id = data.readInt(); bg.post(() -> read(id)); } catch (Throwable ignored) { }
                        if (reply != null) reply.writeNoException();
                        return true;
                    }
                    try { return super.onTransact(code, data, reply, flags); } catch (Throwable e) { return false; }
                }
            };
            Object cb = cl.loadClass(CB + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, callback);
            iface.getClass().getMethod("registerCallback", cl.loadClass(CB)).invoke(iface, cb);
            connected = true;
            reloadMaps();
            for (int id = 0; id <= 200; id++) read(id);
            notifyIfChanged();
            bg.post(this::pulse);
        } catch (Throwable e) {
            connected = false;
        }
    }

    /** يقرأ كل مجموعات البيانات (للبحث عن الإطارات). يُستدعى من خيط خلفي. */
    public void scanAll(int max) { for (int id = 0; id <= max; id++) read(id); }

    private void read(int id) {
        Object it = iface;
        if (it == null) return;
        try {
            Object ed = it.getClass().getMethod("getElementDataInfo", int.class).invoke(it, id);
            if (ed == null) return;
            Field fd = null;
            for (Class<?> c = ed.getClass(); c != null && fd == null; c = c.getSuperclass())
                try { fd = c.getDeclaredField("mSourceDatas"); } catch (NoSuchFieldException ignored) { }
            if (fd == null) return;
            fd.setAccessible(true);
            Object m = fd.get(ed);
            if (!(m instanceof SparseArray)) return;
            SparseArray<?> sa = (SparseArray<?>) m;
            for (int i = 0; i < sa.size(); i++) {
                Object v = sa.valueAt(i);
                if (v instanceof byte[]) apply(sa.keyAt(i), (byte[]) v);
            }
            notifyIfChanged();
        } catch (Throwable ignored) { }
    }

    private static int b(byte[] d, int i) { return i < d.length ? d[i] & 0xff : -1; }

    private void apply(int msg, byte[] d) {
        all.put(msg, d.clone());
        tires(msg, d);
        switch (msg) {
            // البايت 4 يرمش مع لمبة الإشارة (01 ↔ 15). نعتبر الإشارة شغّالة لو رمشت خلال آخر 1.3 ثانية.
            case 669: if ((b(d, 4) & 0x14) != 0) blinkR = System.currentTimeMillis(); break;
            case 672: if ((b(d, 4) & 0x14) != 0) blinkL = System.currentTimeMillis(); break;
            case 960:
                hazard = b(d, 3) == 0x01;
                sunroof = b(d, 8);
                break;
            case 792: {
                int v = b(d, 6); if (v >= 0) brake = v == 0x01;
                int g = b(d, 3); raw792 = g;
                break;
            }
            // 824 بايت 4 = وضع ذراع القير اللحظي (يرجع للوسط 1E بعد كل تحريك)، فما نعتمد عليه للقير الفعلي.
            case 824: raw824 = b(d, 4); break;
            // 854 بايت 4 = القير الفعلي (مرشّح): P=04، D=03. الباقي نضبطه من القراءات.
            case 854: {
                int v = b(d, 4);
                raw854 = v;
                // من القراءة على السيارة: P=01، N=03، D=04، وR غالباً 02.
                gear = v == 0x01 ? "P" : v == 0x02 ? "R" : v == 0x03 ? "N" : v == 0x04 ? "D" : v < 0 ? "" : "?";
                break;
            }
            case 662: { int v = b(d, 4); if (v >= 0) doorOpen = (v & 0x04) == 0; break; }
            case 997: window = b(d, 3); break;
            case 846: { int v = b(d, 4); if (v >= 0) ventOn = (v & 0x03) != 0; break; }
        }
    }

    private void pulse() {
        long now = System.currentTimeMillis();
        right = now - blinkR < 1300;
        left = now - blinkL < 1300;
        notifyIfChanged();
        if (connected) bg.postDelayed(this::pulse, 400);
    }

    private void notifyIfChanged() {
        gearRaw = String.format(Locale.ROOT, "%02X | %02X·%02X", raw854 & 0xff, raw824 & 0xff, raw792 & 0xff);
        String sig = java.util.Arrays.toString(tireP) + java.util.Arrays.toString(tireT) + gearRaw + connected + gear + right + left + hazard + brake + doorOpen + ventOn + window + "/" + sunroof;
        if (sig.equals(lastSig)) return;
        lastSig = sig;
        listener.onCarChanged(this);
    }

    public boolean windowOpen() { return window > 2; }
    public boolean sunroofOpen() { return sunroof > 2; }
}
