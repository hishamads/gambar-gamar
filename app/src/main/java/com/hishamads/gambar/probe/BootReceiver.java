package com.hishamads.gambar.probe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** يُظهر الزر العائم تلقائياً بعد تشغيل الشاشة. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        FloatingButtonService.send(c, FloatingButtonService.ACTION_SHOW);
    }
}
