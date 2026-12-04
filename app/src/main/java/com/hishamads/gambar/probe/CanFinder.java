package com.hishamads.gambar.probe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * يبحث في كل رسائل السيارة عن بايتات تطابق قيم الإطارات اللي يقرأها المستخدم من العدادات،
 * ويرجّع أفضل ترميز. قراءة فقط.
 */
public final class CanFinder {

    /** القيمة = الخام × f + o. */
    public static final class Enc {
        final String name; final double f, o;
        Enc(String name, double f, double o) { this.name = name; this.f = f; this.o = o; }
        double dec(byte[] d, int p) { return p < d.length ? (d[p] & 0xff) * f + o : Double.NaN; }
    }

    private static final double KPA = 1 / 6.895;
    /** ضغط بالـ psi. */
    public static final Enc[] PRESS = {
            new Enc("psi", 1, 0), new Enc("psi×0.5", 0.5, 0), new Enc("psi×0.25", 0.25, 0),
            new Enc("kPa", KPA, 0), new Enc("kPa×1.373", 1.373 * KPA, 0), new Enc("kPa×2.75", 2.75 * KPA, 0),
            new Enc("kPa×4", 4 * KPA, 0), new Enc("kPa×2.5", 2.5 * KPA, 0), new Enc("kPa×2", 2 * KPA, 0),
            new Enc("kPa×3", 3 * KPA, 0), new Enc("bar×0.1", 1.4504, 0), new Enc("bar×0.02", 0.29008, 0),
            new Enc("kPa×1.5", 1.5 * KPA, 0),
    };
    /** حرارة بالمئوي. */
    public static final Enc[] TEMP = {
            new Enc("−40", 1, -40), new Enc("−50", 1, -50), new Enc("−60", 1, -60), new Enc("خام", 1, 0), new Enc("−30", 1, -30),
    };

    public static final class Hit {
        public int msg, enc, score; public int[] pos;
        public String text(Enc[] encs) {
            StringBuilder sb = new StringBuilder().append(msg).append(" ب");
            for (int i = 0; i < pos.length; i++) sb.append(i > 0 ? "،" : "").append(pos[i]);
            return sb.append(" (").append(encs[enc].name).append(")").toString();
        }
        public String save() {
            StringBuilder sb = new StringBuilder().append(msg).append(':').append(enc).append(':');
            for (int i = 0; i < pos.length; i++) sb.append(i > 0 ? "," : "").append(pos[i]);
            return sb.toString();
        }
    }

    /** أربع قيم (أمامي يسار، أمامي يمين، خلفي يسار، خلفي يمين) في رسالة وحدة. */
    public static List<Hit> quad(Map<Integer, byte[]> all, double[] t, Enc[] encs, double tol) {
        List<Hit> out = new ArrayList<>();
        for (Map.Entry<Integer, byte[]> m : all.entrySet()) {
            byte[] d = m.getValue();
            for (int e = 0; e < encs.length; e++) {
                List<List<Integer>> cand = new ArrayList<>();
                int total = 0;
                boolean ok = true;
                for (double v : t) {
                    List<Integer> c = new ArrayList<>();
                    for (int p = 0; p < d.length; p++) if (Math.abs(encs[e].dec(d, p) - v) <= tol) c.add(p);
                    if (c.isEmpty() || c.size() > 8) { ok = false; break; }
                    total += c.size();
                    cand.add(c);
                }
                if (!ok) continue;
                int[] best = null, cur = new int[t.length];
                int bestS = -1, n = 1;
                for (List<Integer> c : cand) n *= c.size();
                for (int k = 0; k < n; k++) {
                    int r = k; boolean inj = true;
                    for (int i = 0; i < t.length; i++) { cur[i] = cand.get(i).get(r % cand.get(i).size()); r /= cand.get(i).size(); }
                    for (int i = 0; i < t.length && inj; i++) for (int j = i + 1; j < t.length; j++) if (cur[i] == cur[j]) { inj = false; break; }
                    if (!inj) continue;
                    int s = 0;
                    for (int i = 0; i + 1 < t.length; i++) { if (cur[i + 1] > cur[i]) s += 2; if (cur[i + 1] == cur[i] + 1) s += 1; }
                    if (s > bestS) { bestS = s; best = cur.clone(); }
                }
                if (best == null) continue;
                Hit h = new Hit(); h.msg = m.getKey(); h.enc = e; h.pos = best;
                h.score = bestS * 10 - total * 3 - e;
                out.add(h);
            }
        }
        Collections.sort(out, (a, b) -> b.score - a.score);
        return out;
    }

    /**
     * بحث بدون إزاحة معروفة: أربع بايتات فروقها مثل فروق الحرارة (الخام − الحرارة ثابت).
     * يرجّع نصوص للعرض: الرسالة والبايتات والإزاحة.
     */
    public static List<String> pattern(Map<Integer, byte[]> all, double[] t) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<Integer, byte[]> m : all.entrySet()) {
            byte[] d = m.getValue();
            for (int a = 0; a < d.length; a++) {
                int off = (d[a] & 0xff) - (int) Math.round(t[0]);
                if (off < -20 || off > 120) continue;
                for (int b = 0; b < d.length; b++) {
                    if (b == a || Math.abs((d[b] & 0xff) - off - t[1]) > 1) continue;
                    for (int c = 0; c < d.length; c++) {
                        if (c == a || c == b || Math.abs((d[c] & 0xff) - off - t[2]) > 1) continue;
                        for (int e = 0; e < d.length; e++) {
                            if (e == a || e == b || e == c || Math.abs((d[e] & 0xff) - off - t[3]) > 1) continue;
                            out.add(m.getKey() + " ب" + a + "،" + b + "،" + c + "،" + e + " (خام−" + off + ")");
                            if (out.size() > 12) return out;
                        }
                    }
                }
            }
        }
        return out;
    }

    /** يفك قيم محفوظة (msg:enc:p0,…) من بايتات رسالة؛ null لو ما تخصها. */
    public static double[] decode(String saved, Enc[] encs, int msg, byte[] d) {
        if (saved == null || saved.isEmpty()) return null;
        try {
            String[] a = saved.split(":");
            if (Integer.parseInt(a[0]) != msg) return null;
            Enc e = encs[Integer.parseInt(a[1])];
            String[] ps = a[2].split(",");
            double[] r = new double[ps.length];
            for (int i = 0; i < ps.length; i++) r[i] = e.dec(d, Integer.parseInt(ps[i]));
            return r;
        } catch (Throwable t) { return null; }
    }
}
