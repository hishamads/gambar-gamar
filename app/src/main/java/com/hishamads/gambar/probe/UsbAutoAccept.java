package com.hishamads.gambar.probe;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;

/**
 * يرد تلقائياً على نافذة «Allow … to access Auto Box?» اللي تطلع كل مرة ينشبك الدنقل.
 * لقمر قنبر: موافقة دائماً. لـ AutoKit: حسب الإعداد (موافقة أو رفض).
 */
public class UsbAutoAccept extends AccessibilityService {
    public static volatile int handled;
    public static volatile String last = "—";

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        AccessibilityNodeInfo root;
        try { root = getRootInActiveWindow(); } catch (Throwable t) { return; }
        if (root == null) return;
        try {
            String all = collect(root, new StringBuilder(), 0).toString();
            String low = all.toLowerCase(java.util.Locale.ROOT);
            boolean usbDialog = low.contains("auto box") || low.contains("autobox") || low.contains("carlink")
                    || (low.contains("allow") && low.contains("access") && low.contains("usb"))
                    || (all.contains("السماح") && (all.contains("USB") || all.contains("Auto Box")));
            if (!usbDialog) return;
            boolean forUs = all.contains("قمر قنبر") || all.contains("قمبر قمر");
            boolean forAutokit = low.contains("autokit") || low.contains("auto kit");
            if (!forUs && !forAutokit) return;
            boolean allow = forUs || !"deny".equals(getSharedPreferences("gambar", Context.MODE_PRIVATE).getString("autokitUsb", "allow"));
            if (allow) tickAlways(root);
            if (clickButton(root, allow)) {
                handled++;
                last = (forUs ? "قمر قنبر" : "AutoKit") + (allow ? ": موافقة" : ": رفض");
            }
        } catch (Throwable ignored) {
        } finally { try { root.recycle(); } catch (Throwable ignored) { } }
    }

    private static StringBuilder collect(AccessibilityNodeInfo n, StringBuilder sb, int depth) {
        if (n == null || depth > 25) return sb;
        if (n.getText() != null) sb.append(n.getText()).append(' ');
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            collect(c, sb, depth + 1);
        }
        return sb;
    }

    /** يأشّر «Always open…» عشان النظام يتذكر ولا يسأل مرة ثانية. */
    private static void tickAlways(AccessibilityNodeInfo n) {
        if (n == null) return;
        CharSequence cls = n.getClassName();
        if (cls != null && cls.toString().endsWith("CheckBox") && n.isCheckable() && !n.isChecked()) {
            n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            return;
        }
        for (int i = 0; i < n.getChildCount(); i++) tickAlways(n.getChild(i));
    }

    private static boolean clickButton(AccessibilityNodeInfo root, boolean ok) {
        List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByViewId(ok ? "android:id/button1" : "android:id/button2");
        if (l != null && !l.isEmpty()) return l.get(0).performAction(AccessibilityNodeInfo.ACTION_CLICK);
        String[] words = ok ? new String[]{"حسنًا", "حسناً", "حسنا", "موافق", "OK", "Allow", "سماح"} : new String[]{"إلغاء", "الغاء", "Cancel", "Deny", "رفض"};
        for (String w : words) {
            List<AccessibilityNodeInfo> m = root.findAccessibilityNodeInfosByText(w);
            if (m == null) continue;
            for (AccessibilityNodeInfo x : m) {
                AccessibilityNodeInfo c = x;
                while (c != null && !c.isClickable()) c = c.getParent();
                if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            }
        }
        return false;
    }

    @Override
    public void onInterrupt() { }

    public static boolean enabled(Context ctx) {
        try {
            String s = android.provider.Settings.Secure.getString(ctx.getContentResolver(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return s != null && s.contains(ctx.getPackageName() + "/");
        } catch (Throwable t) { return false; }
    }
}
