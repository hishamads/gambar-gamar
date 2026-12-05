package com.hishamads.gambar.probe;

import android.app.Activity;
import android.graphics.ImageFormat;
import android.media.Image;
import android.media.ImageReader;
import android.os.Binder;
import android.os.Parcel;
import android.util.Size;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.provider.Settings;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * قمر قنبر — فحص السيارة (نسخة تجريبية).
 * يقرأ فقط: لا يرسل أي أمر للسيارة، ولا يستدعي أي دالة من خدمات السيارة.
 * يكتشف: الشاشة، خدمات الشركة المصنّعة وأسماء دوالها، البلوتوث، الكاميرات، و Autokit.
 */
public class MainActivity extends Activity {

    private static final String[] KEYWORDS = {
            "zhonghong", "yftech", "autokit", "carlink", "carbit", "zlink", "gac", "vehicle", "avm", "camera", "can", "hud"
    };
    private static final String[] VENDOR_CLASSES = {
            "com.yftech.vehicle.sdk.CarInfoManager",
            "com.yftech.vehicle.sdk.CarLightManager",
            "com.yftech.vehicle.sdk.AirConditionManager",
            "com.yftech.vehicle.sdk.CarDoorManager",
            "com.yftech.vehicle.sdk.CarSeatManager",
            "com.yftech.vehicle.sdk.CarWindowManager",
            "com.yftech.vehicle.sdk.CarConfig",
            "com.zhonghong.cancommon.ICanInterface",
            "com.zhonghong.cancommon.ICanDataCallback",
            "com.zhonghong.ac.IACControlInterface",
            "com.zhonghong.bluetooth.aidl.IBtCtrlInterface",
            "com.zhonghong.mediaaidl.radio.IRadioAidlInterface",
            "com.zhonghong.mediaaidl.usbmusic.IUsbMusicAidlInterface",
            "com.autochips.avmplayer.IAvmService",
            "com.autochips.avmplayer.IAvmServiceCallback",
            "com.logic.common.aidl.ILogicInterface"
    };
    // label, action, package, class
    private static final String[][] BINDS = {
            {"خدمة المكيف", "com.zhonghong.intent.action.ac", "com.zhonghong.ac", null},
            {"خدمة بيانات السيارة CAN", "com.zhonghong.intent.action.can", "com.zhonghong.can", null},
            {"خدمة البلوتوث", null, "com.zhonghong.bluetooth", "com.zhonghong.bluetooth.service.BtService"},
            {"الخدمة العامة", null, "com.zhonghong.logic", "com.zhonghong.logic.service.LogicService"}
    };

    // كل زر له تقريره الخاص: الشاشة تعرض تقرير آخر زر ضُغط فقط، والنسخ والإرسال وصفحة الجوال تأخذ نفس التقرير.
    private static final String T_CAN = "بيانات السيارة الحية";
    private static final String T_KEYS = "أزرار الدركسون";
    private final Map<String, StringBuilder> topics = new java.util.LinkedHashMap<>();
    private final Map<String, Button> topicButtons = new HashMap<>();
    private volatile String cur = "البداية";
    private volatile String shown = "البداية";
    private TextView topicTitle;
    private final Map<String, Integer> lineNo = new HashMap<>();
    private final List<String> vendorPackages = new ArrayList<>();
    private TextView out;
    private LinearLayout camButtons;
    private TextureView texture;
    private Handler ui;
    private Handler bg;
    private ComponentName autokit;
    private CameraDevice openCam;
    private android.hardware.Camera legacyCam;
    private LinearLayout settingsPanel;
    private TextView updStatus;
    private boolean updating;
    private Button floatBtn;

    private static final String RELEASES = "https://api.github.com/repos/hishamads/gambar-gamar/releases/latest";
    private static final String ACTION_INSTALL = "com.hishamads.gambar.probe.INSTALL_RESULT";

