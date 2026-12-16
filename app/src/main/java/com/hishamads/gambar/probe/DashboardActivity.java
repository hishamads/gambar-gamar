package com.hishamads.gambar.probe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import android.widget.Toast;
import android.os.Build;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** الواجهة الرئيسية لقمر قنبر: شريط جانبي جهة السائق، ومساحة CarPlay، وثلاث بطاقات. */
public class DashboardActivity extends Activity implements CarData.Listener {

    static final String AUTOKIT = "cn.manstep.phonemirrorBox";
    static final String CAR_NAV = "com.kartatech.kartaauto.roctec.gac60ui";

    private SharedPreferences prefs;
    private Handler ui, bg;
    private CarData car;
    private boolean resumed;
    private String lastGear = "";

    private TextView clock, date, gearBadge, sigLeft, sigRight, carplayStatus;
    private LinearLayout chips, alertBox;
    private TextView alertText;
    private TextView gearRaw;
    private android.view.TextureView cpView;
    private LinearLayout cpOverlay;
    private TextView paneClose;
    private android.webkit.WebView ytView, gmView;
    private String paneMode = "";
    private CarlinkDongle dongle;
    private FrameLayout heroFrame;
    private android.webkit.WebView dkView;
    private static final String DK_HOST = "desertking.local";
    private static final String DK_WEB = "https://hishamads.github.io/desert-king/";

    // ---------- theme & language ----------

    private boolean dark, night, dayBoost;

    /** نهاراً في الوضع التلقائي نرفع سطوع الشاشة وقمر قنبر قدّامك، وبالليل نرجعه لإعداد السيارة. */
    private void applyBrightness() {
        try {
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = dayBoost ? 1f : android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) { }
    }
    private int cBg, cCard, cCard2, cText, cSub, cAccent, cRed, cGreen, cBlue;

    private boolean en() { return "en".equals(prefs.getString("lang", "ar")); }
    private String t(String ar, String en) { return en() ? en : ar; }

    private void pickTheme() {
        String mode = prefs.getString("theme", "auto");
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        night = h >= 18 || h < 6;
        // الواجهة ليلية دائماً (إلا لو اختار «نهاري»). في «تلقائي» تصير أوضح نهاراً: نصوص وبطاقات أفتح وسطوع الشاشة أعلى.
        dark = !"light".equals(mode);
        dayBoost = "auto".equals(mode) && !night;
        // ألوان واجهة السيارة: سماء كحلية، برتقالي متوهج، وأزرق سماوي.
        if (dark && dayBoost) {
            cBg = 0xFF0B1020; cCard = 0xCC161C2C; cCard2 = 0xE0222A3D; cText = 0xFFFFFFFF; cSub = 0xFFD2D8E4; cAccent = 0xFFFFA83A;
        } else if (dark) {
            cBg = 0xFF070A14; cCard = 0xB30E121C; cCard2 = 0xCC181D2A; cText = 0xFFFFFFFF; cSub = 0xFFA9B0BE; cAccent = 0xFFF39A2E;
        } else {
            cBg = 0xFFEDEFF4; cCard = 0xF2FFFFFF; cCard2 = 0xFFF1F3F8; cText = 0xFF141821; cSub = 0xFF5D6573; cAccent = 0xFFE0861C;
        }
        cBlue = dark ? 0xFF5AA8FF : 0xFF2F7DE0;
        cRed = 0xFFE5534B; cGreen = 0xFF3FB97A;
    }

