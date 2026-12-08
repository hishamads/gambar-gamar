package com.hishamads.gambar.probe;

/**
 * مُلغي صدى برمجي للمكالمات (NLMS).
 * نعرف بالضبط وش يطلع من السماعات (صوت المتصل اللي نشغّله)، فنحسب صداه المتوقع في المايك
 * ونطرحه، بدل ما نخفض المايك كله. كذا صوتك ما يتقطع وأنتم تتكلمون مع بعض.
 *
 * - المرجع: صوت المتصل بعد تحويله لتردد المايك، مرتب حسب موضع التشغيل الفعلي في AudioTrack.
 * - التأخير بين السماعة والمايك يُقدّر تلقائياً بمطابقة غلاف الصوت كل ثانية.
 * - التعلّم يتوقف وقت الكلام المتزامن حتى ما يمسح صوتك.
 */
final class Aec {
    final int rate, L, blk;
    private final float[] w;
    private static final int RING = 1 << 16, MASK = RING - 1;
    private final float[] ring = new float[RING];
    private long wpos;
    private double phase;
    private float lastFar;
    private boolean bound;
    private long ringBase, trackBase;
    private int farRate;

    /** التأخير المقدّر بالعينات (بعد الهامش). */
    volatile int delay;
    volatile int delayMs = -1;
    volatile float erleDb;
    volatile boolean doubleTalk;
    private int dtHold;
    private float resGain = 1f;

    // تاريخ لتقدير التأخير: طاقة المايك لكل كتلة 5ms، وموضع المرجع المقابل لها.
    private static final int HB = 160;
    private final float[] hMic = new float[HB];
    private final long[] hIdx = new long[HB];
    private int hN, hHead, framesSinceEst;

    Aec(int micRate) {
        rate = micRate;
        L = micRate >= 16000 ? 512 : 384;
        blk = Math.max(40, micRate / 200);
        w = new float[L];
    }

    /** صوت المتصل اللي انكتب للسماعة. framesBefore = عدد الإطارات المكتوبة للمسار قبل هذي الدفعة. */
    synchronized void pushFar(byte[] d, int off, int bytes, int ch, int fRate, long framesBefore) {
        int frames = bytes / (2 * ch);
        if (frames <= 1) return;
        if (!bound || fRate != farRate) {
            bound = true; farRate = fRate; ringBase = wpos; trackBase = framesBefore; phase = 0; lastFar = 0;
            java.util.Arrays.fill(w, 0f);
        }
        double step = (double) fRate / rate;
        while (phase < frames - 1) {
            int i = (int) Math.floor(phase);
            double f = phase - i;
            float a = i < 0 ? lastFar : sample(d, off, i, ch);
            float b = sample(d, off, i + 1, ch);
            ring[(int) (wpos & MASK)] = (float) (a + (b - a) * f);
            wpos++;
            phase += step;
        }
        phase -= frames;
        lastFar = sample(d, off, frames - 1, ch);
    }

    private static float sample(byte[] d, int off, int i, int ch) {
        int p = off + i * ch * 2;
        float s = (short) ((d[p] & 0xff) | (d[p + 1] << 8));
        if (ch == 2) s = (s + (short) ((d[p + 2] & 0xff) | (d[p + 3] << 8))) * 0.5f;
        return s;
    }

    synchronized void reset() { bound = false; java.util.Arrays.fill(w, 0f); hN = 0; delay = 0; delayMs = -1; erleDb = 0; }

