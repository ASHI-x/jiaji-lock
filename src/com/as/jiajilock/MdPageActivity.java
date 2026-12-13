package com.as.jiajilock;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 通用 Markdown 页面：显示 README / 更新日志之类。
 *
 * 用法（Intent）：
 *   --es title  标题
 *   --es url    远程地址（可选，打开时后台拉，成功缓存）
 *   --es cache  缓存文件名（可选，默认按 title 取）
 *   --es raw    res/raw 里的内置兜底文件名（可选）
 *
 * 拉取策略：先显示缓存（没有就显示内置），后台再拉；拉失败静默保留现有内容，
 * 只把标题栏右边标成「缓存」。
 */
public class MdPageActivity extends Activity {

    private static final int WHITE = Color.rgb(255, 255, 255);
    private static final int DIM = Color.rgb(142, 142, 152);
    private static final int GREEN = Color.rgb(100, 230, 150);

    private LinearLayout content;
    private TextView state;
    private String cacheName;
    private String url;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        String title = in == null ? "说明" : nz(in.getStringExtra("title"), "说明");
        url = in == null ? "" : nz(in.getStringExtra("url"), "");
        cacheName = in == null ? "" : nz(in.getStringExtra("cache"), "");
        String raw = in == null ? "" : nz(in.getStringExtra("raw"), "");
        if (cacheName.isEmpty()) {
            cacheName = "md_" + title.hashCode() + ".md";
        }
        // 只允许安全文件名（reply() 历史上踩过路径穿越）
        if (!cacheName.matches("[A-Za-z0-9_.-]+")) {
            cacheName = "md_" + Math.abs(cacheName.hashCode()) + ".md";
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14), dp(12), dp(14), dp(8));

        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(14);
        back.setTextColor(GREEN);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        top.addView(back);

        TextView tname = new TextView(this);
        tname.setText("  " + title);
        tname.setTextSize(14);
        tname.setTextColor(WHITE);
        tname.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(tname);

        state = new TextView(this);
        state.setTextSize(11);
        state.setTextColor(DIM);
        state.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                load(true);
            }
        });
        top.addView(state);
        root.addView(top);

        ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), 0, dp(14), dp(20));
        sv.addView(content);
        root.addView(sv);

        setContentView(root);
        load(raw);
    }

    /** 先显示本地（缓存 > 内置），再后台拉 */
    private void load(String rawName) {
        String local = readCache();
        if (local == null && rawName != null && !rawName.isEmpty()) {
            local = readRaw(rawName);
        }
        show(local == null ? "还没有内容。点右上角重试。" : local, local != null);
        if (!url.isEmpty()) {
            fetch(rawName);
        }
    }

    private void load(boolean manual) {
        if (manual && url.isEmpty()) {
            Toast.makeText(this, "没有配置远程地址", Toast.LENGTH_SHORT).show();
            return;
        }
        load("");
    }

    private void show(String md, boolean has) {
        content.removeAllViews();
        content.addView(MdView.build(this, md));
    }

    private void fetch(final String rawName) {
        state.setText("拉取中…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String body = null;
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(10000);
                    c.setRequestProperty("User-Agent", "jiajilock");
                    if (c.getResponseCode() == 200) {
                        body = new String(readAll(c.getInputStream()), "UTF-8");
                    }
                    c.disconnect();
                } catch (Throwable ignored) {
                }
                final String got = body;
                if (got != null && got.length() > 0) {
                    writeCache(got);
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (got != null && got.length() > 0) {
                            show(got, true);
                            state.setText("已更新  ⟳");
                        } else {
                            state.setText("离线 · 缓存  ⟳");
                        }
                    }
                });
            }
        }, "md-fetch").start();
    }

    // ---- 缓存 ----

    private File cacheFile() {
        return new File(getFilesDir(), cacheName);
    }

    private String readCache() {
        try {
            File f = cacheFile();
            if (!f.exists() || f.length() == 0) return null;
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            String s = new String(readAll(in), "UTF-8");
            in.close();
            return s;
        } catch (Throwable t) {
            return null;
        }
    }

    private void writeCache(String s) {
        try {
            FileOutputStream fo = new FileOutputStream(cacheFile());
            fo.write(s.getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {
        }
    }

    private String readRaw(String name) {
        try {
            int id = getResources().getIdentifier(name, "raw", getPackageName());
            if (id == 0) return null;
            InputStream in = getResources().openRawResource(id);
            String s = new String(readAll(in), "UTF-8");
            in.close();
            return s;
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    private static String nz(String s, String def) {
        return (s == null || s.trim().isEmpty()) ? def : s;
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}