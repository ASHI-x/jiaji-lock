package com.as.jiajilock;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * 代码画的锁图标（不依赖 png，避免不同密度下 intrinsic 尺寸把布局撑坏）。
 * 白色小锁：上方弧形梁 + 下方圆角锁体（中间挖孔）。
 */
public class LockIcon extends Drawable {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF tmp = new RectF();
    private final int color;

    public LockIcon(int color) {
        this.color = color;
        p.setStyle(Paint.Style.FILL);
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height());
        if (s <= 0) return;
        float left = b.left + (b.width() - s) / 2f;
        float top = b.top + (b.height() - s) / 2f;

        // 1) 锁梁：上半圆 + 两条竖线
        p.setStyle(Paint.Style.STROKE);
        p.setColor(color);
        p.setStrokeWidth(s * 0.11f);
        p.setStrokeCap(Paint.Cap.BUTT);
        tmp.set(left + s * 0.245f, top + s * 0.08f, left + s * 0.755f, top + s * 0.60f);
        c.drawArc(tmp, 180f, 180f, false, p);
        c.drawLine(left + s * 0.245f, top + s * 0.34f, left + s * 0.245f, top + s * 0.46f, p);
        c.drawLine(left + s * 0.755f, top + s * 0.34f, left + s * 0.755f, top + s * 0.46f, p);

        // 2) 锁体：圆角矩形（用 EVEN_ODD 挖出锁孔，不画就是透的）
        path.reset();
        tmp.set(left + s * 0.13f, top + s * 0.42f, left + s * 0.87f, top + s * 0.94f);
        path.addRoundRect(tmp, s * 0.13f, s * 0.13f, Path.Direction.CW);
        path.addCircle(left + s * 0.5f, top + s * 0.63f, s * 0.075f, Path.Direction.CW);
        path.addRect(left + s * 0.472f, top + s * 0.63f, left + s * 0.528f, top + s * 0.80f,
                Path.Direction.CW);
        path.setFillType(Path.FillType.EVEN_ODD);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawPath(path, p);
    }

    @Override
    public void setAlpha(int alpha) {
        p.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        p.setColorFilter(cf);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
