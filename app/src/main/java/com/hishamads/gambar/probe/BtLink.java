package com.hishamads.gambar.probe;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * بلوتوث السيارة بطريقة أندرويد العادية: الشاشة هنا «سمّاعة» للجوال
 * (استقبال الأغاني A2DP Sink، والمكالمات Headset Client، والتحكم AVRCP Controller).
 * نعرف منها الجوال المتصل، ونعيد الربط، ونرسل أزرار الأغاني.
 */
public class BtLink {
    private static final int A2DP_SINK = 11, AVRCP_CTRL = 12, HFP_CLIENT = 16;
    private final BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
    private BluetoothProfile sink, avrcp, hfp;
    public String info = "";

    public BtLink(Context c) {
        if (ad == null) { info = "لا يوجد بلوتوث"; return; }
        BluetoothProfile.ServiceListener l = new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int p, BluetoothProfile proxy) {
                if (p == A2DP_SINK) sink = proxy; else if (p == AVRCP_CTRL) avrcp = proxy; else if (p == HFP_CLIENT) hfp = proxy;
            }
            @Override public void onServiceDisconnected(int p) {
                if (p == A2DP_SINK) sink = null; else if (p == AVRCP_CTRL) avrcp = null; else if (p == HFP_CLIENT) hfp = null;
            }
        };
        for (int p : new int[]{A2DP_SINK, AVRCP_CTRL, HFP_CLIENT}) {
            try { ad.getProfileProxy(c.getApplicationContext(), l, p); } catch (Throwable ignored) { }
        }
    }

    private static List<BluetoothDevice> connected(BluetoothProfile p) {
        try { return p == null ? new ArrayList<>() : p.getConnectedDevices(); } catch (Throwable e) { return new ArrayList<>(); }
    }

    /** الجوال المتصل حالياً (أغاني أو مكالمات). */
    public BluetoothDevice current() {
        for (BluetoothProfile p : new BluetoothProfile[]{sink, hfp, avrcp}) {
            List<BluetoothDevice> d = connected(p);
            if (!d.isEmpty()) return d.get(0);
        }
        return null;
    }

    public static String name(BluetoothDevice d) {
        try { String n = d.getName(); return n == null || n.isEmpty() ? d.getAddress() : n; } catch (Throwable e) { return "?"; }
    }

    public String currentName() { BluetoothDevice d = current(); return d == null ? "" : name(d); }

    public boolean isConnected(BluetoothDevice d) {
        for (BluetoothProfile p : new BluetoothProfile[]{sink, hfp}) if (connected(p).contains(d)) return true;
        return false;
    }

    /** الأجهزة اللي سبق ربطها بالسيارة. */
    public List<BluetoothDevice> paired() {
        List<BluetoothDevice> r = new ArrayList<>();
        try { if (ad != null) r.addAll(ad.getBondedDevices()); } catch (Throwable ignored) { }
        return r;
    }

    private boolean invoke(BluetoothProfile p, String m, BluetoothDevice d) {
        if (p == null) return false;
        try {
            Method mm = p.getClass().getMethod(m, BluetoothDevice.class);
            Object o = mm.invoke(p, d);
            return !(o instanceof Boolean) || (Boolean) o;
        } catch (Throwable e) { info = m + " ✗ " + (e.getCause() != null ? e.getCause() : e).getClass().getSimpleName(); return false; }
    }

    /** يربط جوال: يفصل الجوال الحالي ثم يوصل المختار للأغاني والمكالمات. */
    public boolean connect(BluetoothDevice d) {
        BluetoothDevice cur = current();
        if (cur != null && !cur.equals(d)) disconnect(cur);
        boolean a = invoke(sink, "connect", d), b = invoke(hfp, "connect", d);
        return a || b;
    }

    public boolean disconnect(BluetoothDevice d) {
        boolean a = invoke(sink, "disconnect", d), b = invoke(hfp, "disconnect", d);
        return a || b;
    }

    /** أزرار الأغاني عبر AVRCP: 0x44 تشغيل، 0x46 إيقاف، 0x4B التالي، 0x4C السابق. */
    public boolean pass(int key) {
        BluetoothDevice d = current();
        if (avrcp == null || d == null) return false;
        try {
            Method m = avrcp.getClass().getMethod("sendPassThroughCmd", BluetoothDevice.class, int.class, int.class);
            m.invoke(avrcp, d, key, 0);
            m.invoke(avrcp, d, key, 1);
            return true;
        } catch (Throwable e) { info = "AVRCP ✗ " + (e.getCause() != null ? e.getCause() : e).getClass().getSimpleName(); return false; }
    }
}
