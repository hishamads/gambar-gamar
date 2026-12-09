package com.hishamads.gambar.probe;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * يكلم دنقل Carlinkit مباشرة عن طريق USB ويعرض صورة CarPlay على Surface نحدده.
 * البروتوكول: رأس 16 بايت (0x55AA55AA، الطول، النوع، عكس النوع) ثم البيانات، كلها little-endian.
 * مرجع البروتوكول: مشروع node-CarPlay (رخصة MIT). الكود هنا مكتوب لقمر قنبر.
 */
public class CarlinkDongle {

    public interface Ui {
        void status(String s);
        void videoStarted();
        /** معلومات الأغنية من CarPlay (JSON: MediaSongName، MediaArtistName، MediaSongDuration، MediaSongPlayTime…). */
        void media(String json);
        /** صورة الألبوم (JPEG). */
        void cover(byte[] jpeg);
    }

    static final int VID = 0x1314;
    private static final int MAGIC = 0x55AA55AA;
    private static final String ACTION_PERM = "com.hishamads.gambar.USB_PERMISSION";

    // أنواع الرسائل
    private static final int T_OPEN = 0x01, T_PLUGGED = 0x02, T_PHASE = 0x03, T_UNPLUGGED = 0x04, T_TOUCH = 0x05,
            T_VIDEO = 0x06, T_AUDIO = 0x07, T_COMMAND = 0x08, T_BOX = 0x19, T_MEDIA = 0x2A, T_FILE = 0x99, T_HEARTBEAT = 0xAA;

    private final Context ctx;
    private final Ui ui;
    private UsbDeviceConnection conn;
    private UsbInterface itf;
    private UsbEndpoint in, out;
    private volatile boolean running;
    private Surface surface;
    private volatile MediaCodec codec;
    private int codecW, codecH;
    private long pts;
    private final int width, height;
    private final java.util.concurrent.ExecutorService touchExec = java.util.concurrent.Executors.newSingleThreadExecutor();

    private final int dpi;
    /** عدّادات تشخيص اللمس: كم لمسة انرسلت وكم فشلت، وآخر نوع رسالة وصل من الدنقل. */
    public volatile int touchOk, touchFail, lastType;

    public CarlinkDongle(Context ctx, int width, int height, Ui ui) { this(ctx, width, height, 160, ui); }

    public CarlinkDongle(Context ctx, int width, int height, int dpi, Ui ui) {
        this.dpi = dpi;
        this.ctx = ctx.getApplicationContext();
        this.width = width;
        this.height = height;
        this.ui = ui;
    }

    public boolean isRunning() { return running; }

    public static UsbDevice find(Context c) {
        UsbManager um = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        for (UsbDevice d : um.getDeviceList().values()) if (d.getVendorId() == VID) return d;
        return null;
    }

