package com.as.jiajilock;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 控制台主界面。按例图复刻：
 *   标题栏 → 分割线 → [框一：圆圈行 + 分割线 + 内容(框内滚)]
 *                    → [框二：标题 + 分割线 + 内容(框内滚)] → 波纹
 * 框：纯黑白、直角、1dp 白描边；两个框大小固定，只有框内滑块移动。
 */
public class ConsoleUI {

    public static final int SUB_DATA = 0;
    public static final int SUB_MODE = 1;
    public static final int SUB_PERM = 2;

    private static final int BLACK = Color.rgb(0, 0, 0);
    private static final int WHITE = Color.rgb(255, 255, 255);
    private static final int FG = Color.rgb(238, 238, 238);
    private static final int DIM = Color.rgb(142, 142, 152);
    private static final int GREEN = Color.rgb(90, 220, 140);
    private static final int RED = Color.rgb(240, 90, 90);
    private static final int YELLOW = Color.rgb(240, 210, 90);
    private static final int BLUE = Color.rgb(130, 180, 250);

    /** 首次指引的 6 个目标（每次 build 重新填充） */
    public static final java.util.List<Guide.Step> guideSteps =
            new java.util.ArrayList<Guide.Step>();
    private static View gMode, gPerm, gData, gRefresh;

    public interface Host {
        void switchConsoleSub(int sub);
        void openMonitorSettings();
        void showHelp(String title, String text);
        void setUserName(String name);
        void openStartupSettings();
    }

