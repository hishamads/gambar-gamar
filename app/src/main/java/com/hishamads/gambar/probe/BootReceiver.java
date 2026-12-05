package com.hishamads.gambar.probe;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/**
 * بعد تشغيل الشاشة: يُظهر الزر العائم، ويفتح قمر قنبر مع CarPlay داخل النافذة (لو الخيار شغّال).
 * لو قفلته بعدها يبقى مقفولاً حتى تفتحه أنت.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        FloatingButtonService.send(c, FloatingButtonService.ACTION_SHOW);
        String a = i.getAction();
        // بعد التحديث: نرجّع قمر قنبر على طول بدل ما تبقى الشاشة على تطبيق السيارة.
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            try {
                c.startActivity(new Intent(c, DashboardActivity.class).putExtra("autoCarplay", true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            } catch (Throwable ignored) { }
            return;
        }
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(a) || "android.intent.action.QUICKBOOT_POWERON".equals(a);
        if (!boot || !c.getSharedPreferences("gambar", Context.MODE_PRIVATE).getBoolean("autoCarplay", true)) return;
        try {
            Intent d = new Intent(c, DashboardActivity.class).putExtra("autoCarplay", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, 11, d, PendingIntent.FLAG_UPDATE_CURRENT);
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            am.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 10000, pi);
        } catch (Throwable ignored) { }
    }
}
