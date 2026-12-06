package com.hishamads.gambar.probe;

import android.content.Context;
import android.graphics.drawable.Drawable;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * صور واجهة السيارة الأصلية: الخلفية، وصور السيارة المتتابعة (360°) للتدوير.
 * نقرأها من موارد تطبيق الواجهة نفسه، ولو ما لقيناها نستخدم خلفية النظام.
 */
public final class LauncherArt {
    private static final String PKG = "com.zhonghong.launcher";
    public Context lc;
    public Drawable background;
    public String bgName = "", framesName = "";
    public final List<Integer> frames = new ArrayList<>();
    /** كل المجموعات المرقّمة والخلفيات المرشحة (للتشخيص). */
    public final StringBuilder report = new StringBuilder();

    public static LauncherArt load(Context c) {
        LauncherArt a = new LauncherArt();
        try { a.lc = c.createPackageContext(PKG, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY); } catch (Throwable e) { a.report.append("الواجهة ✗\n"); }
        if (a.lc != null) a.scan();
        if (a.background == null) {
            try {
                Drawable w = android.app.WallpaperManager.getInstance(c).getDrawable();
                if (w != null) { a.background = w; a.bgName = "خلفية النظام"; }
            } catch (Throwable e) { a.report.append("خلفية النظام ✗ ").append(e.getClass().getSimpleName()).append('\n'); }
        }
        return a;
    }

    private void scan() {
        Pattern num = Pattern.compile("^(.*?)_?(\\d{1,3})$");
        Map<String, List<int[]>> groups = new HashMap<>();
        int bestBg = 0;
        for (String kind : new String[]{"drawable", "mipmap"}) {
            Class<?> r;
            try { r = lc.getClassLoader().loadClass(PKG + ".R$" + kind); } catch (Throwable e) { continue; }
            for (Field fd : r.getFields()) {
                String n = fd.getName().toLowerCase(Locale.ROOT);
                int id;
                try { id = fd.getInt(null); } catch (Throwable e) { continue; }
                Matcher m = num.matcher(n);
                if (m.matches()) {
                    String pre = m.group(1);
                    List<int[]> g = groups.get(pre);
                    if (g == null) groups.put(pre, g = new ArrayList<>());
                    g.add(new int[]{Integer.parseInt(m.group(2)), id});
                }
                if (n.contains("bg") || n.contains("background") || n.contains("wallpaper") || n.contains("home")) {
                    try {
                        Drawable d = lc.getResources().getDrawable(id, null);
                        int w = d.getIntrinsicWidth(), h = d.getIntrinsicHeight();
                        if (w >= 1280 && h > 0 && w / (float) h > 1.3f) {
                            report.append("خلفية: ").append(n).append(' ').append(w).append('×').append(h).append('\n');
                            if (w * h > bestBg) { bestBg = w * h; background = d; bgName = n; }
                        }
                    } catch (Throwable ignored) { }
                }
            }
        }
        // صور السيارة المتتابعة: أكبر مجموعة مرقّمة اسمها يدل على السيارة أو التدوير.
        List<int[]> best = null;
        for (Map.Entry<String, List<int[]>> e : groups.entrySet()) {
            String p = e.getKey();
            if (e.getValue().size() >= 6) report.append("مجموعة: ").append(p).append(" ×").append(e.getValue().size()).append('\n');
            boolean carLike = p.contains("car") || p.contains("360") || p.contains("rotat") || p.contains("vehicle") || p.contains("gs8");
            boolean junk = p.contains("bg") || p.contains("wave") || p.contains("anim") || p.contains("light") || p.contains("load") || p.contains("icon") || p.contains("btn") || p.contains("door") || p.contains("seat");
            if (!carLike || junk || e.getValue().size() < 12) continue;
            // لازم تكون صورة سيارة كبيرة فعلاً، مو أيقونة.
            try { Drawable d0 = lc.getResources().getDrawable(e.getValue().get(0)[1], null); if (d0.getIntrinsicWidth() < 500) continue; } catch (Throwable x) { continue; }
            if (best == null || e.getValue().size() > best.size()) { best = e.getValue(); framesName = p; }
        }
        if (best != null) {
            Collections.sort(best, (x, y) -> x[0] - y[0]);
            for (int[] f : best) frames.add(f[1]);
        }
    }

    public Drawable frame(int i) {
        try { return lc.getResources().getDrawable(frames.get(((i % frames.size()) + frames.size()) % frames.size()), null); } catch (Throwable e) { return null; }
    }
}
