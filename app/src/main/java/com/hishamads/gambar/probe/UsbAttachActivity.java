package com.hishamads.gambar.probe;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * يفتحه أندرويد لما ينوصل الدنقل. لو اخترت قمبر قمر مع «الاستخدام دائماً»،
 * يصير إذن الدنقل دائماً (ما يتكرر السؤال كل تشغيل) ويفتح CarPlay داخل النافذة تلقائياً.
 */
public class UsbAttachActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        startActivity(new Intent(this, DashboardActivity.class).putExtra("autoCarplay", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }
}
