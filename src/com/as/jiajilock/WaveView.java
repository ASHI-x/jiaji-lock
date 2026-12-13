package com.as.jiajilock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

/** 底部装饰：3 条缓慢波动 + 渐变的波纹线（只红/蓝/白三色） */
public class WaveView extends View {

    private static final int WHITE = Color.rgb(255, 255, 255);
    private static final int RED = Color.rgb(255, 70, 70);
    private static final int BLUE = Color.rgb(80, 150, 255);

    private final Paint p1 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint p2 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint p3 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler h = new Handler(Looper.getMainLooper());
    private float phase = 0f;
    private boolean running = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            phase += 0.045f;
            if (phase > (float) (Math.PI * 2)) phase -= (float) (Math.PI * 2);
            invalidate();
            if (running) h.postDelayed(this, 60);
        }
    };

    public WaveView(Context c) {
        super(c);
        p1.setStyle(Paint.Style.STROKE);
        p1.setStrokeWidth(2.6f);
        p2.setStyle(Paint.Style.STROKE);
        p2.setStrokeWidth(2.0f);
        p3.setStyle(Paint.Style.STROKE);
        p3.setStrokeWidth(1.6f);
        p1.setAlpha(170);
        p2.setAlpha(140);
        p3.setAlpha(110);
    }

    @Override
    protected void onSizeChanged(int w, int hh, int oldw, int oldh) {
        super.onSizeChanged(w, hh, oldw, oldh);
        p1.setShader(new LinearGradient(0, 0, w, 0,
                new int[]{WHITE, BLUE}, null, Shader.TileMode.CLAMP));
        p2.setShader(new LinearGradient(0, 0, w, 0,
                new int[]{BLUE, RED}, null, Shader.TileMode.CLAMP));
        p3.setShader(new LinearGradient(0, 0, w, 0,
                new int[]{RED, WHITE}, null, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        h.postDelayed(tick, 100);
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        h.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int hh = getHeight();
        if (w <= 0 || hh <= 0) return;
        float mid = hh * 0.5f;
        for (int k = 0; k < 3; k++) {
            Paint p = (k == 0) ? p1 : (k == 1 ? p2 : p3);
            android.graphics.Path path = new android.graphics.Path();
            float amp = hh * (k == 0 ? 0.26f : (k == 1 ? 0.22f : 0.18f));
            for (int x = 0; x <= w; x += 6) {
                float t = (float) x / w;
                float y = mid
                        + (float) Math.sin(t * Math.PI * 2 * 1.5f + phase + k * 1.1f) * amp
                        + (float) Math.sin(t * Math.PI * 2 * 0.7f - phase + k) * (hh * 0.09f);
                if (x == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            canvas.drawPath(path, p);
        }
    }
}