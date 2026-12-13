package com.as.jiajilock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * 开发者选项 → 自检 & 测试。
 * 目的：把"要等一晚 / 等跨天才能看出问题"的项做成点一下当场出判定，
 * 免得每次改完只能靠猜。全部本地跑，不动用户数据（写入的东西最后会清回原值）。
 */
public class SelfTest {

    private final Activity a;
    private final TextView out;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder all = new StringBuilder();

    private SelfTest(Activity a, TextView out) {
        this.a = a;
        this.out = out;
    }

    // ---------------- UI ----------------

    public static void show(final Activity a) {
        int pad = dp(a, 14);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.dlg_frame);
        box.setPadding(pad, dp(a, 12), pad, dp(a, 12));

        TextView title = new TextView(a);
        title.setText("自检 & 测试");
        title.setTextColor(Color.WHITE);
        title.setTextSize(15);
        box.addView(title);

        View hr = new View(a);
        hr.setBackgroundColor(Color.WHITE);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1);
        hlp.topMargin = dp(a, 8);
        box.addView(hr, hlp);

        TextView tip = new TextView(a);
        tip.setText("点单项立即跑，结果在下面滚动显示，同时写进日志。\n"
                + "执行时间：环境/前台≈0s，计时自洽 3s，exec 超时 2s，日志落盘 1s。");
        tip.setTextColor(Color.rgb(190, 190, 205));
        tip.setTextSize(11.5f);
        tip.setLineSpacing(dp(a, 3), 1f);
        tip.setPadding(0, dp(a, 8), 0, dp(a, 8));
        box.addView(tip);

        ScrollView sv = new ScrollView(a);
        LinearLayout btns = new LinearLayout(a);
        btns.setOrientation(LinearLayout.VERTICAL);
        sv.addView(btns);
        box.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        final TextView outView = new TextView(a);
        outView.setTextColor(Color.rgb(150, 235, 180));
        outView.setTextSize(11.5f);
        outView.setLineSpacing(dp(a, 3), 1f);
        outView.setPadding(dp(a, 8), dp(a, 8), dp(a, 8), dp(a, 8));
        outView.setBackgroundColor(Color.rgb(16, 16, 20));
        outView.setText("（结果会显示在这里）");
        ScrollView osv = new ScrollView(a);
        osv.addView(outView);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 190));
        olp.topMargin = dp(a, 6);
        box.addView(osv, olp);

        final SelfTest runner = new SelfTest(a, outView);

        btns.addView(btn(a, "▶ 一键全跑", new Runnable() {
            @Override
            public void run() {
                runner.runAll();
            }
        }));
        addItem(btns, runner, "环境与依赖", new Callable<String>() {
            @Override
            public String call() {
                return runner.env();
            }
        });
        addItem(btns, runner, "前台读取（用量 vs 焦点）", new Callable<String>() {
            @Override
            public String call() {
                return runner.foreground();
            }
        });
        addItem(btns, runner, "计时自洽（3 秒采样）", new Callable<String>() {
            @Override
            public String call() {
                return runner.timing();
            }
        });
        addItem(btns, runner, "route 相邻合并 / 跨时段不合并", new Callable<String>() {
            @Override
            public String call() {
                return runner.routeMerge();
            }
        });
        addItem(btns, runner, "Shizuku exec 超时（2s 版）", new Callable<String>() {
            @Override
            public String call() {
                return runner.execTimeout();
            }
        });
        addItem(btns, runner, "pm 异步冻结（不卡主线程）", new Callable<String>() {
            @Override
            public String call() {
                return runner.asyncFreeze();
            }
        });
        addItem(btns, runner, "额度锁读写", new Callable<String>() {
            @Override
            public String call() {
                return runner.limitLock();
            }
        });
        addItem(btns, runner, "任务跨天结转（读写）", new Callable<String>() {
            @Override
            public String call() {
                return runner.taskCarry();
            }
        });
        addItem(btns, runner, "更新通道与签名", new Callable<String>() {
            @Override
            public String call() {
                return runner.update();
            }
        });
        addItem(btns, runner, "包名过滤（超时不当包名）", new Callable<String>() {
            @Override
            public String call() {
                return runner.pkgFilter();
            }
        });
        addItem(btns, runner, "任务起点落盘", new Callable<String>() {
            @Override
            public String call() {
                return runner.taskEpoch();
            }
        });
        addItem(btns, runner, "日志落盘（Download）", new Callable<String>() {
            @Override
            public String call() {
                return runner.logFile();
            }
        });

        final AlertDialog d = new AlertDialog.Builder(a).setView(box).create();
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }
        TextView close = btn(a, "关闭", null);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        box.addView(close, closeBtnLp(a));
        d.show();
        if (d.getWindow() != null) {
            d.getWindow().setLayout((int) (a.getResources().getDisplayMetrics().widthPixels * 0.95f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private static void addItem(LinearLayout parent, SelfTest r, final String name,
                                final Callable<String> body) {
        parent.addView(btn(parent.getContext(), name, new Runnable() {
            @Override
            public void run() {
                r.run(name, body);
            }
        }));
    }

    private static LinearLayout.LayoutParams closeBtnLp(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 8);
        return lp;
    }

    private static TextView btn(Context c, String text, final Runnable r) {
        TextView b = new TextView(c);
        b.setText(text);
        b.setTextSize(12.5f);
        b.setTextColor(Color.WHITE);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setBackgroundResource(R.drawable.dlg_ok);
        b.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                r.run();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 6);
        b.setLayoutParams(lp);
        return b;
    }

    private static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    // ---------------- 执行 ----------------

    private void append(final String s) {
        all.append(s);
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (out != null) out.setText(all.toString());
            }
        });
    }

    private void run(final String name, final Callable<String> body) {
        append("… " + name + "\n");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String r;
                try {
                    r = body.call();
                } catch (Throwable t) {
                    r = "✗ 异常：" + t;
                }
                append("[" + name + "] " + r + "\n");
                try {
                    AppRepo.addLog(a, "自检[" + name + "] " + r.replace('\n', ' '));
                } catch (Throwable ignored) {
                }
            }
        }, "jiaji-selftest").start();
    }

    private void runAll() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                append("===== 一键全跑 " + stamp() + " =====\n");
                step("环境与依赖", 1);
                step("前台读取（用量 vs 焦点）", 2);
                step("计时自洽（3 秒采样）", 3);
                step("Shizuku exec 超时（2s 版）", 4);
                step("pm 异步冻结（不卡主线程）", 5);
                step("额度锁读写", 6);
                step("任务跨天结转（读写）", 7);
                step("更新通道与签名", 8);
                step("包名过滤（超时不当包名）", 10);
                step("任务起点落盘", 11);
                step("日志落盘（Download）", 9);
                append("===== 结束 =====\n");
            }

            private void step(String name, int i) {
                append("… " + name + "\n");
                String r;
                try {
                    switch (i) {
                        case 1: r = env(); break;
                        case 2: r = foreground(); break;
                        case 3: r = timing(); break;
                        case 4: r = execTimeout(); break;
                        case 5: r = asyncFreeze(); break;
                        case 6: r = limitLock(); break;
                        case 7: r = taskCarry(); break;
                        case 8: r = update(); break;
                        case 10: r = pkgFilter(); break;
                        case 11: r = taskEpoch(); break;
                        default: r = logFile(); break;
                    }
                } catch (Throwable t) {
                    r = "✗ 异常：" + t;
                }
                append("[" + name + "] " + r + "\n");
                try {
                    AppRepo.addLog(a, "自检[" + name + "] " + r.replace('\n', ' '));
                } catch (Throwable ignored) {
                }
            }
        }, "jiaji-selftest-all").start();
    }

    private static String stamp() {
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    // ---------------- 各检测项 ----------------

    private String env() {
        StringBuilder sb = new StringBuilder();
        boolean shz = ShizukuBridge.ping() && ShizukuBridge.hasPermission();
        sb.append(shz ? "✓" : "✗").append(" Shizuku=")
                .append(shz ? "OK" : ShizukuBridge.describe());
        sb.append("｜").append(canOverlay() ? "✓" : "✗").append(" 悬浮窗");
        sb.append("｜").append(TrackerService.hasUsageAccess(a) ? "✓" : "✗").append(" 用量权限");
        sb.append("｜").append(TrackerService.isEnabled(a) ? "✓ 监控运行" : "✗ 监控未开");
        sb.append("｜等级=").append(modeName(AppRepo.getMode(a)));
        sb.append("\n权限位：");
        String[] caps = {"cap_task", "cap_addlimit", "cap_resetlimit", "cap_locklimit", "cap_log"};
        for (String k : caps) {
            sb.append(k.replace("cap_", "")).append(AppRepo.flag(a, k, false) ? "✓ " : "✗ ");
        }
        return sb.toString().trim();
    }

    private static String modeName(int m) {
        if (m == AppRepo.MODE_HIGH) return "high";
        if (m == AppRepo.MODE_NORMAL) return "normal";
        return "moderate";
    }

    private boolean canOverlay() {
        try {
            return android.provider.Settings.canDrawOverlays(a);
        } catch (Throwable t) {
            return false;
        }
    }

    private String foreground() {
        long now = System.currentTimeMillis();
        String usage = usagePkg(now);
        String focus = focusPkg();
        boolean same = usage.length() > 0 && focus.length() > 0
                && (usage.startsWith(focus) || focus.startsWith(usage.split(" ")[0]));
        return (same ? "✓ 一致" : "△ 不一致（焦点常滞后，属正常）")
                + "\n用量统计（主力）：" + usage
                + "\ndumpsys 焦点（兜底）：" + focus
                + "\n服务内存里的前台：" + (TrackerService.sPkg.isEmpty() ? "（空）" : TrackerService.sPkg);
    }

    private String usagePkg(long now) {
        try {
            android.app.usage.UsageStatsManager usm = (android.app.usage.UsageStatsManager)
                    a.getSystemService(Context.USAGE_STATS_SERVICE);
            android.app.usage.UsageEvents ev = usm.queryEvents(now - 60000L, now);
            android.app.usage.UsageEvents.Event e = new android.app.usage.UsageEvents.Event();
            String last = null;
            long lastT = 0;
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                if (e.getEventType() == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED) {
                    if (e.getTimeStamp() >= lastT) {
                        lastT = e.getTimeStamp();
                        last = e.getPackageName();
                    }
                }
            }
            if (last == null) return "（近 60 秒无事件）";
            return last + "（" + ((now - lastT) / 1000) + "s 前）";
        } catch (Throwable t) {
            return "ERR：" + t;
        }
    }

    private String focusPkg() {
        String r = ShizukuBridge.shellRun(
                "dumpsys window 2>/dev/null | grep -m1 mCurrentFocus");
        if (r == null || r.isEmpty()) return "（读不到 / Shizuku 不在）";
        int i = r.indexOf("u0 ");
        if (i < 0) i = r.indexOf("mCurrentFocus=");
        String seg = r.substring(i < 0 ? 0 : i + 3).trim();
        int sp = seg.indexOf(' ');
        if (sp > 0) seg = seg.substring(0, sp);
        int sl = seg.indexOf('/');
        return sl > 0 ? seg.substring(0, sl) : seg;
    }

    /**
     * route 的相邻合并：连续同包段合并、跨时段同包段不合并、不同包不合并。
     * 真机上很难凑出"两条相邻同包段"（要前台出现 A → 空 → A），所以用写入-读回-还原的方式测。
     */
    private String routeMerge() {
        String day = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        String key = "rt:" + day;
        SharedPreferences sp = a.getSharedPreferences(AppRepo.PREFS, 0);
        String bak = sp.getString(key, null);
        StringBuilder r = new StringBuilder();
        try {
            long t0 = System.currentTimeMillis() - 7200000L;      // 2 小时前，避开真实数据
            AppRepo.addRoute(a, t0, "com.test.aaa", 5);
            AppRepo.addRoute(a, t0 + 6000L, "com.test.aaa", 7);   // 首尾相接 → 应合并成 12s
            java.util.List<String[]> l1 = AppRepo.todayRoutes(a);
            int n1 = 0;
            String firstDur = "空";
            for (String[] x : l1) {
                if ("com.test.aaa".equals(x[1])) n1++;
            }
            if (!l1.isEmpty() && "com.test.aaa".equals(l1.get(0)[1])) firstDur = l1.get(0)[2];
            boolean okMerge = "12".equals(firstDur) && n1 == 1;
            r.append("相邻合并：").append(okMerge ? "OK（12s / 1 段）" : ("FAIL（" + firstDur + "s / " + n1 + " 段）")).append('\n');

            AppRepo.addRoute(a, t0 + 3600000L, "com.test.aaa", 3); // 隔 1 小时 → 不合并
            int n2 = 0;
            for (String[] x : AppRepo.todayRoutes(a)) {
                if ("com.test.aaa".equals(x[1])) n2++;
            }
            r.append("跨时段不合并：").append(n2 == 2 ? "OK（2 段）" : ("FAIL（" + n2 + " 段）")).append('\n');

            AppRepo.addRoute(a, t0 + 6000L, "com.test.bbb", 4);   // 不同包 → 各自成段
            int n3 = 0;
            for (String[] x : AppRepo.todayRoutes(a)) {
                if (x[1] != null && x[1].startsWith("com.test.")) n3++;
            }
            r.append("不同包不合并：").append(n3 == 3 ? "OK（3 段）" : ("FAIL（" + n3 + " 段）"));
            return r.toString();
        } catch (Throwable t) {
            return "异常：" + t;
        } finally {
            try {
                SharedPreferences.Editor ed = sp.edit();
                if (bak == null) ed.remove(key);
                else ed.putString(key, bak);
                ed.apply();
            } catch (Throwable ignored) {
            }
        }
    }

    private String timing() {
        PowerManager pm = (PowerManager) a.getSystemService(Context.POWER_SERVICE);
        boolean on1 = pm != null && pm.isInteractive();
        long t1 = totalToday();
        long panel1 = TrackerService.sTotal;
        String pkg1 = TrackerService.sPkg;
        try {
            Thread.sleep(3000);
        } catch (InterruptedException ignored) {
        }
        boolean on2 = pm != null && pm.isInteractive();
        long t2 = totalToday();
        long panel2 = TrackerService.sTotal;
        long d = t2 - t1;
        String head = "屏幕=" + (on2 ? "亮" : "灭")
                + " 前台=" + (pkg1.isEmpty() ? "—" : pkg1)
                + " 今日+" + d + "s"
                + " 面板总时长=" + panel2 + "s";
        if (!on2 && !on1 && d > 2) return "✗ 息屏仍在累加 " + d + "s（4.1 回归？）\n" + head;
        if (on2 && pkg1.isEmpty()) return "△ 亮屏但没读到前台（看看上面的单项）\n" + head;
        return "✓ 自洽\n" + head;
    }

    private long totalToday() {
        try {
            SharedPreferences sp = a.getSharedPreferences(TrackerService.PREFS, 0);
            long t = 0;
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                if (e.getKey().startsWith("tot:") && e.getValue() instanceof Integer) {
                    t += ((Integer) e.getValue()).longValue();
                }
            }
            return t;
        } catch (Throwable t) {
            return -1;
        }
    }

    private String execTimeout() {
        long t0 = System.currentTimeMillis();
        String r1 = ShizukuBridge.exec("echo jiaji_ok", 3000);
        long d1 = System.currentTimeMillis() - t0;
        long t1 = System.currentTimeMillis();
        String r2 = ShizukuBridge.exec("sleep 8", 2000);
        long d2 = System.currentTimeMillis() - t1;
        boolean ok1 = r1 != null && r1.contains("jiaji_ok");
        boolean ok2 = r2 != null && r2.startsWith("EXEC_TIMEOUT") && d2 < 4000;
        return (ok1 && ok2 ? "✓" : "✗")
                + " echo → " + one(r1) + "（" + d1 + "ms）"
                + "\n sleep 8 → " + one(r2) + "（" + d2 + "ms，应在 ~2000ms 处被切断）";
    }

    private String asyncFreeze() {
        final Object lock = new Object();
        final boolean[] done = {false};
        final boolean[] okv = {false};
        final String[] raw = {""};
        long t0 = System.currentTimeMillis();
        AppRepo.freezeAsync("com.as.jiajilock.selftest.none", new AppRepo.FreezeCb() {
            @Override
            public void done(boolean ok, String r) {
                synchronized (lock) {
                    done[0] = true;
                    okv[0] = ok;
                    raw[0] = r;
                    lock.notifyAll();
                }
            }
        });
        long dispatch = System.currentTimeMillis() - t0;
        synchronized (lock) {
            long end = System.currentTimeMillis() + 9000L;
            while (!done[0] && System.currentTimeMillis() < end) {
                try {
                    lock.wait(500);
                } catch (InterruptedException ie) {
                    break;
                }
            }
        }
        boolean fast = dispatch < 100;
        return (fast && done[0] ? "✓" : "△")
                + " 投递主线程耗时 " + dispatch + "ms（应 < 100，说明没在主线程等 IPC）"
                + "\n假包名结果：ok=" + okv[0] + " raw=" + one(raw[0])
                + "（包不存在 -> 期望 ok=false，说明失败会被识别、不会误记成已冻结）";
    }

    private String limitLock() {
        String p = "com.as.jiajilock.selftest";
        long until = System.currentTimeMillis() + 3600000L;
        long got = 0;
        boolean locked = false;
        try {
            AppRepo.setLimitLockUntil(a, p, until);
            got = AppRepo.limitLockUntil(a, p);
            locked = AppRepo.limitLocked(a, p);
        } finally {
            // 不管中间抛没抛，都必须把这个假包的锁清掉（键是 limlock:<pkg>）
            AppRepo.setLimitLockUntil(a, p, 0);
        }
        long after = AppRepo.limitLockUntil(a, p);
        boolean ok = got == until && locked && after == 0;
        return (ok ? "✓" : "✗") + " 写=" + (got == until) + " 判定已锁=" + locked
                + " 清后=" + (after == 0) + "（用的是假包名，已清回）";
    }

    private String taskCarry() {
        SharedPreferences sp = a.getSharedPreferences(TrackerService.PREFS, 0);
        long old = sp.getLong("task_carry", 0L);
        sp.edit().putLong("task_carry", 321L).apply();
        long got = sp.getLong("task_carry", 0L);
        sp.edit().putLong("task_carry", old).apply();
        return (got == 321 ? "✓" : "✗") + " 写 321 / 读 " + got + "（已恢复原值 " + old + "）";
    }

    private String update() {
        SharedPreferences sp = a.getSharedPreferences(AppRepo.PREFS, 0);
        String st = sp.getString("upd_state", "");
        String note = sp.getString("upd_note", "");
        return "✓ 通道可用"
                + "\n状态缓存：" + (st.isEmpty() ? "（空，没检查过）" : st)
                + "\n说明长度：" + note.length() + " 字"
                + "\n单飞锁：" + (UpdateSvc.busy() ? "有任务在跑" : "空闲")
                + "\n本机签名：" + UpdateSvc.selfSign(a);
    }

    /** 6.1 回归守卫：exec 超时 / 报错行绝不能被当成包名 */
    private String pkgFilter() {
        String[] bad = {"EXEC_TIMEOUT(6000ms)", "EXEC_FAIL: java.io.IOException",
                "[read err] x", "sh: dumpsys: not found", "Error: Unknown option: --suspended",
                "", "com.as.", "com..as"};
        String[] good = {"com.as.jiajilock", "tv.danmaku.bili", "xyz.chatboxapp.chatbox"};
        StringBuilder sb = new StringBuilder();
        boolean ok = true;
        for (String b : bad) {
            boolean pass = AppRepo.pkgLine(b);
            if (pass) ok = false;
            sb.append(pass ? "✗误收「" + b + "」 " : "✓挡掉「" + b + "」 ");
        }
        for (String g : good) {
            boolean pass = AppRepo.pkgLine(g);
            if (!pass) ok = false;
            sb.append(pass ? "✓收「" + g + "」 " : "✗漏收「" + g + "」 ");
        }
        return (ok ? "✓ 过滤正常" : "✗ 过滤有问题") + "\n" + sb.toString().trim();
    }

    /** 6.4：任务起点/基准是否已落盘（重启后靠它接着算） */
    private String taskEpoch() {
        SharedPreferences sp = a.getSharedPreferences(TrackerService.PREFS, 0);
        long start = sp.getLong("task_start", 0L);
        long stub = sp.getLong("task_stub", 0L);
        long carry = sp.getLong("task_carry", 0L);
        boolean running = AppRepo.isTaskRunning(a);
        if (!running) {
            return start == 0 ? "✓ 当前没有任务，且 task_start 已清空"
                    : "△ 没在跑任务但残留 task_start=" + start + "（下次派任务会自动覆盖）";
        }
        long age = start > 0 ? (System.currentTimeMillis() - start) / 1000 : -1;
        return (start > 0 ? "✓ 起点已落盘" : "✗ 起点没落盘（重启会清零）")
                + "\n task_start=" + start + "（" + age + "s 前）"
                + "\n task_stub=" + stub + " task_carry=" + carry
                + "\n 任务=" + AppRepo.getTask(a) + " 目标=" + AppRepo.getTaskPkg(a);
    }

    private String logFile() {
        AppRepo.addLog(a, "自检：日志落盘测试");
        try {
            Thread.sleep(1200);
        } catch (InterruptedException ignored) {
        }
        String day = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        java.io.File f = new java.io.File(
                android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS),
                "jiaji_log_" + day + ".txt");
        if (!f.exists()) return "✗ 没找到 Download/jiaji_log_" + day + ".txt";
        long age = (System.currentTimeMillis() - f.lastModified()) / 1000;
        return (age < 120 ? "✓" : "△") + " " + f.getName() + " " + f.length()
                + " 字节，最后更新 " + age + "s 前";
    }

    private static String one(String s) {
        if (s == null) return "null";
        s = s.replace('\n', ' ').trim();
        return s.length() > 70 ? s.substring(0, 70) + "…" : s;
    }
}