    private static String labelOf(Context c, String pkg) {
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            CharSequence l = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            if (l != null) return l.toString();
        } catch (Throwable ignored) {
        }
        return pkg;
    }

    private static String mmss(long s) {
        return String.format(java.util.Locale.getDefault(), "%02d:%02d:%02d",
                s / 3600, (s % 3600) / 60, s % 60);
    }

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static TextView tv(Context c, String text, int size, int color) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    /** 一条分割线（白，1px 细线；inset>0 时左右各留空，不贴边框） */
    private static View kLine(Context c, int inset) {
        View v = new View(c);
        v.setBackgroundColor(WHITE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.leftMargin = inset;
        lp.rightMargin = inset;
        v.setLayoutParams(lp);
        return v;
    }

    // ==================== 整页 ====================
    public static View build(final Activity a, final int sub) {
        LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BLACK);
        page.setClipChildren(false);
        page.setClipToPadding(false);

        // ---------- 标题栏 ----------
        LinearLayout titleRow = new LinearLayout(a);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(dp(a, 10), dp(a, 10), dp(a, 10), dp(a, 7));

        Glyphs.Chevron mark = new Glyphs.Chevron(a, WHITE);
        titleRow.addView(mark, new LinearLayout.LayoutParams(dp(a, 22), dp(a, 16)));

        TextView title = tv(a, "控制台", 16, FG);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Glyphs.Badge qm = new Glyphs.Badge(a, AppRepo.badgeColor(a));
        qm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    if (a instanceof MainActivity) {
                        ((MainActivity) a).showConsoleHelp(AppRepo.badgeTip(a)
                                + "\n\n此页面展示数据统计与日志记录。\n"
                                + "左上角三个圆圈：模式选择 / 权限管理 / 数据统计与状态。\n"
                                + "右上角小图标可快速跳到监控机。");
                    }
                } catch (Throwable ignored) {
                }
            }
        });
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(dp(a, 13), dp(a, 13));
        qlp.leftMargin = dp(a, 7);
        titleRow.addView(qm, qlp);
        titleRow.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        android.widget.ImageView stBtn = new android.widget.ImageView(a);
        stBtn.setImageResource(R.drawable.ic_stats);
        stBtn.setAlpha(0.92f);
        stBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    a.startActivity(new android.content.Intent(a, StatsActivity.class));
                } catch (Throwable ignored) {
                }
            }
        });
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(dp(a, 20), dp(a, 20));
        stlp.rightMargin = dp(a, 14);
        titleRow.addView(stBtn, stlp);

        // 右上角：监控机快捷入口
        android.widget.ImageView monIc = new android.widget.ImageView(a);
        monIc.setImageResource(R.drawable.ic_monitor);
        monIc.setAlpha(0.92f);
        monIc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    ((Host) a).openMonitorSettings();
                } catch (Throwable ignored) {
                }
            }
        });
        LinearLayout.LayoutParams milp = new LinearLayout.LayoutParams(dp(a, 20), dp(a, 20));
        milp.rightMargin = dp(a, 12);
        titleRow.addView(monIc, milp);

        LinearLayout userCol = new LinearLayout(a);
        userCol.setOrientation(LinearLayout.VERTICAL);
        userCol.setGravity(Gravity.END);
        final TextView userName = tv(a, AppRepo.getUserName(a), 12, FG);
        userName.setGravity(Gravity.END);
        userCol.addView(userName);
        String d = new java.text.SimpleDateFormat("yyyy.MM.dd", java.util.Locale.US)
                .format(new java.util.Date());
        TextView date = tv(a, d, 10, DIM);
        date.setGravity(Gravity.END);
        userCol.addView(date);
        userName.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final EditText et = new EditText(a);
                et.setText(AppRepo.getUserName(a));
                new android.app.AlertDialog.Builder(a)
                        .setTitle("改名")
                        .setView(et)
                        .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dd, int w) {
                                AppRepo.setUserName(a, et.getText().toString());
                                userName.setText(AppRepo.getUserName(a));
                            }
                        })
                        .setNegativeButton("取消", null).show();
            }
        });
        titleRow.addView(userCol, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(titleRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        page.addView(kLine(a, 0));   // 标题下分割线（通栏）

        // ---------- 框一：圆圈行 + 分割线 + 内容 ----------
        LinearLayout f1 = frameBox(a);
        f1.addView(circleStrip(a, sub), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        f1.addView(kLine(a, dp(a, 8)));
        f1.addView(scrollArea(a, bodyOf(a, sub)), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 2.0f);
        l1.leftMargin = dp(a, 9);
        l1.rightMargin = dp(a, 9);
        l1.topMargin = dp(a, 7);
        page.addView(f1, l1);

        // ---------- 框二：日志 ----------
        LinearLayout f2 = frameBox(a);
        f2.addView(logHead(a), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        f2.addView(kLine(a, dp(a, 8)));
        f2.addView(scrollArea(a, logBody(a)), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        l2.leftMargin = dp(a, 9);
        l2.rightMargin = dp(a, 9);
        l2.topMargin = dp(a, 7);
        page.addView(f2, l2);

        // ---------- 波纹（固定一条） ----------
        WaveView wave = new WaveView(a);
        wave.setAlpha(0.85f);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 52));
        wlp.topMargin = dp(a, 6);
        wlp.bottomMargin = dp(a, 22);   // 上移，别和凸出来的控制台图标叠上
        page.addView(wave, wlp);
        // 首次进入指引：按使用顺序排好 6 步
        guideSteps.clear();
        guideSteps.add(new Guide.Step(gMode, "模式选择",
                "选择想要使用的模式"));
        guideSteps.add(new Guide.Step(gPerm, "权限",
                "检查并授予当前模式所需的权限"));
        guideSteps.add(new Guide.Step(gData, "统计",
                "查看所有相关统计数据"));
        guideSteps.add(new Guide.Step(gRefresh, "刷新",
                "点击快速刷新数据"));
        guideSteps.add(new Guide.Step(qm, "角标",
                "点击查看更多相关说明"));
        guideSteps.add(new Guide.Step(monIc, "监控机",
                "点击可快速跳转到监控机进行设置"));

        return page;
    }

    /** 纯黑白直角方框 */
    private static LinearLayout frameBox(Activity a) {
        LinearLayout f = new LinearLayout(a);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setBackgroundResource(R.drawable.panel_frame);
        f.setClipChildren(false);
        return f;
    }

    /** 框内可滚区 + 右侧滑块 */
    private static View scrollArea(Activity a, LinearLayout body) {
        FrameLayout fl = new FrameLayout(a);
        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        sv.setPadding(dp(a, 5), dp(a, 2), dp(a, 14), dp(a, 6));
        sv.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        fl.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Glyphs.VScrollBar bar = new Glyphs.VScrollBar(a);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(a, 3),
                ViewGroup.LayoutParams.MATCH_PARENT);
        blp.gravity = Gravity.END | Gravity.TOP;
        blp.topMargin = dp(a, 5);
        blp.bottomMargin = dp(a, 6);
        blp.rightMargin = dp(a, 6);
        fl.addView(bar, blp);
        bar.bind(sv);
        // 新面板一律从顶部开始（避免自动滚到某个子控件）
        sv.post(new Runnable() {
            @Override
            public void run() {
                sv.scrollTo(0, 0);
            }
        });
        return fl;
    }

    /** 框一顶部：圆圈行 + Running + 刷新 */
    private static View circleStrip(final Activity a, final int sub) {
        boolean modeSet = !AppRepo.getRunMode(a).isEmpty();
        boolean trackOn = TrackerService.isEnabled(a);
        boolean permOk = permsOk(a);

        LinearLayout rowL = new LinearLayout(a);
        rowL.setOrientation(LinearLayout.HORIZONTAL);
        rowL.setGravity(Gravity.CENTER_VERTICAL);
rowL.setPadding(dp(a, 9), dp(a, 5), dp(a, 9), dp(a, 5));

        gMode = step(a, sub == SUB_MODE, modeSet, AppRepo.modeLetter(a), SUB_MODE);
        rowL.addView(gMode);
        gPerm = step(a, sub == SUB_PERM, permOk, null, SUB_PERM);
        rowL.addView(gPerm);
        gData = step(a, sub == SUB_DATA, trackOn, null, SUB_DATA);
        rowL.addView(gData);
        rowL.addView(new View(a), new LinearLayout.LayoutParams(0, 0, 1f));

        TextView running = tv(a, trackOn ? "Running……" : "Stopped", 11, trackOn ? GREEN : DIM);
        rowL.addView(running);

        ImageView rf = new ImageView(a);
        rf.setImageResource(R.drawable.ic_refresh);
        rf.setColorFilter(WHITE);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(a, 17), dp(a, 17));
        rlp.leftMargin = dp(a, 10);
        rf.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ((Host) a).switchConsoleSub(sub);
            }
        });
        gRefresh = rf;
        rowL.addView(rf, rlp);
        return rowL;
    }

    /** 框二顶部：日志 */
    private static View logHead(Activity a) {
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(a, 5), dp(a, 4), dp(a, 9), dp(a, 3));
        head.addView(tv(a, "日志", 13, FG), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(tv(a, "今日已记录 " + AppRepo.getLogCount(a) + " 条", 10, DIM));
        return head;
    }

    /** 一步：箭头 + 圆圈（都可点） */
    private static View step(final Activity a, boolean sel, boolean ok, String label, final int sub) {
        LinearLayout g = new LinearLayout(a);
        g.setOrientation(LinearLayout.HORIZONTAL);
        g.setGravity(Gravity.CENTER_VERTICAL);
        g.setPadding(0, dp(a, 3), 0, dp(a, 3));

        Glyphs.Arrow ar = new Glyphs.Arrow(a, sel);
        g.addView(ar, new LinearLayout.LayoutParams(dp(a, 12), dp(a, 15)));

        Glyphs.Circle ci = new Glyphs.Circle(a, ok, sel, label);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(a, 20), dp(a, 20));
        clp.leftMargin = dp(a, 1);
        clp.rightMargin = dp(a, 6);
        g.addView(ci, clp);

        View.OnClickListener tap = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ((Host) a).switchConsoleSub(sub);
            }
        };
        g.setOnClickListener(tap);
        ar.setOnClickListener(tap);
        ci.setOnClickListener(tap);
        return g;
    }

    private static LinearLayout bodyOf(Activity a, int sub) {
        if (sub == SUB_MODE) return modeBody(a);
        if (sub == SUB_PERM) return permBody(a);
        return dataBody(a);
    }

    // ---------------- 面板一：数据 ----------------
    private static LinearLayout dataBody(Activity a) {
        LinearLayout box = col(a);
        // 仅屏障模式：只显示锁定数据，不显示应用时长那些
        boolean barrierOnly = "barrier".equals(AppRepo.getRunMode(a));
        if (!barrierOnly) {
        box.addView(section(a, "— 使用统计（前三）"));
        List<String[]> tot = AppRepo.todayTotals(a);
        if (tot.isEmpty()) box.addView(row(a, "○ （还没有数据）", DIM));
        int n = 0;
        for (String[] r : tot) {
            if (n++ >= 3) break;
            box.addView(row(a, "○ " + labelOf(a, r[0]) + "   " + mmss(Long.parseLong(r[1])), FG));
        }

        box.addView(section(a, "— 应用额度"));
        List<String[]> lim = AppRepo.limitedApps(a);
        if (lim.isEmpty()) box.addView(row(a, "○ （还没设上限）", DIM));
        java.util.Map<String, Long> use = new java.util.HashMap<String, Long>();
        for (String[] r : tot) use.put(r[0], Long.parseLong(r[1]));
        for (String[] r : lim) {
            String pkg = r[0];
            int limitMin = Integer.parseInt(r[1]);
            long usedSec = use.containsKey(pkg) ? use.get(pkg) : 0L;
            long limitSec = limitMin * 60L;
            int pct = limitSec <= 0 ? 0 : (int) Math.min(100, usedSec * 100 / limitSec);
            LinearLayout line = col(a);
            line.setPadding(0, dp(a, 2), 0, dp(a, 5));
            line.addView(row(a, "○ " + labelOf(a, pkg) + " - " + mmss(usedSec) + " / " + limitMin + ":00"
                    + "    " + pct + "%", FG));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 3));
            plp.topMargin = dp(a, 3);
            line.addView(new Bar(a, pct), plp);
            box.addView(line);
        }

        box.addView(section(a, "— 应用锁定"));
        // 只读本地记录 + 内存快照。以前这里是 allSuspendedNow()，
        // 会在 UI 线程同步 fork 一次「全量 dumpsys package | awk | sed | sort」，
        // 200~300 个包的机器上 0.8~2.5 秒 —— 这就是「切控制台卡 1~2 秒」的原因。
        Set<String> sus = AppRepo.suspendedForDisplay(a);
        Map<String, String> times = AppRepo.getLockTimes(a);
        if (sus.isEmpty()) box.addView(row(a, "○ （当前没有被锁的应用）", DIM));
        for (String p : sus) {
            String t = times.get(p);
            box.addView(row(a, "○ " + labelOf(a, p)
                    + ((t == null || t.isEmpty()) ? "   （锁定时间未记录）" : ("   于 " + t + " 锁定")), FG));
        }
        }   // end if(!barrierOnly)

        box.addView(section(a, "— 屏障统计（锁定）"));
        int lkCnt = AppRepo.achCnt(a, "lockcnt");
        int lkSec = AppRepo.lockSec(a);
        int wtSec = AppRepo.waitSec(a);
        int pcCnt = AppRepo.achCnt(a, "passcnt");
        box.addView(row(a, "○ 被锁定 " + lkCnt + "次", FG));
        box.addView(row(a, "○ 锁定总时长 " + mmss(lkSec), FG));
        box.addView(row(a, "○ 等待时长 " + mmss(wtSec), FG));
        box.addView(row(a, "○ 口令逃脱 " + pcCnt + "次", FG));
        int pctW = lkSec <= 0 ? 0 : (int) (wtSec * 100L / lkSec);
        if (pctW > 100) pctW = 100;
        if (pctW < 0) pctW = 0;
        box.addView(row(a, "○ 等待占比 " + pctW + "%（等待 ÷ 锁定总时长）", DIM));
        LinearLayout ratioLine = col(a);
        ratioLine.setPadding(0, dp(a, 2), 0, dp(a, 6));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 3));
        rlp.topMargin = dp(a, 3);
        ratioLine.addView(new Bar(a, pctW, BLUE), rlp);
        box.addView(ratioLine);
        return box;
    }

    // ---------------- 框二内容：日志 ----------------
    private static LinearLayout logBody(Activity a) {
        LinearLayout box = col(a);
        String log = AppRepo.getLog(a);
        if (log == null || log.isEmpty()) {
            box.addView(row(a, "- （还没有记录）", DIM));
        } else {
            for (String line : log.split("\n")) {
                box.addView(row(a, "- " + line, DIM));
            }
        }
        return box;
    }

    // ---------------- 模式面板 ----------------
    private static LinearLayout modeBody(final Activity a) {
        LinearLayout box = col(a);
        box.addView(section(a, "mode 选择（二选一）"));

        final String cur = AppRepo.getRunMode(a);
        CheckBox b = new CheckBox(a);
        b.setText("Barrier only mode\n只用全屏锁定，不做监控/限额");
        b.setTextSize(13);
        b.setTextColor(cur.equals("barrier") ? GREEN : FG);
        b.setChecked(cur.equals("barrier"));
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppRepo.setRunMode(a, "barrier");
                // 仅屏障模式 = 不监控 → 顺手把监视停掉
                try {
                    Intent si = new Intent(a, TrackerService.class);
                    si.setAction(TrackerService.ACTION_STOP);
                    try {
                        a.startService(si);
                    } catch (Throwable t) {
                        a.startForegroundService(si);
                    }
                    Toast.makeText(a, "已切到仅屏障模式：监控已停止", Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
                ((Host) a).switchConsoleSub(SUB_PERM);
            }
        });
        box.addView(b);

        CheckBox m = new CheckBox(a);
        m.setText("Monitoring mode\n完整功能：监视、限额、白名单、冻结");
        m.setTextSize(13);
        m.setTextColor(cur.equals("monitoring") ? GREEN : FG);
        m.setChecked(cur.equals("monitoring"));
        m.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppRepo.setRunMode(a, "monitoring");
                ((Host) a).switchConsoleSub(SUB_PERM);
            }
        });
        box.addView(m);
        return box;
    }

    // ---------------- 权限面板 ----------------
    /**
     * 通知到底开没开。不能用 checkSelfPermission(POST_NOTIFICATIONS) 判断 ——
     * targetSdk 降到 30 之后这个权限不是运行时权限，系统恒返回 GRANTED，
     * 用户手动在设置里关掉通知也看不出来。
     */
    private static boolean notifEnabled(android.content.Context a) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    a.getSystemService(android.content.Context.NOTIFICATION_SERVICE);
            return nm != null && nm.areNotificationsEnabled();
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean permsOk(Activity a) {
        try {
            if (!Settings.canDrawOverlays(a)) return false;
            if (!notifEnabled(a)) return false;
            if ("monitoring".equals(AppRepo.getRunMode(a))) {
                if (!TrackerService.hasUsageAccess(a)) return false;
                if (!(ShizukuBridge.ping() && ShizukuBridge.hasPermission())) return false;
            }
        } catch (Throwable ignored) {
            return false;
        }
        return true;
    }

    private static LinearLayout permBody(final Activity a) {
        LinearLayout box = col(a);
        boolean mon = "monitoring".equals(AppRepo.getRunMode(a));
        box.addView(section(a, "权限（" + (mon ? "M 监控模式" : "B 仅屏障模式") + "）"));

        addPerm(a, box, "显示在其他应用上层", Settings.canDrawOverlays(a), true, new Runnable() {
            @Override
            public void run() {
                try {
                    a.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + a.getPackageName())));
                } catch (Throwable ignored) {
                }
            }
        }, FG);

        boolean notifOk = notifEnabled(a);
        addPerm(a, box, "通知", notifOk, true, new Runnable() {
            @Override
            public void run() {
                try {
                    a.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName()));
                } catch (Throwable ignored) {
                }
            }
        }, FG);

        if (mon) {
            addPerm(a, box, "使用情况访问", TrackerService.hasUsageAccess(a), true,
                    new Runnable() {
                        @Override
                        public void run() {
                            try {
                                a.startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                            } catch (Throwable ignored) {
                            }
                        }
                    }, FG);
            boolean shz = ShizukuBridge.ping() && ShizukuBridge.hasPermission();
            addPerm(a, box, "Shizuku", shz, true, new Runnable() {
                @Override
                public void run() {
                    // 直接开 Shizuku 本体（以前是跳回本 App 的设置页，等于没跳）
                    try {
                        Intent si = a.getPackageManager()
                                .getLaunchIntentForPackage("moe.shizuku.privileged.api");
                        if (si != null) {
                            si.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            a.startActivity(si);
                            return;
                        }
                    } catch (Throwable ignored) {
                    }
                    try {
                        a.startActivity(new Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:moe.shizuku.privileged.api")));
                        return;
                    } catch (Throwable ignored) {
                    }
                    try {
                        a.startActivity(new Intent(a, MainActivity.class)
                                .putExtra("open_tab", 4));
                    } catch (Throwable ignored) {
                    }
                }
            }, YELLOW);
        }

        boolean battOk = true;
        try {
            PowerManager pm = (PowerManager) a.getSystemService(Context.POWER_SERVICE);
            battOk = pm.isIgnoringBatteryOptimizations(a.getPackageName());
        } catch (Throwable ignored) {
        }
        addPerm(a, box, "电池优化白名单", battOk, true, new Runnable() {
            @Override
            public void run() {
                // 三级兜底：直接申请 → 电池优化列表 → 本应用详情页（EMUI 常挡第一级）
                try {
                    a.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + a.getPackageName())));
                    return;
                } catch (Throwable ignored) {
                }
                try {
                    a.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    return;
                } catch (Throwable ignored) {
                }
                try {
                    a.startActivity(new Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + a.getPackageName())));
                } catch (Throwable ignored) {
                }
                Toast.makeText(a, "没找到电池优化页，可在系统设置→电池里把本应用设为「不受限制」",
                        Toast.LENGTH_LONG).show();
            }
        }, BLUE);

        addManual(a, box, "应用启动管理 / 后台锁定（非必要，手动打勾）");

        return box;
    }

    /** 手动项：点右边的勾自己打勾，点文字去系统设置 */
    private static void addManual(final Activity a, LinearLayout box, final String name) {
        final boolean done = AppRepo.isManualDone(a);
        LinearLayout rowL = new LinearLayout(a);
        rowL.setOrientation(LinearLayout.HORIZONTAL);
        rowL.setGravity(Gravity.CENTER_VERTICAL);
        rowL.setPadding(0, dp(a, 5), 0, dp(a, 5));

        TextView t = tv(a, "○ " + name, 12, done ? FG : DIM);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    ((Host) a).openStartupSettings();
                } catch (Throwable ignored) {
                }
            }
        });
        rowL.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Glyphs.Mark mk = new Glyphs.Mark(a,
                done ? Glyphs.Mark.OK : Glyphs.Mark.GO, done ? GREEN : DIM);
        mk.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppRepo.setManualDone(a, !AppRepo.isManualDone(a));
                ((Host) a).switchConsoleSub(SUB_PERM);
            }
        });
        rowL.addView(mk, new LinearLayout.LayoutParams(dp(a, 16), dp(a, 16)));
        box.addView(rowL);
    }

    private static void addPerm(final Activity a, LinearLayout box, final String name,
                                boolean ok, boolean hard, final Runnable jump, int textColor) {
        LinearLayout rowL = new LinearLayout(a);
        rowL.setOrientation(LinearLayout.HORIZONTAL);
        rowL.setGravity(Gravity.CENTER_VERTICAL);
        rowL.setPadding(0, dp(a, 5), 0, dp(a, 5));
        TextView t = tv(a, "○ " + name, 12, textColor);
        rowL.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Glyphs.Mark mk = new Glyphs.Mark(a,
                hard ? (ok ? Glyphs.Mark.OK : Glyphs.Mark.BAD) : Glyphs.Mark.GO,
                hard ? (ok ? GREEN : RED) : DIM);
        rowL.addView(mk, new LinearLayout.LayoutParams(dp(a, 15), dp(a, 15)));
        rowL.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                jump.run();
            }
        });
        box.addView(rowL);
    }

    // ---------------- 小工具 ----------------
    private static LinearLayout col(Activity a) {
        LinearLayout b = new LinearLayout(a);
        b.setOrientation(LinearLayout.VERTICAL);
        return b;
    }

    private static TextView section(Activity a, String s) {
        TextView t = tv(a, s, 13, WHITE);
        t.setPadding(0, dp(a, 3), 0, dp(a, 2));
        return t;
    }

    private static TextView row(Activity a, String s, int color) {
        TextView t = tv(a, s, 11, color);
        t.setPadding(dp(a, 2), dp(a, 2), dp(a, 2), dp(a, 2));
        return t;
    }

    /** 自己画的额度条 */
    static class Bar extends View {
        private final int pct;
        private final int forceColor;

        Bar(Activity a, int p) {
            super(a);
            pct = p;
            forceColor = 0;
        }

        /** 指定颜色的进度条（等待占比用） */
        Bar(Activity a, int p, int color) {
            super(a);
            pct = p;
            forceColor = color;
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            super.onDraw(c);
            int w = getWidth();
            int h = getHeight();
            android.graphics.Paint bg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            bg.setColor(Color.rgb(52, 52, 52));
            c.drawRect(0, 0, w, h, bg);
            android.graphics.Paint fg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            fg.setColor(forceColor != 0 ? forceColor
                    : (pct >= 86 ? RED : (pct >= 51 ? YELLOW : GREEN)));
            int fw = (int) (w * Math.max(0, Math.min(100, pct)) / 100f);
            if (fw > 2) c.drawRect(0, 0, fw, h, fg);
        }
    }
}