package com.as.jiajilock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ScrollView;

/**
 * 全部用 Canvas 画出来的小图形。
 * 目的：箭头、圆圈这些"图标类"的东西不要拿字符（> O (M)）顶替，也不受字体影响。
 */
public class Glyphs {

    private static float dp(Context c, float v) {
        return v * c.getResources().getDisplayMetrics().density;
    }

    private static Paint stroke(int color, float w) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(color);
        return p;
    }

    private static Paint fill(int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        return p;
    }

    /** 框内滑条：跟着某个 ScrollView 走（例图里框右侧那条） */
    public static class VScrollBar extends View {
        private final Paint track;
        private final Paint thumb;
        private ScrollView target;

        public VScrollBar(Context c) {
            super(c);
            track = fill(Color.rgb(34, 34, 44));
            thumb = fill(Color.rgb(124, 124, 146));
        }

        public void bind(final ScrollView sv) {
            target = sv;
            sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
                @Override
                public void onScrollChange(View v, int sx, int sy, int ox, int oy) {
                    invalidate();
                }
            });
            postInvalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            cv.drawRect(0, 0, w, h, track);

            // 每次都实时算：内容高 / 视口高 / 当前滚动位置
            float len = 1f, top = 0f;
            if (target != null) {
                int vh = target.getHeight();
                int ch = target.getChildCount() > 0 ? target.getChildAt(0).getHeight() : 0;
                if (vh > 0 && ch > vh) {
                    len = Math.max(0.08f, vh / (float) ch);
                    float max = ch - vh;
                    float p = max <= 0 ? 0 : target.getScrollY() / max;
                    if (p < 0) p = 0;
                    if (p > 1) p = 1;
                    top = p * (1f - len);
                }
            }
            float y0 = top * h;
            float y1 = y0 + len * h;
            if (y1 - y0 < w) y1 = y0 + w;
            cv.drawRect(0, y0, w, y1, thumb);
        }
    }

    /** 对勾 / 叉 / 小箭头（手绘，不依赖字体有没有这个字形） */
    public static class Mark extends View {
        public static final int OK = 0;
        public static final int BAD = 1;
        public static final int GO = 2;

        private final int mode;
        private final int color;

        public Mark(Context c, int mode, int color) {
            super(c);
            this.mode = mode;
            this.color = color;
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = dp(getContext(), 1f);
            Paint p = stroke(color, 2.4f * d);
            float cx = w * 0.5f, cy = h * 0.5f;
            if (mode == OK) {
                Path pa = new Path();
                pa.moveTo(cx - 0.32f * w, cy + 0.02f * h);
                pa.lineTo(cx - 0.08f * w, cy + 0.28f * h);
                pa.lineTo(cx + 0.34f * w, cy - 0.28f * h);
                cv.drawPath(pa, p);
            } else if (mode == BAD) {
                cv.drawLine(cx - 0.28f * w, cy - 0.28f * h, cx + 0.28f * w, cy + 0.28f * h, p);
                cv.drawLine(cx + 0.28f * w, cy - 0.28f * h, cx - 0.28f * w, cy + 0.28f * h, p);
            } else {
                Path pa = new Path();
                pa.moveTo(cx - 0.20f * w, cy - 0.30f * h);
                pa.lineTo(cx + 0.20f * w, cy);
                pa.lineTo(cx - 0.20f * w, cy + 0.30f * h);
                cv.drawPath(pa, p);
            }
        }
    }

    /** 小角标：直角细框 + "?"（点开看说明），风格和别处一致 */
    public static class Badge extends View {
        private final int color;

        public Badge(Context c, int color) {
            super(c);
            this.color = color;
            setClickable(true);
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = dp(getContext(), 1f);
            float pad = d;                    // 细框贴边，整体更小
            cv.drawRect(pad, pad, w - pad, h - pad, stroke(color, Math.max(1f, d * 0.9f)));
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(color);
            // 用打进 APK 的等宽字体（系统的 monospace 会被用户字体覆盖）
            try {
                tp.setTypeface(getResources().getFont(R.font.mono));
            } catch (Throwable t) {
                tp.setTypeface(android.graphics.Typeface.MONOSPACE);
            }
            tp.setTextSize(h - 6f * d);
            tp.setTextAlign(Paint.Align.CENTER);
            Paint.FontMetrics fm = tp.getFontMetrics();
            float ty = h / 2f - (fm.ascent + fm.descent) / 2f;
            cv.drawText("?", w / 2f, ty, tp);
        }
    }

    /** 方角开关（滑动条那种 toggle，直角、无圆角） */
    public static class Toggle extends View {
        public interface OnChange {
            void onChanged(boolean v);
        }

        private boolean on;
        private OnChange cb;

        public Toggle(Context c, boolean init) {
            super(c);
            on = init;
            setClickable(true);
            setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    on = !on;
                    invalidate();
                    if (cb != null) cb.onChanged(on);
                }
            });
        }

        public boolean isOn() {
            return on;
        }

        public void setOn(boolean b) {
            on = b;
            invalidate();
        }

        public void setOnChange(OnChange l) {
            cb = l;
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = dp(getContext(), 1f);
            float pad = 2.5f * d;
            Paint frame = stroke(on ? Color.rgb(100, 230, 150) : Color.rgb(130, 130, 145), 1.6f * d);
            cv.drawRect(pad, pad, w - pad, h - pad, frame);
            float kw = (w - 4 * pad) / 2f;
            Paint knob = fill(on ? Color.rgb(100, 230, 150) : Color.rgb(110, 110, 125));
            if (on) {
                cv.drawRect(w - 2 * pad - kw, 2 * pad, w - 2 * pad, h - 2 * pad, knob);
            } else {
                cv.drawRect(2 * pad, 2 * pad, 2 * pad + kw, h - 2 * pad, knob);
            }
        }
    }

    /**
     * 三档滑块（等级选择）：Moderate / normal / high
     * 绿色 | 黄色 | 橙色 三段（带斜纹），可以点也可以拖。
     */
    public static class ModeSlider extends View {
        public interface OnPick {
            void onPick(int idx);
        }

        private static final int C0 = Color.rgb(80, 210, 130);
        private static final int C1 = Color.rgb(235, 205, 80);
        private static final int C2 = Color.rgb(245, 125, 60);

        private int sel;
        private OnPick cb;

        public ModeSlider(Context c, int init) {
            super(c);
            sel = Math.max(0, Math.min(2, init));
            setClickable(true);
        }

        public void setOnPick(OnPick l) {
            cb = l;
        }

        public void setSel(int i) {
            sel = Math.max(0, Math.min(2, i));
            invalidate();
        }

        private void pick(float x) {
            int w = getWidth();
            if (w <= 0) return;
            int i = (int) (x / (w / 3f));
            if (i < 0) i = 0;
            if (i > 2) i = 2;
            if (i != sel) {
                sel = i;
                invalidate();
                if (cb != null) cb.onPick(i);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_MOVE:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    pick(e.getX());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    getParent().requestDisallowInterceptTouchEvent(false);
                    pick(e.getX());
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = dp(getContext(), 1f);
            float barTop = h * 0.5f - 5 * d;
            float barBot = h * 0.5f + 5 * d;
            int[] cols = {C0, C1, C2};
            float seg = w / 3f;
            Paint line = stroke(Color.BLACK, 1f * d);
            for (int i = 0; i < 3; i++) {
                float x0 = i * seg;
                float x1 = x0 + seg - (i < 2 ? 2 * d : 0);
                Paint f = fill(cols[i]);
                cv.drawRect(x0, barTop, x1, barBot, f);
                // 斜纹
                cv.save();
                cv.clipRect(x0, barTop, x1, barBot);
                for (float x = x0 - (barBot - barTop); x < x1 + (barBot - barTop); x += 7 * d) {
                    cv.drawLine(x, barBot, x + (barBot - barTop), barTop, line);
                }
                cv.restore();
            }
            // 选中的档：中间一个实心圆钮
            float cx = seg * (sel + 0.5f);
            float r = (barBot - barTop) * 1.15f;
            cv.drawCircle(cx, h * 0.5f, r, fill(cols[sel]));
            cv.drawCircle(cx, h * 0.5f, r, stroke(Color.BLACK, 2f * d));
        }
    }

    /** 标题前缀的 ">>" 双箭头 */
    public static class Chevron extends View {
        private final Paint p;

        public Chevron(Context c, int color) {
            super(c);
            p = stroke(color, dp(c, 2.6f));
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float dy = dp(getContext(), 3.5f);
            float midY = h * 0.5f;
            float aw = w * 0.30f;
            float gap = dp(getContext(), 3f);
            for (int i = 0; i < 2; i++) {
                float x0 = dp(getContext(), 2f) + i * (aw + gap);
                Path pa = new Path();
                pa.moveTo(x0, dy);
                pa.lineTo(x0 + aw, midY);
                pa.lineTo(x0, h - dy);
                cv.drawPath(pa, p);
            }
        }
    }

    /** 单个 ">" 箭头；selected = 当前面板 → 更亮、更粗、更大 */
    public static class Arrow extends View {
        private boolean selected;

        public Arrow(Context c, boolean sel) {
            super(c);
            selected = sel;
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = dp(getContext(), 1f);
            // 选中只换颜色高亮，不加粗
            Paint p = stroke(selected ? Color.rgb(120, 240, 170) : Color.rgb(104, 104, 120), 2.0f * d);
            float x0 = 3.5f * d;
            float x1 = w - 3.5f * d;
            float dy = 4f * d;
            Path pa = new Path();
            pa.moveTo(x0, dy);
            pa.lineTo(x1, h * 0.5f);
            pa.lineTo(x0, h - dy);
            cv.drawPath(pa, p);
        }
    }

    /**
     * 圆圈（状态灯）。
     * ok = 该面板是否就绪（绿/红）；selected = 当前面板 → 外面加一圈发光；
     * label 非空时在圈里画一个手绘字母（如 M / B，用线段画，不是文字）。
     */
    public static class Circle extends View {
        private final boolean ok;
        private final boolean selected;
        private final String label;

        public Circle(Context c, boolean ok, boolean selected, String label) {
            super(c);
            this.ok = ok;
            this.selected = selected;
            this.label = label;
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = dp(getContext(), 1f);
            float cx = w * 0.5f, cy = h * 0.5f;
            int col = ok ? Color.rgb(90, 220, 140) : Color.rgb(240, 90, 90);
            float sw = (selected ? 3.2f : 2.4f) * d;
            float r = Math.min(w, h) * 0.5f - sw - (selected ? 4f * d : 2f * d);

            if (selected) {
                Paint glow = stroke(Color.argb(70, Color.red(col), Color.green(col), Color.blue(col)),
                        sw + 4f * d);
                cv.drawCircle(cx, cy, r + 3.5f * d, glow);
            }
            cv.drawCircle(cx, cy, r, stroke(col, sw));

            if (label != null && !label.isEmpty()) {
                // 手绘字母：M → 4 段线；B → 竖线 + 两个半圆
                Paint lp = stroke(col, r * 0.24f);
                if ("M".equals(label)) {
                    float x0 = cx - 0.34f * r, x1 = cx + 0.34f * r;
                    float yT = cy - 0.36f * r, yB = cy + 0.36f * r, yM = cy + 0.10f * r;
                    Path m = new Path();
                    m.moveTo(x0, yB);
                    m.lineTo(x0, yT);
                    m.lineTo(cx, yM);
                    m.lineTo(x1, yT);
                    m.lineTo(x1, yB);
                    cv.drawPath(m, lp);
                } else {
                    float x0 = cx - 0.22f * r;
                    float yT = cy - 0.36f * r, yB = cy + 0.36f * r;
                    Path b = new Path();
                    b.moveTo(x0, yT);
                    b.lineTo(x0, yB);
                    cv.drawPath(b, lp);
                    android.graphics.RectF r1 = new android.graphics.RectF(
                            x0, yT, x0 + 0.5f * r, cy - 0.02f * r);
                    android.graphics.RectF r2 = new android.graphics.RectF(
                            x0, cy + 0.02f * r, x0 + 0.62f * r, yB);
                    cv.drawArc(r1, -90, 180, false, lp);
                    cv.drawArc(r2, -90, 180, false, lp);
                }
            } else {
                // 无字母：就绪画实心点，未就绪画空心
                if (ok) cv.drawCircle(cx, cy, r * 0.30f, fill(col));
            }
        }
    }
}