    // ---------- lifecycle ----------

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("gambar", MODE_PRIVATE);
        ui = new Handler(Looper.getMainLooper());
        HandlerThread t = new HandlerThread("car");
        t.start();
        bg = new Handler(t.getLooper());
        car = new CarData(this, bg, this);
        car.start();
        build();
        tick();
        mediaTick();
        // يتحدّث شريط الصوت لو تغيّر من أزرار الدركسون أو من مكان ثاني.
        try {
            registerReceiver(volRx, new android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION"));
        } catch (Throwable ignored) { }
        // توصيل فلاش: نبحث عن أغانيه تلقائياً.
        try {
            android.content.IntentFilter mf = new android.content.IntentFilter(Intent.ACTION_MEDIA_MOUNTED);
            mf.addAction(Intent.ACTION_MEDIA_EJECT);
            mf.addDataScheme("file");
            registerReceiver(usbRx, mf);
        } catch (Throwable ignored) { }
        try { registerReceiver(dkhRx, new android.content.IntentFilter("com.hishamads.gambar.probe.DK_STATE")); } catch (Throwable ignored) { }
        handleAuto(getIntent());
    }

    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] g) {
        super.onRequestPermissionsResult(rc, p, g);
        if (rc == 7 && g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) usb().scan();
        if (rc == 8 && g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) refreshWeather(true);
    }

    private final android.content.BroadcastReceiver usbRx = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_MEDIA_EJECT.equals(i.getAction()) && usbP != null) usbP.stop();
            ui.postDelayed(() -> { if ("usb".equals(src()) || usbP != null) usb().scan(); }, 1500);
        }
    };

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleAuto(i);
    }

    /** تشغيل تلقائي: مع تشغيل السيارة أو توصيل الدنقل يفتح CarPlay داخل النافذة. */
    private void handleAuto(Intent i) {
        if (i == null || !i.getBooleanExtra("autoCarplay", false)) return;
        i.removeExtra("autoCarplay");
        if (!prefs.getBoolean("autoCarplay", true)) return;
        ui.postDelayed(() -> { if (!"carplay".equals(paneMode)) showCarPlayPane(); }, 800);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        // رجعنا لقمر قنبر والهجين مو فوق البطاقة (رجوع أو هوم من داخله): البطاقة ترجع لوضعها العادي.
        if ("dkh".equals(paneMode)) ui.post(() -> { if (resumed && "dkh".equals(paneMode)) { paneMode = ""; showIdle(); } });
        FloatingButtonService.send(this, FloatingButtonService.ACTION_HIDE);
        updateCallStatus();
        boolean wasDark = dark, wasBoost = dayBoost, wasNight = night;
        pickTheme();
        if (wasDark != dark || wasBoost != dayBoost) build();
        applyBrightness();
        // CarPlay يتبع الوقت: ليلي بالليل ونهاري بالنهار، بدون إعادة اتصال.
        if (wasNight != night && dongle != null) dongle.setNight(cpNight());
    }

    /** زر الرجوع: يرجع صفحة داخل قوقل ماب أو يوتيوب بدل ما يقفل التطبيق. */
    @Override public void onBackPressed() {
        android.webkit.WebView w = "gm".equals(paneMode) ? gmView : "yt".equals(paneMode) ? ytView : null;
        if (w != null && w.canGoBack()) { w.goBack(); return; }
        if (!paneMode.isEmpty()) { closePane(); return; }
        super.onBackPressed();
    }

    @Override protected void onStop() {
        super.onStop();
        // فتحنا برنامج في النافذة لكن النظام فتحه بملء الشاشة (قمر قنبر اختفى بالكامل)
        if (winPkg != null && System.currentTimeMillis() - winLaunchAt < 3000) {
            prefs.edit().putInt("freeformFail", prefs.getInt("freeformFail", 0) + 1).apply();
            winPkg = null;
        }
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        if (FloatingButtonService.isEnabled(this) && FloatingButtonService.canShow(this))
            FloatingButtonService.send(this, FloatingButtonService.ACTION_SHOW);
    }

    private final android.content.BroadcastReceiver volRx = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { showVolume(); }
    };

    private TextView topBrand, topFull;
    private LauncherArt art;
    private int carFrameNow = -1;

    private void mediaTick() {
        if (fullBtn != null) fullBtn.setVisibility(fullscreen ? View.VISIBLE : View.GONE);
        if (topFull != null && paneClose != null) topFull.setVisibility(paneClose.getVisibility() == View.VISIBLE && !fullscreen ? View.VISIBLE : View.GONE);
        if (topBrand != null && paneClose != null) topBrand.setVisibility(paneClose.getVisibility() == View.VISIBLE ? View.VISIBLE : View.INVISIBLE);
        showMedia();
        refreshWeather(false);
        checkUpdate();
        ui.postDelayed(this::mediaTick, 1000);
    }

    private void tick() {
        if (clock != null) {
            Locale loc = en() ? Locale.ENGLISH : new Locale("ar");
            clock.setText(new SimpleDateFormat("h:mm", Locale.ENGLISH).format(new Date()));
            date.setText(new SimpleDateFormat("EEEE d MMMM", loc).format(new Date()));
        }
        boolean wasDark = dark, wasBoost = dayBoost, wasNight = night;
        pickTheme();
        if (wasDark != dark || wasBoost != dayBoost) build();
        if (wasBoost != dayBoost) applyBrightness();
        if (wasNight != night && dongle != null) dongle.setNight(cpNight());
        ui.postDelayed(this::tick, 20000);
    }

    // ---------- car data ----------

    @Override public void onCarChanged(CarData d) {
        ui.post(() -> {
            render(d);
            // لا نتنحّى على R: كاميرا السيارة تظهر فوق كل التطبيقات بنفسها، والتنحّي كان يطلّع التطبيق ويسوّد الشاشة.
            lastGear = d.gear;
        });
    }

    private final TextView[] tireP = new TextView[4], tireT = new TextView[4];
    private final LinearLayout[] tirePod = new LinearLayout[4];

    /** شعار «قمر قنبر» الكبير: هلال متوهج، كتابة بتدرّج ذهبي برتقالي مع توهّج، وخط زخرفي تحته. */
    private View brand() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER);
        line.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        TextView moon = text("☾", 54, 0xFFFFD27A, true);
        moon.setShadowLayer(dp(14), 0, 0, 0xCCF39A2E);
        moon.setPadding(dp(8), 0, dp(14), 0);
        TextView word = new TextView(this) {
            @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
                super.onSizeChanged(w, h, ow, oh);
                getPaint().setShader(new android.graphics.LinearGradient(0, 0, w, h,
                        new int[]{0xFFFFE3A3, 0xFFF7B548, 0xFFF39A2E, 0xFFE0701C}, null, android.graphics.Shader.TileMode.CLAMP));
            }
        };
        word.setText(t("قمر قنبر", "Gamar Ganbar"));
        word.setTextSize(64);
        word.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        word.setTextColor(cAccent);
        word.setShadowLayer(dp(18), 0, 0, 0x99F39A2E);
        word.setPadding(dp(16), 0, dp(16), 0);
        line.addView(moon);
        line.addView(word);
        box.addView(line);
        // خط زخرفي: يتلاشى من الطرفين مع نقطة متوهجة في النص.
        LinearLayout deco = new LinearLayout(this);
        deco.setGravity(Gravity.CENTER);
        View l1 = new View(this), l2 = new View(this);
        l1.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0x00F39A2E, 0xFFF39A2E}));
        l2.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFFF39A2E, 0x00F39A2E}));
        TextView dot = text("✦", 14, 0xFFFFD27A, true);
        dot.setShadowLayer(dp(8), 0, 0, 0xFFF39A2E);
        dot.setPadding(dp(10), 0, dp(10), 0);
        deco.addView(l1, new LinearLayout.LayoutParams(dp(170), dp(2)));
        deco.addView(dot);
        deco.addView(l2, new LinearLayout.LayoutParams(dp(170), dp(2)));
        deco.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        box.addView(deco);
        return box;
    }

    private void renderTires(CarData d) {
        if (tirePod[0] == null) return;
        // بطاقات الإطارات تظهر فقط إذا انربطت بقراءة حقيقية من السيارة.
        boolean linked = !prefs.getString("tireMapP", "").isEmpty() || !prefs.getString("tireMapT", "").isEmpty();
        for (LinearLayout pod : tirePod) pod.setVisibility(linked ? View.VISIBLE : View.GONE);
        if (!linked) return;
        double sum = 0; int n = 0;
        for (double v : d.tireP) if (!Double.isNaN(v)) { sum += v; n++; }
        double avg = n > 0 ? sum / n : 0;
        for (int i = 0; i < 4; i++) {
            double p = d.tireP[i], tc = d.tireT[i];
            boolean known = !Double.isNaN(p);
            tireP[i].setText(known ? Math.round(p) + " psi" : "–");
            tireT[i].setText(Double.isNaN(tc) ? "" : Math.round(tc) + "°م");
            // تنبيه: ضغط منخفض أو عالي، أو يختلف عن البقية بأكثر من 3، أو حرارة عالية.
            boolean warn = known && (p < 26 || p > 44 || (n > 1 && Math.abs(p - avg) > 3)) || (!Double.isNaN(tc) && tc > 75);
            tireP[i].setTextColor(warn ? cRed : cText);
            tirePod[i].setBackground(outlined(cCard, warn ? cRed : known ? cBlue : (cSub & 0x55FFFFFF), 18));
        }
    }

    private void render(CarData d) {
        renderTires(d);
        if (gearBadge == null) return;
        gearBadge.setText(d.gear.isEmpty() ? "–" : d.gear);
        if (gearRaw != null) gearRaw.setText(d.gearRaw);
        sigLeft.setTextColor(d.left || d.hazard ? cGreen : cSub & 0x55FFFFFF);
        sigRight.setTextColor(d.right || d.hazard ? cGreen : cSub & 0x55FFFFFF);
        chips.removeAllViews();
        if (!d.connected) {
            chips.addView(chip(t("بيانات السيارة غير متصلة", "Car data offline"), false));
        } else {
            chips.addView(chip(d.windowOpen() ? t("النافذة مفتوحة", "Window open") : t("النوافذ مسكّرة", "Windows closed"), d.windowOpen()));
            chips.addView(chip(d.sunroofOpen() ? t("فتحة السقف مفتوحة", "Sunroof open") : t("فتحة السقف مسكّرة", "Sunroof closed"), d.sunroofOpen()));
            chips.addView(chip(d.ventOn ? t("تهوية المقعد شغّالة", "Seat vent on") : t("تهوية المقعد مطفية", "Seat vent off"), false));
            if (d.brake) chips.addView(chip(t("الفرامل مضغوطة", "Brake pressed"), false));
        }
        List<String> warn = new ArrayList<>();
        if (d.windowOpen()) warn.add(t("النافذة", "window"));
        if (d.sunroofOpen()) warn.add(t("فتحة السقف", "sunroof"));
        if (true) alertBox.setVisibility(View.GONE);
        else {
            alertBox.setVisibility(View.VISIBLE);
            alertText.setText("⚠  " + t("مفتوح: ", "Open: ") + android.text.TextUtils.join(t("، ", ", "), warn));
        }
    }

    // ---------- UI ----------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView chip(String s, boolean warn) {
        TextView tv = text(s, 16, warn ? cRed : cText, false);
        tv.setBackground(round(warn ? (cRed & 0x22FFFFFF) : cCard2, 14));
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 0, 0, dp(8));
        tv.setLayoutParams(p);
        return tv;
    }

    private GradientDrawable outlined(int fill, int stroke, int radius) {
        GradientDrawable g = round(fill, radius);
        g.setStroke(dp(2), stroke);
        return g;
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(outlined(cCard, cAccent, 22));
        c.setPadding(dp(20), dp(16), dp(20), dp(16));
        c.setLayoutDirection(en() ? View.LAYOUT_DIRECTION_LTR : View.LAYOUT_DIRECTION_RTL);
        if (title != null) {
            TextView h = text(title, 15, cSub, true);
            h.setPadding(0, 0, 0, dp(10));
            c.addView(h);
        }
        return c;
    }

    private static final float HERO_DEFAULT = 3.4f;
    private boolean driverLeft = true;

    private View splitGrip(View hero, LinearLayout.LayoutParams hp, View cards) {
        FrameLayout g = new FrameLayout(this);
        View pill = new View(this);
        pill.setBackground(round(cSub & 0x66FFFFFF, 3));
        g.addView(pill, new FrameLayout.LayoutParams(dp(5), dp(70), Gravity.CENTER));
        final float[] start = new float[2];
        final long[] lastTap = {0};
        g.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    start[0] = ev.getRawX(); start[1] = hero.getWidth();
                    pill.setBackground(round(cAccent, 3));
                    return true;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - start[0];
                    float total = hero.getWidth() + cards.getWidth();
                    if (total <= 0) return true;
                    float hw = start[1] + (driverLeft ? dx : -dx);
                    float fr = Math.max(0.55f, Math.min(0.86f, hw / total));
                    hp.weight = fr / (1 - fr);
                    hero.setLayoutParams(hp);
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL: {
                    pill.setBackground(round(cSub & 0x66FFFFFF, 3));
                    boolean tap = Math.abs(ev.getRawX() - start[0]) < dp(6);
                    long now = System.currentTimeMillis();
                    if (tap && now - lastTap[0] < 400) { resetLayout(); return true; }
                    if (tap) { lastTap[0] = now; return true; }
                    prefs.edit().putFloat("heroWeight", hp.weight).apply();
                    afterResize();
                    return true;
                }
            }
            return false;
        });
        return g;
    }

    /** بعد تغيير مقاس النافذة نعيد تشغيل CarPlay بالمقاس الجديد حتى ما تنمط الصورة. */
    private void afterResize() {
        if (dongle == null || !dongle.isRunning()) return;
        // الافتراضي: نحتفظ بالاتصال ونضبط الصورة على المقاس الجديد بدون قطع (مع أشرطة لو اختلفت النسبة).
        if (!reconnectOnResize()) { cpView.post(this::fitVideo); return; }
        String pm = paneMode;
        stopInWindow();
        cpOverlay.setVisibility(View.VISIBLE);
        carplayStatus.setText(t("يضبط CarPlay على المقاس الجديد…", "Resizing CarPlay…"));
        // الدنقل يحتاج وقت يرجع يستقبل بعد الإيقاف، الإعادة السريعة كانت تعلّقه.
        ui.postDelayed(() -> { if ("split".equals(pm)) showSplitPane(); else if ("carplay".equals(pm)) showCarPlayPane(); else startCarPlayBg(); }, 2200);
    }

    private boolean reconnectOnResize() { return prefs.getBoolean("cpReconnectResize", false); }

    // مكان صورة CarPlay داخل السطح بعد الضبط (للمس)
    private float vLeft, vTop, vW = 1, vH = 1;

    /** يضبط صورة CarPlay على مقاس النافذة الحالي مع حفظ النسبة (بدون إعادة اتصال). */
    private void fitVideo() {
        if (cpView == null) return;
        int w = cpView.getWidth(), h = cpView.getHeight();
        if (w == 0 || h == 0) return;
        if (dongle == null || dongle.width() == 0) { cpView.setTransform(null); vLeft = 0; vTop = 0; vW = w; vH = h; return; }
        float va = dongle.width() / (float) dongle.height(), wa = w / (float) h;
        float sx = 1f, sy = 1f;
        if (wa > va) sx = va / wa; else sy = wa / va;
        if (Math.abs(sx - 1f) < 0.02f && Math.abs(sy - 1f) < 0.02f) { sx = 1f; sy = 1f; }
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(sx, sy, w / 2f, h / 2f);
        cpView.setTransform(m);
        vW = w * sx; vH = h * sy; vLeft = (w - vW) / 2f; vTop = (h - vH) / 2f;
    }

    // مراقب: لو ما وصلت صورة CarPlay خلال المدة، نعيد المحاولة بدل ما تعلق الشاشة (حد 3 مرات).
    private int cpRetries;
    private final Runnable cpWatch = new Runnable() { @Override public void run() { cpWatchRun(); } };

    private void cpWatchRun() {
        if (!cpShown() || !cpWanted) return;
        if (dongle != null && dongle.isRunning() && cpRetries == 0) {
            // أول مرة: نعيد ربط السطح ونطلب صورة كاملة بدون قطع الاتصال
            cpRetries++;
            attachVideo();
            armCpWatch(6000);
            return;
        }
        if (cpRetries >= 3) { carplayStatus.setText(t("CarPlay ما رد. افصل الدنقل وركّبه", "CarPlay not responding. Replug the dongle")); return; }
        cpRetries++;
        carplayStatus.setText(t("CarPlay علّق، أعيد الاتصال (", "CarPlay stuck, reconnecting (") + cpRetries + "/3)…");
        cpOverlay.setVisibility(View.VISIBLE);
        String pm = paneMode;
        stopInWindow();
        ui.postDelayed(() -> { if ("split".equals(pm)) showSplitPane(); else showCarPlayPane(); }, 2500);
    }

    private void armCpWatch(long ms) { ui.removeCallbacks(cpWatch); ui.postDelayed(cpWatch, ms); }

    /** يرجّع التوزيع الافتراضي للنافذة والبطاقات. */
    private void resetLayout() {
        prefs.edit().remove("heroWeight").apply();
        boolean cp = dongle != null && dongle.isRunning();
        build();
        Toast.makeText(this, t("رجع التوزيع الافتراضي", "Default layout restored"), Toast.LENGTH_SHORT).show();
    }

    private LinearLayout railBtns;
    private View heroView;

    /** يخلي أول زر يبدأ مع أعلى النافذة الكبيرة وآخر زر ينتهي مع أسفلها. */
    private void alignRail() {
        if (railBtns == null || heroView == null || heroView.getHeight() == 0) return;
        int[] a = new int[2], b = new int[2];
        railBtns.getLocationOnScreen(a);
        heroView.getLocationOnScreen(b);
        int top = Math.max(0, b[1] - a[1]);
        int bottom = Math.max(0, (a[1] + railBtns.getHeight()) - (b[1] + heroView.getHeight()));
        if (railBtns.getPaddingTop() != top || railBtns.getPaddingBottom() != bottom) railBtns.setPadding(0, top, 0, bottom);
    }

    // ---------- القائمة الجانبية القابلة للتخصيص ----------
    private static final String RAIL_DEFAULT = "cp,dk,yt,gm,nav";

    private java.util.List<String> railItems() {
        java.util.List<String> l = new java.util.ArrayList<>();
        for (String x : prefs.getString("railItems", RAIL_DEFAULT).split(",")) if (!x.trim().isEmpty()) l.add(x.trim());
        // قوقل ماب انضاف لاحقاً: نضيفه مرة وحدة لمن عنده قائمة محفوظة (بعد يوتيوب)
        if (!prefs.getBoolean("gmAdded", false)) {
            prefs.edit().putBoolean("gmAdded", true).apply();
            if (!l.contains("gm") && l.size() < 8) { int i = l.indexOf("yt"); l.add(i >= 0 ? i + 1 : l.size(), "gm"); prefs.edit().putString("railItems", android.text.TextUtils.join(",", l)).apply(); }
        }
        return l;
    }

    private void saveRail(java.util.List<String> l) {
        prefs.edit().putString("railItems", android.text.TextUtils.join(",", l)).apply();
        fillRail();
    }

    private String railLabel(String id) {
        switch (id) {
            case "cp": return "CarPlay";
            case "dk": return t("ملك الصحراء", "Desert King");
            case "yt": return "YouTube";
            case "nav": return t("ملاحة السيارة", "Car nav");
            case "gm": return t("قوقل ماب", "Google Maps");
        }
        String pkg = id.startsWith("app:") ? id.substring(4) : id;
        try { return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString(); }
        catch (Throwable e) { return pkg; }
    }

    /** يبني أزرار القائمة: العناصر المختارة بالترتيب، ثم الإعدادات والإغلاق ثابتين تحت. */
    private void fillRail() {
        if (railBtns == null) return;
        railBtns.removeAllViews();
        for (String id : railItems()) {
            View b;
            switch (id) {
                case "cp": b = railButton("▶", "CarPlay", v -> showCarPlayPane()); break;
                case "dk": b = railButton("🧭", railLabel(id), v -> showDesertPane()); break;
                case "yt": b = railButton("▶︎", "YouTube", v -> showYouTubePane()); break;
                case "nav": b = railButton("🗺", railLabel(id), v -> launch(CAR_NAV)); break;
                case "gm": b = railButton("📍", railLabel(id), v -> openWeb("https://www.google.com/maps?hl=ar", this::showMapsPane)); break;
                default: {
                    String pkg = id.substring(4);
                    android.graphics.drawable.Drawable ic = null;
                    try { ic = getPackageManager().getApplicationIcon(pkg); } catch (Throwable ignored) { }
                    if (ic == null && getPackageManager().getLaunchIntentForPackage(pkg) == null) continue; // انحذف من النظام
                    b = railButton("", railLabel(id), v -> launchInWindow(pkg));
                    if (ic != null) {
                        android.widget.ImageView iv = new android.widget.ImageView(this);
                        iv.setImageDrawable(ic);
                        ((LinearLayout) b).removeViewAt(0);
                        ((LinearLayout) b).addView(iv, 0, new LinearLayout.LayoutParams(dp(34), dp(34)));
                    }
                }
            }
            final String fid = id;
            b.setOnLongClickListener(v -> { railItemMenu(fid); return true; });
            railBtns.addView(b);
        }
        // في ملء الشاشة: زر تصغير بارز أول القائمة يرجّع الوضع الطبيعي.
        if (fullscreen) {
            View sh = railButton("⤡", t("تصغير", "Shrink"), v -> setFullscreen(false));
            sh.setBackground(round(cAccent, 18));
            ((TextView) ((LinearLayout) sh).getChildAt(0)).setTextColor(0xFF141821);
            ((TextView) ((LinearLayout) sh).getChildAt(1)).setTextColor(0xFF141821);
            railBtns.addView(sh, 0);
        }
        View set = railButton("⚙", t("الإعدادات", "Settings"), v -> showSettings());
        set.setOnLongClickListener(v -> { customizeRail(); return true; });
        railBtns.addView(set);
        railBtns.addView(railButton("✕", t("إغلاق", "Close"), v -> finishAndRemoveTask()));
        // آخر زر بدون مسافة تحته، عشان ينتهي مع حد النافذة.
        View lastBtn = railBtns.getChildAt(railBtns.getChildCount() - 1);
        ((LinearLayout.LayoutParams) lastBtn.getLayoutParams()).bottomMargin = 0;
    }

    private String winPkg;
    private long winLaunchAt;

    /**
     * يفتح البرنامج داخل حدود النافذة الكبيرة كنافذة عائمة (freeform). أندرويد ما يسمح نضمّن برنامج ثاني
     * داخل تطبيقنا، فنطلب من النظام يفتحه بنفس مكان ومقاس النافذة. لو الشاشة ما تدعم النوافذ العائمة يفتح بملء الشاشة.
     */
    private void launchInWindow(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) { Toast.makeText(this, t("ما قدرت أفتح البرنامج", "Can't open app"), Toast.LENGTH_SHORT).show(); return; }
        launchInWindow(i, pkg);
    }

    private void launchInWindow(Intent i, String pkg) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (prefs.getInt("freeformFail", 0) >= 3 && !prefs.getBoolean("freeformTip", false)) {
            prefs.edit().putBoolean("freeformTip", true).apply();
            new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("فتح البرامج في النافذة", "Apps in the window"))
                    .setMessage(t("شاشة السيارة فتحت البرنامج بملء الشاشة لأن «النوافذ العائمة» مقفلة فيها.\n\nلو تقدر تدخل «خيارات المطوّر» في إعدادات الشاشة، فعّل:\n• Enable freeform windows\n• Force activities to be resizable\nوأعد تشغيل الشاشة، وبعدها البرامج تفتح داخل النافذة.",
                            "The head unit opened the app full screen because freeform windows are disabled. Enable 'freeform windows' and 'force resizable' in Developer options, then reboot."))
                    .setPositiveButton(t("فهمت", "OK"), null).show();
        }
        try {
            int[] a = new int[2];
            heroView.getLocationOnScreen(a);
            android.graphics.Rect r = new android.graphics.Rect(a[0], a[1], a[0] + heroView.getWidth(), a[1] + heroView.getHeight());
            android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
            o.setLaunchBounds(r);
            try { android.app.ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class).invoke(o, 5); } catch (Throwable ignored) { }
            winPkg = pkg;
            winLaunchAt = System.currentTimeMillis();
            startActivity(i, o.toBundle());
        } catch (Throwable e) {
            winPkg = null;
            try { startActivity(i); } catch (Throwable e2) { Toast.makeText(this, t("ما قدرت أفتح البرنامج", "Can't open app"), Toast.LENGTH_SHORT).show(); }
        }
    }

    // ---------- ملك الصحراء الهجين (sa.desertking.car) داخل البطاقة الكبيرة ----------
    // أندرويد ما يسمح نعرض تطبيق داخل تطبيقنا، فنرسل للهجين مكان البطاقة ومقاسها، ويفتح نافذته فوقها
    // بنفس المقاس (خلفيتها شفافة، واللمس خارجها يجي لنا). وكل تغيير في البطاقة نرسله له.
    private static final String DKH = "sa.desertking.car";

    private android.graphics.Rect heroRect() {
        int[] a = new int[2];
        heroView.getLocationOnScreen(a);
        return new android.graphics.Rect(a[0], a[1], a[0] + heroView.getWidth(), a[1] + heroView.getHeight());
    }

    private Intent withRect(Intent i) {
        if (heroView == null) return i;
        android.graphics.Rect r = heroRect();
        return i.putExtra("qq_x", r.left).putExtra("qq_y", r.top).putExtra("qq_w", r.width()).putExtra("qq_h", r.height());
    }

    private void openDkh(String mode) {
        try { getPackageManager().getPackageInfo(DKH, 0); }
        catch (Throwable e) { Toast.makeText(this, t("ملك الصحراء الهجين غير مثبت", "Desert King car app not installed"), Toast.LENGTH_LONG).show(); return; }
        prefs.edit().putString("dkhMode", mode).apply();
        if ("card".equals(mode)) {
            hideAllPanes();
            paneMode = "dkh";
            paneClose.setVisibility(View.VISIBLE);
            cpOverlay.setVisibility(View.VISIBLE);
            carplayStatus.setText(t("ملك الصحراء الهجين يفتح في البطاقة…", "Opening Desert King in the card…"));
        }
        heroView.post(() -> {
            try {
                Intent i = withRect(new Intent().setClassName(DKH, "sa.desertking.QamarEntry").putExtra("qq_mode", mode));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                startActivity(i);
            } catch (Throwable e) {
                Toast.makeText(this, t("نسخة ملك الصحراء الهجين قديمة، حدّثها", "Update the Desert King car app"), Toast.LENGTH_LONG).show();
                if ("dkh".equals(paneMode)) { paneMode = ""; showIdle(); }
            }
        });
    }

    private void sendDkh(String cmd) {
        try { sendBroadcast(withRect(new Intent("sa.desertking.car.QAMAR_CMD").setPackage(DKH).putExtra("qq_cmd", cmd))); }
        catch (Throwable ignored) { }
    }

    /** حالة الهجين: رجع للبطاقة، صار بكامل الشاشة، أو انقفل. */
    private final android.content.BroadcastReceiver dkhRx = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) {
            String st = i.getStringExtra("qq_state");
            if (st == null) return;
            if ("closed".equals(st)) {
                if ("dkh".equals(paneMode)) { paneMode = ""; showIdle(); }
                return;
            }
            prefs.edit().putString("dkhMode", st).apply();
            if ("card".equals(st) && !"dkh".equals(paneMode)) {
                hideAllPanes();
                paneMode = "dkh";
                paneClose.setVisibility(View.VISIBLE);
                cpOverlay.setVisibility(View.VISIBLE);
                carplayStatus.setText(t("ملك الصحراء الهجين", "Desert King"));
                heroView.post(() -> sendDkh("bounds"));
            }
        }
    };

    /** ضغطة طويلة على زر في القائمة: خيارات النافذة (للأساسية)، تحريك، إزالة، تخصيص. */
    private void railItemMenu(String id) {
        java.util.List<String> opts = new java.util.ArrayList<>();
        java.util.List<Runnable> acts = new java.util.ArrayList<>();
        String pane = "cp".equals(id) ? "carplay" : "dk".equals(id) ? "dk" : "yt".equals(id) ? "yt" : null;
        if (pane != null) { opts.add("⧉  " + t("خيارات النافذة", "Window options")); acts.add(() -> openChooser(pane)); }
        if (("app:" + DKH).equals(id)) {
            boolean lastCard = "card".equals(prefs.getString("dkhMode", "full"));
            opts.add("▣  " + t("في البطاقة", "In the card") + (lastCard ? t("  (آخر وضع)", "  (last)") : "")); acts.add(() -> openDkh("card"));
            opts.add("⛶  " + t("كامل الشاشة", "Full screen") + (!lastCard ? t("  (آخر وضع)", "  (last)") : "")); acts.add(() -> openDkh("full"));
        }
        java.util.List<String> l = railItems();
        int i = l.indexOf(id);
        if (i > 0) { opts.add("▲  " + t("لفوق", "Move up")); acts.add(() -> { l.remove(i); l.add(i - 1, id); saveRail(l); }); }
        if (i >= 0 && i < l.size() - 1) { opts.add("▼  " + t("لتحت", "Move down")); acts.add(() -> { l.remove(i); l.add(i + 1, id); saveRail(l); }); }
        opts.add("✕  " + t("إزالة من القائمة", "Remove")); acts.add(() -> { l.remove(id); saveRail(l); });
        opts.add("＋  " + t("إضافة برنامج", "Add app")); acts.add(this::pickRailApp);
        opts.add("✎  " + t("تخصيص القائمة", "Customize")); acts.add(this::customizeRail);
        new AlertDialog.Builder(this, R.style.QDialog).setTitle(railLabel(id))
                .setItems(opts.toArray(new String[0]), (d, w) -> acts.get(w).run()).show();
    }

    /** نافذة التخصيص: الترتيب الحالي مع تحريك وإزالة، وإضافة برنامج، والرجوع للافتراضي. */
    /** معلومات الشاشة اللي تحدد أي نسخة APK تنفع: أندرويد، المعالج، الكثافة، وخدمات قوقل. */
    private void unitInfo() {
        StringBuilder sb = new StringBuilder();
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        sb.append(t("أندرويد: ", "Android: ")).append(Build.VERSION.RELEASE).append("  (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append(t("المعالج (ABI): ", "ABI: ")).append(android.text.TextUtils.join(", ", Build.SUPPORTED_ABIS)).append('\n');
        sb.append(t("نظام 64-بت: ", "64-bit: ")).append(Build.SUPPORTED_64_BIT_ABIS.length > 0 ? "✓" : "✗").append('\n');
        sb.append(t("الشاشة: ", "Screen: ")).append(dm.widthPixels).append('×').append(dm.heightPixels).append("   ").append(dm.densityDpi).append(" dpi\n");
        sb.append(t("الجهاز: ", "Device: ")).append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" / ").append(Build.HARDWARE).append('\n');
        String[][] pk = {{"com.google.android.gms", t("خدمات قوقل بلاي", "Play services")}, {"com.android.vending", t("متجر بلاي", "Play Store")},
                {"com.google.android.gsf", "Google Services Framework"}, {"com.google.android.webview", "WebView"}, {"com.android.webview", "WebView (AOSP)"},
                {"com.google.android.youtube", "YouTube"}, {"com.google.android.apps.maps", "Google Maps"}};
        sb.append('\n');
        for (String[] p : pk) {
            String v;
            try { v = getPackageManager().getPackageInfo(p[0], 0).versionName; } catch (Throwable e) { v = null; }
            if (v == null && p[0].contains("webview")) continue;
            sb.append(v != null ? "✓ " : "✗ ").append(p[1]).append(v != null ? ":  " + v : t(":  غير موجود", ":  not installed")).append('\n');
        }
        TextView tv = text(sb.toString(), 15, cText, false);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(22), dp(8), dp(22), dp(8));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("معلومات الشاشة", "Head unit info")).setView(sv).setPositiveButton(t("تم", "OK"), null).show();
    }

    private void customizeRail() {
        java.util.List<String> l = railItems();
        String[] items = new String[l.size()];
        for (int i = 0; i < l.size(); i++) items[i] = (i + 1) + ".  " + railLabel(l.get(i));
        AlertDialog d = new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("القائمة الجانبية — اضغط عنصر لتحريكه أو إزالته", "Side menu — tap an item"))
                .setItems(items, (dd, w) -> railItemMenu(l.get(w)))
                .setPositiveButton("＋  " + t("إضافة برنامج", "Add app"), (dd, w) -> pickRailApp())
                .setNeutralButton(t("الافتراضي", "Default"), (dd, w) -> { prefs.edit().remove("railItems").apply(); fillRail(); })
                .setNegativeButton(t("تم", "Done"), null).create();
        d.show();
    }

    /** قائمة كل البرامج المثبتة على النظام (اللي لها أيقونة تشغيل) لإضافتها للقائمة. */
    private void pickRailApp() {
        PackageManager pm = getPackageManager();
        Intent mi = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        java.util.List<android.content.pm.ResolveInfo> ris = pm.queryIntentActivities(mi, 0);
        java.util.TreeMap<String, String> apps = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        java.util.List<String> cur = railItems();
        for (android.content.pm.ResolveInfo ri : ris) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || cur.contains("app:" + pkg)) continue;
            apps.put(ri.loadLabel(pm).toString() + "\u0000" + pkg, pkg);
        }
        // الأساسية اللي انشالت ترجع تنضاف من هنا بعد
        String[] basics = {"cp", "dk", "yt", "gm", "nav"};
        java.util.List<String> labels = new java.util.ArrayList<>(), ids = new java.util.ArrayList<>();
        java.util.List<android.graphics.drawable.Drawable> icons = new java.util.ArrayList<>();
        for (String b : basics) if (!cur.contains(b)) {
            boolean inWin = !"nav".equals(b);
            labels.add("★ " + railLabel(b) + (inWin ? t("  — داخل النافذة", "  — in the window") : ""));
            ids.add(b); icons.add(null);
        }
        for (java.util.Map.Entry<String, String> e : apps.entrySet()) {
            labels.add(e.getKey().substring(0, e.getKey().indexOf('\u0000')) + t("  (تطبيق)", "  (app)"));
            ids.add("app:" + e.getValue());
            android.graphics.drawable.Drawable ic = null;
            try { ic = pm.getApplicationIcon(e.getValue()); } catch (Throwable ignored) { }
            icons.add(ic);
        }
        android.widget.BaseAdapter ad = new android.widget.BaseAdapter() {
            @Override public int getCount() { return labels.size(); }
            @Override public Object getItem(int p) { return ids.get(p); }
            @Override public long getItemId(int p) { return p; }
            @Override public View getView(int p, View cv, ViewGroup parent) {
                LinearLayout row = new LinearLayout(DashboardActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(18), dp(10), dp(18), dp(10));
                android.widget.ImageView iv = new android.widget.ImageView(DashboardActivity.this);
                if (icons.get(p) != null) iv.setImageDrawable(icons.get(p));
                row.addView(iv, new LinearLayout.LayoutParams(dp(40), dp(40)));
                TextView tv = text(labels.get(p), 17, cText, false);
                tv.setPadding(dp(14), 0, dp(14), 0);
                row.addView(tv);
                return row;
            }
        };
        new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("اختر برنامج للقائمة", "Pick an app"))
                .setAdapter(ad, (d, w) -> {
                    java.util.List<String> l = railItems();
                    if (l.size() >= 8) { Toast.makeText(this, t("الحد 8 برامج، شل واحد أول", "Max 8 items"), Toast.LENGTH_LONG).show(); return; }
                    l.add(ids.get(w));
                    saveRail(l);
                })
                .setNegativeButton(t("إلغاء", "Cancel"), null).show();
    }

    private View railButton(String icon, String label, View.OnClickListener l) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0, dp(12), 0, dp(12));
        v.setBackground(outlined(cCard, dark ? 0x40FFFFFF : 0x22000000, 18));
        TextView i = text(icon, 24, cText, false);
        i.setGravity(Gravity.CENTER);
        TextView tl = text(label, 10, cSub, false);
        tl.setGravity(Gravity.CENTER);
        v.addView(i);
        v.addView(tl);
        v.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        p.setMargins(0, 0, 0, dp(10));
        v.setLayoutParams(p);
        return v;
    }

    private View pill(String s, View.OnClickListener l) {
        TextView tv = text(s, 22, cText, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(round(cCard2, 18));
        tv.setTextColor(cAccent);
        tv.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(64), 1f);
        p.setMargins(dp(4), 0, dp(4), 0);
        tv.setLayoutParams(p);
        return tv;
    }

    private void build() {
        boolean cpWas = dongle != null && dongle.isRunning();
        String pmWas = paneMode;
        if (cpWas) { dongle.stop(); dongle = null; }
        // بعد إعادة بناء الشاشة (تغيير إعداد أو المظهر) نرجّع CarPlay مثل ما كان: ظاهر أو شغّال بالخلفية.
        if (cpWas) ui.postDelayed(() -> { if ("split".equals(pmWas)) showSplitPane(); else if ("carplay".equals(pmWas)) showCarPlayPane(); else startCarPlayBg(); }, 900);
        fullscreen = false;
        if (dkView != null) { try { dkView.destroy(); } catch (Throwable ignored) { } dkView = null; }
        if (ytView != null) { try { ytView.destroy(); } catch (Throwable ignored) { } ytView = null; }
        if (gmView != null) { try { gmView.destroy(); } catch (Throwable ignored) { } gmView = null; }
        pickTheme();
        getWindow().setStatusBarColor(cBg);
        driverLeft = !"right".equals(prefs.getString("driver", "left"));

        FrameLayout rootFrame = new FrameLayout(this);
        if (art == null) art = LauncherArt.load(this);
        if (dark && art.background != null && prefs.getBoolean("carBg", true)) {
            // نفس خلفية واجهة السيارة، مقصوصة على مقاس الشاشة.
            android.widget.ImageView bgv = new android.widget.ImageView(this);
            bgv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            bgv.setImageDrawable(art.background);
            rootFrame.addView(bgv, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            rootFrame.setBackgroundColor(0xFF000000);
        } else if (dark) rootFrame.setBackground(new Starfield());
        else rootFrame.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFF6F7FA, 0xFFE3E7EF}));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.setPadding(dp(18), dp(14), dp(18), dp(14));
        rootFrame.addView(root);

        // الشريط الجانبي
        LinearLayout rail = new LinearLayout(this);
        railView = rail;
        rail.setOrientation(LinearLayout.VERTICAL);
        TextView moon = text("☾", 40, cAccent, true);
        moon.setGravity(Gravity.CENTER);
        moon.setPadding(0, 0, 0, dp(8));
        rail.addView(moon);
        // الأزرار في حاوية تتحاذى حدودها مع النافذة الكبيرة من فوق ومن تحت.
        railBtns = new LinearLayout(this);
        railBtns.setOrientation(LinearLayout.VERTICAL);
        rail.addView(railBtns, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        fillRail();
        rail.getViewTreeObserver().addOnGlobalLayoutListener(this::alignRail);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.MATCH_PARENT);

        // المساحة الرئيسية
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);

        if (driverLeft) { rp.setMargins(0, 0, dp(12), 0); root.addView(rail, rp); root.addView(main, mp); }
        else { rp.setMargins(dp(12), 0, 0, 0); root.addView(main, mp); root.addView(rail, rp); }

        // الشريط العلوي: الوقت والقير والإشارات
        LinearLayout top = new LinearLayout(this);
        topView = top;
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        top.setPadding(dp(6), 0, dp(6), dp(12));
        clock = text("", 50, cText, false);
        clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        date = text("", 17, cSub, false);
        date.setPadding(dp(14), dp(14), 0, 0);
        top.addView(clock);
        top.addView(date);
        // زر الإغلاق على طابع التصميم: خلفية داكنة شفافة وإطار وكتابة بالبرتقالي.
        paneClose = text(t("✕  إغلاق النافذة", "✕  Close"), 17, cAccent, true);
        paneClose.setBackground(outlined(cCard, cAccent, 16));
        paneClose.setPadding(dp(16), dp(8), dp(16), dp(8));
        paneClose.setVisibility(View.GONE);
        paneClose.setOnClickListener(v -> closePane());
        LinearLayout.LayoutParams pcp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pcp.setMargins(dp(20), 0, 0, 0);
        top.addView(paneClose, pcp);
        // زر ملء الشاشة في الشريط العلوي (برا النافذة عشان ما يغطي شي من CarPlay).
        topFull = text("⤢  " + t("ملء الشاشة", "Full screen"), 17, cAccent, true);
        topFull.setBackground(outlined(cCard, cAccent, 16));
        topFull.setPadding(dp(16), dp(8), dp(16), dp(8));
        topFull.setVisibility(View.GONE);
        topFull.setOnClickListener(x -> setFullscreen(true));
        LinearLayout.LayoutParams tfp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tfp.setMargins(dp(10), 0, 0, 0);
        top.addView(topFull, tfp);
        // تنبيه تحديث: يظهر لحاله لما تنزل نسخة جديدة على GitHub، وضغطة وحدة تثبّتها.
        updChip = text("", 17, 0xFF141821, true);
        updChip.setBackground(round(cAccent, 16));
        updChip.setPadding(dp(16), dp(8), dp(16), dp(8));
        updChip.setVisibility(newVer > curVer() ? View.VISIBLE : View.GONE);
        updChip.setText("⟳  " + t("تحديث ", "Update ") + newVer);
        updChip.setOnClickListener(x -> updateDialog());
        LinearLayout.LayoutParams ucp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ucp.setMargins(dp(10), 0, 0, 0);
        top.addView(updChip, ucp);
        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        // شعار صغير في الأعلى يظهر لما يكون فيه تطبيق مفتوح في النافذة (الشعار الكبير يختفي تحته).
        topBrand = new TextView(this) {
            @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
                super.onSizeChanged(w, h, ow, oh);
                getPaint().setShader(new android.graphics.LinearGradient(0, 0, w, h,
                        new int[]{0xFFFFE3A3, 0xFFF7B548, 0xFFF39A2E, 0xFFE0701C}, null, android.graphics.Shader.TileMode.CLAMP));
            }
        };
        topBrand.setText("☾  " + t("قمر قنبر", "Gamar Ganbar"));
        topBrand.setTextSize(30);
        topBrand.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        topBrand.setShadowLayer(dp(10), 0, 0, 0x88F39A2E);
        topBrand.setVisibility(View.INVISIBLE);
        top.addView(topBrand);
        View spacer2 = new View(this);
        top.addView(spacer2, new LinearLayout.LayoutParams(0, 1, 1f));
        sigLeft = text("◀", 34, cSub & 0x55FFFFFF, true);
        sigRight = text("▶", 34, cSub & 0x55FFFFFF, true);
        gearBadge = text("–", 30, cBg, true);
        gearBadge.setGravity(Gravity.CENTER);
        gearBadge.setBackground(round(cAccent, 16));
        top.addView(sigLeft);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(64), dp(56));
        gp.setMargins(dp(18), 0, dp(18), 0);
        top.addView(gearBadge, gp);
        top.addView(sigRight);

        main.addView(top);

        // التنبيه
        alertBox = new LinearLayout(this);
        alertBox.setBackground(round(cRed & 0x26FFFFFF, 16));
        alertBox.setPadding(dp(18), dp(10), dp(18), dp(10));
        alertBox.setLayoutDirection(en() ? View.LAYOUT_DIRECTION_LTR : View.LAYOUT_DIRECTION_RTL);
        alertText = text("", 18, cRed, true);
        alertBox.addView(alertText);
        alertBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.setMargins(0, 0, 0, dp(12));
        main.addView(alertBox, ap);

        // CarPlay + البطاقات
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        main.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout hero = new FrameLayout(this) {
            private boolean toCp;
            @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN)
                    toCp = carplayActive() && (!"split".equals(paneMode) || e.getY() < cpView.getBottom())
                            && !(fullBtn != null && fullBtn.getVisibility() == View.VISIBLE && hit(fullBtn, e))
                            && !(splitBtns != null && splitBtns.getVisibility() == View.VISIBLE && hit(splitBtns, e));
                return toCp;
            }
            @Override public boolean onTouchEvent(android.view.MotionEvent e) {
                if (!toCp || !carplayActive()) return super.onTouchEvent(e);
                forwardTouch(e, cpView.getWidth(), cpView.getHeight());
                return true;
            }
        };
        heroView = hero;
        hero.addOnLayoutChangeListener((v, l, t2, r, b, ol, ot, or, ob) -> {
            if ("dkh".equals(paneMode) && (l != ol || t2 != ot || r != or || b != ob)) v.post(() -> sendDkh("bounds"));
        });
        GradientDrawable hg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                dark ? new int[]{0x66101626, 0x99070A12} : new int[]{0xCCFFFFFF, 0xCCE9EDF4});
        hg.setCornerRadius(dp(26));
        hg.setStroke(dp(2), cBlue);
        hero.setBackground(hg);
        hero.setClipToOutline(true);

        // سطح عرض CarPlay داخل النافذة (الدنقل مباشرة)
        cpView = new android.view.TextureView(this);
        cpView.setVisibility(View.INVISIBLE);
        cpView.addOnLayoutChangeListener((v, l, t2, r, b, ol, ot, or, ob) -> { if (r - l != or - ol || b - t2 != ob - ot) v.post(this::fitVideo); });
        hero.addView(cpView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));


        cpOverlay = new LinearLayout(this);
        cpOverlay.setOrientation(LinearLayout.VERTICAL);
        cpOverlay.setGravity(Gravity.CENTER);
        android.widget.ImageView hIcon = new android.widget.ImageView(this);
        hIcon.setImageDrawable(art != null && !art.frames.isEmpty() ? art.frame(prefs.getInt("carFrame", 0)) : carImage());
        if (art != null && !art.frames.isEmpty()) {
            // اسحب يمين ويسار على السيارة عشان تدوّرها (صور الواجهة الأصلية 360°).
            final float[] st = new float[2];
            hIcon.setOnTouchListener((v, ev) -> {
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN: st[0] = ev.getX(); st[1] = prefs.getInt("carFrame", 0); return true;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        int fr = (int) st[1] + Math.round((st[0] - ev.getX()) / dp(14));
                        int n = art.frames.size();
                        fr = ((fr % n) + n) % n;
                        if (fr != carFrameNow) { carFrameNow = fr; ((android.widget.ImageView) v).setImageDrawable(art.frame(fr)); }
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_UP: prefs.edit().putInt("carFrame", carFrameNow).apply(); return true;
                }
                return false;
            });
        }
        hIcon.setAdjustViewBounds(true);
        // لا نكبّر الصورة فوق مقاسها الأصلي (حتى تبقى واضحة)، ونخليها بحدود ثلثي النافذة.
        hIcon.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        hIcon.setPadding(dp(170), dp(100), dp(170), dp(0));
        // مسرح السيارة: الصورة في النص، وضغط وحرارة كل إطار في زاويته (نفس ترتيب العدادات).
        FrameLayout stage = new FrameLayout(this);
        stage.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        stage.addView(hIcon, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        String[] tl = {t("أمامي يسار", "Front left"), t("أمامي يمين", "Front right"), t("خلفي يسار", "Rear left"), t("خلفي يمين", "Rear right")};
        int[] gv = {Gravity.TOP | Gravity.LEFT, Gravity.TOP | Gravity.RIGHT, Gravity.BOTTOM | Gravity.LEFT, Gravity.BOTTOM | Gravity.RIGHT};
        for (int i = 0; i < 4; i++) {
            LinearLayout pod = new LinearLayout(this);
            pod.setOrientation(LinearLayout.VERTICAL);
            pod.setGravity(Gravity.CENTER);
            pod.setPadding(dp(14), dp(10), dp(14), dp(10));
            TextView l = text(tl[i], 13, cSub, false);
            l.setGravity(Gravity.CENTER);
            tireP[i] = text("–", 30, cText, true);
            tireP[i].setGravity(Gravity.CENTER);
            tireT[i] = text("", 16, cSub, false);
            tireT[i].setGravity(Gravity.CENTER);
            pod.addView(l);
            pod.addView(tireP[i]);
            pod.addView(tireT[i]);
            tirePod[i] = pod;
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(150), ViewGroup.LayoutParams.WRAP_CONTENT, gv[i]);
            lp.setMargins(dp(22), dp(26), dp(22), dp(10));
            stage.addView(pod, lp);
        }
        View hTitle = brand();
        carplayStatus = text(t("CarPlay  ·  ملك الصحراء  ·  يوتيوب", "CarPlay  ·  Desert King  ·  YouTube"), 17, cSub, false);
        carplayStatus.setGravity(Gravity.CENTER);
        carplayStatus.setLetterSpacing(0.08f);
        carplayStatus.setPadding(dp(30), dp(10), dp(30), dp(24));
        cpOverlay.addView(stage);
        cpOverlay.addView(hTitle);
        cpOverlay.addView(carplayStatus);
        hero.addView(cpOverlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ملك الصحراء داخل نفس النافذة (يُنشأ عند أول فتح)
        heroFrame = hero;
        // في ملء الشاشة: زر رجوع صغير في منتصف الحافة العلوية، يخف بعد 3 ثواني.
        fullBtn = text("⤡  " + t("رجوع", "Exit"), 15, cAccent, true);
        fullBtn.setGravity(Gravity.CENTER);
        fullBtn.setPadding(dp(16), dp(4), dp(16), dp(4));
        fullBtn.setBackground(outlined(0xCC0B0F1A, cAccent, 14));
        fullBtn.setOnClickListener(x -> setFullscreen(false));
        FrameLayout.LayoutParams fbl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        fbl.setMargins(0, dp(2), 0, 0);
        hero.addView(fullBtn, fbl);
        fullBtn.setVisibility(View.GONE);
        dkView = null;
        ytView = null;
        gmView = null;
        if ("dkh".equals(paneMode)) ui.postDelayed(() -> openDkh("card"), 700);
        paneMode = "";

        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.VERTICAL);

        // البطاقة 1: حالة السيارة
        LinearLayout c1 = card(t("حالة السيارة", "Car status"));
        chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.VERTICAL);
        ScrollView cs = new ScrollView(this);
        cs.addView(chips);
        c1.addView(cs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // البطاقة 2: الوسائط والصوت
        LinearLayout c2 = card(null);
        LinearLayout srcRow = new LinearLayout(this);
        srcRow.setPadding(0, 0, 0, dp(12));
        // زرّين: الأول المصدر الحالي، والثاني يفتح نافذة اختيار نوع الوسائط.
        curSrcChip = srcChip("", null);
        curSrcChip.setOnClickListener(v -> pickSource());
        TextView pick = srcChip("▾  " + t("اختر الوسائط", "Choose media"), null);
        pick.setOnClickListener(v -> pickSource());
        pick.setBackground(outlined(0, cAccent, 14));
        pick.setTextColor(cAccent);
        srcRow.addView(curSrcChip);
        srcRow.addView(pick);
        c2.addView(srcRow);
        mediaSrc = text("", 13, cSub, false);
        LinearLayout now = new LinearLayout(this);
        now.setGravity(Gravity.CENTER_VERTICAL);
        mediaCover = new android.widget.ImageView(this);
        mediaCover.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        mediaCover.setBackground(round(cCard2, 14));
        mediaCover.setClipToOutline(true);
        FrameLayout coverBox = new FrameLayout(this);
        coverBox.addView(mediaCover, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // بدون صورة ألبوم: نكتب «قمر قنبر» مكانها.
        coverText = text("☾\n" + t("قمر قنبر", "Gamar Ganbar"), 12, cAccent, true);
        coverText.setGravity(Gravity.CENTER);
        coverBox.addView(coverText, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        now.addView(coverBox, new LinearLayout.LayoutParams(dp(76), dp(76)));
        LinearLayout ttl = new LinearLayout(this);
        ttl.setOrientation(LinearLayout.VERTICAL);
        ttl.setPadding(dp(14), 0, dp(4), 0);
        mediaTitle = text("", 19, cText, true);
        mediaTitle.setSingleLine(true);
        mediaTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mediaArtist = text("", 15, cSub, false);
        mediaArtist.setSingleLine(true);
        mediaArtist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ttl.addView(mediaTitle);
        ttl.addView(mediaArtist);
        now.addView(ttl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c2.addView(now);
        mediaNow = now;
        // في البلوتوث: الضغط على اسم الجوال يفتح شاشة البلوتوث في السيارة (الربط والتبديل هناك).
        now.setOnClickListener(v -> { if ("bt".equals(src())) openBtApp(); });
        mediaProg = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mediaProg.setMax(1000);
        mediaProg.setProgressTintList(android.content.res.ColorStateList.valueOf(cAccent));
        mediaProg.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(cSub & 0x44FFFFFF));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        pp.setMargins(0, dp(12), 0, 0);
        c2.addView(mediaProg, pp);
        mediaTime = text("", 12, cSub, false);
        mediaTime.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        mediaTime.setPadding(0, dp(4), 0, dp(10));
        c2.addView(mediaTime);
        LinearLayout keys = new LinearLayout(this);
        keys.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        keys.addView(pill("⏮", v -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)));
        keys.addView(pill("⏯", v -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)));
        keys.addView(pill("⏭", v -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)));
        c2.addView(keys);
        mediaKeys = keys;
        // أزرار إضافية حسب المصدر: للفلاش (عشوائي، تكرار، قائمة) وللراديو (الموجة، بحث، فتح الراديو).
        mediaExtra = new LinearLayout(this);
        mediaExtra.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        mediaExtra.setPadding(0, dp(8), 0, 0);
        mediaExtra.setMinimumHeight(dp(56));
        c2.addView(mediaExtra);
        lastExtra = "";
        // الضغط على شريط التقدّم ينقل الأغنية (في الفلاش).
        mediaProg.setOnTouchListener((pv, ev) -> {
            if ("usb".equals(src()) && ev.getAction() == android.view.MotionEvent.ACTION_UP && pv.getWidth() > 0) usb().seekFrac(ev.getX() / pv.getWidth());
            return "usb".equals(src());
        });
        LinearLayout.LayoutParams ppb = (LinearLayout.LayoutParams) mediaProg.getLayoutParams();
        ppb.height = dp(14);

        // التحكم بالصوت
        LinearLayout vol = new LinearLayout(this);
        vol.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        vol.setGravity(Gravity.CENTER_VERTICAL);
        vol.setPadding(0, dp(16), 0, 0);
        // زر كتم واضح: يحفظ مستوى الصوت ويرجعه عند إلغاء الكتم.
        muteBtn = text("🔊", 26, cText, true);
        muteBtn.setGravity(Gravity.CENTER);
        muteBtn.setOnClickListener(v -> toggleMute());
        LinearLayout.LayoutParams mbp = new LinearLayout.LayoutParams(dp(64), dp(52));
        mbp.setMargins(0, 0, dp(8), 0);
        vol.addView(muteBtn, mbp);
        vol.addView(volKey("−", -1));
        volBar = new android.widget.SeekBar(this);
        volBar.setProgressTintList(android.content.res.ColorStateList.valueOf(cAccent));
        volBar.setThumbTintList(android.content.res.ColorStateList.valueOf(cAccent));
        volBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(cSub & 0x55FFFFFF));
        volBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                if (!user) return;
                try { audio().setStreamVolume(AudioManager.STREAM_MUSIC, v, 0); } catch (Throwable ignored) { }
                showVolume();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) { }
        });
        vol.addView(volBar, new LinearLayout.LayoutParams(0, dp(56), 1f));
        vol.addView(volKey("+", 1));
        c2.addView(vol);
        volText = text("", 13, cSub, false);
        volText.setGravity(Gravity.CENTER);
        c2.addView(volText);
        mediaDiag = text("", 11, cSub & 0x99FFFFFF, false);
        mediaDiag.setGravity(Gravity.CENTER);
        mediaDiag.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        c2.addView(mediaDiag);
        showVolume();
        showMedia();

        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.6f);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        p2.setMargins(0, dp(12), 0, 0);
        p3.setMargins(0, dp(12), 0, 0);
        p2.setMargins(0, 0, 0, 0);
        cards.addView(c2, p2);

        // البطاقة 3: تحت الوسائط، افتراضياً الطقس.
        LinearLayout c3 = card(null);
        LinearLayout wr = new LinearLayout(this);
        wr.setGravity(Gravity.CENTER_VERTICAL);
        wIcon = text("🌡", 52, cText, false);
        wr.addView(wIcon);
        LinearLayout wt = new LinearLayout(this);
        wt.setOrientation(LinearLayout.VERTICAL);
        wt.setPadding(dp(14), 0, dp(6), 0);
        wTemp = text("—", 40, cText, true);
        wDesc = text(t("الطقس", "Weather"), 16, cSub, false);
        wt.addView(wTemp);
        wt.addView(wDesc);
        wr.addView(wt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c3.addView(wr);
        wMore = text("", 14, cSub, false);
        wMore.setPadding(0, dp(8), 0, 0);
        c3.addView(wMore);
        c3.setOnClickListener(v -> refreshWeather(true));
        LinearLayout.LayoutParams p4 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p4.setMargins(0, dp(12), 0, 0);
        // الطقس انشال من تحت الوسائط بطلب المستخدم (الكود باقي لو احتجناه).
        showWeather(weather != null ? weather : Weather.cached(this));

        // البطاقة 4: المكالمات — عبر CarPlay أو السيارة، ولكل واحد مزاليجه.
        LinearLayout c4 = callsCard();
        LinearLayout.LayoutParams p5 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p5.setMargins(0, dp(12), 0, 0);
        cards.addView(c4, p5);

        // الخريطة/CarPlay قريبة من السائق، والبطاقات في الجهة الثانية.
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, prefs.getFloat("heroWeight", HERO_DEFAULT));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        // مقبض بين النافذة والبطاقات: اسحبه يمين ويسار لتغيير المقاس، وضغطتين ترجع الافتراضي.
        // عمود البطاقات يتمرّر لفوق وتحت عشان تبان البطاقات اللي تحت.
        android.widget.ScrollView cardsScroll = new android.widget.ScrollView(this);
        cardsScroll.setVerticalScrollBarEnabled(false);
        cardsScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        cardsScroll.setFillViewport(true);
        cardsScroll.addView(cards, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        cardsScroll.setScrollY(prefs.getInt("cardsScroll", 0));
        cardsScroll.setOnScrollChangeListener((sv, x, y, ox, oy) -> prefs.edit().putInt("cardsScroll", y).apply());
        View grip = splitGrip(hero, hp, cardsScroll);
        cardsView = cardsScroll;
        cardsGrip = grip;
        LinearLayout.LayoutParams gripLp = new LinearLayout.LayoutParams(dp(18), ViewGroup.LayoutParams.MATCH_PARENT);
        if (driverLeft) { body.addView(hero, hp); body.addView(grip, gripLp); body.addView(cardsScroll, cp); }
        else { body.addView(cardsScroll, cp); body.addView(grip, gripLp); body.addView(hero, hp); }
        cardsScroll.post(() -> cardsScroll.scrollTo(0, prefs.getInt("cardsScroll", 0)));

        setContentView(rootFrame);
        tickClockOnly();
        render(car);
    }

    private void tickClockOnly() {
        Locale loc = en() ? Locale.ENGLISH : new Locale("ar");
        clock.setText(new SimpleDateFormat("h:mm", Locale.ENGLISH).format(new Date()));
        date.setText(new SimpleDateFormat("EEEE d MMMM", loc).format(new Date()));
    }

    /** صورة السيارة: من واجهة السيارة نفسها لو وُجدت، وإلا الصورة المرفقة مع التطبيق. */
    private android.graphics.drawable.Drawable carImage() {
        try {
            Context lc = createPackageContext("com.zhonghong.launcher", Context.CONTEXT_INCLUDE_CODE | Context.CONTEXT_IGNORE_SECURITY);
            android.graphics.drawable.Drawable best = null;
            int bestArea = 0;
            for (String kind : new String[]{"drawable", "mipmap"}) {
                Class<?> r;
                try { r = lc.getClassLoader().loadClass("com.zhonghong.launcher.R$" + kind); } catch (Throwable e) { continue; }
                for (java.lang.reflect.Field fd : r.getFields()) {
                    String n = fd.getName().toLowerCase(Locale.ROOT);
                    if (!(n.contains("car") || n.contains("vehicle") || n.contains("gs8"))) continue;
                    try {
                        android.graphics.drawable.Drawable d = lc.getResources().getDrawable(fd.getInt(null), null);
                        int a = d.getIntrinsicWidth() * d.getIntrinsicHeight();
                        if (d.getIntrinsicWidth() >= 600 && a > bestArea) { best = d; bestArea = a; }
                    } catch (Throwable ignored) { }
                }
            }
            if (best != null) return best;
        } catch (Throwable ignored) { }
        return getResources().getDrawable(R.drawable.car_fallback, null);
    }

    // ---------- actions ----------

    /** CarPlay داخل النافذة: قمر قنبر يكلم الدنقل بنفسه بدل Autokit. */
    /** يشغّل CarPlay بالخلفية بدون ما يفتح النافذة (للأغاني والتحكم من بطاقة الوسائط). */
    private void startCarPlayBg() {
        if (dongle != null && dongle.isRunning()) return;
        startInWindow();
    }

    private boolean cpWanted;

    private void startInWindow() {
        if (dongle != null && dongle.isRunning()) return;
        cpWanted = true;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 6);
        if (CarlinkDongle.find(this) == null) { carplayStatus.setText(t("الدنقل غير موصول", "Dongle not connected")); return; }
        try { ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).killBackgroundProcesses(AUTOKIT); } catch (Throwable ignored) { }
        boolean show = cpShown();
        if (show) { cpView.setVisibility(View.VISIBLE); cpView.setAlpha(0f); } // نخفي آخر صورة قديمة لين توصل صورة جديدة
        carplayStatus.setText(t("جاري الاتصال بالدنقل…", "Connecting to dongle…"));
        if (show) armCpWatch(15000);
        cpView.post(() -> {
            // بالخلفية ما نحتاج سطح عرض: الصوت والأغاني والأزرار فقط.
            boolean vis = cpShown();
            android.graphics.SurfaceTexture st = vis ? cpView.getSurfaceTexture() : null;
            if ((vis && st == null) || cpView.getWidth() == 0) { cpView.postDelayed(this::startInWindow, 400); return; }
            // نطلب من CarPlay صورة أكبر من المربع ثم نصغّرها، فتصغر الأيقونات وتصير أوضح.
            int pw = Math.max(1, cpView.getWidth()), ph = Math.max(1, cpView.getHeight());
            int cw = prefs.getInt("cpWidth", 0);
            float sc = cw > 0 ? cw / (float) pw : 1f;
            int w = Math.round(pw * sc) & ~1, h = Math.round(ph * sc) & ~1;
            if (st != null) st.setDefaultBufferSize(w, h);
            dongle = new CarlinkDongle(this, w, h, prefs.getInt("cpDpi", 160), new CarlinkDongle.Ui() {
                @Override public void status(String s) {
                    ui.post(() -> {
                        if (!s.isEmpty()) carplayStatus.setText(s);
                        // لو انقطع والنافذة ما زالت على CarPlay: نعيد الاتصال تلقائياً.
                        if (s.startsWith("انقطع") && cpWanted) {
                            cpOverlay.setVisibility(View.VISIBLE);
                            carplayStatus.setText("انقطع الاتصال… أعيد الاتصال");
                            ui.postDelayed(() -> { if (cpWanted) { dongle = null; startInWindow(); } }, 2500);
                        }
                    });
                }
                @Override public void videoStarted() { ui.post(() -> {
                    cpRetries = 0;
                    ui.removeCallbacks(cpWatch);
                    fitVideo();
                    cpView.setAlpha(1f);
                    if (cpShown()) cpOverlay.setVisibility(View.GONE);
                }); }
                @Override public void media(String json) { ui.post(() -> onMediaJson(json)); }
                @Override public void cover(byte[] jpeg) {
                    android.graphics.Bitmap bm = null;
                    try { bm = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length); } catch (Throwable ignored) { }
                    final android.graphics.Bitmap b = bm;
                    if (b != null) ui.post(() -> { songCover = b; showMedia(); });
                }
            });
            dongle.night = cpNight();
            dongle.boxMic = "box".equals(prefs.getString("micSrc", "car"));
            dongle.preferredSource = prefs.getInt("micSource", -1);
            dongle.echoSup = prefs.getBoolean("echoSup", true);
            dongle.takeFocus = !"bt".equals(src());
            applyCallPrefs();
            dongle.takeFocus = !"bt".equals(src());
            dongle.start(st != null ? surfaceFor(st) : null);
        });
    }

    private android.view.Surface cpSurface;
    private android.graphics.SurfaceTexture cpSurfaceSt;

    private android.view.Surface surfaceFor(android.graphics.SurfaceTexture st) {
        if (st != cpSurfaceSt || cpSurface == null) { cpSurfaceSt = st; cpSurface = new android.view.Surface(st); }
        return cpSurface;
    }

    /** يرجّع صورة CarPlay للنافذة لما يكون شغّال بالخلفية. */
    private void attachVideo() {
        if (dongle == null || !dongle.isRunning() || !cpShown()) return;
        android.graphics.SurfaceTexture st = cpView.getSurfaceTexture();
        if (st == null) { cpView.postDelayed(this::attachVideo, 200); return; }
        st.setDefaultBufferSize(dongle.width(), dongle.height());
        dongle.setSurface(surfaceFor(st));
    }

    private void stopInWindow() {
        cpWanted = false;
        if (dongle != null) dongle.stop();
        dongle = null;
        cpView.setVisibility(View.INVISIBLE);
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(volRx); } catch (Throwable ignored) { }
        try { unregisterReceiver(usbRx); } catch (Throwable ignored) { }
        try { unregisterReceiver(dkhRx); } catch (Throwable ignored) { }
        if (usbP != null) usbP.stop();
        if (dongle != null) dongle.stop();
        super.onDestroy();
    }

    private void openCarPlay() {
        if (dongle != null && dongle.isRunning()) { stopInWindow(); showIdle(); }
        if (!launch(AUTOKIT)) carplayStatus.setText(t("تطبيق Autokit غير مثبت", "Autokit is not installed"));
    }

    private boolean launch(String pkg) {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Throwable e) { return false; }
    }

    private String findPkg(String needle) {
        try {
            for (ApplicationInfo a : getPackageManager().getInstalledApplications(0))
                if (a.packageName.toLowerCase(Locale.ROOT).contains(needle)
                        && getPackageManager().getLaunchIntentForPackage(a.packageName) != null) return a.packageName;
        } catch (Throwable ignored) { }
        return null;
    }

    /** ملك الصحراء: نبحث عن التطبيق المثبت في السيارة باسمه. */
    private String findDesertKing() {
        try {
            PackageManager pm = getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo r : pm.queryIntentActivities(q, 0)) {
                String label = String.valueOf(r.loadLabel(pm)).toLowerCase(Locale.ROOT);
                String pkg = r.activityInfo.packageName.toLowerCase(Locale.ROOT);
                if (label.contains("الصحراء") || label.contains("desert") || pkg.contains("desert") || pkg.contains("shuwaikhat"))
                    return r.activityInfo.packageName;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private void openDesertKing() {
        String p = findDesertKing();
        if (p == null || !launch(p))
            new AlertDialog.Builder(this, R.style.QDialog).setMessage(t("ما لقيت تطبيق ملك الصحراء مثبتاً في السيارة.", "Desert King app is not installed on the car."))
                    .setPositiveButton(t("تم", "OK"), null).show();
    }

    private final TextView[] srcChips = new TextView[4];
    private TextView mediaDiag;
    private LinearLayout mediaExtra, mediaNow, mediaKeys;
    private TextView wIcon, wTemp, wDesc, wMore;
    private Weather weather;
    private long weatherTry;

    private void showWeather(Weather w) {
        if (wTemp == null || w == null) return;
        boolean has = !Double.isNaN(w.temp);
        wIcon.setText(w.icon());
        wTemp.setText(has ? Math.round(w.temp) + "°" : "—");
        String d = w.text(en());
        if (!w.place.isEmpty()) d = d.isEmpty() ? w.place : d + "  ·  " + w.place;
        wDesc.setText(has ? d : "no-location".equals(w.error) ? t("أنتظر موقع السيارة…", "Waiting for location…") : t("يحتاج إنترنت (نقطة اتصال الجوال)", "Needs internet (phone hotspot)"));
        StringBuilder m = new StringBuilder();
        if (!Double.isNaN(w.hi)) m.append("↑ ").append(Math.round(w.hi)).append("°   ↓ ").append(Math.round(w.lo)).append("°");
        if (!Double.isNaN(w.wind)) m.append("   💨 ").append(Math.round(w.wind)).append(t(" كم/س", " km/h"));
        if (w.humidity >= 0) m.append("   💧 ").append(w.humidity).append("%");
        if (w.at > 0 && System.currentTimeMillis() - w.at > 90 * 60000L)
            m.append("\n").append(t("آخر تحديث ", "Updated ")).append(new SimpleDateFormat("h:mm", Locale.ENGLISH).format(new Date(w.at)));
        wMore.setText(m.toString());
    }

    /** يحدّث الطقس كل نص ساعة، أو فوراً لو ضغطت على البطاقة. */
    private void refreshWeather(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - weatherTry < 30 * 60000L) return;
        weatherTry = now;
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, 8);
            return;
        }
        if (force && wDesc != null) wDesc.setText(t("يحدّث…", "Updating…"));
        bg.post(() -> { Weather w = Weather.fetch(this); ui.post(() -> { if (!Double.isNaN(w.temp)) weather = w; showWeather(w); }); });
    }

    /** البطاقة مختصرة (المصادر والصوت فقط) لما يكون CarPlay هو المصدر ونافذته ظاهرة: أغانيه تتحكم فيها من نافذته. */
    private void compactCard(boolean c) {
        // نخفيها بدون ما تنشال، عشان يبقى طول البطاقة ثابت.
        int v = c ? View.INVISIBLE : View.VISIBLE;
        mediaKeys.setVisibility(v);
        mediaTime.setVisibility(v);
        mediaExtra.setVisibility(v);
        if (c) mediaProg.setVisibility(View.INVISIBLE);
    }
    private String lastExtra = "";
    private UsbPlayer usbP;
    private CarRadio radio;
    private boolean radioPaused;

    private String src() { return prefs.getString("mediaSrc", "carplay"); }

    private UsbPlayer usb() {
        if (usbP == null) {
            usbP = new UsbPlayer(this);
            usbP.setListener(this::showMedia);
        }
        return usbP;
    }

    private CarRadio radio() {
        if (radio == null) radio = new CarRadio(this);
        return radio;
    }

    /** تبديل المصدر: نوقف اللي كان شغّال عشان ما يتداخل الصوت. */
    private void selectSource(String key) {
        String old = src();
        prefs.edit().putString("mediaSrc", key).apply();
        if ("usb".equals(old) && !"usb".equals(key) && usbP != null) usbP.pause();
        if ("radio".equals(old) && !"radio".equals(key) && radio != null) radio.toggle(true);
        if ("carplay".equals(old) && !"carplay".equals(key) && dongle != null && dongle.isRunning()) dongle.mediaCommand(202);
        if (dongle != null) dongle.setTakeFocus(!"bt".equals(key));
        if ("bt".equals(key)) reviveBt(true);
        if ("bt".equals(old) && !"bt".equals(key)) { if (bt == null) bt = new BtMusic(this); if (bt.playPause(true)) btPaused = true; }
        switch (key) {
            case "carplay": startCarPlayBg(); break;
            case "radio": radio().connect(); radio.toggle(false); radioPaused = false; break;
            case "usb":
                if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, 7);
                if (usb().tracks.isEmpty()) usb().scan();
                break;
        }
        showMedia();
    }

    private TextView extraBtn(String label, View.OnClickListener l) {
        TextView tv = text(label, 15, cAccent, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(6), dp(10), dp(6), dp(10));
        tv.setBackground(outlined(0, cAccent & 0x88FFFFFF, 14));
        tv.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void buildExtra(String s) {
        mediaExtra.removeAllViews();
        if ("usb".equals(s)) {
            UsbPlayer u = usb();
            mediaExtra.addView(extraBtn(u.shuffle ? "🔀 " + t("عشوائي", "Shuffle") : "➡ " + t("بالترتيب", "In order"), v -> u.setShuffle(!u.shuffle)));
            mediaExtra.addView(extraBtn(u.repeat == 0 ? "🔁 " + t("الكل", "All") : u.repeat == 1 ? "🔂 " + t("الأغنية", "One") : "⏹ " + t("بدون", "Off"), v -> u.cycleRepeat()));
            mediaExtra.addView(extraBtn("📂 " + t("القائمة", "List"), v -> usbList()));
            mediaExtra.addView(extraBtn("⟳", v -> u.scan()));
        } else if ("bt".equals(s)) {
            mediaExtra.addView(extraBtn("📱 " + t("الكل", "All"), v -> btAll()));
            mediaExtra.addView(extraBtn("🔊 " + t("فحص الصوت", "Audio check"), v -> btAudioCheck()));
            mediaExtra.addView(extraBtn("ⓘ", v -> {
                if (bt == null) { bt = new BtMusic(this); bt.connect(); }
                android.widget.ScrollView sv = new android.widget.ScrollView(this);
                TextView tv = new TextView(this);
                tv.setTextColor(cText);
                tv.setTextSize(13);
                tv.setTextIsSelectable(true);
                tv.setPadding(dp(20), dp(10), dp(20), dp(10));
                StringBuilder ev = new StringBuilder();
                synchronized (bt.events) { for (String e : bt.events) ev.append(e).append('\n'); }
                tv.setText(t("— القيم —\n", "— Values —\n") + bt.values() + "\n" + t("— الأحداث (شغّل/وقّف أغنية من الجوال ثم افتح هذي النافذة) —\n", "— Events —\n") + (ev.length() == 0 ? "—\n" : ev)
                        + "\n" + t("— الثوابت —\n", "— Constants —\n") + t("يجمعها…", "Loading…"));
                bg.post(() -> { String k = bt.constants(); ui.post(() -> tv.setText(tv.getText().toString().replace(t("يجمعها…", "Loading…"), k.isEmpty() ? "—" : k))); });
                sv.addView(tv);
                new AlertDialog.Builder(this, R.style.QDialog)
                        .setTitle(t("خدمة البلوتوث", "Bluetooth service")).setView(sv)
                        .setPositiveButton(t("تم", "OK"), null).show();
            }));
        } else if ("radio".equals(s)) {
            mediaExtra.addView(extraBtn("FM / AM", v -> { radio().switchBand(); showMedia(); }));
            mediaExtra.addView(extraBtn("🔍 " + t("بحث", "Scan"), v -> { radio().scan(); showMedia(); }));
            mediaExtra.addView(extraBtn("📻 " + t("الراديو", "Radio app"), v -> openRadioApp()));
            mediaExtra.addView(extraBtn("ⓘ", v -> new AlertDialog.Builder(this, R.style.QDialog)
                    .setTitle(t("خدمة الراديو", "Radio service")).setMessage(radio().methodList() + "\n\n" + radio().where)
                    .setPositiveButton(t("تم", "OK"), null).show()));
        }
    }

    /** يفتح شاشة البلوتوث الأصلية في السيارة (للربط بجوال جديد). */
    /** كل الأجهزة المربوطة بالسيارة: المتصل عليه ✓، والضغط على جهاز يتصل فيه. */
    private void btAll() {
        if (bt == null) { bt = new BtMusic(this); bt.connect(); }
        List<String[]> ds = bt.zhDevices();
        if (ds.isEmpty()) for (android.bluetooth.BluetoothDevice d : btl().paired()) ds.add(new String[]{BtLink.name(d), d.getAddress()});
        String curName = bt.deviceName(), curAddr = bt.connectedAddress();
        if (ds.isEmpty()) {
            new AlertDialog.Builder(this, R.style.QDialog)
                    .setTitle(t("الأجهزة", "Devices"))
                    .setMessage(t("ما قدرت أقرأ قائمة الأجهزة من السيارة.\n\n", "Couldn't read the device list.\n\n") + "getDevices = " + bt.get("getDevices"))
                    .setPositiveButton(t("بلوتوث السيارة", "Car Bluetooth"), (d, w) -> openBtApp())
                    .setNegativeButton(t("إغلاق", "Close"), null).show();
            return;
        }
        String[] items = new String[ds.size()];
        for (int i = 0; i < ds.size(); i++) {
            boolean on = (!curAddr.isEmpty() && curAddr.equalsIgnoreCase(ds.get(i)[1])) || (!curName.isEmpty() && curName.equals(ds.get(i)[0]));
            // علامة الاتجاه تخلي السطر يبدأ من اليمين حتى لو اسم الجهاز إنجليزي.
            items[i] = (en() ? "" : "\u200F") + (on ? "✓  " : "○  ") + "\u2068" + ds.get(i)[0] + "\u2069" + (on ? t("   — متصل", "   — connected") : t("   — غير متصل", "   — not connected"));
        }
        new AlertDialog.Builder(this, R.style.QDialog)
                .setTitle(t("الأجهزة المربوطة بالسيارة", "Paired devices"))
                .setItems(items, (d, i) -> {
                    String[] dv = ds.get(i);
                    boolean ok = bt.connectTo(dv[1]);
                    Toast.makeText(this, ok ? t("يتصل بـ ", "Connecting to ") + dv[0] + "…" : t("ما قدرت أتصل: ", "Couldn't connect: ") + bt.info, Toast.LENGTH_LONG).show();
                    ui.postDelayed(this::showMedia, 4000);
                })
                .setNeutralButton(t("بلوتوث السيارة", "Car Bluetooth"), (d, w) -> openBtApp())
                .setNegativeButton(t("إغلاق", "Close"), null).show();
    }

    /**
     * يرجّع صوت بلوتوث السيارة. السبب: لما تطبيق يمسك صوت السيارة، خدمة البلوتوث تكتم نفسها
     * وما ترجع إلا إذا طلبت الصوت من جديد. نتركه نحن، نرسل «تشغيل»، ولو لزم نفتح مشغّل
     * بلوتوث السيارة لحظة (هو اللي يطلب الصوت وينشّط المصدر) ونرجع لقمر قنبر.
     */
    private void reviveBt(boolean openApp) {
        if (dongle != null) dongle.setTakeFocus(false);
        if (bt == null) { bt = new BtMusic(this); bt.connect(); }
        bg.post(() -> { try { bt.cmd(19); } catch (Throwable ignored) { } });
        if (!openApp) return;
        Intent mi = btMusicIntent();
        if (mi == null) return;
        try {
            startActivity(mi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            ui.postDelayed(() -> {
                try { bt.cmd(19); } catch (Throwable ignored) { }
                startActivity(new Intent(this, DashboardActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            }, 1500);
        } catch (Throwable ignored) { }
    }

    /** مشغّل موسيقى البلوتوث في نظام السيارة (نشاط فيه music/a2dp في حزم البلوتوث). */
    private Intent btMusicIntent() {
        String saved = prefs.getString("btMusicAct", "");
        if (saved.contains("/")) { String[] p = saved.split("/", 2); return new Intent().setClassName(p[0], p[1]); }
        try {
            for (android.content.pm.PackageInfo pi : getPackageManager().getInstalledPackages(PackageManager.GET_ACTIVITIES)) {
                String pk = pi.packageName.toLowerCase(Locale.ROOT);
                if (pi.activities == null || !(pk.contains("bluetooth") || pk.contains("btmusic") || pk.contains(".bt") || pk.contains("music") || pk.contains("media"))) continue;
                for (android.content.pm.ActivityInfo a : pi.activities) {
                    String n = a.name.toLowerCase(Locale.ROOT);
                    if (!a.exported) continue;
                    boolean btPkg = pk.contains("bluetooth") || pk.contains("bt");
                    if ((btPkg && (n.contains("music") || n.contains("a2dp") || n.contains("media"))) || n.contains("btmusic") || n.contains("bluetoothmusic") || n.contains("a2dp")) {
                        prefs.edit().putString("btMusicAct", pi.packageName + "/" + a.name).apply();
                        return new Intent().setClassName(pi.packageName, a.name);
                    }
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** فحص صوت البلوتوث: وش اللي ماسك الصوت ووش حالة البلوتوث، مع أزرار الإصلاح. */
    private void btAudioCheck() {
        if (bt == null) { bt = new BtMusic(this); bt.connect(); }
        TextView tv = text("", 14, cText, false);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(22), dp(8), dp(22), dp(8));
        Runnable fill = () -> {
            AudioManager am = audio();
            StringBuilder sb = new StringBuilder();
            sb.append("CarPlay: ").append(dongle == null ? t("غير متصل", "off") : dongle.focusState()).append('\n');
            sb.append(t("صوت وسائط شغّال في النظام: ", "Music active: ")).append(am.isMusicActive() ? "✓" : "✗").append('\n');
            sb.append(t("مستوى الوسائط: ", "Music vol: ")).append(am.getStreamVolume(AudioManager.STREAM_MUSIC)).append('/').append(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
                    .append(Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC) ? t("  (مكتوم!)", "  (muted!)") : "").append('\n');
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    StringBuilder pl = new StringBuilder();
                    for (android.media.AudioPlaybackConfiguration pc : am.getActivePlaybackConfigurations())
                        pl.append(" ").append(pc.getAudioAttributes().getUsage());
                    sb.append(t("مشغّلات نشطة (نوع): ", "Active players: ")).append(pl.length() == 0 ? "—" : pl.toString()).append('\n');
                }
            } catch (Throwable ignored) { }
            sb.append(t("بلوتوث: ", "BT: ")).append(bt.deviceName()).append('\n');
            sb.append("A2DP = ").append(bt.get("getA2dpState")).append("   play = ").append(bt.get("getPlayState")).append('\n');
            Intent mi = btMusicIntent();
            sb.append(t("مشغّل بلوتوث السيارة: ", "Car BT player: ")).append(mi == null ? "✗" : mi.getComponent().getShortClassName());
            tv.setText(sb.toString());
        };
        fill.run();
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tv);
        AlertDialog d = new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("فحص صوت البلوتوث", "Bluetooth audio check")).setView(sv)
                .setPositiveButton(t("إصلاح الصوت", "Fix audio"), null)
                .setNeutralButton(t("فتح مشغّل السيارة", "Open car player"), null)
                .setNegativeButton(t("إغلاق", "Close"), null).show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> { reviveBt(false); ui.postDelayed(fill, 800); });
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { d.dismiss(); reviveBt(true); });
    }

    private void openBtApp() {
        try {
            Intent li = getPackageManager().getLaunchIntentForPackage("com.zhonghong.bluetooth");
            if (li != null) { startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; }
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo r : getPackageManager().queryIntentActivities(q, 0)) {
                String p = r.activityInfo.packageName.toLowerCase(Locale.ROOT), n = r.activityInfo.name.toLowerCase(Locale.ROOT);
                if (p.contains("bluetooth") || p.contains(".bt") || n.contains("bluetooth")) {
                    startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                            .setClassName(r.activityInfo.packageName, r.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return;
                }
            }
            startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) { }
    }

    /** يفتح تطبيق الراديو الأصلي في السيارة. */
    private void openRadioApp() {
        try {
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo r : getPackageManager().queryIntentActivities(q, 0)) {
                String p = r.activityInfo.packageName.toLowerCase(Locale.ROOT), n = r.activityInfo.name.toLowerCase(Locale.ROOT);
                if (p.contains("radio") || n.contains("radio")) {
                    startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                            .setClassName(r.activityInfo.packageName, r.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return;
                }
            }
            Toast.makeText(this, t("ما لقيت تطبيق الراديو", "Radio app not found"), Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) { }
    }

    /** قائمة أغاني الفلاش مع بحث، والضغط على أغنية يشغّلها. */
    private void usbList() {
        UsbPlayer u = usb();
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        android.widget.EditText q = new android.widget.EditText(this);
        q.setHint(t("ابحث عن أغنية…", "Search…"));
        q.setTextColor(cText);
        q.setHintTextColor(cSub);
        v.addView(q);
        android.widget.ListView lv = new android.widget.ListView(this);
        List<Integer> shown = new ArrayList<>();
        List<String> names = new ArrayList<>();
        android.widget.ArrayAdapter<String> ad = new android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, names) {
            @Override public View getView(int pos, View cv, ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, cv, parent);
                tv.setTextColor(shown.get(pos) == u.idx ? cAccent : cText);
                tv.setTextSize(17);
                return tv;
            }
        };
        Runnable filter = () -> {
            shown.clear(); names.clear();
            String k = q.getText().toString().trim().toLowerCase(Locale.ROOT);
            for (int i = 0; i < u.tracks.size(); i++) {
                java.io.File fl = u.tracks.get(i);
                String nm = fl.getName().replaceAll("\\.[^.]+$", "");
                String folder = fl.getParentFile() != null ? fl.getParentFile().getName() : "";
                if (!k.isEmpty() && !(nm + " " + folder).toLowerCase(Locale.ROOT).contains(k)) continue;
                shown.add(i);
                names.add((i == u.idx ? "▶ " : "") + nm + "   ·  " + folder);
            }
            ad.notifyDataSetChanged();
        };
        filter.run();
        lv.setAdapter(ad);
        v.addView(lv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(560)));
        AlertDialog d = new AlertDialog.Builder(this, R.style.QDialog)
                .setTitle(t("أغاني الفلاش", "USB songs") + " (" + u.tracks.size() + ")").setView(v)
                .setNegativeButton(t("إغلاق", "Close"), null).create();
        lv.setOnItemClickListener((p, iv, pos, id) -> { u.play(shown.get(pos)); d.dismiss(); });
        q.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence a, int b, int c, int e) { }
            @Override public void onTextChanged(CharSequence a, int b, int c, int e) { filter.run(); }
            @Override public void afterTextChanged(android.text.Editable e) { }
        });
        d.show();
        int sel = shown.indexOf(u.idx);
        if (sel > 2) lv.setSelection(sel - 2);
    }
    private boolean btPaused;
    private BtMusic bt;
    private BtLink btl;

    private BtLink btl() { if (btl == null) btl = new BtLink(this); return btl; }

    /** قائمة الأجوال المربوطة بالسيارة: الضغط على جوال يربطه، والمتصل عليه ✓. */
    private void btDevices() {
        BtLink l = btl();
        List<android.bluetooth.BluetoothDevice> ds = l.paired();
        String[] items = new String[ds.size()];
        for (int i = 0; i < ds.size(); i++) items[i] = (l.isConnected(ds.get(i)) ? "✓  " : "      ") + BtLink.name(ds.get(i));
        new AlertDialog.Builder(this, R.style.QDialog)
                .setTitle(t("الأجوال المربوطة بالسيارة", "Paired phones"))
                .setItems(items, (d, i) -> {
                    android.bluetooth.BluetoothDevice dv = ds.get(i);
                    boolean ok = l.isConnected(dv) ? l.disconnect(dv) && l.connect(dv) : l.connect(dv);
                    if (!ok) { if (bt == null) bt = new BtMusic(this); ok = bt.connectTo(dv.getAddress()); }
                    if (!ok) openBtApp();
                    Toast.makeText(this, ok ? t("يربط ", "Connecting ") + BtLink.name(dv) + "…" : t("ما قدرت أربطه: ", "Couldn't connect: ") + l.info, Toast.LENGTH_LONG).show();
                    ui.postDelayed(this::showMedia, 4000);
                })
                .setNeutralButton(t("بلوتوث السيارة", "Car Bluetooth"), (d, w) -> openBtApp())
                .setNegativeButton(t("إغلاق", "Close"), null).show();
    }
    private TextView coverText;

    private boolean srcIsCp() { return "carplay".equals(src()); }

    // ---------- بطاقة المكالمات ----------
    private TextView callStatus;
    private LinearLayout callBody;
    private TextView[] callChips = new TextView[2];
    private boolean callOpen;

    private String callRoute() { return prefs.getString("callRoute", "cp"); }

    private LinearLayout callsCard() {
        LinearLayout c = card(null);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(text("📞  " + t("المكالمات", "Calls"), 18, cText, true));
        callStatus = text("", 14, cSub, false);
        callStatus.setPadding(dp(10), 0, dp(10), 0);
        head.addView(callStatus, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView gear = text(callOpen ? "⌃" : "⚙", 22, cAccent, true);
        gear.setPadding(dp(10), dp(2), dp(4), dp(2));
        gear.setOnClickListener(v -> { callOpen = !callOpen; gear.setText(callOpen ? "⌃" : "⚙"); fillCallBody(); });
        head.addView(gear);
        c.addView(head);
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, dp(10), 0, 0);
        String[][] r = {{"CarPlay", "cp"}, {t("السيارة", "Car"), "car"}};
        for (int i = 0; i < 2; i++) {
            final String k = r[i][1];
            TextView tv = text(r[i][0], 16, cText, true);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(4), dp(10), dp(4), dp(10));
            tv.setSingleLine(true);
            tv.setOnClickListener(v -> { prefs.edit().putString("callRoute", k).apply(); showCallChips(); fillCallBody(); applyCallPrefs(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            row.addView(tv, lp);
            callChips[i] = tv;
        }
        c.addView(row);
        callBody = new LinearLayout(this);
        callBody.setOrientation(LinearLayout.VERTICAL);
        c.addView(callBody);
        showCallChips();
        fillCallBody();
        updateCallStatus();
        return c;
    }

    private void showCallChips() {
        String k = callRoute();
        for (int i = 0; i < 2; i++) {
            boolean on = (i == 0) == "cp".equals(k);
            callChips[i].setBackground(on ? round(cAccent, 14) : outlined(0, cSub & 0x66FFFFFF, 14));
            callChips[i].setTextColor(on ? 0xFF141821 : cSub);
        }
    }

    private void applyCallPrefs() {
        if (dongle == null) return;
        dongle.micGainLive = prefs.getFloat("micGain", 2.0f);
        dongle.echoLevel = prefs.getInt("echoLevel", 50);
        dongle.echoSup = dongle.echoLevel > 0;
        dongle.callVol = prefs.getInt("cpCallVol", 100) / 100f;
        dongle.applyCallVol();
    }

    private void fillCallBody() {
        callBody.removeAllViews();
        boolean cp = "cp".equals(callRoute());
        if (!callOpen) {
            TextView h = text(cp ? t("المايك من السيارة عبر قمر قنبر، والصدى يعالجه التطبيق", "Car mic via the app")
                    : t("أثناء المكالمة اختر اسم السيارة من زر الصوت 🔈 في الآيفون", "During a call, pick the car in the iPhone audio menu"), 13, cSub, false);
            h.setPadding(0, dp(8), 0, 0);
            callBody.addView(h);
            if (!cp) callBody.addView(carCallButtons());
            return;
        }
        if (cp) {
            int g = Math.round(prefs.getFloat("micGain", 2.0f) * 10);
            callBody.addView(slider("🎤 " + t("قوة صوتك عند المتصل", "Your voice level"), 5, 40, g, v -> "×" + (v / 10f),
                    v -> { prefs.edit().putFloat("micGain", v / 10f).apply(); applyCallPrefs(); }));
            callBody.addView(slider("🔇 " + t("كتم بقايا الصدى", "Residual echo"), 0, 100, prefs.getInt("echoLevel", 50), v -> v == 0 ? t("مطفأ", "Off") : v + "%",
                    v -> { prefs.edit().putInt("echoLevel", v).apply(); applyCallPrefs(); }));
            callBody.addView(slider("🔊 " + t("صوت المتصل", "Caller volume"), 20, 100, prefs.getInt("cpCallVol", 100), v -> v + "%",
                    v -> { prefs.edit().putInt("cpCallVol", v).apply(); applyCallPrefs(); }));
        } else {
            AudioManager am = audio();
            int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL));
            callBody.addView(slider("🔊 " + t("صوت المتصل", "Caller volume"), 0, max, am.getStreamVolume(AudioManager.STREAM_VOICE_CALL), v -> v + "/" + max,
                    v -> { try { audio().setStreamVolume(AudioManager.STREAM_VOICE_CALL, v, 0); } catch (Throwable ignored) { } }));
            TextView n = text("🎤 " + t("قوة مايك السيارة: يتحكم فيها نظام السيارة، أبحث عن إعداده", "Car mic gain: controlled by the car; still searching"), 13, cSub, false);
            n.setPadding(0, dp(10), 0, 0);
            callBody.addView(n);
            callBody.addView(carCallButtons());
        }
    }

    private View carCallButtons() {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(0, dp(10), 0, 0);
        String[][] b = {{"✆ " + t("رد", "Answer"), "29"}, {"✕ " + t("إنهاء", "Hang up"), "30"}};
        for (String[] x : b) {
            TextView tv = text(x[0], 16, cText, true);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, dp(9), 0, dp(9));
            tv.setBackground(outlined(0, "29".equals(x[1]) ? 0xFF3DDC84 : 0xFFE5484D, 14));
            final int code = Integer.parseInt(x[1]);
            tv.setOnClickListener(v -> bg.post(() -> { if (bt != null) bt.cmd(code); }));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            r.addView(tv, lp);
        }
        return r;
    }

    private View slider(String label, int min, int max, int val, java.util.function.IntFunction<String> fmt, java.util.function.IntConsumer on) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(10), 0, 0);
        LinearLayout top = new LinearLayout(this);
        top.addView(text(label, 14, cText, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView vt = text(fmt.apply(val), 14, cAccent, true);
        top.addView(vt);
        box.addView(top);
        android.widget.SeekBar sb = new android.widget.SeekBar(this);
        sb.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, val - min)));
        sb.setProgressTintList(android.content.res.ColorStateList.valueOf(cAccent));
        sb.setThumbTintList(android.content.res.ColorStateList.valueOf(cAccent));
        sb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(cSub & 0x55FFFFFF));
        sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int p, boolean user) { if (!user) return; vt.setText(fmt.apply(p + min)); on.accept(p + min); }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) { }
        });
        box.addView(sb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        return box;
    }

    private void updateCallStatus() {
        if (callStatus == null) return;
        String s;
        if ("cp".equals(callRoute())) {
            s = dongle == null ? t("CarPlay غير متصل", "CarPlay off")
                    : dongle.inCall() ? "● " + t("مكالمة جارية", "In call") : dongle.micOn() ? "● " + t("المساعد يسمع", "Assistant listening") : t("جاهز", "Ready");
        } else {
            String st = null;
            try { if (bt != null) st = bt.get("getCallState"); } catch (Throwable ignored) { }
            s = st == null || st.isEmpty() ? t("بلوتوث السيارة", "Car Bluetooth") : t("الحالة: ", "State: ") + st;
        }
        callStatus.setText(s);
    }

    private TextView curSrcChip;
    private long btNameAt;
    private String btNameCache = "";

    /**
     * اسم الجوال المتصل ببلوتوث السيارة. نجرب كل المصادر بالترتيب: بروفايلات أندرويد، خدمة السيارة،
     * قائمة أجهزة السيارة، ثم الأجهزة المقترنة اللي متصلة فعلاً. ونحفظ آخر اسم.
     */
    private String btName() {
        long now = System.currentTimeMillis();
        if (now - btNameAt < 3000) return btNameCache;
        btNameAt = now;
        String n = "";
        try { n = btl().currentName(); } catch (Throwable ignored) { }
        if (n.isEmpty() && bt != null) try { n = bt.deviceName(); } catch (Throwable ignored) { }
        if (n.isEmpty() && bt != null) {
            try {
                String addr = bt.connectedAddress();
                for (String[] d : bt.zhDevices()) if (!addr.isEmpty() && addr.equalsIgnoreCase(d[1])) { n = d[0]; break; }
            } catch (Throwable ignored) { }
        }
        if (n.isEmpty()) {
            try {
                android.bluetooth.BluetoothAdapter ad = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
                if (ad != null) for (android.bluetooth.BluetoothDevice d : ad.getBondedDevices()) {
                    Object c = d.getClass().getMethod("isConnected").invoke(d);
                    if (Boolean.TRUE.equals(c)) { n = d.getName() != null ? d.getName() : d.getAddress(); break; }
                }
            } catch (Throwable ignored) { }
        }
        if (n.isEmpty() && bt != null) {
            // الخدمة تقول متصل لكن ما عطت اسم: نعرض آخر اسم معروف
            String st = bt.get("getConnectState").toLowerCase(Locale.ROOT), a2 = bt.get("getA2dpState").toLowerCase(Locale.ROOT);
            boolean on = st.contains("connected") && !st.contains("disconnected") || st.trim().equals("2") || a2.contains("connected") && !a2.contains("disconnected") || a2.trim().equals("2");
            if (on) n = prefs.getString("lastBtName", t("جوال متصل", "Phone connected"));
        }
        if (!n.isEmpty() && !n.equals(prefs.getString("lastBtName", ""))) prefs.edit().putString("lastBtName", n).apply();
        btNameCache = n;
        return n;
    }

    private String srcLabel(String k) {
        switch (k) {
            case "bt": return "🎧  " + t("بلوتوث", "Bluetooth");
            case "radio": return "📻  " + t("راديو", "Radio");
            case "usb": return "💾  USB";
            default: return "▶  CarPlay";
        }
    }

    /** نافذة اختيار نوع الوسائط. */
    private void pickSource() {
        final String[] keys = {"carplay", "bt", "radio", "usb"};
        String sk = src();
        String[] items = new String[keys.length];
        int sel = 0;
        for (int i = 0; i < keys.length; i++) { items[i] = srcLabel(keys[i]); if (keys[i].equals(sk)) sel = i; }
        new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("نوع الوسائط", "Media source"))
                .setSingleChoiceItems(items, sel, (d, w) -> { d.dismiss(); if (!keys[w].equals(src())) selectSource(keys[w]); })
                .setNegativeButton(t("إلغاء", "Cancel"), null).show();
    }

    private TextView srcChip(String label, String key) {
        TextView tv = text(label, 15, cText, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        tv.setTextSize(16);
        tv.setPadding(dp(4), dp(10), dp(4), dp(10));
        tv.setSingleLine(true);
        if (key != null) tv.setOnClickListener(v -> selectSource(key));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView mediaSrc, mediaTitle, mediaArtist, mediaTime, volText;
    private android.widget.ImageView mediaCover;
    private android.widget.ProgressBar mediaProg;
    private android.widget.SeekBar volBar;
    private String songName = "", songArtist = "";
    private long songDur, songPos, songPosAt;
    private android.graphics.Bitmap songCover;

    private AudioManager audio() { return (AudioManager) getSystemService(Context.AUDIO_SERVICE); }

    /** مع CarPlay الأزرار تروح للجوال عبر الدنقل، وبدونه لمشغّل السيارة (البلوتوث). */
    private void mediaKey(int code) {
        String sk = src();
        if ("usb".equals(sk)) {
            UsbPlayer u = usb();
            if (code == KeyEvent.KEYCODE_MEDIA_NEXT) u.next(); else if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) u.prev(); else u.toggle();
            return;
        }
        if ("radio".equals(sk)) {
            CarRadio r = radio();
            if (code == KeyEvent.KEYCODE_MEDIA_NEXT) r.next(); else if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) r.prev();
            else { radioPaused = !radioPaused; r.toggle(radioPaused); }
            ui.postDelayed(this::showMedia, 600);
            return;
        }
        if (srcIsCp()) {
            if (dongle != null && dongle.isRunning())
                dongle.mediaCommand(code == KeyEvent.KEYCODE_MEDIA_PREVIOUS ? 205 : code == KeyEvent.KEYCODE_MEDIA_NEXT ? 204 : 203);
            else startCarPlayBg();
            return;
        }
        // أولاً: أوامر خدمة بلوتوث السيارة (CMD_NEXT/PREV/PLAY/PAUSE).
        if (bt == null) { bt = new BtMusic(this); bt.connect(); }
        boolean zh = code == KeyEvent.KEYCODE_MEDIA_NEXT ? bt.cmd(BtMusic.ZH_NEXT) : code == KeyEvent.KEYCODE_MEDIA_PREVIOUS ? bt.cmd(BtMusic.ZH_PREV) : bt.cmd(btPaused ? BtMusic.ZH_PLAY : BtMusic.ZH_PAUSE);
        if (zh) { if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) btPaused = !btPaused; ui.postDelayed(() -> { bt.cmd(BtMusic.ZH_REQUEST_ID3); showMedia(); }, 700); return; }
        // ثانياً: أزرار AVRCP المباشرة للجوال المتصل.
        int av = code == KeyEvent.KEYCODE_MEDIA_NEXT ? 0x4B : code == KeyEvent.KEYCODE_MEDIA_PREVIOUS ? 0x4C : (btPaused ? 0x44 : 0x46);
        if (btl().pass(av)) { if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) btPaused = !btPaused; showMedia(); return; }
        // ثانياً: خدمة البلوتوث في السيارة نفسها.
        if (bt == null) bt = new BtMusic(this);
        boolean done = code == KeyEvent.KEYCODE_MEDIA_NEXT ? bt.next() : code == KeyEvent.KEYCODE_MEDIA_PREVIOUS ? bt.prev() : bt.playPause(!btPaused);
        if (done) { if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) btPaused = !btPaused; showMedia(); return; }
        // مشغّل البلوتوث في السيارة ما يفهم «تشغيل/إيقاف» بزر واحد، فنبدّل بين إيقاف وتشغيل.
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) { btPaused = !btPaused; code = btPaused ? KeyEvent.KEYCODE_MEDIA_PAUSE : KeyEvent.KEYCODE_MEDIA_PLAY; }
        final int kc = code;
        AudioManager am = audio();
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        // احتياط: نرسل زر الوسائط مباشرة لكل تطبيق في السيارة يستقبله (مشغّل البلوتوث).
        try {
            Intent q = new Intent(Intent.ACTION_MEDIA_BUTTON);
            for (ResolveInfo r : getPackageManager().queryBroadcastReceivers(q, 0)) {
                if (r.activityInfo == null || getPackageName().equals(r.activityInfo.packageName)) continue;
                for (int a : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                    Intent i = new Intent(Intent.ACTION_MEDIA_BUTTON).setClassName(r.activityInfo.packageName, r.activityInfo.name)
                            .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(a, kc));
                    sendBroadcast(i);
                }
            }
        } catch (Throwable ignored) { }
    }

    private View volKey(String s, int dir) {
        TextView tv = text(s, 26, cAccent, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(round(cCard2, 16));
        tv.setOnClickListener(v -> {
            try { audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0); } catch (Throwable ignored) { }
            showVolume();
        });
        tv.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(52)));
        return tv;
    }

    private TextView muteBtn;

    private void toggleMute() {
        try {
            AudioManager am = audio();
            int v = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (v > 0) {
                prefs.edit().putInt("volBeforeMute", v).apply();
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
            } else {
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int back = prefs.getInt("volBeforeMute", Math.max(1, max * 3 / 10));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(1, Math.min(max, back)), 0);
            }
        } catch (Throwable ignored) { }
        showVolume();
    }

    private void showVolume() {
        if (volBar == null) return;
        try {
            AudioManager am = audio();
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), v = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            volBar.setMax(max);
            volBar.setProgress(v);
            volText.setText(v == 0 ? t("🔇 الصوت مكتوم", "🔇 Muted") : "🔊 " + t("الصوت ", "Volume ") + v + " / " + max);
            if (muteBtn != null) {
                boolean m = v == 0;
                muteBtn.setText(m ? "🔇" : "🔊");
                muteBtn.setBackground(m ? round(cRed, 16) : outlined(cCard2, cAccent, 16));
                volBar.setAlpha(m ? 0.4f : 1f);
            }
        } catch (Throwable ignored) { }
    }

    private static String mmss(long ms) { long s = Math.max(0, ms / 1000); return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60); }

    private void showMedia() {
        if (mediaTitle == null) return;
        String sk = src();
        if (curSrcChip != null) {
            String lbl = srcLabel(sk);
            if ("bt".equals(sk)) { String bn = btName(); if (!bn.isEmpty()) lbl = "🎧  " + bn; }
            if (!lbl.contentEquals(curSrcChip.getText())) curSrcChip.setText(lbl);
            curSrcChip.setBackground(round(cAccent, 14));
            curSrcChip.setTextColor(0xFF141821);
        }
        String ek = sk + ("usb".equals(sk) && usbP != null ? ":" + usbP.shuffle + usbP.repeat : "");
        if (!ek.equals(lastExtra)) { buildExtra(sk); lastExtra = ek; }
        boolean compact = "carplay".equals(sk) && cpShown();
        compactCard(compact);
        if (compact) {
            boolean hasSong = !songName.isEmpty();
            mediaTitle.setText(hasSong ? songName : "CarPlay");
            mediaArtist.setText(hasSong && !songArtist.isEmpty() ? songArtist : t("التحكم بالأغاني من نافذة CarPlay", "Control music in the CarPlay window"));
            boolean cv = hasSong && songCover != null;
            if (cv) mediaCover.setImageBitmap(songCover); else mediaCover.setImageDrawable(null);
            coverText.setVisibility(cv ? View.GONE : View.VISIBLE);
            if (mediaDiag != null) mediaDiag.setText("");
            return;
        }
        if ("usb".equals(sk) || "radio".equals(sk)) { showOtherSource(sk); return; }
        boolean sel = srcIsCp();
        boolean cp = sel && dongle != null && dongle.isRunning();
        boolean has = cp && !songName.isEmpty();
        if (!sel && bt == null) { bt = new BtMusic(this); bt.connect(); }
        String btDev = !sel ? btName() : "";
        mediaTitle.setText(has ? songName : !sel ? (btDev.isEmpty() ? t("لا يوجد اتصال", "Not connected") : "📱 " + btDev)
                : cp ? t("لا يوجد تشغيل", "Nothing playing") : t("CarPlay غير متصل — اضغط ⏯", "CarPlay not connected — press ⏯"));
        mediaArtist.setText(has ? songArtist : !sel && !btDev.isEmpty() ? (btPaused ? "⏸ " : "▶ ") + t("بلوتوث السيارة", "Car Bluetooth") : "");
        if (!sel && bt != null && !bt.title.isEmpty() && !btDev.isEmpty()) {
            mediaTitle.setText(bt.title);
            mediaArtist.setText((btPaused ? "⏸ " : "▶ ") + (bt.artist.isEmpty() ? "" : bt.artist + "  ·  ") + "📱 " + btDev);
        }
        boolean cov = has && songCover != null;
        if (cov) mediaCover.setImageBitmap(songCover);
        else mediaCover.setImageDrawable(null);
        coverText.setVisibility(cov ? View.GONE : View.VISIBLE);
        long pos = songPos + (songPosAt > 0 ? Math.min(3000, System.currentTimeMillis() - songPosAt) : 0);
        boolean prog = has && songDur > 0;
        mediaProg.setVisibility(prog ? View.VISIBLE : View.INVISIBLE);
        mediaProg.setProgress(prog ? (int) Math.min(1000, pos * 1000 / songDur) : 0);
        mediaTime.setText(prog ? mmss(pos) + "  /  " + mmss(songDur) : "");
        if (!sel && bt == null) { bt = new BtMusic(this); bt.connect(); }
        if (mediaDiag != null) mediaDiag.setText(!sel ? (btl().info.isEmpty() ? bt.info : btl().info) : dongle != null && dongle.isRunning()
                ? "CarPlay ✓  info " + dongle.mediaMsgs + "  cover " + dongle.coverMsgs + "  cmd " + dongle.lastCmd + "  🎤 " + dongle.micState + " " + dongle.micPackets
                : "CarPlay ✗");
    }

    private void showOtherSource(String sk) {
        mediaCover.setImageDrawable(null);
        coverText.setVisibility(View.VISIBLE);
        if ("usb".equals(sk)) {
            UsbPlayer u = usb();
            boolean has = u.idx >= 0;
            mediaTitle.setText(has ? u.title : u.scanning ? t("يبحث عن الأغاني…", "Scanning…") : u.tracks.isEmpty() ? t("وصّل فلاش فيه أغاني", "Plug in a USB drive") : t("اضغط ⏯ للتشغيل", "Press ⏯ to play"));
            mediaArtist.setText(has ? u.artist + (u.status.isEmpty() ? "" : "  ·  " + u.status) : u.status);
            if (has && u.cover != null) { mediaCover.setImageBitmap(u.cover); coverText.setVisibility(View.GONE); }
            int d = u.dur(), p = u.pos();
            mediaProg.setVisibility(has && d > 0 ? View.VISIBLE : View.INVISIBLE);
            mediaProg.setProgress(d > 0 ? (int) ((long) p * 1000 / d) : 0);
            mediaTime.setText(has && d > 0 ? mmss(p) + "  /  " + mmss(d) + "     " + (u.idx + 1) + " / " + u.tracks.size() + (u.isPlaying() ? "" : "   ⏸") : "");
            if (mediaDiag != null) mediaDiag.setText("USB: " + u.tracks.size() + " " + t("أغنية", "songs"));
        } else {
            CarRadio r = radio();
            r.connect();
            String fq = r.ready() ? r.freqText() : "";
            mediaTitle.setText(!fq.isEmpty() ? fq : r.ready() ? t("راديو السيارة", "Car radio") : t("يتصل بالراديو…", "Connecting to radio…"));
            mediaArtist.setText(radioPaused ? "⏸" : "");
            mediaProg.setVisibility(View.INVISIBLE);
            mediaTime.setText("");
            if (mediaDiag != null) { String inf = r.info; mediaDiag.setText(inf.length() > 90 ? inf.substring(0, 90) + "…" : inf); }
        }
    }

    private void onMediaJson(String js) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(js);
            if (o.has("MediaSongName")) {
                String n = o.optString("MediaSongName", "");
                songName = n;
            }
            if (o.has("MediaArtistName")) songArtist = o.optString("MediaArtistName", "");
            if (o.has("MediaSongDuration")) songDur = o.optLong("MediaSongDuration", 0);
            if (o.has("MediaSongPlayTime")) { songPos = o.optLong("MediaSongPlayTime", 0); songPosAt = System.currentTimeMillis(); }
        } catch (Throwable ignored) { }
        showMedia();
    }

    // ---------- ملك الصحراء داخل النافذة ----------

    /** اللمس يروح لـ CarPlay لما يكون هو المعروض في النافذة، حتى لو فيه شيء مخفي فوقه. */
    private boolean carplayActive() {
        return cpShown() && dongle != null && dongle.isRunning();
    }

    /** CarPlay ظاهر في النافذة: لوحده أو في التقسيم مع يوتيوب. */
    private boolean cpShown() { return "carplay".equals(paneMode) || "split".equals(paneMode); }

    private void forwardTouch(android.view.MotionEvent e, int w, int h) {
        int act = e.getActionMasked();
        int a = act == android.view.MotionEvent.ACTION_DOWN ? 14 : act == android.view.MotionEvent.ACTION_MOVE ? 15
                : (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) ? 16 : -1;
        if (a > 0 && w > 0 && h > 0) {
            float x = (e.getX() - vLeft) / Math.max(1f, vW), y = (e.getY() - vTop) / Math.max(1f, vH);
            dongle.touch(Math.max(0f, Math.min(1f, x)), Math.max(0f, Math.min(1f, y)), a);
        }
        if (a == 16 && prefs.getBoolean("touchDiag", false)) {
            final CarlinkDongle dg = dongle;
            ui.postDelayed(() -> { if (dg != null) paneClose.setText(t("✕  إغلاق", "✕  Close") + "   لمس ✓" + dg.touchOk + " ✗" + dg.touchFail
                    + String.format(Locale.ROOT, "  مايك %d  صوت: %s", dg.micPackets, dg.audioStats())); }, 150);
        }
    }

    private void hideAllPanes() {
        if ("dkh".equals(paneMode)) sendDkh("hide");
        layoutSplit(false);
        // CarPlay يبقى شغّال بالخلفية (الصوت والأغاني والأزرار): نخفي صورته ونوقف فكّها فقط.
        cpView.setVisibility(View.INVISIBLE);
        if (dongle != null) dongle.setSurface(null);
        if (dkView != null) dkView.setVisibility(View.GONE);
        if (ytView != null) ytView.setVisibility(View.GONE);
        if (gmView != null) gmView.setVisibility(View.GONE);
        cpOverlay.setVisibility(View.GONE);
    }

    private void showIdle() {
        hideAllPanes();
        paneMode = "";
        cpOverlay.setVisibility(View.VISIBLE);
        carplayStatus.setText(t("CarPlay  ·  ملك الصحراء  ·  يوتيوب", "CarPlay  ·  Desert King  ·  YouTube"));
        paneClose.setVisibility(View.GONE);
    }

    /** يشيل صفحة الويب من النافذة فعلاً ثم ينهيها، عشان ما تبقى صورتها الأخيرة فوق التطبيقات الثانية. */
    private void killWeb(android.webkit.WebView w) {
        try { w.stopLoading(); w.loadUrl("about:blank"); } catch (Throwable ignored) { }
        ViewGroup p = (ViewGroup) w.getParent();
        if (p != null) p.removeView(w);
        try { w.destroy(); } catch (Throwable ignored) { }
    }

    /** يغلق اللي مفتوح في النافذة ويرجعها لشعار قمر قنبر. */
    private void closePane() {
        if ("dkh".equals(paneMode)) sendDkh("close");
        if ("dk".equals(paneMode) && dkView != null) { killWeb(dkView); dkView = null; }
        else if ("dk".equals(paneMode) && dkView != null) { killWeb(dkView); dkView = null; }
        else if (("yt".equals(paneMode) || ("split".equals(paneMode) && "yt".equals(splitBottom))) && ytView != null) { killWeb(ytView); ytView = null; }
        else if ("split".equals(paneMode) && "dk".equals(splitBottom) && dkView != null) { killWeb(dkView); dkView = null; }
        else if ("gm".equals(paneMode) && gmView != null) { killWeb(gmView); gmView = null; }
        if (fullscreen) setFullscreen(false);
        showIdle();
    }

    /** CarPlay داخل النافذة. الضغط المطوّل على الزر يفتح Autokit بكامل الشاشة. */
    private void showCarPlayPane() {
        hideAllPanes();
        paneMode = "carplay";
        paneClose.setVisibility(View.VISIBLE);
        cpView.setVisibility(View.VISIBLE);
        if (dongle != null && dongle.isRunning()) {
            cpOverlay.setVisibility(View.VISIBLE);
            // لو كان في التقسيم بمقاس ثاني، نعيد تشغيله بمقاس النافذة كاملة.
            heroFrame.post(() -> {
                float want = cpView.getWidth() / (float) Math.max(1, cpView.getHeight()), have = dongle != null ? dongle.width() / (float) Math.max(1, dongle.height()) : want;
                if (reconnectOnResize() && cpView.getWidth() > 0 && Math.abs(want - have) / want > 0.06f) afterResize();
                else { fitVideo(); cpView.setAlpha(0f); attachVideo(); armCpWatch(6000); }
            });
            return;
        }
        cpOverlay.setVisibility(View.VISIBLE);
        startInWindow();
    }

    /** يوتيوب داخل النافذة. الضغط المطوّل يفتح تطبيق يوتيوب. */
    private void showYouTubePane() {
        hideAllPanes();
        paneMode = "yt";
        paneClose.setVisibility(View.VISIBLE);
        ensureYouTube();
        ytView.setVisibility(View.VISIBLE);
    }

    private void ensureYouTube() {
        if (ytView == null) {
            android.webkit.WebView w = new android.webkit.WebView(this);
            android.webkit.WebSettings ws = w.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setMediaPlaybackRequiresUserGesture(false);
            w.setWebChromeClient(new android.webkit.WebChromeClient());
            w.setWebViewClient(new android.webkit.WebViewClient());
            heroFrame.addView(w, 1, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            w.loadUrl("https://m.youtube.com/");
            ytView = w;
        }
    }

    // ---------- قوقل ماب (الموقع) داخل النافذة: ما يحتاج خدمات قوقل بلاي ----------
    private int gmFails;

    /** المتصفح المختار لصفحات الويب (فارغ = داخل نافذة قمر قنبر). */
    private String browserPkg() {
        String p = prefs.getString("browser", "");
        if (p.isEmpty()) return "";
        try { getPackageManager().getPackageInfo(p, 0); return p; } catch (Throwable e) { return ""; }
    }

    /** يفتح الرابط في المتصفح المختار (بحدود النافذة إن أمكن)، أو داخل قمر قنبر. */
    private void openWeb(String url, Runnable internal) {
        String p = browserPkg();
        if (p.isEmpty()) { internal.run(); return; }
        Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage(p);
        launchInWindow(i, p);
    }

    private void loginInBrowser() {
        PackageManager pm = getPackageManager();
        String p = browserPkg();
        if (p.isEmpty()) {
            for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com")), PackageManager.MATCH_ALL)) {
                String q = ri.activityInfo.packageName;
                if (q.contains("fennec") || q.contains("firefox") || q.contains("chrome") || q.contains("cromite") || q.contains("brave")) { p = q; break; }
            }
        }
        if (p.isEmpty()) {
            new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("تسجيل الدخول", "Sign in"))
                    .setMessage(t("قوقل ترفض تسجيل الدخول من محرك الويب القديم في الشاشة.\n\nثبّت متصفح حديث مثل Fennec من F-Droid، واختره من الإعدادات ← «المتصفح الافتراضي»، وسجّل دخولك فيه.",
                            "Google rejects sign-in from the head unit's old web engine. Install a modern browser like Fennec and pick it in Settings → Default browser."))
                    .setPositiveButton(t("فهمت", "OK"), null).show();
            return;
        }
        final String bp = p;
        new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("تسجيل الدخول", "Sign in"))
                .setMessage(t("قوقل ترفض تسجيل الدخول من محرك الويب القديم. أفتح قوقل ماب في المتصفح الحديث وأخليه الافتراضي؟", "Open Google Maps in the modern browser and make it the default?"))
                .setPositiveButton(t("نعم", "Yes"), (d, w) -> {
                    prefs.edit().putString("browser", bp).apply();
                    if (gmView != null) { killWeb(gmView); gmView = null; }
                    showIdle();
                    openWeb("https://accounts.google.com/ServiceLogin?continue=https://www.google.com/maps", this::showMapsPane);
                })
                .setNegativeButton(t("لا", "No"), null).show();
    }

    /** نافذة اختيار المتصفح الافتراضي: الداخلي أو أي متصفح مثبت. */
    private void pickBrowser() {
        PackageManager pm = getPackageManager();
        Intent vi = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com"));
        java.util.List<String> pk = new java.util.ArrayList<>(), names = new java.util.ArrayList<>();
        pk.add(""); names.add("🌙  " + t("داخل نافذة قمر قنبر (المحرك القديم)", "Inside Qamar window (old engine)"));
        for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(vi, PackageManager.MATCH_ALL)) {
            String p = ri.activityInfo.packageName;
            if (pk.contains(p) || p.equals(getPackageName())) continue;
            pk.add(p); names.add("🌐  " + ri.loadLabel(pm));
        }
        int sel = Math.max(0, pk.indexOf(browserPkg()));
        new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("المتصفح لصفحات الويب", "Browser for web pages"))
                .setSingleChoiceItems(names.toArray(new String[0]), sel, (d, w) -> {
                    prefs.edit().putString("browser", pk.get(w)).apply();
                    d.dismiss();
                    if (gmView != null && !pk.get(w).isEmpty()) { killWeb(gmView); gmView = null; if ("gm".equals(paneMode)) showIdle(); }
                })
                .setNegativeButton(t("إلغاء", "Cancel"), null).show();
    }

    private String browserLabel() {
        String p = browserPkg();
        if (p.isEmpty()) return t("داخلي", "Built-in");
        try { return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(p, 0)).toString(); } catch (Throwable e) { return p; }
    }

    private void showMapsPane() {
        hideAllPanes();
        paneMode = "gm";
        paneClose.setVisibility(View.VISIBLE);
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION}, 7);
        if (gmView == null) {
            android.webkit.WebView w = new android.webkit.WebView(this);
            android.webkit.WebSettings ws = w.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setDatabaseEnabled(true);
            ws.setGeolocationEnabled(true);
            ws.setSupportMultipleWindows(false);
            // قوقل يرفض تسجيل الدخول من «WebView»، فنعرّف أنفسنا كمتصفح كروم عادي.
            String ua = ws.getUserAgentString().replace("; wv)", ")").replaceAll("Version/\\d+\\.\\d+ ", "");
            ws.setUserAgentString(ua);
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(w, true);
            w.setWebChromeClient(new android.webkit.WebChromeClient() {
                @Override public void onGeolocationPermissionsShowPrompt(String origin, android.webkit.GeolocationPermissions.Callback cb) { cb.invoke(origin, true, true); }
            });
            w.setWebViewClient(new android.webkit.WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest r) {
                    String sc = r.getUrl().getScheme();
                    String host = r.getUrl().getHost();
                    // قوقل ترفض تسجيل الدخول من المحرك القديم (خطأ 401)، فنفتح قوقل ماب في متصفح حديث مثبت.
                    if (host != null && host.startsWith("accounts.google.")) { loginInBrowser(); return true; }
                    // نمنع تحويله لتطبيق قوقل ماب (اللي ما يشتغل بدون خدمات قوقل)، ويبقى داخل النافذة.
                    return !"http".equals(sc) && !"https".equals(sc);
                }
                @Override public void onReceivedError(android.webkit.WebView v, android.webkit.WebResourceRequest r, android.webkit.WebResourceError e) {
                    if (!r.isForMainFrame()) return;
                    // النت مقطوع أو ما وصل لقوقل: صفحة واضحة، ونعيد المحاولة لحالنا كل 5 ثواني
                    gmFails++;
                    String alt = gmFails % 2 == 1 ? "https://maps.google.com/?hl=ar" : "https://www.google.com/maps?hl=ar";
                    v.loadDataWithBaseURL(null, "<html><body style='background:#141821;color:#eee;font-family:sans-serif;text-align:center;padding-top:18%' dir='rtl'>"
                            + "<div style='font-size:42px'>📡</div><div style='font-size:24px;margin:14px'>" + t("ما قدرت أوصل لقوقل ماب", "Can't reach Google Maps") + "</div>"
                            + "<div style='font-size:16px;color:#aaa'>" + t("تأكد إن نت الشاشة شغّال. أعيد المحاولة لحالي…", "Check the head unit's internet. Retrying…")
                            + "<br><br>" + e.getDescription() + " (" + gmFails + ")</div></body></html>", "text/html", "utf-8", null);
                    ui.postDelayed(() -> { if (gmView == v && "gm".equals(paneMode)) v.loadUrl(alt); }, 5000);
                }
                @Override public void onPageFinished(android.webkit.WebView v, String url) { if (url != null && url.contains("google.")) gmFails = 0; }
            });
            heroFrame.addView(w, 1, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            w.loadUrl("https://www.google.com/maps?hl=ar");
            gmView = w;
        }
        gmView.setVisibility(View.VISIBLE);
    }

    // ---------- التقسيم: CarPlay فوق ويوتيوب تحت ----------
    private View splitHandle;
    /** التطبيق اللي تحت CarPlay في التقسيم: يوتيوب أو ملك الصحراء. */
    private String splitBottom = "yt";

    private View bottomView() { return "dk".equals(splitBottom) ? dkView : ytView; }

    private String appName(String k) {
        return "carplay".equals(k) ? "CarPlay" : "dk".equals(k) ? t("ملك الصحراء", "Desert King") : t("يوتيوب", "YouTube");
    }

    private void showPane(String k) {
        if ("carplay".equals(k)) showCarPlayPane(); else if ("dk".equals(k)) showDesertPane(); else showYouTubePane();
    }

    /**
     * الضغط المطوّل على زر في الشريط: نفس النافذة، أو نافذة جديدة مع اللي مفتوح (CarPlay فوق والثاني تحت)،
     * أو التطبيق الأصلي بكامل الشاشة.
     */
    private void openChooser(String k) {
        String cur = "split".equals(paneMode) ? "split" : paneMode;
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add("▣  " + t("في نفس النافذة", "In the same window"));
        acts.add(() -> showPane(k));
        String other = "carplay".equals(k) ? ("yt".equals(cur) || "dk".equals(cur) ? cur : null) : ("carplay".equals(cur) ? "carplay" : null);
        if ("split".equals(cur) && !"carplay".equals(k)) other = "carplay";
        if (other != null && !other.equals(k)) {
            final String bottom = "carplay".equals(k) ? other : k;
            labels.add("⬒  " + t("نافذة جديدة مع ", "New window with ") + appName(other) + t("  (فوق وتحت)", "  (top / bottom)"));
            acts.add(() -> showSplitPane(bottom));
        }
        labels.add("⛶  " + t("التطبيق الأصلي بكامل الشاشة", "Original app full screen"));
        acts.add(() -> {
            if ("carplay".equals(k)) openCarPlay();
            else if ("dk".equals(k)) openDesertKing();
            else { String yt = findPkg("youtube"); if (yt != null) launch(yt); }
        });
        new AlertDialog.Builder(this, R.style.QDialog)
                .setTitle(appName(k))
                .setItems(labels.toArray(new String[0]), (d, i) -> acts.get(i).run())
                .setNegativeButton(t("إلغاء", "Cancel"), null).show();
    }
    private LinearLayout splitBtns;

    /** يوزّع النافذة: CarPlay فوق ويوتيوب تحت، وبينهم مقبض يتسحب فوق وتحت. */
    private void layoutSplit(boolean on) {
        if (heroFrame == null) return;
        int H = heroFrame.getHeight(), gh = dp(22);
        if (on && H > 0) {
            float frac = prefs.getFloat("splitFrac", 0.58f);
            int top = Math.round(H * frac) - gh / 2;
            cpView.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, top, Gravity.TOP));
            cpOverlay.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, top, Gravity.TOP));
            View bv = bottomView();
            if (bv != null) bv.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, H - top - gh, Gravity.BOTTOM));
            ensureSplitHandle();
            FrameLayout.LayoutParams g = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, gh, Gravity.TOP);
            g.topMargin = top;
            splitHandle.setLayoutParams(g);
            splitHandle.setVisibility(View.VISIBLE);
            splitHandle.bringToFront();
            FrameLayout.LayoutParams b = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            b.topMargin = top + gh + dp(8);
            b.rightMargin = dp(10);
            splitBtns.setLayoutParams(b);
            splitBtns.setVisibility(View.VISIBLE);
            splitBtns.bringToFront();
        } else {
            if (cpView.getLayoutParams() != null && cpView.getLayoutParams().height != ViewGroup.LayoutParams.MATCH_PARENT)
                cpView.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            cpOverlay.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (ytView != null) ytView.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (dkView != null) dkView.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (splitHandle != null) splitHandle.setVisibility(View.GONE);
            if (splitBtns != null) splitBtns.setVisibility(View.GONE);
        }
        if (fullBtn != null) fullBtn.bringToFront();
    }

    private void ensureSplitHandle() {
        if (splitHandle != null && splitHandle.getParent() == heroFrame) {
            ((TextView) splitBtns.getChildAt(1)).setText("⤢ " + appName(splitBottom));
            return;
        }
        FrameLayout g = new FrameLayout(this);
        g.setBackgroundColor(0xCC070A14);
        View pill = new View(this);
        pill.setBackground(round(cSub & 0x88FFFFFF, 3));
        g.addView(pill, new FrameLayout.LayoutParams(dp(90), dp(5), Gravity.CENTER));
        final float[] st = new float[2];
        g.setOnTouchListener((v, ev) -> {
            int H = heroFrame.getHeight();
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN: st[0] = ev.getRawY(); st[1] = prefs.getFloat("splitFrac", 0.58f); pill.setBackground(round(cAccent, 3)); return true;
                case android.view.MotionEvent.ACTION_MOVE: {
                    if (H <= 0) return true;
                    float fr = Math.max(0.3f, Math.min(0.8f, st[1] + (ev.getRawY() - st[0]) / H));
                    prefs.edit().putFloat("splitFrac", fr).apply();
                    layoutSplit(true);
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP: case android.view.MotionEvent.ACTION_CANCEL:
                    pill.setBackground(round(cSub & 0x88FFFFFF, 3));
                    afterResize();
                    return true;
            }
            return false;
        });
        splitHandle = g;
        heroFrame.addView(g);
        // أزرار على يوتيوب: تكبير CarPlay أو يوتيوب لوحده.
        splitBtns = new LinearLayout(this);
        splitBtns.addView(miniBtn("⤢ CarPlay", v -> showCarPlayPane()));
        splitBtns.addView(miniBtn("⤢ " + appName(splitBottom), v -> showPane(splitBottom)));
        heroFrame.addView(splitBtns);
    }

    private TextView miniBtn(String s, View.OnClickListener l) {
        TextView tv = text(s, 14, cAccent, true);
        tv.setBackground(outlined(0xCC0B0F1A, cAccent, 12));
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        tv.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(6), 0, 0, 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static boolean hit(View v, android.view.MotionEvent e) {
        return e.getX() >= v.getLeft() && e.getX() <= v.getRight() && e.getY() >= v.getTop() && e.getY() <= v.getBottom();
    }

    /** CarPlay ويوتيوب مع بعض: CarPlay فوق ويوتيوب تحت. */
    private void showSplitPane() { showSplitPane(splitBottom); }

    private void showSplitPane(String bottom) {
        hideAllPanes();
        splitBottom = bottom;
        paneMode = "split";
        paneClose.setVisibility(View.VISIBLE);
        if ("dk".equals(bottom)) {
            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, 5);
            if (dkView == null) createDesertView();
            dkView.setVisibility(View.VISIBLE);
        } else {
            ensureYouTube();
            ytView.setVisibility(View.VISIBLE);
        }
        cpView.setVisibility(View.VISIBLE);
        cpOverlay.setVisibility(View.VISIBLE);
        heroFrame.post(() -> {
            layoutSplit(true);
            heroFrame.post(() -> {
                if (dongle != null && dongle.isRunning()) {
                    // لو CarPlay شغّال بمقاس ثاني نعيد تشغيله بمقاس النص الفوقي حتى ما تنمط الصورة.
                    float want = cpView.getWidth() / (float) Math.max(1, cpView.getHeight()), have = dongle.width() / (float) Math.max(1, dongle.height());
                    if (reconnectOnResize() && Math.abs(want - have) / want > 0.06f) afterResize(); else { fitVideo(); attachVideo(); }
                } else startInWindow();
            });
        });
    }

    // ---------- ملء الشاشة ----------
    private boolean fullscreen;
    private TextView fullBtn;
    private View railView, topView, cardsView, cardsGrip;

    /** النافذة تاخذ الشاشة كاملة: يختفي الشريط الجانبي والعلوي والبطاقات. */
    private void setFullscreen(boolean on) {
        fullscreen = on;
        int v = on ? View.GONE : View.VISIBLE;
        // القائمة الجانبية تبقى ثابتة حتى في ملء الشاشة، وفيها زر «تصغير».
        fillRail();
        for (View x : new View[]{topView, cardsView, cardsGrip}) if (x != null) x.setVisibility(v);
        if (fullBtn != null) {
            fullBtn.setVisibility(on ? View.VISIBLE : View.GONE);
            fullBtn.setAlpha(1f);
            fullBtn.bringToFront();
            if (on) fullBtn.postDelayed(() -> fullBtn.animate().alpha(0.35f).setDuration(400), 3000);
        }
        if (heroFrame != null) heroFrame.post(() -> { if ("split".equals(paneMode)) layoutSplit(true); afterResize(); });
    }

    /**
     * يشغّل ملك الصحراء داخل نافذة CarPlay: يقرأ ملفات التطبيق المثبت في السيارة نفسه (بدون إنترنت)،
     * ولو ما لقاها يفتح نسخة GitHub. الضغط المطوّل على الزر يفتح التطبيق المثبت بكامل الشاشة.
     */
    private void showDesertPane() {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, 5);
        hideAllPanes();
        paneMode = "dk";
        paneClose.setVisibility(View.VISIBLE);
        if (dkView == null) createDesertView();
        dkView.setVisibility(View.VISIBLE);
    }

    private android.content.res.AssetManager dkAssets;
    private String dkBase;

    private void createDesertView() {
        dkAssets = null; dkBase = null;
        String pkg = findDesertKing();
        if (pkg != null) {
            try {
                android.content.res.AssetManager am = createPackageContext(pkg, 0).getAssets();
                for (String b : new String[]{"", "www/", "public/", "web/", "dist/", "app/", "flutter_assets/web/"}) {
                    try { am.open(b + "index.html").close(); dkAssets = am; dkBase = b; break; } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) { }
        }
        android.webkit.WebView w = new android.webkit.WebView(this);
        android.webkit.WebSettings ws = w.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setGeolocationEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        w.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override public void onGeolocationPermissionsShowPrompt(String origin, android.webkit.GeolocationPermissions.Callback cb) {
                cb.invoke(origin, true, true);
            }
        });
        w.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(android.webkit.WebView v, android.webkit.WebResourceRequest r) {
                android.webkit.WebResourceResponse res = dkAsset(r.getUrl());
                return res != null ? res : super.shouldInterceptRequest(v, r);
            }
        });
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            try {
                android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(new android.webkit.ServiceWorkerClient() {
                    @Override public android.webkit.WebResourceResponse shouldInterceptRequest(android.webkit.WebResourceRequest r) { return dkAsset(r.getUrl()); }
                });
            } catch (Throwable ignored) { }
        }
        heroFrame.addView(w, 1, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dkView = w;
        w.loadUrl(dkAssets != null ? "https://" + DK_HOST + "/index.html" : DK_WEB);
    }

    private android.webkit.WebResourceResponse dkAsset(android.net.Uri u) {
        if (dkAssets == null || u == null || !DK_HOST.equals(u.getHost())) return null;
        String p = u.getPath() == null ? "/" : u.getPath();
        if (p.endsWith("/")) p += "index.html";
        p = p.substring(1);
        try {
            java.io.InputStream in = dkAssets.open(dkBase + android.net.Uri.decode(p));
            String ext = p.contains(".") ? p.substring(p.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
            String mime = "js".equals(ext) || "mjs".equals(ext) ? "application/javascript"
                    : "webmanifest".equals(ext) ? "application/manifest+json"
                    : "wasm".equals(ext) ? "application/wasm"
                    : android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            return new android.webkit.WebResourceResponse(mime == null ? "application/octet-stream" : mime, "utf-8", in);
        } catch (Throwable e) {
            return new android.webkit.WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, null);
        }
    }

    // ---------- settings ----------

    private void showSettings() {
        final android.app.Dialog dlg = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(en() ? View.LAYOUT_DIRECTION_LTR : View.LAYOUT_DIRECTION_RTL);
        root.setBackground(outlined(dark ? 0xF20B0F1A : 0xF7FFFFFF, cAccent, 26));
        root.setPadding(dp(28), dp(22), dp(28), dp(18));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("⚙  " + t("الإعدادات", "Settings"), 28, cText, true);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView done = text(t("تم", "Done"), 18, 0xFF141821, true);
        done.setBackground(round(cAccent, 16));
        done.setPadding(dp(26), dp(10), dp(26), dp(10));
        done.setOnClickListener(x -> dlg.dismiss());
        head.addView(done);
        root.addView(head);

        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        ScrollView sc = new ScrollView(this);
        sc.addView(v);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sp.setMargins(0, dp(10), 0, 0);
        root.addView(sc, sp);


        // ── العرض
        section(v, t("العرض", "Display"));
        String th = prefs.getString("theme", "auto");
        v.addView(sRow(dlg, "◐", t("المظهر", "Theme"), t("تلقائي: خلفية سوداء دائماً وأوضح وأسطع نهاراً، وCarPlay يتبع الوقت", "Auto: always dark, brighter by day; CarPlay follows time"),
                "auto".equals(th) ? t("تلقائي", "Auto") : "dark".equals(th) ? t("ليلي ثابت", "Night") : t("نهاري", "Day"),
                () -> { prefs.edit().putString("theme", "auto".equals(th) ? "dark" : "dark".equals(th) ? "light" : "auto").apply(); }));
        String side = prefs.getString("driver", "left");
        v.addView(sRow(dlg, "⇄", t("جهة السائق", "Driver side"), t("مكان الشريط الجانبي والنافذة", "Side bar and window placement"),
                "left".equals(side) ? t("يسار", "Left") : t("يمين", "Right"),
                () -> { prefs.edit().putString("driver", "left".equals(side) ? "right" : "left").apply(); }));
        boolean cbg = prefs.getBoolean("carBg", true);
        v.addView(sRow(dlg, "🚗", t("خلفية وصورة السيارة", "Car background and image"),
                (art != null && !art.frames.isEmpty() ? t("السيارة تدور بالسحب", "Drag to rotate") + " (" + art.frames.size() + ")" : t("ما لقيت صور تدوير", "No rotation frames found"))
                        + "  ·  " + t("اضغط مطوّلاً للتفاصيل", "long-press for details"),
                art != null && art.background != null ? (cbg ? t("خلفية السيارة", "Car background") : t("النجوم", "Stars")) : t("النجوم", "Stars"),
                () -> prefs.edit().putBoolean("carBg", !cbg).apply()));
        v.getChildAt(v.getChildCount() - 1).setOnLongClickListener(x -> {
            new AlertDialog.Builder(this, R.style.QDialog)
                    .setTitle(t("صور الواجهة", "Launcher art"))
                    .setMessage((art == null ? "—" : t("الخلفية: ", "Background: ") + art.bgName + "\n" + t("التدوير: ", "Rotation: ") + art.framesName + " ×" + art.frames.size() + "\n\n" + art.report))
                    .setPositiveButton(t("تم", "OK"), null).show();
            return true;
        });
        v.addView(sRow(dlg, "Aa", t("اللغة", "Language"), null, en() ? "English" : "العربية",
                () -> { prefs.edit().putString("lang", en() ? "ar" : "en").apply(); }));

        float hw = prefs.getFloat("heroWeight", HERO_DEFAULT);
        v.addView(sRow(dlg, "⇔", t("مقاس النافذة والبطاقات", "Window / cards size"), t("أو اسحب المقبض اللي بينهم", "Or drag the handle between them"),
                Math.round(100 * hw / (hw + 1)) + "%  ▾", () -> {
                    float[] opts = {2.2f, 2.8f, HERO_DEFAULT, 4.2f, 5.5f};
                    String[] names = new String[opts.length];
                    for (int i = 0; i < opts.length; i++) names[i] = t("النافذة ", "Window ") + Math.round(100 * opts[i] / (opts[i] + 1)) + "%" + (opts[i] == HERO_DEFAULT ? t("  (الافتراضي)", "  (default)") : "");
                    new AlertDialog.Builder(this, R.style.QDialog)
                            .setTitle(t("مقاس النافذة", "Window size"))
                            .setItems(names, (d, i) -> { prefs.edit().putFloat("heroWeight", opts[i]).apply(); build(); })
                            .show();
                }));
        v.addView(sRow(dlg, "📱", t("معلومات الشاشة", "Head unit info"), t("أندرويد، المعالج، الكثافة، خدمات قوقل — لاختيار نسخ التطبيقات المتوافقة", "Android, CPU, density, Google services"), "", this::unitInfo));
        v.addView(sRow(dlg, "🌐", t("المتصفح الافتراضي", "Default browser"), t("يفتح فيه قوقل ماب وروابط الويب. المتصفح الحديث (مثل Fennec) أفضل من الداخلي", "Opens Google Maps and web links"), browserLabel(), this::pickBrowser));
        v.addView(sRow(dlg, "☰", t("القائمة الجانبية", "Side menu"), t("أضف أي برنامج على النظام، رتّب أو شيل (أو اضغط مطولاً على أي زر فيها)", "Add any installed app, reorder or remove"), "", this::customizeRail));
        v.addView(sRow(dlg, "↺", t("التوزيع الافتراضي", "Default layout"), t("يرجّع مقاس النافذة والبطاقات", "Resets window and cards size"), "", () -> prefs.edit().remove("heroWeight").apply()));

        // ── CarPlay
        section(v, "CarPlay");
        boolean auto = prefs.getBoolean("autoCarplay", true);
        v.addView(sRow(dlg, "▶", t("تشغيل تلقائي", "Auto-start"), t("يفتح داخل النافذة مع تشغيل السيارة أو توصيل الدنقل", "Opens in the window at start-up or dongle attach"),
                onOff(auto), () -> prefs.edit().putBoolean("autoCarplay", !auto).apply()));
        v.addView(sRow(dlg, "▦", t("الدقة", "Resolution"), t("الأكبر = أيقونات أصغر", "Larger = smaller icons"), resName(prefs.getInt("cpWidth", 0)) + "  ▾", this::pickRes));
        v.addView(sRow(dlg, "◎", t("حجم الأيقونات (DPI)", "Icon density (DPI)"), t("الأقل = أصغر", "Lower = smaller"), prefs.getInt("cpDpi", 160) + "  ▾", this::pickDpi));
        boolean boxM = "box".equals(prefs.getString("micSrc", "car"));
        boolean rr = reconnectOnResize();
        v.addView(sRow(dlg, "⤢", t("عند تكبير النافذة أو تصغيرها", "When the window is resized"),
                t("الاحتفاظ بالاتصال: فوري مع أشرطة بسيطة. إعادة الاتصال: مقاس مضبوط لكن ينقطع ثواني", "Keep: instant, may letterbox. Reconnect: exact fit, few seconds"),
                rr ? t("إعادة الاتصال", "Reconnect") : t("الاحتفاظ بالاتصال", "Keep connection"), () -> prefs.edit().putBoolean("cpReconnectResize", !rr).apply()));
        v.addView(sRow(dlg, "🎙", t("مصدر المايك", "Microphone source"),
                t("للمكالمات وسيري وجيميناي. إذا ما سمعوك جرّب الثاني", "For calls, Siri and Gemini. If they can't hear you, try the other"),
                boxM ? t("الدنقل / الجوال", "Dongle / phone") : t("مايك السيارة", "Car mic"), () -> {
                    prefs.edit().putString("micSrc", boxM ? "car" : "box").apply();
                    if (dongle != null) dongle.setBoxMic(!boxM);
                }));
        v.addView(sRow(dlg, "🧪", t("اختبار المايك", "Mic test"), t("تكلّم 3 ثواني، ويختار أفضل مصدر تلقائياً", "Speak for 3 seconds; picks the best source"), "", this::micTest));
        boolean ua = UsbAutoAccept.enabled(this);
        v.addView(sRow(dlg, "🔌", t("موافقة USB تلقائية", "Auto-accept USB"),
                ua ? t("مفعّلة · تمت ", "On · handled ") + UsbAutoAccept.handled + "  " + UsbAutoAccept.last
                   : t("فعّلها مرة وحدة من إمكانية الوصول، وتختفي نافذة Auto Box", "Enable once in Accessibility"),
                onOff(ua), () -> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (Throwable e) { Toast.makeText(this, t("ما قدرت أفتح إعدادات إمكانية الوصول", "Can't open Accessibility settings"), Toast.LENGTH_LONG).show(); }
        }));
        boolean akDeny = "deny".equals(prefs.getString("autokitUsb", "allow"));
        v.addView(sRow(dlg, "📦", t("طلب AutoKit", "AutoKit request"), t("وش أسوي لما AutoKit يطلب الدونقل", "What to do when AutoKit asks"),
                akDeny ? t("رفض", "Deny") : t("موافقة", "Allow"), () -> prefs.edit().putString("autokitUsb", akDeny ? "allow" : "deny").apply()));
        v.addView(sRow(dlg, "📋", t("سجل المايك", "Mic log"), t("وش صار في آخر مكالمة أو أمر لجيميناي", "What happened in the last call or Gemini request"), "", this::micLogDialog));
        float mg = prefs.getFloat("micGain", 2.0f);
        v.addView(sRow(dlg, "🎤", t("حساسية المايك", "Mic gain"), t("لـ Siri والمكالمات", "For Siri and calls"), "×" + (int) mg,
                () -> prefs.edit().putFloat("micGain", mg >= 4f ? 1f : mg + 1f).apply()));

        // ── السيارة
        section(v, t("السيارة", "Car"));
        boolean linked = !prefs.getString("tireMapP", "").isEmpty();
        v.addView(sRow(dlg, "🛞", t("ربط ضغط الإطارات", "Link tire pressure"), t("تكتب أرقام العدادات ونلقاها في بيانات السيارة", "Enter cluster values to find them"),
                linked ? t("مربوط ✓", "Linked ✓") : t("غير مربوط", "Not linked"), this::tireLinkDialog));
        boolean fl = FloatingButtonService.isEnabled(this);
        v.addView(sRow(dlg, "☾", t("الزر العائم", "Floating button"), t("يرجّعك لقمر قنبر من أي تطبيق", "Back to Gamar Ganbar from any app"), onOff(fl), () -> {
            FloatingButtonService.setEnabled(this, !fl);
            if (fl) stopService(new Intent(this, FloatingButtonService.class));
        }));

        // ── النظام
        section(v, t("النظام", "System"));
        int vc = 0;
        try { vc = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; } catch (Throwable ignored) { }
        v.addView(sRow(dlg, "⟳", t("تحديث التطبيق", "Update app"), t("يحتاج إنترنت (نقطة اتصال الجوال)", "Needs internet (phone hotspot)"), t("النسخة ", "v") + vc,
                this::updateDialog));
        v.addView(sRow(dlg, "🔧", t("أدوات الفحص", "Diagnostics"), null, "", () -> startActivity(new Intent(this, MainActivity.class))));

        dlg.setContentView(root);
        dlg.show();
        android.view.Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            w.setLayout(Math.min(dp(820), getResources().getDisplayMetrics().widthPixels - dp(80)),
                    getResources().getDisplayMetrics().heightPixels - dp(90));
        }
    }

    /** نافذة التحديث داخل قمر قنبر: حالة ونسبة التنزيل، بدون الانتقال لشاشة الفحص. */
    private TextView updChip;
    private static int newVer = -1;
    private long updTry;

    private int curVer() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; } catch (Throwable e) { return 0; }
    }

    /** يفحص GitHub بعد التشغيل بـ 15 ثانية، ثم كل 20 دقيقة. */
    private void checkUpdate() {
        long now = System.currentTimeMillis();
        if (updTry == 0) { updTry = now - 20 * 60000L + 15000; return; }
        if (now - updTry < 20 * 60000L) return;
        updTry = now;
        bg.post(() -> {
            int v = Updater.latestVersion();
            if (v < 0) return;
            newVer = v;
            ui.post(() -> {
                if (updChip == null) return;
                boolean has = v > curVer();
                updChip.setText("⟳  " + t("تحديث ", "Update ") + v);
                updChip.setVisibility(has ? View.VISIBLE : View.GONE);
            });
        });
    }

    private void updateDialog() {
        final android.app.Dialog dlg = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setLayoutDirection(en() ? View.LAYOUT_DIRECTION_LTR : View.LAYOUT_DIRECTION_RTL);
        v.setBackground(outlined(dark ? 0xF20B0F1A : 0xF7FFFFFF, cAccent, 26));
        v.setPadding(dp(32), dp(26), dp(32), dp(22));
        v.addView(text("⟳  " + t("تحديث قمر قنبر", "Update Gamar Ganbar"), 26, cText, true));
        int vc = 0;
        try { vc = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; } catch (Throwable ignored) { }
        TextView cur = text(t("النسخة الحالية ", "Current version ") + vc, 15, cSub, false);
        cur.setPadding(0, dp(4), 0, dp(18));
        v.addView(cur);
        TextView st = text(t("أبحث عن تحديث…", "Checking…"), 19, cText, false);
        v.addView(st);
        android.widget.ProgressBar pb = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setIndeterminate(true);
        pb.setProgressTintList(android.content.res.ColorStateList.valueOf(cAccent));
        pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(cAccent));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        pl.setMargins(0, dp(14), 0, dp(4));
        v.addView(pb, pl);
        TextView pct = text("", 14, cSub, false);
        v.addView(pct);
        TextView close = text(t("إغلاق", "Close"), 18, 0xFF141821, true);
        close.setBackground(round(cAccent, 16));
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(30), dp(12), dp(30), dp(12));
        close.setOnClickListener(x -> dlg.dismiss());
        TextView manual = text(t("تثبيت يدوي", "Manual install"), 18, cAccent, true);
        manual.setBackground(outlined(0, cAccent, 16));
        manual.setGravity(Gravity.CENTER);
        manual.setPadding(dp(24), dp(12), dp(24), dp(12));
        manual.setVisibility(Updater.downloaded(this) ? View.VISIBLE : View.GONE);
        manual.setOnClickListener(x -> { if (!Updater.manualInstall(this)) Toast.makeText(this, t("نزّل التحديث أول", "Download first"), Toast.LENGTH_LONG).show(); });
        LinearLayout btns = new LinearLayout(this);
        btns.setGravity(Gravity.END);
        btns.addView(manual);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cl.setMargins(dp(12), 0, 0, 0);
        btns.addView(close, cl);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.setMargins(0, dp(18), 0, 0);
        v.addView(btns, bl);
        dlg.setContentView(v);
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            dlg.getWindow().setLayout(Math.min(dp(640), getResources().getDisplayMetrics().widthPixels - dp(80)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        Updater.start(this, (s, p, done) -> ui.post(() -> {
            st.setText(s);
            st.setTextColor(s.startsWith("✗") ? cRed : s.startsWith("✓") ? cGreen : cText);
            pb.setIndeterminate(p < 0 && !done);
            if (p >= 0) { pb.setProgress(p); pct.setText(p + "%"); }
            if (done && p < 0) pb.setVisibility(View.INVISIBLE);
            if (Updater.downloaded(this) && (done || p == 100)) manual.setVisibility(View.VISIBLE);
        }));
    }

    /** CarPlay: «ليلي» ثابت = ليلي دائماً، «نهاري» = نهاري دائماً، «تلقائي» = حسب الوقت. */
    private boolean cpNight() {
        String m = prefs.getString("theme", "auto");
        return "dark".equals(m) || ("auto".equals(m) && night);
    }

    private void micLogDialog() {
        StringBuilder sb = new StringBuilder();
        if (dongle == null) sb.append(t("CarPlay غير متصل", "CarPlay not connected"));
        else synchronized (dongle.micLog) { for (String l : dongle.micLog) sb.append(l).append('\n'); }
        if (sb.length() == 0) sb.append(t("ما فيه شي للحين. سوّ مكالمة أو كلّم جيميناي ثم افتح السجل.", "Nothing yet. Make a call or talk to Gemini, then open the log."));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        TextView tv = text(sb.toString(), 15, cText, false);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(22), dp(8), dp(22), dp(8));
        sv.addView(tv);
        new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("سجل المايك", "Mic log")).setView(sv)
                .setPositiveButton(t("تم", "OK"), null).show();
    }

    /** يسجّل ثانية من كل مصدر مايك ويقيس الصوت، ويحفظ أعلى مصدر. */
    private void micTest() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 6);
            return;
        }
        android.app.ProgressDialog pd = android.app.ProgressDialog.show(this, null, t("تكلّم الحين بصوت عادي…", "Speak now…"), true);
        bg.post(() -> {
            int[] srcs = {android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, android.media.MediaRecorder.AudioSource.MIC,
                    android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION, android.media.MediaRecorder.AudioSource.CAMCORDER, android.media.MediaRecorder.AudioSource.DEFAULT};
            String[] names = {"VOICE_RECOGNITION", "MIC", "VOICE_COMMUNICATION", "CAMCORDER", "DEFAULT"};
            StringBuilder r = new StringBuilder();
            int best = -1, bestPeak = 0;
            for (int i = 0; i < srcs.length; i++) {
                android.media.AudioRecord rec = null;
                try {
                    int rate = 16000, min = android.media.AudioRecord.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT);
                    rec = new android.media.AudioRecord(srcs[i], rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 6400));
                    if (rec.getState() != android.media.AudioRecord.STATE_INITIALIZED) { r.append("✗ ").append(names[i]).append(t(": ما ينفتح\n", ": can't open\n")); continue; }
                    rec.startRecording();
                    short[] b = new short[640];
                    int peak = 0;
                    long end = System.currentTimeMillis() + 800;
                    while (System.currentTimeMillis() < end) { int n = rec.read(b, 0, b.length); for (int k = 0; k < n; k++) peak = Math.max(peak, Math.abs(b[k])); }
                    r.append(peak > 300 ? "✓ " : peak > 50 ? "~ " : "✗ ").append(names[i]).append(t(": مستوى ", ": level ")).append(peak).append('\n');
                    if (peak > bestPeak) { bestPeak = peak; best = srcs[i]; }
                } catch (Throwable e) {
                    r.append("✗ ").append(names[i]).append(": ").append(e.getClass().getSimpleName()).append('\n');
                } finally { try { if (rec != null) { rec.stop(); rec.release(); } } catch (Throwable ignored) { } }
            }
            final int fb = best, fp = bestPeak;
            ui.post(() -> {
                try { pd.dismiss(); } catch (Throwable ignored) { }
                if (fb >= 0 && fp > 300) {
                    prefs.edit().putInt("micSource", fb).apply();
                    if (dongle != null) dongle.preferredSource = fb;
                    r.append(t("\nاخترت المصدر الأعلى صوت للمكالمات وجيميناي.", "\nThe loudest source is now used."));
                } else r.append(t("\nما وصل صوت من أي مصدر. غالباً مايك السيارة مشغول أو محجوز لبلوتوث السيارة.", "\nNo sound from any source."));
                new AlertDialog.Builder(this, R.style.QDialog).setTitle(t("نتيجة اختبار المايك", "Mic test result")).setMessage(r.toString())
                        .setPositiveButton(t("تم", "OK"), null).show();
            });
        });
    }

    private String onOff(boolean b) { return b ? t("شغّال", "On") : t("طافي", "Off"); }

    private void section(LinearLayout v, String name) {
        TextView h = text(name, 15, cAccent, true);
        h.setPadding(dp(6), dp(18), dp(6), dp(8));
        v.addView(h);
    }

    /** صف إعداد: أيقونة، عنوان ووصف، والقيمة الحالية على الطرف. الضغط ينفّذ ثم يحدّث الشاشة. */
    private View sRow(android.app.Dialog dlg, String icon, String title, String sub, String value, Runnable r) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setBackground(round(dark ? 0x22FFFFFF : 0x0F000000, 16));
        TextView ic = text(icon, 22, cAccent, true);
        ic.setGravity(Gravity.CENTER);
        row.addView(ic, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(12), 0, dp(12), 0);
        tx.addView(text(title, 19, cText, true));
        if (sub != null) tx.addView(text(sub, 13, cSub, false));
        row.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        boolean on = value.equals(t("شغّال", "On"));
        TextView val = text(value + (value.isEmpty() ? "›" : ""), 16, on ? 0xFF141821 : cAccent, true);
        val.setPadding(dp(14), dp(6), dp(14), dp(6));
        val.setBackground(on ? round(cAccent, 14) : outlined(0, cAccent & 0x88FFFFFF, 14));
        row.addView(val);
        row.setOnClickListener(x -> {
            dlg.dismiss();
            r.run();
            build();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(8));
        row.setLayoutParams(lp);
        return row;
    }

    private static final int[] RES_W = {0, 1056, 1440, 1920, 2016, 2112, 2208};
    private static final int[] DPI = {200, 160, 140, 120, 100, 80};

    private String resName(int w) {
        if (w <= 0) return t("تلقائي (مقاس النافذة)", "Auto (window size)");
        int pw = cpView != null && cpView.getWidth() > 0 ? cpView.getWidth() : 1376;
        int ph = cpView != null && cpView.getHeight() > 0 ? cpView.getHeight() : 790;
        return w + "×" + (Math.round(ph * (w / (float) pw)) & ~1);
    }

    private void pickRes() {
        int cur = prefs.getInt("cpWidth", 0);
        String[] items = new String[RES_W.length];
        int sel = 0;
        for (int i = 0; i < RES_W.length; i++) {
            items[i] = resName(RES_W[i]);
            if (RES_W[i] == cur) sel = i;
        }
        new AlertDialog.Builder(this, R.style.QDialog)
                .setTitle(t("دقة CarPlay — الأكبر = أيقونات أصغر", "CarPlay resolution — larger = smaller icons"))
                .setSingleChoiceItems(items, sel, (d, i) -> {
                    prefs.edit().putInt("cpWidth", RES_W[i]).apply();
                    d.dismiss();
                    applyCpSize();
                }).setNegativeButton(t("إلغاء", "Cancel"), null).show();
    }

    private void pickDpi() {
        int cur = prefs.getInt("cpDpi", 160);
        String[] items = new String[DPI.length];
        int sel = 1;
        for (int i = 0; i < DPI.length; i++) {
            items[i] = DPI[i] + (DPI[i] == 160 ? t("  (الافتراضي)", "  (default)") : DPI[i] < 160 ? t("  أصغر", "  smaller") : t("  أكبر", "  larger"));
            if (DPI[i] == cur) sel = i;
        }
        new AlertDialog.Builder(this, R.style.QDialog)
                .setTitle(t("حجم الأيقونات (DPI) — الأقل = أصغر", "Icon density (DPI) — lower = smaller"))
                .setSingleChoiceItems(items, sel, (d, i) -> {
                    prefs.edit().putInt("cpDpi", DPI[i]).apply();
                    d.dismiss();
                    applyCpSize();
                }).setNegativeButton(t("إلغاء", "Cancel"), null).show();
    }

    // يفتح CarPlay في النافذة بالمقاس الجديد عشان تشوف الفرق مباشرة.
    private void applyCpSize() {
        String pm = paneMode;
        if (cpShown()) stopInWindow();
        ui.postDelayed(() -> { if ("split".equals(pm)) showSplitPane(); else showCarPlayPane(); }, 900);
    }

    // ---------- ربط الإطارات ----------

    /** المستخدم يكتب أرقام العدادات، ونبحث عنها في رسائل السيارة ونحفظ مكانها. */
    private void tireLinkDialog() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(20), dp(8), dp(20), dp(8));
        v.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        TextView hint = text(t("اكتب الأرقام اللي تشوفها الحين في العدادات (نفس الترتيب):", "Type the values shown on the cluster now:"), 16, cSub, false);
        v.addView(hint);
        String[] names = {t("أمامي يسار", "FL"), t("أمامي يمين", "FR"), t("خلفي يسار", "RL"), t("خلفي يمين", "RR")};
        String[] defP = prefs.getString("tireInP", "29,30,29,30").split(","), defT = prefs.getString("tireInT", "26,35,21,26").split(",");
        android.widget.EditText[] ep = new android.widget.EditText[4], et = new android.widget.EditText[4];
        LinearLayout head = new LinearLayout(this);
        head.addView(cell(text("", 14, cSub, true)));
        head.addView(cell(text(t("الضغط psi", "psi"), 14, cSub, true)));
        head.addView(cell(text(t("الحرارة °م", "°C"), 14, cSub, true)));
        v.addView(head);
        for (int i = 0; i < 4; i++) {
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(cell(text(names[i], 16, cText, false)));
            ep[i] = num(i < defP.length ? defP[i] : "");
            et[i] = num(i < defT.length ? defT[i] : "");
            r.addView(cell(ep[i]));
            r.addView(cell(et[i]));
            v.addView(r);
        }
        new AlertDialog.Builder(this, R.style.QDialog)
                .setTitle(t("ربط ضغط الإطارات", "Link tire pressure")).setView(v)
                .setPositiveButton(t("ابحث", "Search"), (d, w) -> {
                    double[] p = new double[4], tc = new double[4];
                    StringBuilder sp = new StringBuilder(), st = new StringBuilder();
                    boolean okT = true;
                    for (int i = 0; i < 4; i++) {
                        try { p[i] = Double.parseDouble(ep[i].getText().toString().trim()); } catch (Throwable e) { p[i] = Double.NaN; }
                        try { tc[i] = Double.parseDouble(et[i].getText().toString().trim()); } catch (Throwable e) { tc[i] = Double.NaN; okT = false; }
                        sp.append(i > 0 ? "," : "").append(ep[i].getText().toString().trim());
                        st.append(i > 0 ? "," : "").append(et[i].getText().toString().trim());
                    }
                    prefs.edit().putString("tireInP", sp.toString()).putString("tireInT", st.toString()).apply();
                    runTireSearch(p, okT ? tc : null);
                })
                .setNegativeButton(t("إلغاء", "Cancel"), null).show();
    }

    private View cell(View c) {
        c.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c.setPadding(dp(6), dp(4), dp(6), dp(4));
        return c;
    }

    private android.widget.EditText num(String s) {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(s);
        e.setTextSize(22);
        e.setGravity(Gravity.CENTER);
        // خانة واضحة: كتابة سوداء على مربع رمادي فاتح بإطار برتقالي.
        e.setTextColor(cText);
        e.setHintTextColor(cSub);
        e.setHint("—");
        GradientDrawable bgd = new GradientDrawable();
        bgd.setColor(cCard2);
        bgd.setCornerRadius(dp(10));
        bgd.setStroke(dp(2), cAccent);
        e.setBackground(bgd);
        e.setPadding(dp(8), dp(8), dp(8), dp(8));
        e.setSelectAllOnFocus(true);
        return e;
    }

    private void runTireSearch(double[] p, double[] tc) {
        android.app.ProgressDialog pd = android.app.ProgressDialog.show(this, null, t("أدوّر في بيانات السيارة…", "Searching car data…"), true);
        bg.post(() -> {
            car.scanAll(1023);
            String classes = tireClasses();
            ui.post(() -> { try { pd.dismiss(); } catch (Throwable ignored) { } runTireSearch2(p, tc, classes); });
        });
    }

    /** يدوّر في تطبيقات الشركة المصنّعة عن أصناف لها علاقة بالإطارات (Tire / Tpms). */
    @SuppressWarnings("deprecation")
    private String tireClasses() {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        try {
            for (android.content.pm.ApplicationInfo ai : getPackageManager().getInstalledApplications(0)) {
                String pk = ai.packageName;
                if (!(pk.startsWith("com.zhonghong") || pk.startsWith("com.yftech") || pk.startsWith("com.gac") || pk.startsWith("com.autochips") || pk.startsWith("com.logic"))) continue;
                try {
                    dalvik.system.DexFile df = new dalvik.system.DexFile(ai.sourceDir);
                    java.util.Enumeration<String> en = df.entries();
                    while (en.hasMoreElements()) {
                        String c = en.nextElement();
                        String lc = c.toLowerCase(Locale.ROOT);
                        if ((lc.contains("tpms") || lc.contains("tire") || lc.contains("tyre")) && !lc.contains("$")) {
                            sb.append("   • ").append(c).append('\n');
                            if (++n >= 15) return sb.toString();
                        }
                    }
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
        return sb.toString();
    }

    private void runTireSearch2(double[] p, double[] tc, String classes) {
        java.util.Map<Integer, byte[]> snap = new java.util.HashMap<>(car.all);
        StringBuilder r = new StringBuilder(t("عدد رسائل السيارة: ", "Car messages: ") + snap.size() + "\n\n");
        List<CanFinder.Hit> hp = CanFinder.quad(snap, p, CanFinder.PRESS, 0.9);
        List<CanFinder.Hit> ht = tc == null ? new ArrayList<>() : CanFinder.quad(snap, tc, CanFinder.TEMP, 1.0);
        // نفضّل أن يكون الضغط والحرارة في نفس الرسالة أو رسائل متجاورة.
        CanFinder.Hit bp = hp.isEmpty() ? null : hp.get(0), bt2 = ht.isEmpty() ? null : ht.get(0);
        if (bt2 != null) for (CanFinder.Hit h : hp) if (Math.abs(h.msg - bt2.msg) <= 1) { bp = h; break; }
        SharedPreferences.Editor e = prefs.edit();
        r.append(t("الضغط: ", "Pressure: ")).append(bp == null ? t("ما لقيته ✗", "not found ✗") : "✓ " + bp.text(CanFinder.PRESS)).append('\n');
        for (int i = 0; i < Math.min(4, hp.size()); i++) r.append("   • ").append(hp.get(i).text(CanFinder.PRESS)).append('\n');
        r.append(t("الحرارة: ", "Temperature: ")).append(bt2 == null ? t("ما لقيتها ✗", "not found ✗") : "✓ " + bt2.text(CanFinder.TEMP)).append('\n');
        for (int i = 0; i < Math.min(4, ht.size()); i++) r.append("   • ").append(ht.get(i).text(CanFinder.TEMP)).append('\n');
        if (bt2 == null && tc != null) {
            List<String> pat = CanFinder.pattern(snap, tc);
            r.append(t("بحث بنمط الحرارة: ", "Temperature pattern: ")).append(pat.isEmpty() ? "✗" : "").append('\n');
            for (String x : pat) r.append("   • ").append(x).append('\n');
        }
        r.append(t("أصناف الإطارات في النظام: ", "Tire classes: ")).append(classes.isEmpty() ? "✗\n" : "\n" + classes);
                if (bp != null) e.putString("tireMapP", bp.save());
        if (bt2 != null) e.putString("tireMapT", bt2.save());
        e.apply();
        car.reloadMaps();
        r.append('\n').append(t("قارن الأرقام اللي طلعت حول السيارة بالعدادات. صوّر هذي الرسالة وأرسلها.", "Compare the values around the car with the cluster."));
        new AlertDialog.Builder(this, R.style.QDialog)
                .setTitle(t("نتيجة البحث", "Search result")).setMessage(r.toString())
                .setPositiveButton(t("تم", "OK"), null).show();
    }

    private View setRow(String label, Runnable r, AlertDialog[] dlg) {
        TextView tv = text(label, 20, cText, false);
        tv.setPadding(dp(10), dp(16), dp(10), dp(16));
        tv.setOnClickListener(x -> {
            r.run();
            if (dlg[0] != null) dlg[0].dismiss();
            build();
        });
        return tv;
    }
}