    /**
     * يعالج إطار مايك. played = موضع التشغيل في المسار (إطارات بتردد المتصل).
     * resLevel 0..100 = قوة كتم بقايا الصدى (حدها الأقصى ‎-15dB، مو قطع).
     */
    synchronized void process(short[] mic, int r, float[] out, long played, int resLevel) {
        if (!bound) { for (int j = 0; j < r; j++) out[j] = mic[j]; return; }
        long headIdx = ringBase + (long) ((played - trackBase) * (double) rate / farRate);
        if (headIdx > wpos) headIdx = wpos;
        long base = headIdx - delay - r;           // مرجع أول عينة في الإطار
        if (base + r > wpos) base = wpos - r;

        // سجل لتقدير التأخير (بدون تأخير، عشان نبحث عنه)
        long rawBase = headIdx - r;
        for (int b0 = 0; b0 + blk <= r; b0 += blk) {
            double e = 0;
            for (int j = b0; j < b0 + blk; j++) e += (double) mic[j] * mic[j];
            hMic[hHead] = (float) Math.sqrt(e / blk);
            hIdx[hHead] = rawBase + b0;
            hHead = (hHead + 1) % HB;
            if (hN < HB) hN++;
        }

        // طاقة المرجع الأولية للنافذة
        double xe = 0;
        for (int k = 0; k < L; k++) { float x = ref(base - 1 - k); xe += x * x; }
        boolean farActive = false;
        double em = 0, ey = 0, ee = 0, ex = 0;
        boolean adapt = !doubleTalk;
        final float mu = 0.4f;
        for (int j = 0; j < r; j++) {
            long idx = base + j;
            float x0 = ref(idx), xo = ref(idx - L);
            xe += x0 * x0 - xo * xo;
            if (xe < 0) xe = 0;
            float y = 0;
            for (int k = 0; k < L; k++) y += w[k] * ring[(int) ((idx - k) & MASK)];
            float m = mic[j];
            float e = m - y;
            if (adapt && xe > L * 2.0e4) {
                float g = (float) (mu * e / (xe + L * 1.0e4));
                for (int k = 0; k < L; k++) w[k] += g * ring[(int) ((idx - k) & MASK)];
            }
            out[j] = e;
            em += m * m; ey += y * y; ee += e * e; ex += x0 * x0;
        }
        farActive = ex / r > 300.0 * 300.0;

        // الكلام المتزامن: إذا المايك أقوى بكثير من الصدى المتوقع (والفلتر متعلم) = أنت تتكلم.
        boolean dtNow = farActive && erleDb > 4 && em > 4 * ey + 1e6 * r / 640.0;
        if (dtNow) dtHold = 4; else if (dtHold > 0) dtHold--;
        doubleTalk = dtHold > 0;
        if (farActive && !doubleTalk && ee > 0) {
            float v = (float) (10 * Math.log10((em + 1) / (ee + 1)));
            erleDb = erleDb * 0.9f + v * 0.1f;
            if (ee > em * 4) java.util.Arrays.fill(w, 0f); // تباعد: نبدأ من جديد
        }

        // كتم خفيف لبقايا الصدى فقط وقت كلام المتصل بدونك.
        float target = 1f;
        if (farActive && !doubleTalk && ee < 2 * ey + 1) target = (float) Math.pow(10, -(resLevel / 100.0) * 15 / 20);
        for (int j = 0; j < r; j++) {
            resGain += (target - resGain) * (target < resGain ? 0.004f : 0.01f);
            out[j] *= resGain;
        }

        if (farActive && ++framesSinceEst >= 25 && hN == HB) { framesSinceEst = 0; estimateDelay(); }
    }

    private float ref(long idx) {
        if (idx >= wpos || idx < wpos - RING + 1 || idx < ringBase) return 0f;
        return ring[(int) (idx & MASK)];
    }

    /** يطابق غلاف المايك مع غلاف المرجع على تأخيرات 0..500ms ويختار الأقوى ارتباط. */
    private void estimateDelay() {
        int maxLag = Math.min(100, (int) ((wpos - ringBase) / blk) - 2);
        if (maxLag < 4) return;
        double mMean = 0;
        for (int i = 0; i < HB; i++) mMean += hMic[i];
        mMean /= HB;
        double best = 0.35; int bestLag = -1;
        float[] fe = new float[HB];
        for (int lag = 0; lag <= maxLag; lag++) {
            double fMean = 0;
            for (int i = 0; i < HB; i++) {
                long s = hIdx[i] - (long) lag * blk;
                double e = 0;
                for (int j = 0; j < blk; j++) { float x = ref(s + j); e += x * x; }
                fe[i] = (float) Math.sqrt(e / blk);
                fMean += fe[i];
            }
            fMean /= HB;
            double num = 0, a = 0, b = 0;
            for (int i = 0; i < HB; i++) { double p = hMic[i] - mMean, q = fe[i] - fMean; num += p * q; a += p * p; b += q * q; }
            if (a <= 0 || b <= 0) continue;
            double c = num / Math.sqrt(a * b);
            if (c > best) { best = c; bestLag = lag; }
        }
        if (bestLag < 0) return;
        int nd = Math.max(0, bestLag * blk - L / 4);
        if (Math.abs(nd - delay) > blk * 2) java.util.Arrays.fill(w, 0f); // تغيّر التأخير: الفلتر القديم ما يصلح
        if (Math.abs(nd - delay) > blk / 2) delay = nd;
        delayMs = bestLag * blk * 1000 / rate;
    }
}
