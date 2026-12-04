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

    private final Context ctx;
    private final Handler bg;
    private final Listener listener;
    private Object iface;
    private Binder callback;
    private String lastSig = "";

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
            for (int id : new int[]{0, 10, 22, 36, 37}) read(id);
            notifyIfChanged();
        } catch (Throwable e) {
            connected = false;
        }
    }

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
        switch (msg) {
            case 669: right = (b(d, 3) & 0x40) != 0; break;
            case 672: left = (b(d, 3) & 0x40) != 0; break;
            case 960:
                hazard = b(d, 3) == 0x01;
                sunroof = b(d, 8);
                break;
            case 792: { int v = b(d, 6); if (v >= 0) brake = v == 0x01; break; }
            case 824: {
                int v = b(d, 4);
                gear = v == 0x1A ? "P" : v == 0x1C ? "R" : v == 0x1E ? "N" : v == 0x02 ? "D" : "";
                break;
            }
            case 662: { int v = b(d, 4); if (v >= 0) doorOpen = (v & 0x04) == 0; break; }
            case 997: window = b(d, 3); break;
            case 846: { int v = b(d, 4); if (v >= 0) ventOn = (v & 0x03) != 0; break; }
        }
    }

    private void notifyIfChanged() {
        String sig = connected + gear + right + left + hazard + brake + doorOpen + ventOn + window + "/" + sunroof;
        if (sig.equals(lastSig)) return;
        lastSig = sig;
        listener.onCarChanged(this);
    }

    public boolean windowOpen() { return window > 2; }
    public boolean sunroofOpen() { return sunroof > 2; }
}