    private final BroadcastReceiver installResult = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(confirm);
                    setUpd("اضغط «تثبيت» في النافذة اللي ظهرت");
                }
            } else if (st == PackageInstaller.STATUS_SUCCESS) {
                setUpd("✓ تم التحديث");
                updating = false;
            } else {
                setUpd("✗ ما تم التحديث: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                updating = false;
            }
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Handler(Looper.getMainLooper());
        HandlerThread t = new HandlerThread("probe");
        t.start();
        bg = new Handler(t.getLooper());
        setContentView(buildUi());
        registerReceiver(installResult, new IntentFilter(ACTION_INSTALL));
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO}, 1);
        }
        show("البداية");
        if (getIntent() != null && getIntent().getBooleanExtra("update", false)) {
            settingsPanel.setVisibility(View.VISIBLE);
            bg.post(this::checkUpdate);
        }
        logLaunch(getIntent());
    }

    // ---------- UI ----------

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0A0D12"));
        root.setPadding(32, 24, 32, 24);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        TextView title = text("قمر قنبر — فحص السيارة", 30, "#E8B85C");
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text("يقرأ فقط ولا يغيّر شيئاً في السيارة. صوّر الشاشة أو انسخ التقرير وأرسله.", 18, "#A7A39A"));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, 16, 0, 16);
        row.addView(button("✕ إغلاق قمر قنبر", v -> quitFully()));
        row.addView(button("⚙ الإعدادات", v -> settingsPanel.setVisibility(settingsPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE)));
        row.addView(button("📍 علامة", v -> mark()));
        row.addView(button("انسخ التقرير", v -> copyReport()));
        row.addView(button("📱 افتح التقرير في الجوال", v -> bg.post(this::serveReport)));
        row.addView(button("أرسل التقرير", v -> shareReport()));
        row.addView(button("أوقف الكاميرا", v -> { stopCameras(); showTexture(false); }));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.addView(row);
        root.addView(hs);

        // صف التقارير: كل زر يكتب تقريره وحده، للانتقال خطوة خطوة.
        LinearLayout tr = new LinearLayout(this);
        tr.setOrientation(LinearLayout.HORIZONTAL);
        tr.setPadding(0, 0, 0, 12);
        tr.addView(topicButton("الجهاز", this::device));
        tr.addView(topicButton("التطبيقات والخدمات", this::packages));
        tr.addView(topicButton("دوال خدمات السيارة", () -> { needVendors(); vendorClasses(); }));
        tr.addView(topicButton("بحث شامل", () -> { needVendors(); scanClasses(); }));
        tr.addView(topicButton("الاتصال بالخدمات", this::binds));
        tr.addView(topicButton(T_CAN, null));
        tr.addView(topicButton("الكاميرات", this::cameras));
        tr.addView(topicButton("📷 كاميرا 360 (آمن)", this::avmSafe));
        tr.addView(topicButton("▶ CarPlay في نافذة", this::carplayWindowInfo));
        tr.addView(topicButton("🎤 الميكروفون", () -> { micInfo(); micTest(); }));
        tr.addView(topicButton("البلوتوث", this::bluetooth));
        tr.addView(topicButton("التقسيم وAutokit", this::multiWindow));
        tr.addView(topicButton(T_KEYS, () -> log("اضغط الآن أي زر في الدركسون (الصوت، التالي، السابق، رفع وخفض الصوت، المكالمة) وراح يظهر رقمه هنا.")));
        tr.addView(topicButton("الفحص الكامل", this::runAll));
        HorizontalScrollView hs3 = new HorizontalScrollView(this);
        hs3.addView(tr);
        root.addView(hs3);

        settingsPanel = new LinearLayout(this);
        settingsPanel.setOrientation(LinearLayout.VERTICAL);
        settingsPanel.setBackgroundColor(Color.parseColor("#141922"));
        settingsPanel.setPadding(28, 20, 28, 20);
        settingsPanel.setVisibility(View.GONE);
        settingsPanel.addView(text("الإعدادات", 24, "#E8B85C"));
        settingsPanel.addView(text("النسخة الحالية: " + versionName() + " (رقم " + versionCode() + ")", 18, "#F4F1EA"));
        settingsPanel.addView(button("⟳  تحديث التطبيق", v -> { if (!updating) bg.post(this::checkUpdate); }));
        floatBtn = button(floatLabel(), v -> toggleFloat());
        settingsPanel.addView(floatBtn);
        updStatus = text("", 18, "#A7A39A");
        settingsPanel.addView(updStatus);
        root.addView(settingsPanel);

        camButtons = new LinearLayout(this);
        camButtons.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView hs2 = new HorizontalScrollView(this);
        hs2.addView(camButtons);
        root.addView(hs2);

        // Car screens are wide and short: the report and the camera sit side by side, and the camera
        // view only takes room once a camera button is pressed (it used to push the report off screen).
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        topicTitle = text("", 20, "#E8B85C");
        root.addView(topicTitle, root.getChildCount() - 1);

        // لوحة الاختبار الموجّه: تقول لك وش تحرك بالضبط في كل خطوة.
        guidePanel = new LinearLayout(this);
        guidePanel.setOrientation(LinearLayout.HORIZONTAL);
        guidePanel.setBackgroundColor(Color.parseColor("#1B2230"));
        guidePanel.setPadding(24, 14, 24, 14);
        guidePanel.setGravity(Gravity.CENTER_VERTICAL);
        guidePanel.setVisibility(View.GONE);
        guideText = text("", 24, "#F4F1EA");
        guideText.setTypeface(Typeface.DEFAULT_BOLD);
        guidePanel.addView(guideText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        guideNext = button("✓ سويتها، التالي", v -> guideStep(guideIdx + 1));
        guidePanel.addView(guideNext);
        guidePanel.addView(button("↺ أعد الخطوة", v -> guideStep(guideIdx)));
        guidePanel.addView(button("⏹ إنهاء", v -> guideStep(GUIDE.length)));
        root.addView(guidePanel, root.getChildCount() - 1);
        out = text("اختر فحصاً من صف التقارير، وكل زر يكتب تقريره وحده.", 17, "#F4F1EA");
        out.setTextIsSelectable(true);
        out.setTypeface(Typeface.MONOSPACE);
        out.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        ScrollView sv = new ScrollView(this);
        sv.addView(out);
        body.addView(sv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        texture = new TextureView(this);
        texture.setVisibility(View.GONE);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(640, 360);
        tp.setMargins(16, 0, 0, 0);
        tp.gravity = Gravity.TOP;
        body.addView(texture, tp);
        return root;
    }

    private TextView text(String s, int sp, String color) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(Color.parseColor(color));
        tv.setPadding(0, 6, 0, 6);
        return tv;
    }

    private Button button(String s, View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(s);
        btn.setTextSize(15);
        btn.setAllCaps(false);
        btn.setMinHeight(84);
        btn.setMinimumHeight(84);
        btn.setPadding(18, 0, 18, 0);
        btn.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 0, 10, 0);
        btn.setLayoutParams(p);
        return btn;
    }

    private volatile boolean uiPending;

    private Button topicButton(String name, Step step) {
        Button btn = button(name, v -> {
            if (T_CAN.equals(name)) { startCanLive(); return; }
            if ("التقسيم وAutokit".equals(name)) {
                begin(name);
                bg.post(() -> { try { step.run(); } catch (Throwable e) { log("خطأ: " + e); } ui.post(() -> openAutokit(true)); });
                return;
            }
            bg.post(() -> {
                begin(name);
                try { step.run(); } catch (Throwable e) { log("خطأ: " + e); }
            });
        });
        topicButtons.put(name, btn);
        return btn;
    }

    /** يبدأ تقريراً جديداً لهذا الزر: يمسح تقريره السابق ويعرضه وحده. */
    private void begin(String topic) {
        synchronized (topics) { topics.put(topic, new StringBuilder()); lineNo.remove(topic); }
        cur = topic;
        show(topic);
        log("قمر قنبر — تقرير: " + topic + "   (النسخة " + versionCode() + ")");
    }

    /** يعرض تقرير زر بدون مسحه. */
    private void show(String topic) {
        shown = topic;
        ui.post(() -> {
            topicTitle.setText("التقرير المعروض: " + topic);
            for (Map.Entry<String, Button> e : topicButtons.entrySet())
                e.getValue().setTextColor(e.getKey().equals(topic) ? Color.parseColor("#E8B85C") : Color.BLACK);
        });
        refresh(0);
    }

    private String shownText() {
        synchronized (topics) {
            StringBuilder sb = topics.get(shown);
            return sb == null ? "" : sb.toString();
        }
    }

    private void log(String s) { logTo(cur, s); }

    // The screen is refreshed at most every 400 ms: refreshing it on every line froze the app on long reports.
    private void logTo(String topic, String s) {
        synchronized (topics) {
            StringBuilder sb = topics.get(topic);
            if (sb == null) { sb = new StringBuilder(); topics.put(topic, sb); }
            if (s.trim().isEmpty()) sb.append('\n');
            else {
                Integer n = lineNo.get(topic);
                n = n == null ? 1 : n + 1;
                lineNo.put(topic, n);
                sb.append(n).append(") ").append(s).append('\n');
            }
        }
        if (topic.equals(shown)) refresh(400);
    }

    private void refresh(long delay) {
        if (uiPending && delay > 0) return;
        uiPending = true;
        ui.postDelayed(() -> {
            uiPending = false;
            out.setText(shownText());
        }, delay);
    }

    private void section(String s) {
        log("");
        log("===== " + s + " =====");
    }

    /** بعض الفحوص تحتاج قائمة تطبيقات السيارة: تُجمع بصمت لو ما انجمعت. */
    private void needVendors() throws Exception {
        if (!vendorPackages.isEmpty()) return;
        String keep = cur;
        cur = "_";
        try { packages(); } finally { cur = keep; }
    }

    // ---------- Probe ----------

    private void runAll() {
        vendorPackages.clear();
        safe("الجهاز والشاشة", this::device);
        safe("التطبيقات والخدمات", this::packages);
        safe("دوال خدمات السيارة", this::vendorClasses);
        safe("بحث شامل: HUD والإشارات والكاميرات", this::scanClasses);
        safe("الاتصال بخدمات السيارة", this::binds);
        safe("البلوتوث", this::bluetooth);
        safe("الميكروفون", this::micInfo);
        safe("الكاميرات", this::cameras);
        safe("التقسيم وتعدد النوافذ", this::multiWindow);
        log("");
        log("لأزرار الدركسون اضغط زر «أزرار الدركسون».");
    }

    private interface Step { void run() throws Exception; }

    private void safe(String name, Step s) {
        section(name);
        try {
            s.run();
        } catch (Throwable e) {
            log("خطأ: " + e);
        }
    }

    private void device() {
        log("الشركة: " + Build.MANUFACTURER + " | الموديل: " + Build.MODEL + " | الجهاز: " + Build.DEVICE);
        log("اللوحة: " + Build.BOARD + " | العتاد: " + Build.HARDWARE);
        log("أندرويد: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        log("المعالج: " + Arrays.toString(Build.SUPPORTED_ABIS));
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        log("الشاشة: " + dm.widthPixels + " × " + dm.heightPixels + " بكسل، الكثافة " + dm.densityDpi + " dpi");
    }

    private void packages() throws Exception {
        vendorPackages.clear();
        PackageManager pm = getPackageManager();
        List<PackageInfo> all = pm.getInstalledPackages(0);
        log("عدد التطبيقات: " + all.size());
        for (PackageInfo p : all) {
            String n = p.packageName.toLowerCase(Locale.ROOT);
            boolean hit = false;
            for (String k : KEYWORDS) {
                if (n.contains(k)) { hit = true; break; }
            }
            if (!hit) continue;
            vendorPackages.add(p.packageName);
            boolean sys = p.applicationInfo != null && (p.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            log("• " + p.packageName + (sys ? " [نظام]" : "") + " v" + p.versionName);
            try {
                PackageInfo full = pm.getPackageInfo(p.packageName, PackageManager.GET_SERVICES);
                if (full.services != null) {
                    for (ServiceInfo s : full.services) {
                        log("    خدمة: " + s.name + (s.exported ? " (مفتوحة)" : " (مغلقة)")
                                + (s.permission != null ? " إذن=" + s.permission : ""));
                    }
                }
            } catch (Throwable e) {
                log("    تعذّر قراءة الخدمات: " + e.getClass().getSimpleName());
            }
        }
        // Autokit by launcher label
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(launcher, 0)) {
            CharSequence label = r.loadLabel(pm);
            String pkg = r.activityInfo.packageName;
            if ((label != null && label.toString().toLowerCase(Locale.ROOT).contains("autokit"))
                    || pkg.toLowerCase(Locale.ROOT).contains("autokit")) {
                autokit = new ComponentName(pkg, r.activityInfo.name);
                log("Autokit: موجود → " + pkg + "/" + r.activityInfo.name);
            }
        }
        if (autokit == null) log("Autokit: ما لقيته بين التطبيقات");
        String[] libs = pm.getSystemSharedLibraryNames();
        if (libs != null) {
            for (String l : libs) {
                String ll = l.toLowerCase(Locale.ROOT);
                if (ll.contains("yftech") || ll.contains("zhonghong") || ll.contains("vehicle") || ll.contains("car")) {
                    log("مكتبة نظام: " + l);
                }
            }
        }
    }

    private void vendorClasses() {
        List<String> places = new ArrayList<>(vendorPackages);
        for (String extra : new String[]{"com.yftech.car.framework", "com.yftech.vehicle.sdk", "com.zhonghong.can", "com.zhonghong.ac", "com.zhonghong.bluetooth"}) {
            if (!places.contains(extra)) places.add(extra);
        }
        for (String cls : VENDOR_CLASSES) {
            Class<?> k = null;
            String where = null;
            try {
                k = getClassLoader().loadClass(cls);
                where = "مكتبة النظام";
            } catch (Throwable ignored) { }
            if (k == null) {
                for (String pkg : places) {
                    try {
                        Context c = createPackageContext(pkg, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
                        k = c.getClassLoader().loadClass(cls);
                        where = pkg;
                        break;
                    } catch (Throwable ignored) { }
                }
            }
            if (k == null) {
                log("✗ " + cls + " — غير موجود");
                continue;
            }
            log("✓ " + cls + " — من " + where);
            int shown = 0;
            for (Method m : k.getDeclaredMethods()) {
                if (!Modifier.isPublic(m.getModifiers())) continue;
                StringBuilder sb = new StringBuilder("    ").append(m.getName()).append('(');
                Class<?>[] ps = m.getParameterTypes();
                for (int i = 0; i < ps.length; i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(ps[i].getSimpleName());
                }
                sb.append(") → ").append(m.getReturnType().getSimpleName());
                log(sb.toString());
                if (++shown >= 80) { log("    …"); break; }
            }
            // nested Stub classes of AIDL interfaces carry the transaction ids
            for (Class<?> inner : k.getDeclaredClasses()) {
                log("    صنف داخلي: " + inner.getSimpleName());
            }
        }
    }

    /** Lists class names inside the car-maker packages that look like HUD, turn signals, lights or cameras, with their methods. */
    @SuppressWarnings("deprecation")
    private void scanClasses() {
        java.util.regex.Pattern names = java.util.regex.Pattern.compile("(?i)(hud|headup|turn|signal|light|lamp|avm|panoram|360|camera|mic|echo|gain|voice)");
        java.util.regex.Pattern deep = java.util.regex.Pattern.compile("(?i)(hud|headup|turn|avm|panoram|mic|gain)");
        int deepShown = 0;
        for (String pkg : vendorPackages) {
            String lp = pkg.toLowerCase(Locale.ROOT);
            if (!(lp.contains("zhonghong") || lp.contains("yftech") || lp.contains("gac") || lp.contains("vehicle") || lp.contains("avm") || lp.contains("hud"))) continue;
            try {
                ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
                dalvik.system.DexFile df = new dalvik.system.DexFile(ai.sourceDir);
                java.util.Enumeration<String> en = df.entries();
                List<String> hits = new ArrayList<>();
                while (en.hasMoreElements()) {
                    String c = en.nextElement();
                    String simple = c.substring(c.lastIndexOf('.') + 1);
                    if (names.matcher(simple).find() && !c.startsWith("android") && !c.startsWith("kotlin")) hits.add(c);
                }
                df.close();
                if (hits.isEmpty()) continue;
                log("• " + pkg + ": " + hits.size() + " صنف");
                Context pc = null;
                try { pc = createPackageContext(pkg, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY); } catch (Throwable ignored) { }
                int shown = 0;
                for (String c : hits) {
                    if (++shown > 30) { log("    …"); break; }
                    log("    " + c);
                    String simple = c.substring(c.lastIndexOf('.') + 1);
                    if (pc != null && deep.matcher(simple).find() && deepShown < 12 && !simple.contains("$")) {
                        deepShown++;
                        try {
                            Class<?> k = pc.getClassLoader().loadClass(c);
                            int m = 0;
                            for (Method me : k.getDeclaredMethods()) {
                                if (!Modifier.isPublic(me.getModifiers())) continue;
                                StringBuilder sb = new StringBuilder("        ").append(me.getName()).append('(');
                                Class<?>[] ps = me.getParameterTypes();
                                for (int i = 0; i < ps.length; i++) { if (i > 0) sb.append(", "); sb.append(ps[i].getSimpleName()); }
                                log(sb.append(") → ").append(me.getReturnType().getSimpleName()).toString());
                                if (++m >= 25) { log("        …"); break; }
                            }
                        } catch (Throwable e) { log("        (ما قدرت أقرأ دواله: " + e.getClass().getSimpleName() + ")"); }
                    }
                }
            } catch (Throwable e) {
                log("• " + pkg + ": تعذّر الفحص " + e.getClass().getSimpleName());
            }
        }
    }

    private void binds() {
        PackageManager pm = getPackageManager();
        for (String[] b : BINDS) {
            final String label = b[0];
            Intent i = new Intent();
            if (b[1] != null) i.setAction(b[1]);
            i.setPackage(b[2]);
            if (b[3] != null) i.setComponent(new ComponentName(b[2], b[3]));
            List<ResolveInfo> found = pm.queryIntentServices(i, 0);
            log(label + ": " + (found.isEmpty() ? "غير موجودة" : "موجودة (" + found.size() + ")"));
            if (found.isEmpty()) continue;
            ServiceConnection conn = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder binder) {
                    String d;
                    try { d = binder.getInterfaceDescriptor(); } catch (Throwable e) { d = "؟ " + e.getClass().getSimpleName(); }
                    log("  ✓ " + label + " تجاوبت — الواجهة: " + d);
                    try { unbindService(this); } catch (Throwable ignored) { }
                }
                @Override public void onServiceDisconnected(ComponentName n) { }
            };
            try {
                boolean ok = bindService(i, conn, Context.BIND_AUTO_CREATE);
                log("  طلب الاتصال: " + (ok ? "مقبول، ننتظر الرد…" : "مرفوض"));
            } catch (SecurityException se) {
                log("  ✗ مرفوض لعدم وجود صلاحية: " + se.getMessage());
            } catch (Throwable e) {
                log("  ✗ " + e);
            }
        }
    }

    private void bluetooth() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) { log("لا يوجد بلوتوث"); return; }
        log("البلوتوث: " + (a.isEnabled() ? "شغّال" : "طافي") + " | اسم السيارة: " + a.getName());
        try {
            for (BluetoothDevice d : a.getBondedDevices()) {
                log("• مقترن: " + d.getName() + " (" + d.getAddress() + ")");
            }
        } catch (Throwable e) { log("الأجهزة المقترنة: " + e.getClass().getSimpleName()); }
        int[][] profiles = {{2, 0}, {1, 0}, {11, 0}, {12, 0}, {16, 0}};
        String[] names = {"A2DP", "سماعة/مكالمات", "A2DP استقبال", "تحكم AVRCP", "مكالمات السيارة HFP"};
        for (int i = 0; i < profiles.length; i++) {
            try {
                int st = a.getProfileConnectionState(profiles[i][0]);
                log("  " + names[i] + ": " + (st == 2 ? "متصل" : st == 1 ? "يتصل" : "غير متصل"));
            } catch (Throwable e) { log("  " + names[i] + ": غير مدعوم"); }
        }
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        log("صوت يشتغل الآن: " + (am.isMusicActive() ? "نعم" : "لا") + " | مستوى الوسائط: "
                + am.getStreamVolume(AudioManager.STREAM_MUSIC) + "/" + am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
    }

    private void cameras() throws Exception {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 21) {
            CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
            String[] ids = cm.getCameraIdList();
            log("كاميرات (camera2): " + ids.length);
            for (String id : ids) {
                String info = "";
                try {
                    CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                    Integer f = ch.get(CameraCharacteristics.LENS_FACING);
                    Object size = ch.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
                    info = " اتجاه=" + f + " دقة=" + size;
                } catch (Throwable e) { info = " " + e.getClass().getSimpleName(); }
                log("• كاميرا " + id + info);
                labels.add("كاميرا " + id);
                actions.add(() -> openCamera2(id));
            }
        }
        int legacy = android.hardware.Camera.getNumberOfCameras();
        log("كاميرات (النظام القديم): " + legacy);
        for (int i = 0; i < legacy; i++) {
            final int idx = i;
            labels.add("قديم " + i);
            actions.add(() -> openLegacy(idx));
        }
        ui.post(() -> {
            camButtons.removeAllViews();
            for (int k = 0; k < labels.size(); k++) {
                final Runnable r = actions.get(k);
                if (CAMERA_OPEN_ALLOWED) camButtons.addView(button(labels.get(k), v -> r.run()));
            }
        });
        log("جرّب كل زر كاميرا، وصوّر الشاشة إذا ظهرت الصورة (أمامية، خلفية، يمين، يسار، أو 360).");
    }

    private void multiWindow() {
        PackageManager pm = getPackageManager();
        log("نوافذ حرة: " + pm.hasSystemFeature("android.software.freeform_window_management"));
        if (Build.VERSION.SDK_INT >= 24) {
            ui.post(() -> log("التطبيق الآن داخل تقسيم: " + isInMultiWindowMode()));
        }
        log("لتجربة التقسيم: اضغط «Autokit بجانب التطبيق». إذا انقسمت الشاشة فهي تدعم التقسيم.");
    }

    // ---------- Actions ----------

    private void openAutokit(boolean adjacent) {
        if (autokit == null) { log("Autokit غير موجود"); return; }
        Intent i = new Intent(Intent.ACTION_MAIN).setComponent(autokit).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (adjacent && Build.VERSION.SDK_INT >= 24) {
            i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        }
        try {
            startActivity(i);
            log("فتحت Autokit" + (adjacent ? " بجانب التطبيق" : ""));
        } catch (Throwable e) { log("تعذّر فتح Autokit: " + e); }
    }

    private void openCamera2(String id) {
        if (!CAMERA_OPEN_ALLOWED) { log("فتح الكاميرا موقوف للسلامة"); return; }
        stopCameras();
        showTexture();
        showTexture(true);
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 1);
            log("اسمح بالكاميرا ثم اضغط الزر مرة ثانية");
            return;
        }
        SurfaceTexture st = texture.getSurfaceTexture();
        if (st == null) { ui.postDelayed(() -> { if (texture.getSurfaceTexture() != null) openCamera2(id); else log("مساحة العرض غير جاهزة، اضغط الزر مرة ثانية"); }, 700); return; }
        try {
            CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    openCam = d;
                    try {
                        st.setDefaultBufferSize(1280, 720);
                        final Surface s = new Surface(st);
                        final CaptureRequest.Builder rb = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        rb.addTarget(s);
                        d.createCaptureSession(Arrays.asList(s), new CameraCaptureSession.StateCallback() {
                            @Override public void onConfigured(CameraCaptureSession ss) {
                                try {
                                    ss.setRepeatingRequest(rb.build(), null, bg);
                                    log("✓ كاميرا " + id + " تعرض الآن — هل تظهر صورة؟ صوّرها");
                                } catch (Throwable e) { log("✗ كاميرا " + id + ": " + e); }
                            }
                            @Override public void onConfigureFailed(CameraCaptureSession ss) { log("✗ كاميرا " + id + ": فشل الإعداد"); }
                        }, bg);
                    } catch (Throwable e) { log("✗ كاميرا " + id + ": " + e); }
                }
                @Override public void onDisconnected(CameraDevice d) { d.close(); }
                @Override public void onError(CameraDevice d, int err) { log("✗ كاميرا " + id + " خطأ " + err); d.close(); }
            }, bg);
        } catch (Throwable e) { log("✗ كاميرا " + id + ": " + e); }
    }

    private void openLegacy(int idx) {
        if (!CAMERA_OPEN_ALLOWED) { log("فتح الكاميرا موقوف للسلامة"); return; }
        stopCameras();
        showTexture();
        showTexture(true);
        SurfaceTexture st = texture.getSurfaceTexture();
        if (st == null) { ui.postDelayed(() -> { if (texture.getSurfaceTexture() != null) openLegacy(idx); else log("مساحة العرض غير جاهزة، اضغط الزر مرة ثانية"); }, 700); return; }
        try {
            legacyCam = android.hardware.Camera.open(idx);
            legacyCam.setPreviewTexture(st);
            legacyCam.startPreview();
            log("✓ الكاميرا القديمة " + idx + " تعرض الآن — هل تظهر صورة؟");
        } catch (Throwable e) { log("✗ الكاميرا القديمة " + idx + ": " + e); }
    }

    private void showTexture(boolean on) {
        ui.post(() -> texture.setVisibility(on ? View.VISIBLE : View.GONE));
    }

    private void showTexture() {
        if (texture.getVisibility() != View.VISIBLE) texture.setVisibility(View.VISIBLE);
    }

    /** يقفل التطبيق بالكامل: يحرر الكاميرا ويوقف كل شيء وينهي العملية، فما يبقى شيء ماسك أجهزة السيارة. */
    private void quitFully() {
        stopCameras();
        try { if (reportServer != null) reportServer.close(); } catch (Throwable ignored) { }
        finishAndRemoveTask();
        ui.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 300);
    }

    // فتح الكاميرا مباشرة موقوف للسلامة: كاميرا 0 ما ترسل صورة، وبقاؤها مفتوحة عند R علّق شاشة السيارة.
    private static final boolean CAMERA_OPEN_ALLOWED = false;

    private void stopCameras() {
        try { if (openCam != null) openCam.close(); } catch (Throwable ignored) { }
        openCam = null;
        try { if (legacyCam != null) { legacyCam.stopPreview(); legacyCam.release(); } } catch (Throwable ignored) { }
        legacyCam = null;
    }

    private java.net.ServerSocket reportServer;

    /**
     * يعرض التقرير كصفحة على شبكة الهوتسبوت نفسها، فتفتحها من سفاري في الآيفون وتنسخها.
     * ما يطلع التقرير خارج السيارة والجوال، والصفحة تتقفل لما تقفل التطبيق.
     */
    private void serveReport() {
        try {
            String ip = localIp();
            if (ip == null) { log("✗ الشاشة مو متصلة بشبكة واي فاي (هوتسبوت الجوال)"); return; }
            if (reportServer == null || reportServer.isClosed()) {
                reportServer = new java.net.ServerSocket(8765);
                Thread t = new Thread(() -> {
                    while (reportServer != null && !reportServer.isClosed()) {
                        try (java.net.Socket so = reportServer.accept()) {
                            so.setSoTimeout(5000);
                            InputStream in = so.getInputStream();
                            byte[] skip = new byte[2048];
                            in.read(skip);
                            String text;
                            text = shownText();
                            String esc = text.replace("&", "&amp;").replace("<", "&lt;");
                            String html = "<!doctype html><html dir='rtl'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>تقرير قمر قنبر</title></head>"
                                    + "<body style='font-family:-apple-system;margin:12px'><button onclick=\"navigator.clipboard.writeText(document.getElementById('r').innerText).then(function(){this.textContent='✓ انتسخ'}.bind(this))\" style='width:100%;height:56px;font-size:18px'>انسخ التقرير كاملاً</button>"
                                    + "<pre id='r' style='white-space:pre-wrap;font-size:12px'>" + esc + "</pre></body></html>";
                            byte[] b = html.getBytes(StandardCharsets.UTF_8);
                            OutputStream o = so.getOutputStream();
                            o.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                            o.write(b);
                            o.flush();
                        } catch (Throwable ignored) { }
                    }
                }, "report-server");
                t.setDaemon(true);
                t.start();
            }
            final String url = "http://" + ip + ":8765";
            StringBuilder all = new StringBuilder();
            try {
                for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces()))
                    for (java.net.InetAddress ad : java.util.Collections.list(ni.getInetAddresses()))
                        if (ad instanceof java.net.Inet4Address && !ad.isLoopbackAddress()) all.append(ni.getName()).append(": ").append(ad.getHostAddress()).append("  ");
            } catch (Throwable ignored) { }
            log("عناوين شبكة السيارة: " + all);
            log("");
            log("✓ صفحة الجوال تعرض التقرير المعروض حالياً. افتح هذا الرابط في سفاري على الآيفون (وهو متصل بنفس الهوتسبوت): " + url);
            ui.post(() -> {
                TextView big = text(url, 34, "#E8B85C");
                big.setTextIsSelectable(true);
                new android.app.AlertDialog.Builder(this)
                        .setTitle("افتح هذا الرابط في سفاري على الآيفون")
                        .setView(big)
                        .setPositiveButton("تم", null)
                        .show();
            });
        } catch (Throwable e) {
            log("✗ ما قدرت أفتح صفحة التقرير: " + e.getMessage());
        }
    }

    private String localIp() {
        try {
            for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InetAddress a : java.util.Collections.list(ni.getInetAddresses())) {
                    if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress()) {
                        String h = a.getHostAddress();
                        if (h.startsWith("172.20.10.") || h.startsWith("192.168.") || h.startsWith("10.")) return h;
                    }
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private void shareReport() {
        String text;
        text = shownText();
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, "تقرير فحص قمر قنبر");
        try { startActivity(Intent.createChooser(i, "أرسل التقرير عبر")); } catch (Throwable e) { log("ما فيه تطبيق للمشاركة على الشاشة: " + e.getClass().getSimpleName()); }
    }

    private void copyReport() {
        ClipboardManager cb = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cb.setPrimaryClip(ClipData.newPlainText("gambar-report", shownText()));
        setUpd("نسخت تقرير: " + shown);
        Toast.makeText(this, "نسخت تقرير: " + shown, Toast.LENGTH_SHORT).show();
    }

    private void save() {
        try {
            File f = new File(getExternalFilesDir(null), "gambar-report.txt");
            try (FileOutputStream o = new FileOutputStream(f)) {
                o.write(shownText().getBytes(StandardCharsets.UTF_8));
            }
            log("");
            log("حُفظ التقرير في: " + f.getAbsolutePath());
        } catch (Throwable e) { log("تعذّر حفظ التقرير: " + e); }
    }

    // ---------- Update from GitHub ----------

    private int versionCode() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; } catch (Throwable e) { return 0; }
    }

    private String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Throwable e) { return "?"; }
    }

    private void setUpd(String s) {
        ui.post(() -> updStatus.setText(s));
    }

    private HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "gambar-gamar");
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        return c;
    }

    private void checkUpdate() {
        updating = true;
        try {
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                setUpd("اسمح لقمر قنبر بتثبيت التحديثات من الصفحة اللي ظهرت، ثم ارجع واضغط «تحديث» مرة ثانية");
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                updating = false;
                return;
            }
            setUpd("أبحث عن تحديث…");
            HttpURLConnection c = open(RELEASES);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            String body;
            try (InputStream in = c.getInputStream(); ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                body = new String(bo.toByteArray(), StandardCharsets.UTF_8);
            }
            JSONObject j = new JSONObject(body);
            String tag = j.getString("tag_name");
            int latest = Integer.parseInt(tag.replaceAll("\\D+", ""));
            int cur = versionCode();
            if (latest <= cur) {
                setUpd("✓ عندك آخر نسخة (رقم " + cur + ")");
                updating = false;
                return;
            }
            String apk = null;
            JSONArray assets = j.getJSONArray("assets");
            for (int k = 0; k < assets.length(); k++) {
                JSONObject a = assets.getJSONObject(k);
                if (a.getString("name").endsWith(".apk")) { apk = a.getString("browser_download_url"); break; }
            }
            if (apk == null) { setUpd("التحديث ما فيه ملف تطبيق"); updating = false; return; }
            setUpd("ينزّل النسخة رقم " + latest + "…");
            PackageInstaller pi = getPackageManager().getPackageInstaller();
            int sid = pi.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
            try (PackageInstaller.Session session = pi.openSession(sid)) {
                HttpURLConnection d = open(apk);
                int total = d.getContentLength();
                try (InputStream in = d.getInputStream(); OutputStream o = session.openWrite("update.apk", 0, total > 0 ? total : -1)) {
                    byte[] buf = new byte[65536];
                    int n;
                    long done = 0;
                    int lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        o.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int pct = (int) (done * 100 / total);
                            if (pct != lastPct && pct % 10 == 0) { lastPct = pct; setUpd("ينزّل النسخة رقم " + latest + "… " + pct + "%"); }
                        }
                    }
                    session.fsync(o);
                }
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? (1 << 25) : 0);
                Intent done = new Intent(ACTION_INSTALL).setPackage(getPackageName());
                PendingIntent pend = PendingIntent.getBroadcast(this, sid, done, flags);
                setUpd("يجهّز التثبيت…");
                session.commit(pend.getIntentSender());
            }
        } catch (Throwable e) {
            setUpd("✗ تعذّر التحديث: " + e.getMessage());
            updating = false;
        }
    }

    @Override
    protected void onDestroy() {
        try { if (reportServer != null) reportServer.close(); } catch (Throwable ignored) { }
        try { unregisterReceiver(installResult); } catch (Throwable ignored) { }
        stopCameras();
        super.onDestroy();
    }

    // ---------- Microphone ----------

    private void micInfo() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        log("الميكروفون مكتوم: " + (am.isMicrophoneMute() ? "نعم" : "لا") + " | وضع الصوت: " + am.getMode());
        if (Build.VERSION.SDK_INT >= 23) {
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                String addr = Build.VERSION.SDK_INT >= 28 ? d.getAddress() : "";
                log("• مدخل صوت: نوع " + d.getType() + " — " + d.getProductName() + (addr.isEmpty() ? "" : " (" + addr + ")"));
            }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                for (android.media.MicrophoneInfo m : am.getMicrophones()) {
                    log("• ميكروفون: " + m.getDescription() + " | مكانه " + m.getLocation() + " | الحساسية " + m.getSensitivity() + " dB | الاتجاه " + m.getDirectionality());
                }
            } catch (Throwable e) { log("معلومات الميكروفونات: " + e.getClass().getSimpleName()); }
        }
        log("تقوية الصوت التلقائية (AGC): " + (AutomaticGainControl.isAvailable() ? "متاحة" : "غير متاحة"));
        log("إزالة الضوضاء: " + (NoiseSuppressor.isAvailable() ? "متاحة" : "غير متاحة"));
        log("إلغاء الصدى: " + (AcousticEchoCanceler.isAvailable() ? "متاح" : "غير متاح"));
        log("اضغط «🎤 اختبر الميكروفون» وتكلّم بصوت عادي لمدة 12 ثانية، فيقيس قوة الصوت بكل طريقة تسجيل.");
    }

    private void micTest() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ui.post(() -> requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 2));
            log("اسمح بالميكروفون ثم اضغط الزر مرة ثانية");
            return;
        }
        section("اختبار الميكروفون — تكلّم الآن");
        int[] sources = {MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.CAMCORDER, 9 /* UNPROCESSED */};
        String[] names = {"عادي", "التعرّف على الكلام", "المكالمات", "الفيديو", "خام بدون معالجة"};
        for (int i = 0; i < sources.length; i++) {
            measure(sources[i], names[i], false);
        }
        measure(MediaRecorder.AudioSource.VOICE_RECOGNITION, "التعرّف على الكلام + تقوية تلقائية AGC", true);
        log("كلما كان الرقم أقرب للصفر كان الصوت أعلى. الفرق بين الطرق يبيّن وش نقدر نتحكم فيه من التطبيق.");
    }

    private void measure(int source, String name, boolean agc) {
        int rate = 16000;
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord r = null;
        AutomaticGainControl g = null;
        try {
            r = new AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, rate) * 2);
            if (r.getState() != AudioRecord.STATE_INITIALIZED) { log("✗ " + name + ": غير متاح"); return; }
            if (agc && AutomaticGainControl.isAvailable()) { g = AutomaticGainControl.create(r.getAudioSessionId()); if (g != null) g.setEnabled(true); }
            short[] buf = new short[rate / 10];
            r.startRecording();
            long end = System.currentTimeMillis() + 2000;
            double sum = 0; long n = 0; int peak = 0;
            while (System.currentTimeMillis() < end) {
                int k = r.read(buf, 0, buf.length);
                for (int j = 0; j < k; j++) { int v = Math.abs(buf[j]); if (v > peak) peak = v; sum += (double) buf[j] * buf[j]; n++; }
            }
            double rms = n > 0 ? Math.sqrt(sum / n) : 0;
            String db = rms > 0 ? String.format(Locale.US, "%.1f", 20 * Math.log10(rms / 32768.0)) : "صمت تام";
            String pk = peak > 0 ? String.format(Locale.US, "%.1f", 20 * Math.log10(peak / 32768.0)) : "—";
            log("• " + name + ": المتوسط " + db + " dB | الأعلى " + pk + " dB");
        } catch (Throwable e) {
            log("✗ " + name + ": " + e.getClass().getSimpleName());
        } finally {
            try { if (g != null) g.release(); } catch (Throwable ignored) { }
            try { if (r != null) { r.stop(); r.release(); } } catch (Throwable ignored) { }
        }
    }

    // ---------- Live car data (read only) ----------

    private static final String CAN_CB = "com.zhonghong.cancommon.ICanDataCallback";
    private Object canIface;
    private Binder canCallback;
    private final Map<Integer, Long> canLast = new HashMap<>();
    private final Map<Integer, Integer> canCount = new HashMap<>();
    private int canLines;

    /** يشترك في تحديثات بيانات السيارة ويعرض كل قيمة تتغيّر. اشتراك وقراءة فقط، بدون أي أمر للسيارة. */
    private void startCanLive() {
        if (canIface != null) { show(T_CAN); return; }
        begin(T_CAN);
        logTo(T_CAN, "حرّك أشياء في السيارة الآن: الإشارات، ناقل الحركة (P/R/N/D)، الأنوار، المكيف، افتح باب… وكل رقم يتغيّر يظهر هنا.");
        Intent i = new Intent("com.zhonghong.intent.action.can").setPackage("com.zhonghong.can");
        try {
            boolean ok = bindService(i, new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) { bg.post(() -> setupCan(b)); }
                @Override public void onServiceDisconnected(ComponentName n) { logTo(T_CAN, "انقطع الاتصال ببيانات السيارة"); canIface = null; }
            }, Context.BIND_AUTO_CREATE);
            if (!ok) logTo(T_CAN, "✗ رفضت خدمة بيانات السيارة الاتصال");
        } catch (Throwable e) { logTo(T_CAN, "✗ " + e); }
    }

    private void setupCan(IBinder b) {
        try {
            ClassLoader cl = createPackageContext("com.zhonghong.launcher", Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY).getClassLoader();
            canIface = cl.loadClass("com.zhonghong.cancommon.ICanInterface$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            canCallback = new Binder() {
                @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                    if (code == INTERFACE_TRANSACTION) { if (reply != null) reply.writeString(CAN_CB); return true; }
                    if (code >= FIRST_CALL_TRANSACTION && code <= LAST_CALL_TRANSACTION) {
                        try { data.enforceInterface(CAN_CB); onCan(data.readInt()); } catch (Throwable ignored) { }
                        if (reply != null) reply.writeNoException();
                        return true;
                    }
                    try { return super.onTransact(code, data, reply, flags); } catch (Throwable e) { return false; }
                }
            };
            Object cb = cl.loadClass(CAN_CB + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, canCallback);
            canIface.getClass().getMethod("registerCallback", cl.loadClass(CAN_CB)).invoke(canIface, cb);
            learnUntil = System.currentTimeMillis() + 25000;
            logTo(T_CAN, "✓ اشتركت. ⏳ لا تحرك شيئاً 25 ثانية: أتعلّم القيم اللي تتغير من نفسها…");
            ui.post(() -> { guidePanel.setVisibility(View.VISIBLE); guideText.setText("⏳ لا تحرك شيئاً 25 ثانية…"); guideNext.setVisibility(View.GONE); });
            bg.postDelayed(() -> {
                logTo(T_CAN, "✅ جاهز. تجاهلت " + noisy.size() + " قيمة متغيرة من نفسها.");
                ui.post(() -> guideNext.setVisibility(View.VISIBLE));
                guideStep(0);
            }, 25500);
        } catch (Throwable e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            logTo(T_CAN, "✗ ما قدرت أشترك في بيانات السيارة: " + c);
            canIface = null;
        }
    }

    private final Map<Integer, byte[]> msgLast = new HashMap<>();
    private final Map<String, Integer> byteChanges = new HashMap<>();
    private int markNo;
    private boolean canTypeLogged;
    private LinearLayout guidePanel;
    private TextView guideText;
    private Button guideNext;
    private int guideIdx = -1;
    private final Map<String, Integer> seenInStep = new HashMap<>();
    private final Map<Integer, StringBuilder> stepChanges = new java.util.LinkedHashMap<>();
    private static final String[] GUIDE = {
            "شغّل إشارة اليمين",
            "أطفِ إشارة اليمين",
            "شغّل إشارة اليسار",
            "أطفِ إشارة اليسار",
            "شغّل الإشارتين معاً (زر الخطر ⚠)",
            "أطفِ زر الخطر",
            "دُس الفرامل واتركها مضغوطة",
            "والفرامل مضغوطة: حط القير على N",
            "حط القير على D",
            "رجّع القير على P، وارفع رجلك عن الفرامل",
            "شغّل الأنوار الأمامية",
            "أطفِ الأنوار الأمامية",
            "افتح باب السائق",
            "سكّر باب السائق",
            "نزّل نافذة السائق شوي",
            "ارفع نافذة السائق",
            "فك حزام الأمان",
            "اربط حزام الأمان",
            "شغّل تهوية مقعد السائق",
            "أطفِ تهوية مقعد السائق",
            "افتح فتحة السقف شوي",
            "سكّر فتحة السقف",
            "ارفع حرارة المكيف درجة واحدة",
            "ارفع سرعة مروحة المكيف درجة",
    };

    private void guideStep(int i) {
        guideIdx = i;
        if (i >= GUIDE.length) {
            ui.post(() -> guidePanel.setVisibility(View.GONE));
            logTo(T_CAN, "");
            logTo(T_CAN, "========== الخلاصة: وش تغيّر في كل خطوة ==========");
            for (int k = 0; k < GUIDE.length; k++) {
                StringBuilder c = stepChanges.get(k);
                int reps = 0;
                for (Map.Entry<String, Integer> e : seenInStep.entrySet()) if (e.getKey().startsWith(k + "|") && e.getValue() > 2) reps++;
                logTo(T_CAN, "خطوة " + (k + 1) + " (" + GUIDE[k] + "): " + (c == null ? "ما تغيّر شيء" : c.toString().trim()) + (reps > 0 ? "   [فيه " + reps + " تغيير يتكرر = يرمش]" : ""));
            }
            logTo(T_CAN, "انتهى الاختبار. صوّر الخلاصة وأرسلها.");
            return;
        }
        stepChanges.remove(i);
        String t = "الخطوة " + (i + 1) + " من " + GUIDE.length + ":  " + GUIDE[i];
        ui.post(() -> {
            guidePanel.setVisibility(View.VISIBLE);
            guideText.setText(t + "\nسوّها، وانتظر 3 ثواني، ثم اضغط التالي");
            guideNext.setText(i == GUIDE.length - 1 ? "✓ سويتها، أنهِ" : "✓ سويتها، التالي");
        });
        logTo(T_CAN, "");
        logTo(T_CAN, "📍 " + t);
    }
    // أول 25 ثانية: يتعلّم البايتات اللي تتغير من نفسها (عدّادات) بدون ما يكتب شيئاً، وبعدها يعرض التغييرات الحقيقية فقط.
    private long learnUntil;
    private final java.util.Set<String> noisy = new java.util.HashSet<>();

    /** يضيف علامة مرقّمة في التقرير: اضغطها قبل كل حركة (إشارة، قير، باب) عشان نعرف أي تغيير يخص أي حركة. */
    private void mark() {
        markNo++;
        String t = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
        logTo(T_CAN, "");
        logTo(T_CAN, "📍📍 علامة " + markNo + "  (" + t + ")  ← اكتب لي وش سويت بعدها");
        Toast.makeText(this, "علامة " + markNo, Toast.LENGTH_SHORT).show();
    }

    // يعرض البايتات اللي تغيّرت فقط في كل رسالة. البايت اللي يتغيّر باستمرار (عدّاد) يتجاهله بعد 15 تغيير.
    private void onCan(int id) {
        bg.post(() -> {
            try {
                Object ed = canIface.getClass().getMethod("getElementDataInfo", int.class).invoke(canIface, id);
                if (ed == null) return;
                Field fd = null;
                for (Class<?> c = ed.getClass(); c != null && fd == null; c = c.getSuperclass())
                    try { fd = c.getDeclaredField("mSourceDatas"); } catch (NoSuchFieldException ignored) { }
                if (fd == null) { logTo(T_CAN, "مجموعة " + id + " → " + describe(ed)); return; }
                fd.setAccessible(true);
                Object m = fd.get(ed);
                // mSourceDatas طلع SparseArray (رقم الرسالة → بايتات)، ونقبل Map احتياطاً.
                List<Integer> keys = new ArrayList<>();
                List<Object> vals = new ArrayList<>();
                if (m instanceof android.util.SparseArray) {
                    android.util.SparseArray<?> sa = (android.util.SparseArray<?>) m;
                    for (int i = 0; i < sa.size(); i++) { keys.add(sa.keyAt(i)); vals.add(sa.valueAt(i)); }
                } else if (m instanceof Map) {
                    for (Map.Entry<?, ?> e : ((Map<?, ?>) m).entrySet()) { keys.add(((Number) e.getKey()).intValue()); vals.add(e.getValue()); }
                } else {
                    if (!canTypeLogged) { canTypeLogged = true; logTo(T_CAN, "نوع البيانات غير متوقع: " + (m == null ? "فاضي" : m.getClass().getName())); }
                    return;
                }
                for (int q = 0; q < keys.size(); q++) {
                    if (!(vals.get(q) instanceof byte[])) continue;
                    int msg = keys.get(q);
                    byte[] now = ((byte[]) vals.get(q)).clone();
                    byte[] old = msgLast.put(msg, now);
                    if (old == null) continue;
                    boolean learning = System.currentTimeMillis() < learnUntil;
                    StringBuilder ch = new StringBuilder();
                    for (int i = 0; i < now.length; i++) {
                        if (i < old.length && old[i] == now[i]) continue;
                        String k = msg + ":" + i;
                        if (learning) { noisy.add(k); continue; }
                        if (noisy.contains(k)) continue;
                        String pat = k + ":" + (i < old.length ? (old[i] & 0xff) : -1) + ">" + (now[i] & 0xff);
                        if (guideIdx >= 0 && guideIdx < GUIDE.length) {
                            // في الاختبار الموجّه ما نكتم شيئاً (الإشارة ترمش وتتكرر)، لكن نكتب كل تغيير مرة وحدة في الخطوة.
                            String sk = guideIdx + "|" + pat;
                            Integer c = seenInStep.get(sk);
                            seenInStep.put(sk, c == null ? 1 : c + 1);
                            if (c != null) continue;
                        } else {
                            Integer n = byteChanges.get(k);
                            n = n == null ? 1 : n + 1;
                            byteChanges.put(k, n);
                            if (n > 6) { noisy.add(k); continue; }
                        }
                        ch.append("  بايت").append(i).append(": ")
                          .append(i < old.length ? String.format("%02X", old[i] & 0xff) : "--")
                          .append("→").append(String.format("%02X", now[i] & 0xff));
                    }
                    if (ch.length() > 0) {
                        if (++canLines < 1500) logTo(T_CAN, "◉ رسالة " + msg + ch);
                        if (guideIdx >= 0 && guideIdx < GUIDE.length) {
                            StringBuilder sc = stepChanges.get(guideIdx);
                            if (sc == null) { sc = new StringBuilder(); stepChanges.put(guideIdx, sc); }
                            if (sc.length() < 300) sc.append(" | ").append(msg).append(ch);
                        }
                    }
                }
            } catch (Throwable e) { logTo(T_CAN, "(ما قدرت أقرأ المجموعة " + id + ": " + e.getClass().getSimpleName() + ")"); }
        });
    }

    private static String hex(byte[] b, byte[] unused) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02X ", x & 0xff));
        return sb.toString().trim();
    }

    private void canSummary() {
        if (canIface == null) return;
        StringBuilder sb = new StringBuilder("ملخص: ");
        synchronized (canLast) {
            sb.append(msgLast.size()).append(" رسالة. ");
            int k = 0;
            for (Map.Entry<Integer, Integer> e : canCount.entrySet()) {
                if (k++ > 40) { sb.append("…"); break; }
                sb.append(e.getKey()).append("×").append(e.getValue()).append("  ");
            }
        }
        logTo(T_CAN, sb.toString());
        bg.postDelayed(this::canSummary, 30000);
    }

    private static String describe(Object o) {
        if (o == null) return "فاضي";
        StringBuilder sb = new StringBuilder();
        Class<?> c = o.getClass();
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(o);
                    String vs;
                    if (v != null && v.getClass().isArray()) {
                        int len = java.lang.reflect.Array.getLength(v);
                        StringBuilder a = new StringBuilder("[");
                        for (int i = 0; i < Math.min(len, 24); i++) { if (i > 0) a.append(','); a.append(java.lang.reflect.Array.get(v, i)); }
                        vs = a.append(len > 24 ? ",…]" : "]").toString();
                    } else vs = String.valueOf(v);
                    sb.append(f.getName()).append('=').append(vs).append("  ");
                } catch (Throwable ignored) { }
            }
            c = c.getSuperclass();
        }
        String r = sb.toString().trim();
        return r.length() > 400 ? r.substring(0, 400) + "…" : r;
    }

    // ---------- Camera brightness ----------

    /** يقرأ عشر صور من الكاميرا ويحسب متوسط إضاءتها: 0 = أسود تماماً (لا إشارة). */
    private void cameraBrightness(String id) {
        stopCameras();
        if (!CAMERA_OPEN_ALLOWED) {
            log("فحص الكاميرا موقوف للسلامة. النتيجة السابقة: كاميرا 0 ما ترسل صورة، والخطوة الجاية كاميرا 360 عن طريق خدمة السيارة.");
            return;
        }
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            log("اسمح بالكاميرا أولاً"); return;
        }
        try {
            CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
            Size best = new Size(640, 480);
            try {
                Size[] sizes = cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP).getOutputSizes(ImageFormat.YUV_420_888);
                if (sizes != null && sizes.length > 0) {
                    best = sizes[0];
                    for (Size z : sizes) if (z.getWidth() * z.getHeight() < best.getWidth() * best.getHeight()) best = z;
                }
            } catch (Throwable ignored) { }
            final ImageReader ir = ImageReader.newInstance(best.getWidth(), best.getHeight(), ImageFormat.YUV_420_888, 3);
            final int[] frames = {0};
            final long[] sum = {0};
            ir.setOnImageAvailableListener(r -> {
                Image img = r.acquireLatestImage();
                if (img == null) return;
                try {
                    ByteBuffer y = img.getPlanes()[0].getBuffer();
                    long s2 = 0; int n = 0;
                    for (int i = 0; i < y.remaining(); i += 97) { s2 += (y.get(i) & 0xff); n++; }
                    if (n > 0) sum[0] += s2 / n;
                    frames[0]++;
                } finally { img.close(); }
                if (frames[0] == 10) {
                    long avg = sum[0] / 10;
                    log("☀ إضاءة الكاميرا " + id + ": " + avg + " من 255 " + (avg < 8 ? "(سوداء تماماً: الكاميرا ما ترسل صورة)" : avg < 40 ? "(مظلمة لكن فيها صورة)" : "(فيها صورة واضحة)"));
                    stopCameras();
                }
            }, bg);
            log("يقيس إضاءة الكاميرا " + id + " بدقة " + best.getWidth() + "×" + best.getHeight() + "…");
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    openCam = d;
                    try {
                        final CaptureRequest.Builder rb = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        rb.addTarget(ir.getSurface());
                        d.createCaptureSession(Arrays.asList(ir.getSurface()), new CameraCaptureSession.StateCallback() {
                            @Override public void onConfigured(CameraCaptureSession ss) {
                                try { ss.setRepeatingRequest(rb.build(), null, bg); } catch (Throwable e) { log("✗ " + e); }
                            }
                            @Override public void onConfigureFailed(CameraCaptureSession ss) { log("✗ فشل إعداد الكاميرا " + id); }
                        }, bg);
                    } catch (Throwable e) { log("✗ " + e); }
                }
                @Override public void onDisconnected(CameraDevice d) { d.close(); }
                @Override public void onError(CameraDevice d, int err) { log("✗ كاميرا " + id + " خطأ " + err); d.close(); }
            }, bg);
            bg.postDelayed(() -> { if (frames[0] == 0) { log("☀ الكاميرا " + id + ": ما وصلت ولا صورة خلال 6 ثواني (ما فيه إشارة)"); stopCameras(); } }, 6000);
        } catch (Throwable e) { log("✗ " + e); }
    }

    // ---------- 360 camera, safe: never opens a camera ----------

    /**
     * يبحث عن تطبيق وخدمة كاميرا 360 الرسميين بدون ما يفتح أي كاميرا:
     * يعرض شاشاتها وخدماتها، ويتصل بالخدمة فقط لو كانت شغّالة أصلاً، ويقرأ دوال القراءة (get/is) بمهلة 3 ثواني.
     * أزرار الفتح تفتح تطبيق السيارة نفسه، وهو اللي يتعامل مع الكاميرا.
     */
    private void avmSafe() {
        log("هذا الفحص ما يفتح أي كاميرا بنفسه. جرّبه والقير على P.");
        java.util.regex.Pattern pat = java.util.regex.Pattern.compile("(?i)(avm|360|svm|panoram|rvc|reverse|backcar|rearview|carcamera)");
        PackageManager pm = getPackageManager();
        final List<String[]> opens = new ArrayList<>();
        List<String> avmPkgs = new ArrayList<>();
        section("تطبيقات وخدمات كاميرا 360");
        for (PackageInfo pi : pm.getInstalledPackages(PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES)) {
            boolean pkgHit = pat.matcher(pi.packageName).find();
            List<String> acts = new ArrayList<>(), svcs = new ArrayList<>();
            if (pi.activities != null) for (android.content.pm.ActivityInfo a : pi.activities)
                if ((pkgHit || pat.matcher(a.name).find()) && a.exported) acts.add(a.name);
            if (pi.services != null) for (android.content.pm.ServiceInfo sv : pi.services)
                if (pkgHit || pat.matcher(sv.name).find()) svcs.add(sv.name + (sv.exported ? "" : " (مقفلة)"));
            if (!pkgHit && acts.isEmpty() && svcs.isEmpty()) continue;
            avmPkgs.add(pi.packageName);
            log("📦 " + pi.packageName);
            for (String a : acts) { log("    شاشة: " + a); if (opens.size() < 8) opens.add(new String[]{pi.packageName, a}); }
            for (String sv : svcs) log("    خدمة: " + sv);
            Intent li = pm.getLaunchIntentForPackage(pi.packageName);
            if (li != null) log("    له أيقونة تشغيل");
        }
        if (avmPkgs.isEmpty()) log("ما لقيت تطبيق كاميرا 360 باسم واضح.");

        section("دوال خدمة 360");
        Class<?> stub = null;
        ClassLoader foundIn = null;
        List<String> places = new ArrayList<>(avmPkgs);
        places.add("com.autochips.avmplayer");
        for (String pkg : places) {
            try {
                ClassLoader cl = createPackageContext(pkg, Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY).getClassLoader();
                stub = cl.loadClass("com.autochips.avmplayer.IAvmService$Stub");
                foundIn = cl;
                log("✓ واجهة IAvmService موجودة في " + pkg);
                break;
            } catch (Throwable ignored) { }
        }
        if (stub == null) { log("✗ ما لقيت واجهة IAvmService"); }
        else {
            try {
                Class<?> iface = foundIn.loadClass("com.autochips.avmplayer.IAvmService");
                for (Method m : iface.getDeclaredMethods()) {
                    StringBuilder sb = new StringBuilder("    ").append(m.getName()).append('(');
                    Class<?>[] ps = m.getParameterTypes();
                    for (int i = 0; i < ps.length; i++) { if (i > 0) sb.append(", "); sb.append(ps[i].getSimpleName()); }
                    log(sb.append(") → ").append(m.getReturnType().getSimpleName()).toString());
                }
            } catch (Throwable e) { log("✗ " + e); }
        }

        // الاتصال بالخدمة فقط لو شغّالة (بدون تشغيلها)، وقراءة الدوال الآمنة.
        final Class<?> stubF = stub;
        for (String pkg : avmPkgs) {
            try {
                PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SERVICES);
                if (pi.services == null) continue;
                for (android.content.pm.ServiceInfo sv : pi.services) {
                    if (!sv.exported || !pat.matcher(sv.name).find()) continue;
                    Intent i = new Intent().setComponent(new ComponentName(pkg, sv.name));
                    final String label = sv.name;
                    boolean ok = bindService(i, new ServiceConnection() {
                        @Override public void onServiceConnected(ComponentName n, IBinder b) { bg.post(() -> avmRead(label, b, stubF)); }
                        @Override public void onServiceDisconnected(ComponentName n) { }
                    }, 0);
                    log((ok ? "… أحاول الاتصال (لو شغّالة): " : "✗ رفضت: ") + label);
                }
            } catch (Throwable e) { log("✗ " + e); }
        }

        ui.post(() -> {
            camButtons.removeAllViews();
            for (String[] o : opens) {
                String shortName = o[1].substring(o[1].lastIndexOf('.') + 1);
                camButtons.addView(button("افتح شاشة السيارة: " + shortName, v -> {
                    log("فتحت شاشة السيارة الرسمية: " + o[1] + ". للرجوع اضغط زر الرجوع أو البيت.");
                    try { startActivity(new Intent().setComponent(new ComponentName(o[0], o[1])).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                    catch (Throwable e) { log("✗ ما انفتحت: " + e.getClass().getSimpleName()); }
                }));
            }
        });
        if (!opens.isEmpty()) log("ظهرت أزرار تحت الصف الثاني لفتح شاشات 360 الرسمية. جرّبها وأنت على P، وصوّر وش يظهر.");
    }

    private void avmRead(String label, IBinder b, Class<?> stub) {
        try { log("✓ متصل بـ " + label + " — الواجهة: " + b.getInterfaceDescriptor()); } catch (Throwable e) { log("✓ متصل بـ " + label); }
        if (stub == null) return;
        try {
            Object svc = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
            for (Method m : svc.getClass().getInterfaces()[0].getDeclaredMethods()) {
                String n = m.getName();
                if (m.getParameterTypes().length != 0) continue;
                if (!(n.startsWith("get") || n.startsWith("is") || n.startsWith("query"))) continue;
                final Object[] res = {null};
                final Throwable[] err = {null};
                Thread t = new Thread(() -> { try { res[0] = m.invoke(svc); } catch (Throwable e) { err[0] = e.getCause() != null ? e.getCause() : e; } });
                t.setDaemon(true);
                t.start();
                t.join(3000);
                if (t.isAlive()) log("    " + n + "() ← ما رد خلال 3 ثواني (تركته)");
                else if (err[0] != null) log("    " + n + "() ← خطأ: " + err[0].getClass().getSimpleName());
                else log("    " + n + "() = " + describeValue(res[0]));
            }
        } catch (Throwable e) { log("✗ " + e); }
    }

    private static String describeValue(Object v) {
        if (v == null) return "فاضي";
        if (v instanceof Number || v instanceof Boolean || v instanceof String) return String.valueOf(v);
        return describe(v);
    }

    // ---------- CarPlay inside a window (test) ----------

    private android.hardware.display.VirtualDisplay vd;

    /**
     * طريقتان لعرض CarPlay داخل نافذة:
     * 1) شاشة افتراضية: نفتح Autokit على شاشة نرسمها نحن داخل المربع.
     * 2) الدنقل مباشرة عن طريق USB: نتأكد أنه موجود ونعرف رقمه.
     */
    private void carplayWindowInfo() {
        section("الطريقة 1: شاشة افتراضية");
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo("cn.manstep.phonemirrorBox", PackageManager.GET_ACTIVITIES);
            if (pi.activities != null) for (android.content.pm.ActivityInfo a : pi.activities) {
                boolean embedded = (a.flags & 0x80000000) != 0;
                log("شاشة Autokit: " + a.name.substring(a.name.lastIndexOf('.') + 1) + (a.exported ? "" : " (مقفلة)") + (embedded ? "  ✓ تسمح بالتضمين" : ""));
            }
        } catch (Throwable e) { log("✗ Autokit: " + e.getClass().getSimpleName()); }
        log("اضغط أحد الأزرار تحت الصف الثاني، وشوف هل يظهر CarPlay داخل المربع على اليسار. القير على P.");
        ui.post(() -> {
            camButtons.removeAllViews();
            camButtons.addView(button("جرّب: شاشة خاصة", v -> bg.post(() -> carplayOnVd(0))));
            camButtons.addView(button("جرّب: شاشة عامة", v -> bg.post(() -> carplayOnVd(1 | 8))));
            camButtons.addView(button("⏹ أوقف الشاشة الافتراضية", v -> bg.post(this::stopVd)));
        });

        section("الطريقة 2: الدنقل عن طريق USB");
        try {
            android.hardware.usb.UsbManager um = (android.hardware.usb.UsbManager) getSystemService(USB_SERVICE);
            java.util.HashMap<String, android.hardware.usb.UsbDevice> devs = um.getDeviceList();
            if (devs.isEmpty()) log("ما فيه أجهزة USB ظاهرة لأندرويد.");
            for (android.hardware.usb.UsbDevice d : devs.values()) {
                String vid = String.format("%04X", d.getVendorId()), pid = String.format("%04X", d.getProductId());
                boolean carlink = d.getVendorId() == 0x1314;
                log((carlink ? "✓ دنقل Carlinkit: " : "• ") + "VID " + vid + " PID " + pid + "  " + d.getManufacturerName() + " / " + d.getProductName()
                        + "  واجهات=" + d.getInterfaceCount() + (um.hasPermission(d) ? "  (عندنا إذن)" : ""));
            }
        } catch (Throwable e) { log("✗ USB: " + e); }
    }

    private void carplayOnVd(int flags) {
        stopVd();
        try {
            final android.graphics.SurfaceTexture[] st = {null};
            final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
            ui.post(() -> {
                texture.setVisibility(View.VISIBLE);
                ViewGroup.LayoutParams lp = texture.getLayoutParams();
                lp.width = 960; lp.height = 540;
                texture.setLayoutParams(lp);
                texture.postDelayed(() -> { st[0] = texture.getSurfaceTexture(); l.countDown(); }, 600);
            });
            l.await(3, java.util.concurrent.TimeUnit.SECONDS);
            if (st[0] == null) { log("✗ مساحة العرض ما جهزت، اضغط مرة ثانية"); return; }
            st[0].setDefaultBufferSize(1280, 720);
            android.view.Surface surf = new android.view.Surface(st[0]);
            android.hardware.display.DisplayManager dm = (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            vd = dm.createVirtualDisplay("gambar-carplay", 1280, 720, 160, surf, flags);
            int id = vd.getDisplay().getDisplayId();
            log("✓ أنشأت شاشة افتراضية رقم " + id + " (نوع " + (flags == 0 ? "خاصة" : "عامة") + ")");
            try {
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
                am.killBackgroundProcesses("cn.manstep.phonemirrorBox");
            } catch (Throwable ignored) { }
            Intent i = getPackageManager().getLaunchIntentForPackage("cn.manstep.phonemirrorBox");
            if (i == null) { log("✗ Autokit غير مثبت"); return; }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
            o.setLaunchDisplayId(id);
            final Intent fi = i;
            ui.post(() -> {
                try {
                    startActivity(fi, o.toBundle());
                    log("✓ طلبت فتح Autokit داخل المربع. لو ظهر CarPlay في المربع على اليسار فالطريقة نجحت.");
                } catch (SecurityException e) {
                    log("✗ النظام رفض فتحه في الشاشة الافتراضية: " + e.getMessage());
                } catch (Throwable e) {
                    log("✗ " + e);
                }
            });
        } catch (Throwable e) { log("✗ " + e); }
    }

    private void stopVd() {
        try { if (vd != null) { vd.release(); log("أوقفت الشاشة الافتراضية"); } } catch (Throwable ignored) { }
        vd = null;
    }

    // ---------- Steering-wheel keys ----------

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            logTo(T_KEYS, "زر: " + KeyEvent.keyCodeToString(e.getKeyCode()) + " (" + e.getKeyCode() + ") مصدر=" + e.getSource() + " جهاز=" + e.getDeviceId());
        } else if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 1) {
            logTo(T_KEYS, "    ضغط مطوّل: " + KeyEvent.keyCodeToString(e.getKeyCode()));
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        logLaunch(i);
    }

    private void logLaunch(Intent i) {
        if (i == null || i.getAction() == null || Intent.ACTION_MAIN.equals(i.getAction())) return;
        logTo(T_KEYS, "✓ وصل طلب صوتي من النظام: " + i.getAction() + " — يعني زر الصوت يقدر يفتح قمر قنبر");
    }

    // ---------- Floating button ----------

    private String floatLabel() {
        boolean on = FloatingButtonService.isEnabled(this) && FloatingButtonService.canShow(this);
        return on ? "◉ الزر العائم فوق واجهة السيارة: شغّال" : "○ الزر العائم فوق واجهة السيارة: طافي";
    }

    private void toggleFloat() {
        boolean on = FloatingButtonService.isEnabled(this) && FloatingButtonService.canShow(this);
        if (on) {
            FloatingButtonService.setEnabled(this, false);
            stopService(new Intent(this, FloatingButtonService.class));
        } else {
            FloatingButtonService.setEnabled(this, true);
            if (!FloatingButtonService.canShow(this)) {
                setUpd("اسمح لقمر قنبر بالظهور فوق التطبيقات الأخرى، ثم ارجع");
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Throwable e) { setUpd("ما لقيت صفحة الإذن في هذه الشاشة: " + e.getClass().getSimpleName()); }
            }
        }
        floatBtn.setText(floatLabel());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (floatBtn != null) floatBtn.setText(floatLabel());
        FloatingButtonService.send(this, FloatingButtonService.ACTION_HIDE);
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopCameras();
        stopCameras();
        FloatingButtonService.send(this, FloatingButtonService.ACTION_SHOW);
    }
}
