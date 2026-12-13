package com.as.jiajilock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/**
 * 和 App 黑底白框风格一致的水平滑条：
 * 白色细轨道 + 白色方块滑块 + 已选比例部分填充主色绿（按比例变色）。
 */
public class Slider extends View {
    public interface OnChange {
        void on(int value);
    }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private int max = 100;
    private int prog = 0;
    private OnChange cb;

    public Slider(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
    }

    public void setMax(int m) {
        max = m < 1 ? 1 : m;
        if (prog > max) prog = max;
        invalidate();
    }

    public void setProgress(int v) {
        prog = v < 0 ? 0 : (v > max ? max : v);
        invalidate();
    }

    public int getProgress() {
        return prog;
    }

    public void setOnChange(OnChange c) {
        cb = c;
    }

    private float thumb() {
        return 14 * dp;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int want = (int) (40 * dp);
        int mode = MeasureSpec.getMode(heightSpec);
        int h = (mode == MeasureSpec.EXACTLY) ? MeasureSpec.getSize(heightSpec) : want;
        if (h > want) h = want;
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cy = h / 2f;
        float tw = thumb();
        float l = tw / 2f + 1;
        float r = w - tw / 2f - 1;
        if (r <= l) return;
        float trackH = Math.max(2f, 2 * dp);

        // 轨道：白
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.WHITE);
        cv.drawRect(l, cy - trackH / 2f, r, cy + trackH / 2f, p);

        // 进度：按比例填绿
        float px = l + (r - l) * ((float) prog / (float) max);
        p.setColor(Color.rgb(100, 230, 150));
        if (px > l) cv.drawRect(l, cy - trackH / 2f, px, cy + trackH / 2f, p);

        // 滑块：白方块
        p.setColor(Color.WHITE);
        float half = tw / 2f;
        cv.drawRect(px - half, cy - half, px + half, cy + half, p);
    }

    private void fromX(float x) {
        float tw = thumb();
        float l = tw / 2f + 1;
        float r = getWidth() - tw / 2f - 1;
        if (r <= l) return;
        float t = (x - l) / (r - l);
        if (t < 0) t = 0;
        if (t > 1) t = 1;
        int v = Math.round(t * max);
        if (v < 1) v = 1;
        if (v > max) v = max;
        if (v != prog) {
            prog = v;
            invalidate();
            if (cb != null) cb.on(v);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                fromX(e.getX());
                return true;
            case MotionEvent.ACTION_UP:
                fromX(e.getX());
                performClick();
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}