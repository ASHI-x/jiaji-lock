package com.as.jiajilock;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 首次进入控制台的分步指引：
 * 半透明蒙版 + 目标挖空 + 箭头 + 说明卡片，点一下翻下一页。
 */
public class Guide {

    public static class Step {
        public final View target;
        public final String title;
        public final String body;

        public Step(View target, String title, String body) {
            this.target = target;
            this.title = title;
            this.body = body;
        }
    }

    private static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static final String TAG = "jiaji_guide_layer";

    public static void show(final Activity a, final List<Step> steps) {
        if (a == null || steps == null || steps.isEmpty()) return;
        final ViewGroup root = (ViewGroup) a.getWindow().getDecorView();
        // 已经有一层在显示，不叠加
        if (root.findViewWithTag(TAG) != null) return;
        final FrameLayout layer = new FrameLayout(a);
        layer.setTag(TAG);
        final Mask mask = new Mask(a);
        layer.addView(mask, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final TextView tip = new TextView(a);
        tip.setTextSize(13);
        tip.setTextColor(0xFFFFFFFF);
        tip.setLineSpacing(dp(a, 3), 1f);
        tip.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF000000);
        bg.setCornerRadius(dp(a, 0));
        bg.setStroke(dp(a, 1), 0xFFFFFFFF);
        tip.setBackground(bg);
        tip.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        layer.addView(tip);

        root.addView(layer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final int[] cur = {0};
        final Runnable paint = new Runnable() {
            @Override
            public void run() {
                if (cur[0] >= steps.size()) {
                    close(root, layer);
                    return;
                }
                Step s = steps.get(cur[0]);
                View t = s.target;
                if (t == null || !t.isAttachedToWindow()) {
                    cur[0]++;
                    run();
                    return;
                }
                int[] tv = new int[2];
                int[] ov = new int[2];
                t.getLocationOnScreen(tv);
                layer.getLocationOnScreen(ov);
                int pad = dp(a, 8);
                Rect hole = new Rect(
                        Math.max(0, tv[0] - ov[0] - pad),
                        Math.max(0, tv[1] - ov[1] - pad),
                        tv[0] - ov[0] + t.getWidth() + pad,
                        tv[1] - ov[1] + t.getHeight() + pad);
                int h = layer.getHeight() > 0 ? layer.getHeight() : a.getResources()
                        .getDisplayMetrics().heightPixels;
                boolean below = hole.bottom + dp(a, 90) < h;
                mask.setHole(hole, below);

                String tail = "\n\n" + (cur[0] + 1) + " / " + steps.size()
                        + "　点击继续";
                android.text.SpannableString ss =
                        new android.text.SpannableString(s.title + "\n" + s.body + tail);
                ss.setSpan(new android.text.style.ForegroundColorSpan(0xFFFFFFFF),
                        0, s.title.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ss.setSpan(new android.text.style.ForegroundColorSpan(0xFF8E8E98),
                        s.title.length() + 1 + s.body.length(), ss.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                tip.setText(ss);
                int w = Math.min(layer.getWidth() - dp(a, 40), dp(a, 300));
                if (w <= 0) w = dp(a, 260);
                tip.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                int th = tip.getMeasuredHeight();
                int left = Math.max(dp(a, 20),
                        Math.min(hole.centerX() - w / 2, layer.getWidth() - w - dp(a, 20)));
                int top = below ? hole.bottom + dp(a, 34) : hole.top - dp(a, 34) - th;
                if (top < dp(a, 10)) top = hole.bottom + dp(a, 34);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, th);
                lp.leftMargin = left;
                lp.topMargin = top;
                tip.setLayoutParams(lp);
                tip.invalidate();
            }
        };

        View.OnClickListener next = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cur[0]++;
                paint.run();
            }
        };
        layer.setOnClickListener(next);
        tip.setOnClickListener(next);
        mask.setOnClickListener(next);
        paint.run();
    }

    private static void close(ViewGroup root, View layer) {
        try {
            root.removeView(layer);
        } catch (Throwable ignored) {
        }
    }

    private static class Mask extends View {
        private final RectF hole = new RectF();
        private boolean has = false;
        private boolean below = true;
        private final Paint bg = new Paint();
        private final Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);

        Mask(Context c) {
            super(c);
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            bg.setColor(0xC0000000);
            cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(c, 1.2f));
            ring.setColor(0xFFFFFFFF);
            arrow.setColor(0xFFFFFFFF);
            arrow.setStyle(Paint.Style.FILL);
        }

        void setHole(Rect r, boolean below) {
            hole.set(r);
            this.below = below;
            has = true;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            cv.drawRect(0, 0, getWidth(), getHeight(), bg);
            if (!has) return;
            float r = dp(getContext(), 0);
            cv.drawRoundRect(hole, r, r, cut);
            cv.drawRoundRect(hole, r, r, ring);
            float cx = hole.centerX();
            float fromY = below ? hole.bottom + dp(getContext(), 26)
                    : hole.top - dp(getContext(), 26);
            float toY = below ? hole.bottom + dp(getContext(), 5)
                    : hole.top - dp(getContext(), 5);
            cv.drawLine(cx, fromY, cx, toY, arrow);
            Path p = new Path();
            float w = dp(getContext(), 6);
            p.moveTo(cx, toY);
            p.lineTo(cx - w, toY + (below ? w * 1.6f : -w * 1.6f));
            p.lineTo(cx + w, toY + (below ? w * 1.6f : -w * 1.6f));
            p.close();
            cv.drawPath(p, arrow);
        }
    }
}