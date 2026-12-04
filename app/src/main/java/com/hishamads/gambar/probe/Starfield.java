package com.hishamads.gambar.probe;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import java.util.Random;

/** خلفية سماء ليلية بنجوم وتوهج برتقالي وأزرق، على طابع واجهة السيارة. */
public class Starfield extends Drawable {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] sx = new float[140], sy = new float[140], sr = new float[140];
    private final int[] sa = new int[140];

    public Starfield() {
        Random r = new Random(7);
        for (int i = 0; i < sx.length; i++) {
            sx[i] = r.nextFloat(); sy[i] = r.nextFloat() * 0.8f;
            sr[i] = 0.6f + r.nextFloat() * 1.6f; sa[i] = 60 + r.nextInt(170);
        }
    }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        int w = b.width(), h = b.height();
        p.setShader(new LinearGradient(0, 0, 0, h, new int[]{0xFF0B1226, 0xFF070A14, 0xFF05060A}, null, Shader.TileMode.CLAMP));
        c.drawRect(b, p);
        p.setShader(new RadialGradient(w * 0.30f, h * 0.55f, w * 0.45f, 0x332C5BD6, 0x00000000, Shader.TileMode.CLAMP));
        c.drawRect(b, p);
        p.setShader(new RadialGradient(w * 0.62f, h * 0.72f, w * 0.40f, 0x26F2852A, 0x00000000, Shader.TileMode.CLAMP));
        c.drawRect(b, p);
        p.setShader(null);
        for (int i = 0; i < sx.length; i++) {
            p.setColor((sa[i] << 24) | 0xFFFFFF);
            c.drawCircle(sx[i] * w, sy[i] * h, sr[i], p);
        }
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
