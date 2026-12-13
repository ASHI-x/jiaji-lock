package com.as.jiajilock;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 上限提醒：像小广告一样"啪"地弹一张卡片出来 */
public class WarnPopup {

    private static View current;
    private static WindowManager wm;

    public static void show(final Context ctx, String title, String body) {
        try {
            remove();
            wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;

            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.dlg_frame);
            card.setPadding(40, 28, 40, 22);

            TextView t = new TextView(ctx);
            t.setText(title);
            t.setTextColor(Color.WHITE);
            t.setTextSize(15);
            card.addView(t);

            View hr = new View(ctx);
            hr.setBackgroundColor(Color.WHITE);
            hr.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 1));
            card.addView(hr);

            TextView b = new TextView(ctx);
            b.setText(body);
            b.setTextColor(Color.rgb(220, 220, 230));
            b.setTextSize(13);
            b.setLineSpacing(8, 1f);
            b.setPadding(0, 22, 0, 0);
            card.addView(b);

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.END);
            row.setPadding(0, 26, 0, 0);
            row.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1f));
            TextView ok = new TextView(ctx);
            ok.setText("OK");
            ok.setTextSize(13);
            ok.setTextColor(Color.WHITE);
            ok.setBackgroundResource(R.drawable.dlg_ok);
            ok.setPadding(44, 12, 44, 12);
            ok.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    remove();
                }
            });
            row.addView(ok);
            card.addView(row);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP;
            lp.y = 140;
            wm.addView(card, lp);
            current = card;

            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    remove();
                }
            }, 15000);
        } catch (Throwable t) {
            // 没有悬浮窗权限就算了，别把服务搞崩
        }
    }

    public static void remove() {
        try {
            if (wm != null && current != null) wm.removeView(current);
        } catch (Throwable ignored) {
        }
        current = null;
    }
}