package com.as.jiajilock;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 统计页。
 *   今日：环形占比 + 24 小时分时波形
 *   本周：环形占比 + 近 7 天每日总量（横轴日期）
 *   本月：环形占比 + 近 30 天每日总量（横轴日期）
 * 数据：files/hist/yyyyMMdd.txt（跨天归档）、prefs tot:*（今天）、route（今天的分时）
 */
public class StatsActivity extends Activity {

    private static final int WHITE = Color.rgb(255, 255, 255);
    private static final int DIM = Color.rgb(142, 142, 152);
    private static final int GREEN = Color.rgb(100, 230, 150);
    private static final int RED = Color.rgb(240, 90, 90);
    private static final int YELLOW = Color.rgb(240, 210, 90);
    private static final int BLUE = Color.rgb(130, 180, 250);
    private static final int GREY = Color.rgb(120, 120, 128);
    private static final int LINE = Color.rgb(52, 52, 52);
    private static final int GRID = Color.rgb(58, 58, 64);

    /** 环图配色：红黄绿蓝白 + 灰（其他） */
    private static final int[] PAL = {BLUE, GREEN, YELLOW, RED, WHITE, GREY};

    private LinearLayout body;
    private LinearLayout tabsRow;
    private int range = 0;          // 0=今日 1=本周 2=本月

    private final List<String> days = new ArrayList<String>();
    /** dailySeries 生成时一并记下的日期 key（yyyyMMdd），点每日节点时查明细用 */
    private final List<String> dayKeys = new ArrayList<String>();
    /** 图表下方的明细条：点环图扇区 / 分时柱 / 每日节点，都往这里写 */
    private TextView detailBar;
    private final Map<String, Map<String, Long>> byDay =
            new HashMap<String, Map<String, Long>>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        loadHistory();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.setPadding(dp(14), dp(10), dp(14), dp(10));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = tv("‹ 返回", 14, GREEN);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        top.addView(back);
        top.addView(tv("  统计", 16, WHITE));
        root.addView(top);

        tabsRow = new LinearLayout(this);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setPadding(0, dp(8), 0, dp(8));
        root.addView(tabsRow);

        detailBar = tv("点一下图里的块看明细", 11, DIM);
        detailBar.setBackgroundResource(R.drawable.panel_frame);
        detailBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.bottomMargin = dp(8);
        root.addView(detailBar, dlp);

        View hr0 = new View(this);
        hr0.setBackgroundColor(LINE);
        root.addView(hr0, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(8), 0, dp(20));
        sv.addView(body);
        root.addView(sv);