    public void start(Surface s) {
        surface = s;
        UsbDevice dev = find(ctx);
        if (dev == null) { ui.status("ما لقيت دنقل Carlinkit موصولاً"); return; }
        UsbManager um = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        if (um.hasPermission(dev)) { new Thread(() -> open(um, dev), "carlink-open").start(); return; }
        ui.status("اسمح لقمر قنبر باستخدام الدنقل في النافذة اللي ظهرت");
        ctx.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                try { ctx.unregisterReceiver(this); } catch (Throwable ignored) { }
                if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) new Thread(() -> open(um, dev), "carlink-open").start();
                else ui.status("ما تم السماح باستخدام الدنقل");
            }
        }, new IntentFilter(ACTION_PERM));
        um.requestPermission(dev, PendingIntent.getBroadcast(ctx, 3, new Intent(ACTION_PERM).setPackage(ctx.getPackageName()), 0));
    }

    private void open(UsbManager um, UsbDevice dev) {
        try {
            itf = dev.getInterface(0);
            for (int i = 0; i < itf.getEndpointCount(); i++) {
                UsbEndpoint e = itf.getEndpoint(i);
                if (e.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (e.getDirection() == UsbConstants.USB_DIR_IN) in = e; else out = e;
            }
            if (in == null || out == null) { ui.status("الدنقل ما فيه منافذ البيانات المتوقعة"); return; }
            conn = um.openDevice(dev);
            if (conn == null) { ui.status("ما قدرت أفتح الدنقل"); return; }
            if (!conn.claimInterface(itf, true)) { ui.status("الدنقل مشغول بتطبيق ثاني (Autokit؟)"); conn.close(); return; }
            running = true;
            ui.status("متصل بالدنقل… أنتظر الجوال");
            init();
            Thread hb = new Thread(this::heartbeat, "carlink-hb");
            hb.setDaemon(true);
            hb.start();
            // خيط القراءة يحمل الصوت أيضاً، فنعطيه أولوية عالية حتى ما يتقطع.
            try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO); } catch (Throwable ignored) { }
            readLoop();
        } catch (Throwable e) {
            ui.status("خطأ في الدنقل: " + e.getClass().getSimpleName());
            stop();
        }
    }

    private void init() {
        sendNumber("/tmp/screen_dpi", dpi);
        ByteBuffer o = le(28);
        o.putInt(width).putInt(height).putInt(30).putInt(5).putInt(49152).putInt(2).putInt(2);
        send(T_OPEN, o.array());
        sendNumber("/tmp/night_mode", night ? 1 : 0);
        sendNumber("/tmp/hand_drive_mode", 0);
        sendNumber("/tmp/charge_mode", 1);
        sendFile("/etc/box_name", "GambarGamar".getBytes(StandardCharsets.US_ASCII));
        String box = "{\"mediaDelay\":300,\"syncTime\":" + System.currentTimeMillis()
                + ",\"androidAutoSizeW\":" + width + ",\"androidAutoSizeH\":" + height + "}";
        send(T_BOX, box.getBytes(StandardCharsets.US_ASCII));
        command(1000);   // wifiEnable
        command(25);     // wifi 5G
        command(boxMic ? 15 : 7); // مصدر المايك: 7 مايك السيارة (نسجّله نحن)، 15 مايك الدنقل/الجوال
        command(23);     // الصوت يجي من الدنقل ونشغّله نحن (البلوتوث المباشر ما يوصل مع CarPlay اللاسلكي)
        new Thread(() -> { sleep(1000); command(1002); }, "carlink-wifi").start(); // wifiConnect
    }

    private void heartbeat() {
        int n = 0;
        while (running) {
            send(T_HEARTBEAT, null);
            sleep(2000);
        }
    }

    private void readLoop() {
        byte[] head = new byte[16];
        int errors = 0;
        while (running) {
            // انتهاء المهلة بدون بيانات طبيعي (الجوال ساكت أو الصورة ثابتة)، فما نعدّه خطأ.
            // نوقف فقط لو انفصل الدنقل فعلاً، أو تكررت بيانات فاسدة.
            if (!readFully(head, 16)) { if (find(ctx) == null) break; continue; }
            ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
            if (h.getInt(0) != MAGIC) { if (++errors > 200) break; continue; }
            int len = h.getInt(4), type = h.getInt(8);
            errors = 0;
            byte[] data = null;
            if (len > 0) {
                if (len > 4 * 1024 * 1024) continue;
                data = new byte[len];
                if (!readFully(data, len)) continue;
            }
            handle(type, data);
        }
        if (running) ui.status("انقطع الاتصال بالدنقل");
        stop();
    }

    private void handle(int type, byte[] d) {
        if (type != T_VIDEO && type != T_AUDIO) lastType = type;
        switch (type) {
            case T_PLUGGED: {
                int phone = d != null && d.length >= 4 ? ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN).getInt(0) : -1;
                ui.status(phone == 3 ? "الجوال متصل (CarPlay)… تجهيز الصورة" : "الجوال متصل (نوع " + phone + ")");
                command(12);
                break;
            }
            case T_UNPLUGGED: ui.status("الجوال انفصل"); break;
            case T_VIDEO: if (d != null && d.length > 20) queueVideo(d); break;
            case T_AUDIO: if (d != null && d.length > 12) audio(d); break;
            case T_COMMAND: {
                // أوامر من الدنقل: 1 = ابدأ التسجيل (Gemini والمساعدات داخل التطبيقات)، 2 = أوقف التسجيل.
                int c = d != null && d.length >= 4 ? ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN).getInt(0) : -1;
                lastCmd = c;
                if (c == 1) startMic();
                else if (c == 2) stopMic();
                break;
            }
            case T_OPEN: ui.status("الدنقل جاهز… أنتظر الجوال"); break;
            case T_MEDIA: {
                // أول 4 بايت نوع المحتوى: 1 = معلومات الأغنية (نص JSON)، 3 = صورة الألبوم.
                if (d == null || d.length < 5) break;
                int k = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN).getInt(0);
                mediaMsgs++;
                if (k == 3) coverMsgs++;
                if (k == 1) {
                    int n = d.length;
                    while (n > 4 && d[n - 1] == 0) n--;
                    try { ui.media(new String(d, 4, n - 4, "UTF-8")); } catch (Throwable ignored) { }
                } else if (k == 3) {
                    ui.cover(java.util.Arrays.copyOfRange(d, 4, d.length));
                }
                break;
            }
            default: break;
        }
    }

    private volatile Surface pendingSurface;
    private volatile boolean surfaceChanged;
    public volatile int mediaMsgs, coverMsgs;

    /** يغيّر سطح العرض: null = CarPlay مخفي (نوقف فك الصورة ويبقى الصوت والتحكم شغّالين). */
    public void setSurface(Surface s) {
        pendingSurface = s;
        surfaceChanged = true;
        if (s != null && running) touchExec.execute(() -> command(12));
    }

    /** وضع CarPlay الليلي: يُرسل مع بداية الاتصال، ويتغيّر بعدها بالأمر 16 (ليلي) أو 17 (نهاري). */
    public volatile boolean night;

    public void setNight(boolean n) {
        if (n == night) return;
        night = n;
        if (running) touchExec.execute(() -> command(n ? 16 : 17));
    }

    public int width() { return width; }
    public int height() { return height; }

    // ---------- الصورة: فك الترميز في خيط مستقل ----------
    // قبل: الفك كان في نفس خيط القراءة من USB، فأي تأخير في الفك يأخّر الصوت واللمس ويتراكم (لاق وتعليق).
    private final java.util.concurrent.LinkedBlockingQueue<byte[]> vq = new java.util.concurrent.LinkedBlockingQueue<>();
    private Thread decThread;
    public volatile int vDropped;

    private void queueVideo(byte[] d) {
        // لو تراكمت الصور (الفك أبطأ من الوصول) نرمي القديم ونطلب صورة كاملة جديدة بدل ما نتأخر.
        if (vq.size() > 12) { vq.clear(); vDropped++; touchExec.execute(() -> command(12)); }
        vq.offer(d);
        if (decThread == null || !decThread.isAlive()) {
            decThread = new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
                while (running) {
                    try {
                        byte[] f = vq.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS);
                        if (f != null) video(f);
                        drain();
                    } catch (InterruptedException e) { break; }
                }
            }, "carlink-video");
            decThread.start();
        }
    }

    private volatile boolean firstRendered;

    private void drain() {
        MediaCodec c = codec;
        if (c == null) return;
        try {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int o;
            while ((o = c.dequeueOutputBuffer(info, 0)) >= 0) {
                c.releaseOutputBuffer(o, true);
                // نبلّغ إن الصورة بدأت بس لما تنعرض أول صورة فعلاً (مو لما يتجهز الفك).
                if (!firstRendered) { firstRendered = true; ui.videoStarted(); }
            }
        } catch (Throwable ignored) { }
    }

    private void video(byte[] d) {
        if (surfaceChanged) { surfaceChanged = false; releaseCodec(); surface = pendingSurface; }
        if (surface == null) return;
        ByteBuffer b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        int w = b.getInt(0), h = b.getInt(4);
        try {
            if (codec == null || w != codecW || h != codecH) {
                releaseCodec();
                MediaFormat f = MediaFormat.createVideoFormat("video/avc", w > 0 ? w : width, h > 0 ? h : height);
                try { f.setInteger(MediaFormat.KEY_PRIORITY, 0); } catch (Throwable ignored) { } // أولوية الوقت الحقيقي
                codec = MediaCodec.createDecoderByType("video/avc");
                codec.configure(f, surface, null, 0);
                codec.start();
                codecW = w; codecH = h;
                firstRendered = false;
                ui.status("");
            }
            int idx = codec.dequeueInputBuffer(10000);
            if (idx < 0) { drain(); idx = codec.dequeueInputBuffer(20000); }
            if (idx >= 0) {
                ByteBuffer ib = codec.getInputBuffer(idx);
                ib.clear();
                int n = Math.min(d.length - 20, ib.remaining());
                ib.put(d, 20, n);
                pts += 33333;
                codec.queueInputBuffer(idx, 0, n, pts, 0);
            }
            drain();
        } catch (Throwable e) {
            releaseCodec();
        }
    }

    // ---------- الصوت ----------
    // نوع الترميز ← (التردد، القنوات). PCM 16-bit little-endian.
    private static final int[][] DECODE = {{0, 0}, {44100, 2}, {44100, 2}, {8000, 1}, {48000, 2}, {16000, 1}, {24000, 1}, {16000, 2}};
    private final java.util.Map<Integer, android.media.AudioTrack> tracks = new java.util.HashMap<>();
    private volatile boolean focus, focusFull;
    private volatile long lastSoundAt;
    private java.util.Timer focusWatch;
    /** للتشخيص: هل CarPlay ماسك صوت السيارة الحين؟ */
    public String focusState() { return focus ? (focusFull ? "ماسك (وسائط، مؤقت)" : "ماسك (توجيه، يخفض)") : "متروك"; }

    private synchronized void startFocusWatch() {
        if (focusWatch != null) return;
        focusWatch = new java.util.Timer("focus-watch", true);
        focusWatch.schedule(new java.util.TimerTask() {
            @Override public void run() {
                if (focus && !micOn && System.currentTimeMillis() - lastSoundAt > 3000) {
                    focus = false; focusFull = false;
                    try { ((android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE)).abandonAudioFocus(null); } catch (Throwable ignored) { }
                }
            }
        }, 1000, 1000);
    }
    public volatile int audioPackets, badDecode, lastAudioCmd, lastCmd;
    private final java.util.Map<Integer, Integer> streamCount = new java.util.TreeMap<>();

    /** ملخص قنوات الصوت للتشخيص: ترميز·نوع:عدد. */
    public String audioStats() {
        StringBuilder sb = new StringBuilder();
        synchronized (streamCount) {
            for (java.util.Map.Entry<Integer, Integer> e : streamCount.entrySet())
                sb.append(e.getKey() / 100).append('·').append(e.getKey() % 100).append(':').append(e.getValue()).append(' ');
        }
        return sb.append("أمر").append(lastAudioCmd).append('/').append(lastCmd).append(" مايك·").append(micDecode).append(badDecode > 0 ? " ✗" + badDecode : "").toString();
    }

    private void audio(byte[] d) {
        ByteBuffer b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        int decode = b.getInt(0), audioType = b.getInt(8);
        int n = d.length - 12;
        if (n == 1) {
            // أمر الإدخال يحدد صيغة المايك المطلوبة (سيري 16k، وغيرها ممكن 8k أو 24k).
            if (d[12] == 3 || d[12] == 4 || d[12] == 8) { if (decode >= 1 && decode < DECODE.length) micDecode = decode; }
            audioCommand(d[12]); lastAudioCmd = d[12]; return;
        }
        if (n <= 4) return; // تغيير مستوى الصوت
        int key = decode * 100 + audioType;
        synchronized (streamCount) { Integer c = streamCount.get(key); streamCount.put(key, c == null ? 1 : c + 1); }
        if (decode < 1 || decode >= DECODE.length) { badDecode++; return; }
        audioPackets++;
        if (dropTracks) {
            dropTracks = false;
            for (android.media.AudioTrack x : tracks.values()) { try { x.stop(); x.release(); } catch (Throwable ignored) { } }
            tracks.clear();
        }
        android.media.AudioTrack t = tracks.get(key);
        if (t == null) {
            int rate = DECODE[decode][0];
            int ch = DECODE[decode][1] == 2 ? android.media.AudioFormat.CHANNEL_OUT_STEREO : android.media.AudioFormat.CHANNEL_OUT_MONO;
            int min = android.media.AudioTrack.getMinBufferSize(rate, ch, android.media.AudioFormat.ENCODING_PCM_16BIT);
            // كل أصوات CarPlay (موسيقى، توجيه، مكالمات، سيري) على مسار الوسائط: شاشة السيارة تكتم مسارات التوجيه والمكالمات للتطبيقات.
            int usage = android.media.AudioAttributes.USAGE_MEDIA;
            t = new android.media.AudioTrack.Builder()
                    .setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(usage)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new android.media.AudioFormat.Builder().setSampleRate(rate).setChannelMask(ch)
                            .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(min * 4, rate * DECODE[decode][1] * 2 / 2))
                    .setTransferMode(android.media.AudioTrack.MODE_STREAM).build();
            t.play();
            tracks.put(key, t);
            written.put(key, new long[1]);
            if (micOn) try { t.setVolume(callVol); } catch (Throwable ignored) { }
        }
        // نمسك صوت السيارة بس وقت ما CarPlay يطلع صوت فعلي، ونتركه بعد 3 ثواني سكوت
        // عشان بلوتوث السيارة (جوال الراكب) يرجع يشتغل. التوجيه والمكالمات مسك مؤقت يخفض الباقي بدل ما يوقفه.
        int sp = 0;
        for (int i = 12; i + 1 < 12 + n; i += 32) sp = Math.max(sp, Math.abs((short) ((d[i] & 0xff) | (d[i + 1] << 8))));
        if (sp > 150) {
            lastSoundAt = System.currentTimeMillis();
            boolean media = audioType == 1;
            if (takeFocus && (!focus || (media && !focusFull))) {
                focus = true;
                focusFull = media;
                try {
                    android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    am.requestAudioFocus(null, android.media.AudioManager.STREAM_MUSIC,
                            media ? android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT : android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
                } catch (Throwable ignored) { }
                startFocusWatch();
            }
        }
        // صوت الطرف الثاني في المكالمة: نقيس قوته عشان نعرف متى المايك يلقط صداه من السماعات.
        if (micOn && !seenKeys.contains(key)) { seenKeys.add(key); mlog("صوت وارد أثناء المايك: نوع " + audioType + " صيغة " + decode); }
        // أي صوت يطلع من السماعات والمايك شغّال (مكالمة أو مساعد) ممكن يرجع صدى.
        if (micOn) {
            int p = 0;
            for (int i = 12; i + 1 < 12 + n; i += 8) p = Math.max(p, Math.abs((short) ((d[i] & 0xff) | (d[i + 1] << 8))));
            if (p > 300) { farUntil = System.currentTimeMillis() + 700; farPeak = Math.max(p, (int) (farPeak * 0.9f)); }
        }
        // كتابة بدون انتظار، حتى ما يتأخر استقبال الصورة واللمس
        int chN = DECODE[decode][1];
        long[] cnt = written.get(key);
        if (cnt == null) { cnt = new long[1]; written.put(key, cnt); }
        long before = cnt[0];
        int wr = t.write(d, 12, n & ~1, android.media.AudioTrack.WRITE_NON_BLOCKING);
        if (wr > 0) {
            cnt[0] += wr / (2 * chN);
            Aec a = aec;
            if (micOn && a != null) {
                if (aecKey != key && (aecKey < 0 || sp > 150)) { if (aecKey >= 0) a.reset(); aecKey = key; mlog("مرجع إلغاء الصدى: نوع " + audioType); }
                if (aecKey == key) a.pushFar(d, 12, wr, chN, DECODE[decode][0], before);
            }
        }
    }

    // ---------- المايك (سيري والمكالمات) ----------
    private volatile boolean micOn;
    private volatile int micDecode = 5;
    private Thread micThread;
    public volatile int micPackets;

    // ---------- سجل المايك: يبيّن وش صار بالضبط في المكالمة أو مع جيميناي ----------
    public final java.util.LinkedList<String> micLog = new java.util.LinkedList<>();

    void mlog(String m) {
        String line = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date()) + "  " + m;
        synchronized (micLog) { micLog.addFirst(line); while (micLog.size() > 60) micLog.removeLast(); }
    }

    /** المصدر المفضّل للمايك (من اختبار المايك)، أو ‎-1 للتلقائي. */
    public volatile int preferredSource = -1;

    private void audioCommand(int cmd) {
        mlog("أمر صوت " + cmd + (cmd == 3 ? " (إعداد الإدخال)" : cmd == 4 ? " (بداية مكالمة)" : cmd == 5 ? " (نهاية مكالمة)" : cmd == 8 ? " (بداية سيري/مساعد)" : cmd == 9 ? " (نهاية المساعد)" : "") + "  صيغة " + micDecode);
        // 3 إعداد الإدخال، 4 بداية مكالمة، 8 بداية سيري ← نشغّل المايك. 5 نهاية مكالمة، 9 نهاية سيري ← نوقفه.
        if (cmd == 4) inCall = true;
        else if (cmd == 5 || cmd == 8 || cmd == 9) inCall = false;
        if (cmd == 3 || cmd == 4 || cmd == 8) startMic();
        else if (cmd == 5 || cmd == 9) stopMic();
    }

    private volatile int micGen;
    /** حالة المايك للتشخيص. */
    public volatile String micState = "—";

    /**
     * يشغّل المايك. كل تشغيل له رقم: لو انطفى وانشغل بسرعة (بداية مكالمة بعد إعداد الإدخال)
     * الخيط القديم يطلع لحاله وما يطفي الجديد. ولو المايك مشغول نجرّب مصدر ثاني.
     */
    /** true = مايك الدنقل/الجوال (ما نسجّل من السيارة)، false = مايك السيارة. */
    public volatile boolean boxMic;
    private int peak, micFails;
    /** مانع الصدى: يخفض المايك وقت ما الطرف الثاني يتكلم، إلا إذا أنت تتكلم بصوت أعلى من الصدى. */
    public volatile boolean echoSup = true;
    private volatile boolean inCall;
    private volatile Aec aec;
    private volatile int aecKey = -1;
    private final java.util.Map<Integer, long[]> written = new java.util.concurrent.ConcurrentHashMap<>();
    public boolean inCall() { return inCall && micOn; }
    public boolean micOn() { return micOn; }
    /** من بطاقة المكالمات: قوة المايك (‎-1 = من الإعدادات)، عمق مانع الصدى، وصوت المتصل. */
    public volatile float micGainLive = -1f;
    public volatile int echoLevel = 80;
    public volatile float callVol = 1f;

    public void applyCallVol() {
        float v = micOn ? callVol : 1f;
        for (android.media.AudioTrack t : tracks.values()) { try { t.setVolume(v); } catch (Throwable ignored) { } }
    }
    private final java.util.Set<Integer> seenKeys = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private volatile long farUntil;
    private volatile int farPeak;
    private float echoEst, echoGain = 1f;
    private int echoFrames, cutFrames;
    private long lastPeakLog;

    /** يغيّر مصدر المايك وهو شغّال. */
    public void setBoxMic(boolean box) {
        boxMic = box;
        if (box) stopMic();
        if (running) touchExec.execute(() -> command(box ? 15 : 7));
        micState = box ? "مايك الدنقل/الجوال" : "مايك السيارة";
    }

    private void startMic() {
        if (boxMic) { micState = "مايك الدنقل/الجوال"; return; }
        if (micOn) return;
        micOn = true;
        applyCallVol();
        final int gen = ++micGen;
        micThread = new Thread(() -> {
            android.media.AudioRecord rec = null;
            try {
                try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO); } catch (Throwable ignored) { }
                final int dec = micDecode;
                int rate = DECODE[dec][0];
                int chOut = DECODE[dec][1];
                int min = android.media.AudioRecord.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT);
                int[] sources = preferredSource >= 0
                        ? new int[]{preferredSource, android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, android.media.MediaRecorder.AudioSource.MIC}
                        : new int[]{android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, android.media.MediaRecorder.AudioSource.MIC,
                        android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION, android.media.MediaRecorder.AudioSource.DEFAULT};
                mlog("يفتح المايك " + rate + "Hz " + (chOut == 2 ? "ستيريو" : "مونو"));
                for (int attempt = 0; attempt < 6 && rec == null && gen == micGen; attempt++) {
                    for (int src : sources) {
                        android.media.AudioRecord r = null;
                        try {
                            r = new android.media.AudioRecord(src, rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 6400));
                            if (r.getState() != android.media.AudioRecord.STATE_INITIALIZED) { r.release(); continue; }
                            r.startRecording();
                            if (r.getRecordingState() != android.media.AudioRecord.RECORDSTATE_RECORDING) { r.release(); continue; }
                            rec = r;
                            micState = "يسجّل (" + src + ") " + rate;
                            mlog("✓ المايك اشتغل، المصدر " + src);
                            // إلغاء الصدى وتنقية الضوضاء من نظام الشاشة إذا متوفرة.
                            try {
                                if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                                    android.media.audiofx.AcousticEchoCanceler a = android.media.audiofx.AcousticEchoCanceler.create(r.getAudioSessionId());
                                    if (a != null) { a.setEnabled(true); mlog("إلغاء الصدى من النظام: مفعّل"); }
                                } else mlog("إلغاء الصدى من النظام: غير متوفر، نستخدم مانع الصدى الخاص");
                                if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                                    android.media.audiofx.NoiseSuppressor ns = android.media.audiofx.NoiseSuppressor.create(r.getAudioSessionId());
                                    if (ns != null) ns.setEnabled(true);
                                }
                            } catch (Throwable ignored) { }
                            break;
                        } catch (Throwable e) { try { if (r != null) r.release(); } catch (Throwable ignored) { } }
                    }
                    if (rec == null) { micState = "مشغول… يعيد المحاولة"; Thread.sleep(250); }
                }
                if (rec == null) { mlog("✗ ما قدر يفتح المايك (مشغول أو مرفوض)"); micState = "✗ المايك مشغول من تطبيق ثاني"; ui.status("المايك مشغول من تطبيق ثاني"); return; }
                float gain = ctx.getSharedPreferences("gambar", Context.MODE_PRIVATE).getFloat("micGain", 2.0f);
                short[] pcm = new short[rate / 25]; // 40 ms
                float[] outF = new float[pcm.length];
                aec = new Aec(rate);
                aecKey = -1;
                int errors = 0;
                while (micOn && running && gen == micGen) {
                    int r = rec.read(pcm, 0, pcm.length);
                    if (r <= 0) { if (++errors > 50) { micState = "✗ قراءة المايك فشلت " + r; break; } continue; }
                    errors = 0;
                    int mp = 0;
                    for (int i = 0; i < r; i++) mp = Math.max(mp, Math.abs(pcm[i]));
                    if (micGainLive > 0) gain = micGainLive;
                    float g = gain;
                    Aec ae = aec;
                    android.media.AudioTrack rt = aecKey >= 0 ? tracks.get(aecKey) : null;
                    if (echoSup && ae != null && rt != null) {
                        long played = rt.getPlaybackHeadPosition() & 0xffffffffL;
                        ae.process(pcm, r, outF, played, echoLevel);
                        echoFrames++;
                        if (ae.doubleTalk) cutFrames++;
                    } else for (int i = 0; i < r; i++) outF[i] = pcm[i];
                    ByteBuffer b = le(12 + r * 2 * chOut);
                    b.putInt(dec).putFloat(0f).putInt(3);
                    for (int i = 0; i < r; i++) {
                        short v = (short) Math.max(-32768, Math.min(32767, Math.round(outF[i] * g)));
                        b.putShort(v);
                        if (chOut == 2) b.putShort(v);
                    }
                    if (send(T_AUDIO, b.array())) micPackets++; else micFails++;
                    // مستوى الصوت كل ثانيتين: لو صفر يعني المايك يسجّل صمت.
                    for (int i = 0; i < r; i++) peak = Math.max(peak, Math.abs(pcm[i]));
                    if (System.currentTimeMillis() - lastPeakLog > 2000) {
                        lastPeakLog = System.currentTimeMillis();
                        mlog("مستوى الصوت " + peak + (peak < 50 ? "  ← صمت!" : "") + "   أُرسل " + micPackets + (micFails > 0 ? "  فشل " + micFails : "")
                                + (aec != null && aecKey >= 0 ? "   تأخير " + aec.delayMs + "ms  إلغاء " + Math.round(aec.erleDb) + "dB  كلام مشترك " + cutFrames : ""));
                        peak = 0;
                    }
                }
            } catch (Throwable e) {
                micState = "✗ " + e.getClass().getSimpleName();
                ui.status("المايك ما اشتغل: " + e.getClass().getSimpleName());
            } finally {
                try { if (rec != null) { rec.stop(); rec.release(); } } catch (Throwable ignored) { }
                if (gen == micGen) { micOn = false; if (!micState.startsWith("✗")) micState = "متوقف"; }
            }
        }, "carlink-mic");
        micThread.start();
    }

    private void stopMic() { seenKeys.clear(); echoFrames = 0; cutFrames = 0; if (micOn) mlog("إيقاف المايك، أُرسل " + micPackets); micOn = false; micGen++; applyCallVol(); }

    /**
     * هل CarPlay يمسك صوت السيارة؟ لما يكون المصدر بلوتوث السيارة (جوال ثاني) نتركه،
     * وإلا نظام السيارة يكتم البلوتوث (يشتغل بدون صوت). توجيه CarPlay يظل يطلع فوقه.
     */
    public volatile boolean takeFocus = true;
    private volatile boolean dropTracks;

    public void setTakeFocus(boolean take) {
        takeFocus = take;
        if (take) return;
        dropTracks = true; // تُغلق المسارات في خيط الصوت نفسه
        if (focus) {
            focus = false;
            try { ((android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE)).abandonAudioFocus(null); } catch (Throwable ignored) { }
        }
    }

    private void releaseAudio() {
        stopMic();
        for (android.media.AudioTrack t : tracks.values()) { try { t.stop(); t.release(); } catch (Throwable ignored) { } }
        tracks.clear();
        if (focus) {
            focus = false;
            try { ((android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE)).abandonAudioFocus(null); } catch (Throwable ignored) { }
        }
    }

    /** اللمس: x و y من 0 إلى 1. الأنواع: 14 ضغط، 15 سحب، 16 رفع. */
    public void touch(float x, float y, int action) {
        if (!running) return;
        ByteBuffer t = le(16);
        t.putInt(action).putInt(clamp(x)).putInt(clamp(y)).putInt(0);
        touchExec.execute(() -> { if (send(T_TOUCH, t.array())) touchOk++; else touchFail++; });
    }

    private static int clamp(float v) { return Math.max(0, Math.min(10000, Math.round(v * 10000))); }

    public void stop() {
        running = false;
        releaseCodec();
        releaseAudio();
        try { if (conn != null) { conn.releaseInterface(itf); conn.close(); } } catch (Throwable ignored) { }
        conn = null;
    }

    private void releaseCodec() {
        MediaCodec c = codec;
        codec = null;
        try { if (c != null) { c.stop(); c.release(); } } catch (Throwable ignored) { }
    }

    // ---------- low level ----------

    private static ByteBuffer le(int n) { return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN); }

    /** أوامر الوسائط لـ CarPlay: 203 تشغيل/إيقاف، 204 التالي، 205 السابق. */
    public void mediaCommand(int c) { if (running) touchExec.execute(() -> command(c)); }

    private void command(int c) { ByteBuffer b = le(4); b.putInt(c); send(T_COMMAND, b.array()); }

    private void sendNumber(String file, int v) { ByteBuffer b = le(4); b.putInt(v); sendFile(file, b.array()); }

    private void sendFile(String name, byte[] content) {
        byte[] n = (name + "\0").getBytes(StandardCharsets.US_ASCII);
        ByteBuffer b = le(8 + n.length + content.length);
        b.putInt(n.length).put(n).putInt(content.length).put(content);
        send(T_FILE, b.array());
    }

    private synchronized boolean send(int type, byte[] payload) {
        UsbDeviceConnection c = conn;
        if (c == null) return false;
        int len = payload == null ? 0 : payload.length;
        ByteBuffer b = le(16 + len);
        b.putInt(MAGIC).putInt(len).putInt(type).putInt(~type);
        if (payload != null) b.put(payload);
        byte[] all = b.array();
        boolean ok = c.bulkTransfer(out, all, all.length, 1000) >= 0;
        if (ok) sendFails = 0;
        else if (++sendFails >= 4 && running && !reclaiming) {
            reclaiming = true;
            new Thread(this::reclaim, "carlink-reclaim").start();
        }
        return ok;
    }

    private volatile int sendFails;
    private volatile boolean reclaiming;
    public volatile int reclaims;

    /**
     * لو فشل الإرسال للدنقل (غالباً لأن Autokit رجع وسحبه): نوقف Autokit ونسترجع الدنقل ونعيد تهيئته.
     */
    private void reclaim() {
        try {
            reclaims++;
            ui.status("الدنقل انسحب (غالباً Autokit)… أسترجعه");
            try {
                android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
                am.killBackgroundProcesses("cn.manstep.phonemirrorBox");
            } catch (Throwable ignored) { }
            UsbDeviceConnection c = conn;
            if (c != null) {
                try { c.releaseInterface(itf); } catch (Throwable ignored) { }
                sleep(300);
                if (c.claimInterface(itf, true)) {
                    sendFails = 0;
                    init();
                    command(12);
                    ui.status("");
                }
            }
        } finally {
            sleep(1500);
            reclaiming = false;
        }
    }

    private boolean readFully(byte[] buf, int len) {
        int off = 0, fails = 0;
        while (off < len && running) {
            UsbDeviceConnection c = conn;
            if (c == null) return false;
            int n = c.bulkTransfer(in, buf, off, Math.min(65536, len - off), 3000);
            if (n < 0) { if (off == 0 || ++fails > 5) return false; continue; }
            off += n;
        }
        return off == len;
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }
}
