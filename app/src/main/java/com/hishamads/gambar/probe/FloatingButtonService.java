package com.hishamads.gambar.probe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

/**
 * زر عائم صغير وخفيف فوق واجهة السيارة الأصلية يفتح قمر قنبر.
 * يُسحب لأي مكان ويلتصق بأقرب حافة. ضغطة مطوّلة تخفيه.
 */
public class FloatingButtonService extends Service {

    public static final String ACTION_SHOW = "show";
    public static final String ACTION_HIDE = "hide";
    static final String PREFS = "gambar";
    static final String KEY_ENABLED = "float_enabled";

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private Bubble bubble;
    private final Handler h = new Handler(Looper.getMainLooper());

    public static boolean canShow(Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
    }

    public static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply();
    }

    public static void send(Context c, String action) {
        if (!isEnabled(c) || !canShow(c)) return;
        Intent i = new Intent(c, FloatingButtonService.class).setAction(action);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Throwable ignored) { }
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        goForeground();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        int size = dp(56);
        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(size, size, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        lp.x = p.getInt("x", dp(16));
        lp.y = p.getInt("y", dp(160));
        bubble = new Bubble(this);
        bubble.setOnTouchListener(new Drag());
        try { wm.addView(bubble, lp); } catch (Throwable e) { stopSelf(); }
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (bubble != null && i != null) {
            if (ACTION_HIDE.equals(i.getAction())) bubble.setVisibility(View.GONE);
            else bubble.setVisibility(View.VISIBLE);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        try { if (bubble != null) wm.removeView(bubble); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    private void goForeground() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel("float", "زر قمر قنبر", NotificationManager.IMPORTANCE_MIN);
        nm.createNotificationChannel(ch);
        Notification n = new Notification.Builder(this, "float")
                .setContentTitle("قمر قنبر")
                .setContentText("الزر العائم شغّال")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build();
        startForeground(7, n);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void openApp() {
        Intent i = new Intent(this, DashboardActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(i);
    }

    private class Drag implements View.OnTouchListener {
        float downX, downY;
        int startX, startY;
        boolean moved, longDone;
        final Runnable longPress = () -> {
            longDone = true;
            setEnabled(FloatingButtonService.this, false);
            Toast.makeText(FloatingButtonService.this, "أخفيت الزر. ترجّعه من إعدادات قمر قنبر", Toast.LENGTH_LONG).show();
            stopSelf();
        };

        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX(); downY = e.getRawY();
                    startX = lp.x; startY = lp.y;
                    moved = false; longDone = false;
                    bubble.setPressed(true);
                    h.postDelayed(longPress, 900);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) { moved = true; h.removeCallbacks(longPress); }
                    if (moved) {
                        lp.x = startX + (int) dx; lp.y = startY + (int) dy;
                        try { wm.updateViewLayout(bubble, lp); } catch (Throwable ignored) { }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    h.removeCallbacks(longPress);
                    bubble.setPressed(false);
                    if (longDone) return true;
                    if (!moved) { openApp(); return true; }
                    DisplayMetrics dm = getResources().getDisplayMetrics();
                    lp.x = (lp.x + lp.width / 2 < dm.widthPixels / 2) ? dp(8) : dm.widthPixels - lp.width - dp(8);
                    lp.y = Math.max(dp(8), Math.min(lp.y, dm.heightPixels - lp.height - dp(8)));
                    try { wm.updateViewLayout(bubble, lp); } catch (Throwable ignored) { }
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("x", lp.x).putInt("y", lp.y).apply();
                    return true;
            }
            return false;
        }
    }

    /** دائرة داكنة شبه شفافة بإطار ذهبي رفيع وهلال. */
    private static class Bubble extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint moon = new Paint(Paint.ANTI_ALIAS_FLAG);

        Bubble(Context c) {
            super(c);
            fill.setColor(Color.argb(150, 20, 25, 34));
            ring.setStyle(Paint.Style.STROKE);
            ring.setColor(Color.argb(170, 232, 184, 92));
            moon.setColor(Color.argb(230, 232, 184, 92));
            setContentDescription("افتح قمر قنبر");
        }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), r = w / 2f;
            ring.setStrokeWidth(w * 0.04f);
            fill.setAlpha(isPressed() ? 220 : 150);
            cv.drawCircle(r, r, r - w * 0.04f, fill);
            cv.drawCircle(r, r, r - w * 0.04f, ring);
            android.graphics.Path m = new android.graphics.Path();
            m.addCircle(r, r, r * 0.42f, android.graphics.Path.Direction.CW);
            android.graphics.Path cut = new android.graphics.Path();
            cut.addCircle(r + r * 0.2f, r - r * 0.16f, r * 0.36f, android.graphics.Path.Direction.CW);
            m.op(cut, android.graphics.Path.Op.DIFFERENCE);
            cv.drawPath(m, moon);
        }

        @Override public void setPressed(boolean p) { super.setPressed(p); invalidate(); }
    }
}