        setContentView(root);
        render();
    }

    // ---------------- 数据 ----------------

    private void loadHistory() {
        days.clear();
        byDay.clear();
        try {
            File dir = new File(getFilesDir(), "hist");
            File[] fs = dir.listFiles();
            List<File> txt = new ArrayList<File>();
            if (fs != null) {
                for (File f : fs) {
                    if (f.getName().endsWith(".txt")) txt.add(f);
                }
            }
            java.util.Collections.sort(txt, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return a.getName().compareTo(b.getName());
                }
            });
            // 页面侧一律读「磁盘上有的」（最多 30 份，每份几 KB）；
            // 保留多少天由 pruneHist 的 hist_days 决定 ——
            // 以前两边共用一个值，导致「本月」只剩 7 根柱子。
            int from = Math.max(0, txt.size() - 30);
            for (int i = from; i < txt.size(); i++) {
                File f = txt.get(i);
                String day = f.getName().substring(0, 8);
                Map<String, Long> m = new HashMap<String, Long>();
                try {
                    FileInputStream in = new FileInputStream(f);
                    byte[] buf = new byte[(int) f.length()];
                    int n = in.read(buf);
                    in.close();
                    if (n > 0) {
                        String[] lines = new String(buf, 0, n, "UTF-8").split("\n");
                        for (String ln : lines) {
                            String[] p = ln.split("\t");
                            if (p.length < 2) continue;
                            try {
                                m.put(p[0].trim(), Long.parseLong(p[1].trim()));
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
                days.add(day);
                byDay.put(day, m);
            }
        } catch (Throwable ignored) {
        }

        String today = new java.text.SimpleDateFormat("yyyyMMdd",
                java.util.Locale.US).format(new java.util.Date());
        Map<String, Long> tm = new HashMap<String, Long>();
        for (String[] r : AppRepo.todayTotals(this)) {
            try {
                tm.put(r[0], Long.parseLong(r[1]));
            } catch (Throwable ignored) {
            }
        }
        if (!days.isEmpty() && days.get(days.size() - 1).equals(today)) {
            days.remove(days.size() - 1);
        }
        days.add(today);
        byDay.put(today, tm);
    }

    private long[] hoursToday() {
        long[] h = new long[24];
        try {
            for (String[] r : AppRepo.todayRoutes(this)) {
                int hour = 0;
                try {
                    hour = Integer.parseInt(r[0].substring(0, 2));
                } catch (Throwable ignored) {
                }
                if (hour < 0 || hour > 23) continue;
                long sec = 0;
                try {
                    sec = Long.parseLong(r[2]);
                } catch (Throwable ignored) {
                }
                h[hour] += sec;
            }
        } catch (Throwable ignored) {
        }
        return h;
    }

    private List<String[]> agg(int backDays) {
        Map<String, Long> sum = new HashMap<String, Long>();
        int from = Math.max(0, days.size() - backDays);
        for (int i = from; i < days.size(); i++) {
            Map<String, Long> m = byDay.get(days.get(i));
            if (m == null) continue;
            for (Map.Entry<String, Long> e : m.entrySet()) {
                Long old = sum.get(e.getKey());
                sum.put(e.getKey(), (old == null ? 0 : old) + (e.getValue() == null ? 0 : e.getValue()));
            }
        }
        List<String[]> out = new ArrayList<String[]>();
        for (Map.Entry<String, Long> e : sum.entrySet()) {
            if (e.getValue() > 0) out.add(new String[]{e.getKey(), String.valueOf(e.getValue())});
        }
        java.util.Collections.sort(out, new Comparator<String[]>() {
            @Override
            public int compare(String[] a, String[] b) {
                return Long.compare(Long.parseLong(b[1]), Long.parseLong(a[1]));
            }
        });
        return out;
    }

    /**
     * 最近 n 天的每日总量 + 日期标签。
     * 按日历逐日回溯，缺的那天补 0 —— 否则中间有几天没开机，
     * 折线会把缺口挤掉，看起来像"天天都在用"。
     */
    private long[] dailySeries(int n, List<String> labels) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd",
                java.util.Locale.US);
        java.util.Calendar now = java.util.Calendar.getInstance();
        String thisMonth = f.format(now.getTime()).substring(0, 6);

        long[] out = new long[n];
        dayKeys.clear();
        for (int i = 0; i < n; i++) {
            java.util.Calendar c = (java.util.Calendar) now.clone();
            c.add(java.util.Calendar.DAY_OF_YEAR, -(n - 1 - i));
            String day = f.format(c.getTime());
            dayKeys.add(day);
            long sum = 0;
            Map<String, Long> m = byDay.get(day);
            if (m != null) {
                for (Long v : m.values()) sum += (v == null ? 0 : v);
            }
            out[i] = sum;
            // 跨月时用 M/D，同月只写"日"
            if (day.substring(0, 6).equals(thisMonth)) {
                labels.add(String.valueOf(Integer.parseInt(day.substring(6, 8))));
            } else {
                labels.add(Integer.parseInt(day.substring(4, 6)) + "/"
                        + Integer.parseInt(day.substring(6, 8)));
            }
        }
        return out;
    }

    // ---------------- 渲染 ----------------

    private void render() {
        renderTabs();
        body.removeAllViews();
        detail("点一下图里的块看明细");

        String[] names = {"今日", "本周", "本月"};
        int[] back = {1, 7, 30};

        // ---- 环形占比 ----
        List<String[]> list = agg(back[range]);
        long total = 0;
        for (String[] r : list) total += Long.parseLong(r[1]);

        body.addView(sec(names[range] + "总时长"));

        LinearLayout ringBox = new LinearLayout(this);
        ringBox.setOrientation(LinearLayout.HORIZONTAL);
        ringBox.setGravity(Gravity.CENTER_VERTICAL);

        List<Ring.Slice> slices = new ArrayList<Ring.Slice>();
        int show = Math.min(list.size(), 5);
        long shown = 0;
        for (int i = 0; i < show; i++) {
            long v = Long.parseLong(list.get(i)[1]);
            slices.add(new Ring.Slice(v, PAL[i % PAL.length]));
            shown += v;
        }
        if (total > shown) slices.add(new Ring.Slice(total - shown, GREY));

        // 匿名类里只能用 effectively final 的局部变量
        final List<String[]> fList = list;
        final long fTotal = total;
        final int fShow = show;
        Ring ring = new Ring(this, slices, total, dur(total));
        ring.onPick = new Ring.OnPick() {
            @Override
            public void onPick(int i) {
                pickSlice(fList, i, fTotal, fShow);
            }
        };
        ringBox.addView(ring, new LinearLayout.LayoutParams(dp(132), dp(132)));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(16), 0, 0, 0);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        right.setLayoutParams(rp);
        // 总量已经在环心，这里不再重复；改成补充信息
        right.addView(tv(names[range] + "累计使用", 12, WHITE));
        right.addView(tv("共 " + list.size() + " 个应用", 11, DIM));
        if (range > 0) {   // 今日的"日均"就是总时长，没意义
            TextView avg = tv("日均 " + durLong(total / Math.max(1, back[range])), 11, DIM);
            avg.setPadding(0, dp(4), 0, 0);
            right.addView(avg);
        }
        ringBox.addView(right);

        body.addView(ringBox);

        // 图例
        LinearLayout legend = new LinearLayout(this);
        legend.setOrientation(LinearLayout.VERTICAL);
        legend.setPadding(0, dp(10), 0, dp(4));
        for (int i = 0; i < show; i++) {
            String[] r = list.get(i);
            View row = legendRow(label(r[0]), Long.parseLong(r[1]), total,
                    PAL[i % PAL.length]);
            final int pickIdx = i;
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pickSlice(fList, pickIdx, fTotal, fShow);
                }
            });
            legend.addView(row);
        }
        if (list.size() > show) {
            long rest = total - shown;
            legend.addView(legendRow("其他 " + (list.size() - show) + " 个", rest, total, GREY));
        }
        if (list.isEmpty()) {
            legend.addView(tv("没有记录", 12, DIM));
        }
        body.addView(legend);

        // ---- 曲线 ----
        if (range == 0) {
            long[] hours = hoursToday();
            long hmax = 0;
            for (long v : hours) hmax = Math.max(hmax, v);
            body.addView(sec("分时 · 每小时用量　　峰值 " + dur(hmax)));
            body.addView(sub("纵轴：小时用量　横轴：0–23 时　左右拖动查看"));
            Seg seg = new Seg(this, hours);
            seg.onPick = new Seg.OnPick() {
                @Override
                public void onPick(int hour) {
                    showHour(hour);
                }
            };
            body.addView(seg, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(175)));
        } else {
            List<String> labels = new ArrayList<String>();
            long[] series = dailySeries(range == 1 ? 7 : 30, labels);
            long max = 0;
            for (long v : series) max = Math.max(max, v);
            body.addView(sec((range == 1 ? "本周" : "本月") + "每日用量　　峰值 " + dur(max)));
            body.addView(sub("纵轴：当天总时长　横轴：日期（日）　左右拖动查看"));
            Day chart = new Day(this, series, labels);
            chart.onPick = new Day.OnPick() {
                @Override
                public void onPick(int i) {
                    showDay(i);
                }
            };
            body.addView(chart, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(175)));
        }
    }

    // ---------------- 点击查看明细 -------------

    private void detail(String s) {
        if (detailBar == null) return;
        detailBar.setText(s);
        detailBar.setTextColor(WHITE);
    }

    private void showAppDetail(String name, long sec, long total, int rank, int count) {
        int pct = total <= 0 ? 0 : Math.round(sec * 100f / total);
        detail(name + "\n" + durLong(sec) + " · 占比 " + pct + "% · 排名 " + rank + "/" + count);
    }

    /** 环图扇区 / 图例行：0..show-1 是具体应用，最后一个是“其他” */
    private void pickSlice(List<String[]> list, int i, long total, int show) {
        if (list == null || list.isEmpty()) return;
        if (i < show && i < list.size()) {
            long v = Long.parseLong(list.get(i)[1]);
            showAppDetail(label(list.get(i)[0]), v, total, i + 1, list.size());
            return;
        }
        long rest = 0;
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (int k = show; k < list.size(); k++) {
            long v = Long.parseLong(list.get(k)[1]);
            rest += v;
            if (n < 4) {
                if (n > 0) sb.append(" · ");
                sb.append(label(list.get(k)[0])).append(' ').append(durLong(v));
                n++;
            }
        }
        int pct = total <= 0 ? 0 : Math.round(rest * 100f / total);
        detail("其他 " + (list.size() - show) + " 个\n" + durLong(rest) + " · 占比 " + pct + "%"
                + (sb.length() == 0 ? "" : "\n" + sb));
    }

    /** 分时柱：这个小时里各应用用了多久 */
    private void showHour(int hour) {
        List<String[]> d = hourDetail(hour);
        long total = 0;
        for (String[] r : d) total += Long.parseLong(r[1]);
        if (d.isEmpty()) {
            detail(hour + " 时 · 没有记录");
        } else {
            detail(hour + " 时 · 共 " + durLong(total) + "\n" + joinTop(d, 4, total));
        }
    }

    /** 每日节点：这一天各应用用了多久 */
    private void showDay(int i) {
        if (i < 0 || i >= dayKeys.size()) return;
        String day = dayKeys.get(i);
        List<String[]> d = sortDesc(byDay.get(day));
        long total = 0;
        for (String[] r : d) total += Long.parseLong(r[1]);
        String lb = day;
        if (day.length() == 8) {
            lb = Integer.parseInt(day.substring(4, 6)) + "/" + Integer.parseInt(day.substring(6, 8));
        }
        if (d.isEmpty()) {
            detail(lb + " · 没有记录");
        } else {
            detail(lb + " · 共 " + durLong(total) + "\n" + joinTop(d, 4, total));
        }
    }

    /** 前 max 个 + “其他 N 个”，一行给出来 */
    private String joinTop(List<String[]> d, int max, long total) {
        StringBuilder sb = new StringBuilder();
        long top = 0;
        int n = 0;
        for (int i = 0; i < d.size() && i < max; i++) {
            long v = Long.parseLong(d.get(i)[1]);
            top += v;
            if (n > 0) sb.append(" · ");
            sb.append(label(d.get(i)[0])).append(' ').append(durLong(v));
            n++;
        }
        if (d.size() > max) {
            sb.append(" · 其他 ").append(d.size() - max).append(" 个 ")
                    .append(durLong(total - top));
        }
        return sb.toString();
    }

    private List<String[]> hourDetail(int hour) {
        Map<String, Long> m = new HashMap<String, Long>();
        try {
            for (String[] r : AppRepo.todayRoutes(this)) {
                int h;
                try {
                    h = Integer.parseInt(r[0].substring(0, 2));
                } catch (Throwable t) {
                    continue;
                }
                if (h != hour) continue;
                long sec;
                try {
                    sec = Long.parseLong(r[2]);
                } catch (Throwable t) {
                    continue;
                }
                if (sec <= 0) continue;
                Long o = m.get(r[1]);
                m.put(r[1], (o == null ? 0L : o) + sec);
            }
        } catch (Throwable ignored) {
        }
        return sortDesc(m);
    }

    private List<String[]> sortDesc(Map<String, Long> m) {
        List<String[]> out = new ArrayList<String[]>();
        if (m != null) {
            for (Map.Entry<String, Long> e : m.entrySet()) {
                long v = (e.getValue() == null) ? 0 : e.getValue();
                if (v > 0) out.add(new String[]{e.getKey(), String.valueOf(v)});
            }
        }
        java.util.Collections.sort(out, new Comparator<String[]>() {
            @Override
            public int compare(String[] a, String[] b) {
                return Long.compare(Long.parseLong(b[1]), Long.parseLong(a[1]));
            }
        });
        return out;
    }

    private void renderTabs() {
        tabsRow.removeAllViews();
        String[] names = {"今日", "本周", "本月"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView tb = tv(names[i], 12, i == range ? GREEN : DIM);
            tb.setPadding(dp(10), dp(6), dp(10), dp(6));
            tb.setBackgroundResource(R.drawable.panel_frame);
            tb.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = dp(6);
            tb.setLayoutParams(lp);
            tb.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    range = idx;
                    render();
                }
            });
            tabsRow.addView(tb);
        }
    }

    private View legendRow(String name, long v, long total, int color) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(3));

        View dot = new View(this);
        dot.setBackgroundColor(color);
        row.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));

        TextView nm = tv(name, 12, WHITE);
        nm.setPadding(dp(8), 0, 0, 0);
        nm.setMaxLines(1);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nm.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(nm);

        int pct = total <= 0 ? 0 : Math.round(v * 100f / total);
        TextView val = tv(dur(v) + "  " + pct + "%", 11, DIM);
        row.addView(val);
        return row;
    }

    /** 按占比取色：>80% 红，50~80% 黄，<50% 白 */
    private int colorFor(long v, long max) {
        float r = max <= 0 ? 0f : (float) v / max;
        if (r > 0.8f) return RED;
        if (r >= 0.5f) return YELLOW;
        return WHITE;
    }

    private String label(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "?";
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            String n = pm.getApplicationLabel(ai).toString();
            return (n == null || n.isEmpty()) ? pkg : n;
        } catch (Throwable t) {
            return pkg;
        }
    }

    static String dur(long sec) {
        if (sec <= 0) return "0";
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        if (h > 0) return h + "h" + m + "m";
        if (m > 0) return m + "m";
        return sec + "s";
    }

    static String durLong(long sec) {
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        if (h > 0) return h + " 小时 " + m + " 分钟";
        if (m > 0) return m + " 分钟";
        return sec + " 秒";
    }

    private TextView sec(String s) {
        TextView t = tv(s, 13, WHITE);
        t.setPadding(0, dp(14), 0, dp(4));
        return t;
    }

    private TextView sub(String s) {
        TextView t = tv(s, 11, DIM);
        t.setPadding(0, 0, 0, dp(6));
        return t;
    }

    private TextView tv(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    // ---------------- 环形占比 ----------------

    static class Ring extends View {
        interface OnPick {
            void onPick(int i);
        }

        OnPick onPick;

        static class Slice {
            final long v;
            final int color;

            Slice(long v, int c) {
                this.v = v;
                color = c;
            }
        }

        private final List<Slice> slices;
        private final long total;
        private final String center;
        private final float d;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private final Paint cText = new Paint(Paint.ANTI_ALIAS_FLAG);

        Ring(Activity a, List<Slice> s, long t, String c) {
            super(a);
            slices = s;
            total = t;
            center = c;
            d = a.getResources().getDisplayMetrics().density;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.BUTT);
            cText.setTextAlign(Paint.Align.CENTER);
        }

        private float downX, downY;
        private boolean moved;

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(e.getX() - downX) > 12 * d || Math.abs(e.getY() - downY) > 12 * d) {
                        moved = true;
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved) hit(e.getX(), e.getY());
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        /** 命中环带 -> 算出落在第几段 */
        private void hit(float x, float y) {
            if (total <= 0 || slices.isEmpty()) return;
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float stroke = Math.min(getWidth(), getHeight()) * 0.17f;
            float pad = stroke / 2f + 2f;
            float ringR = (Math.min(getWidth(), getHeight()) - 2 * pad) / 2f;
            float dx = x - cx, dy = y - cy;
            float rr = (float) Math.sqrt(dx * dx + dy * dy);
            if (Math.abs(rr - ringR) > stroke / 2f + 12 * d) return;
            float a = (float) Math.toDegrees(Math.atan2(dy, dx)) + 90f;
            if (a < 0) a += 360f;
            float acc = 0;
            for (int i = 0; i < slices.size(); i++) {
                float sweep = slices.get(i).v * 360f / total;
                if (a >= acc && a < acc + sweep) {
                    if (onPick != null) onPick.onPick(i);
                    return;
                }
                acc += sweep;
            }
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float stroke = Math.min(w, h) * 0.17f;
            float pad = stroke / 2f + 2f;
            oval.set(pad, pad, w - pad, h - pad);

            paint.setStrokeWidth(stroke);
            paint.setColor(Color.rgb(30, 30, 33));
            cv.drawArc(oval, 0, 360, false, paint);

            if (total > 0 && !slices.isEmpty()) {
                float start = -90f;
                for (Slice s : slices) {
                    float sweep = s.v * 360f / total;
                    paint.setColor(s.color);
                    cv.drawArc(oval, start, sweep, false, paint);
                    start += sweep;
                }
            }

            // 中心总时长
            cText.setTextSize(13 * d);
            cText.setColor(WHITE);
            cv.drawText(center, w / 2f, h / 2f + 5 * d, cText);
        }
    }

    // ---------------- 分时波形（今日） ----------------

    static class Seg extends View {
        private final long[] vals;
        private final float d;
        interface OnPick {
            void onPick(int i);
        }

        OnPick onPick;
        private float sx = 0f, downX = 0f, downSx = 0f, downY = 0f;
        private boolean moved;

        private final Paint pTxt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pAxis = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pBar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pDot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pHint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path pPath = new Path();

        Seg(Activity a, long[] v) {
            super(a);
            vals = v;
            d = a.getResources().getDisplayMetrics().density;
            pTxt.setColor(DIM);
            pTxt.setTextSize(9 * d);
            pGrid.setColor(GRID);
            pGrid.setStrokeWidth(1f);
            pAxis.setColor(Color.rgb(110, 110, 118));
            pAxis.setStrokeWidth(1.2f);
            pLine.setStyle(Paint.Style.STROKE);
            pLine.setStrokeWidth(1.8f);
            pLine.setStrokeJoin(Paint.Join.ROUND);
        }

        private float step() {
            return 56 * d;
        }

        private float padL() {
            return 44 * d;
        }

        private float contentW() {
            return padL() + step() * (vals.length - 1) + 12 * d;
        }

        private float maxScroll() {
            return Math.max(0f, contentW() - getWidth());
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    downSx = sx;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (Math.abs(e.getX() - downX) > 10 * d || Math.abs(e.getY() - downY) > 10 * d) {
                        moved = true;
                    }
                    float nx = Math.max(0f, Math.min(maxScroll(), downSx - (e.getX() - downX)));
                    if (Math.abs(nx - sx) >= 1f) {          // 亚像素移动不重绘
                        sx = nx;
                        invalidate();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    // 拖动是滚动，只有“点一下”才算选块
                    if (!moved) hit(e.getX());
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        /** 命中最近的一列 */
        private void hit(float x) {
            if (vals == null || vals.length == 0) return;
            float px = x + sx - padL();
            int i = Math.round(px / step());
            if (i < 0 || i >= vals.length) return;
            if (Math.abs(px - step() * i) > step() / 2f) return;
            if (onPick != null) onPick.onPick(i);
        }

        @Override
        protected void onDraw(Canvas cv) {
            if (vals == null || vals.length == 0) return;
            float padL = padL(), step = step();
            float padB = 20 * d, padT = 10 * d;
            float plotH = getHeight() - padT - padB;
            long max = 0;
            for (long v : vals) max = Math.max(max, v);
            if (max <= 0) max = 1;

            Paint txt = pTxt;
            Paint grid = pGrid;

            for (int i = 0; i <= 2; i++) {
                float y = padT + plotH * i / 2f;
                cv.drawLine(padL, y, getWidth(), y, grid);
                long v = Math.round(max * (2 - i) / 2.0);
                cv.drawText(dur(v), 2 * d, y + 3.5f * d, txt);
            }
            Paint axis = pAxis;
            cv.drawLine(padL, padT, padL, padT + plotH, axis);

            cv.save();
            cv.translate(-sx, 0);
            cv.drawLine(padL, padT + plotH, contentW(), padT + plotH, axis);

            Paint bar = pBar;
            for (int i = 0; i < vals.length; i++) {
                float x = padL + step * i;
                float bh = (float) vals[i] / max * plotH;
                bar.setColor(clr(vals[i], max));
                bar.setAlpha(vals[i] > 0 ? 55 : 0);
                cv.drawRect(x - 8 * d, padT + plotH - bh, x + 8 * d, padT + plotH, bar);
            }

            Path path = pPath;
            path.reset();
            for (int i = 0; i < vals.length; i++) {
                float x = padL + step * i;
                float y = padT + plotH - (float) vals[i] / max * plotH;
                if (i == 0) {
                    path.moveTo(x, y);
                } else {
                    float px = padL + step * (i - 1);
                    float py = padT + plotH - (float) vals[i - 1] / max * plotH;
                    float mx = (px + x) / 2f;
                    path.cubicTo(mx, py, mx, y, x, y);
                }
            }
            Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
            line.setColor(WHITE);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(1.8f);
            cv.drawPath(path, line);

            Paint dot = pDot;
            for (int i = 0; i < vals.length; i++) {
                float x = padL + step * i;
                float y = padT + plotH - (float) vals[i] / max * plotH;
                dot.setColor(clr(vals[i], max));
                cv.drawCircle(x, y, 3 * d, dot);
                cv.drawText(String.valueOf(i), x - 3 * d, getHeight() - 5 * d, txt);
            }
            cv.restore();
            scrollHint(cv);
        }

        private void scrollHint(Canvas cv) {
            if (maxScroll() <= 1f) return;
            Paint hint = pHint;
            hint.setColor(Color.rgb(70, 70, 76));
            cv.drawRect(0, getHeight() - 2 * d, getWidth(), getHeight(), hint);
            float frac = sx / maxScroll();
            float bw = getWidth() * getWidth() / contentW();
            hint.setColor(BLUE);
            cv.drawRect(frac * (getWidth() - bw), getHeight() - 2 * d,
                    frac * (getWidth() - bw) + bw, getHeight(), hint);
        }

        private int clr(long v, long max) {
            float r = max <= 0 ? 0f : (float) v / max;
            if (r > 0.8f) return RED;
            if (r >= 0.5f) return YELLOW;
            return WHITE;
        }
    }

    // ---------------- 每日曲线（本周 / 本月） ----------------

    static class Day extends View {
        private final long[] vals;
        private final List<String> labels;
        private final float d;
        interface OnPick {
            void onPick(int i);
        }

        OnPick onPick;
        private float sx = 0f, downX = 0f, downSx = 0f, downY = 0f;
        private boolean moved;

        private final Paint pTxt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pAxis = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pBar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pDot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pHint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path pPath = new Path();

        Day(Activity a, long[] v, List<String> l) {
            super(a);
            vals = v;
            labels = l;
            d = a.getResources().getDisplayMetrics().density;
            pTxt.setColor(DIM);
            pTxt.setTextSize(9 * d);
            pGrid.setColor(GRID);
            pGrid.setStrokeWidth(1f);
            pAxis.setColor(Color.rgb(110, 110, 118));
            pAxis.setStrokeWidth(1.2f);
            pLine.setStyle(Paint.Style.STROKE);
            pLine.setStrokeWidth(1.6f);
        }

        private float step() {
            return vals.length > 10 ? 40 * d : 64 * d;
        }

        private float padL() {
            return 44 * d;
        }

        private float contentW() {
            if (vals.length <= 1) return getWidth();
            return padL() + step() * (vals.length - 1) + 16 * d;
        }

        private float maxScroll() {
            return Math.max(0f, contentW() - getWidth());
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    downSx = sx;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (Math.abs(e.getX() - downX) > 10 * d || Math.abs(e.getY() - downY) > 10 * d) {
                        moved = true;
                    }
                    float nx = Math.max(0f, Math.min(maxScroll(), downSx - (e.getX() - downX)));
                    if (Math.abs(nx - sx) >= 1f) {          // 亚像素移动不重绘
                        sx = nx;
                        invalidate();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    // 拖动是滚动，只有“点一下”才算选块
                    if (!moved) hit(e.getX());
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        /** 命中最近的一列 */
        private void hit(float x) {
            if (vals == null || vals.length == 0) return;
            float px = x + sx - padL();
            int i = Math.round(px / step());
            if (i < 0 || i >= vals.length) return;
            if (Math.abs(px - step() * i) > step() / 2f) return;
            if (onPick != null) onPick.onPick(i);
        }

        @Override
        protected void onDraw(Canvas cv) {
            if (vals == null || vals.length == 0) return;
            float padL = padL(), step = step();
            float padB = 20 * d, padT = 10 * d;
            float plotH = getHeight() - padT - padB;
            long max = 0;
            for (long v : vals) max = Math.max(max, v);
            if (max <= 0) max = 1;

            Paint txt = pTxt;
            Paint grid = pGrid;

            for (int i = 0; i <= 2; i++) {
                float y = padT + plotH * i / 2f;
                cv.drawLine(padL, y, getWidth(), y, grid);
                long v = Math.round(max * (2 - i) / 2.0);
                cv.drawText(dur(v), 2 * d, y + 3.5f * d, txt);
            }
            Paint axis = pAxis;
            cv.drawLine(padL, padT, padL, padT + plotH, axis);

            cv.save();
            cv.translate(-sx, 0);
            cv.drawLine(padL, padT + plotH, contentW(), padT + plotH, axis);

            Paint bar = pBar;
            for (int i = 0; i < vals.length; i++) {
                float x = padL + step * i;
                float bh = (float) vals[i] / max * plotH;
                bar.setColor(clr(vals[i], max));
                bar.setAlpha(vals[i] > 0 ? 60 : 0);
                cv.drawRect(x - step * 0.28f, padT + plotH - bh,
                        x + step * 0.28f, padT + plotH, bar);
            }

            Path path = pPath;
            path.reset();
            for (int i = 0; i < vals.length; i++) {
                float x = padL + step * i;
                float y = padT + plotH - (float) vals[i] / max * plotH;
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            Paint line = pLine;
            line.setColor(WHITE);
            cv.drawPath(path, line);

            Paint dot = pDot;
            for (int i = 0; i < vals.length; i++) {
                float x = padL + step * i;
                float y = padT + plotH - (float) vals[i] / max * plotH;
                dot.setColor(clr(vals[i], max));
                cv.drawCircle(x, y, 2.6f * d, dot);
                String lb = (labels != null && i < labels.size()) ? labels.get(i) : String.valueOf(i);
                cv.drawText(lb, x - (lb.length() > 1 ? 5 * d : 3 * d),
                        getHeight() - 5 * d, txt);
            }
            cv.restore();

            if (maxScroll() > 1f) {
                Paint hint = new Paint(Paint.ANTI_ALIAS_FLAG);
                hint.setColor(Color.rgb(70, 70, 76));
                cv.drawRect(0, getHeight() - 2 * d, getWidth(), getHeight(), hint);
                float frac = sx / maxScroll();
                float bw = getWidth() * getWidth() / contentW();
                hint.setColor(BLUE);
                cv.drawRect(frac * (getWidth() - bw), getHeight() - 2 * d,
                        frac * (getWidth() - bw) + bw, getHeight(), hint);
            }
        }

        private int clr(long v, long max) {
            float r = max <= 0 ? 0f : (float) v / max;
            if (r > 0.8f) return RED;
            if (r >= 0.5f) return YELLOW;
            return WHITE;
        }
    }
}