package com.as.jiajilock;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity implements ConsoleUI.Host {

    private static final String PREFS = "jiajilock_prefs";
    private static final String[] TAB_NAME = {"锁定", "通知", "控制台", "规则", "设置"};

    // 锁定页
    private EditText etMinutes;
    private EditText etMsg;
    private EditText etPassOnce;
    private EditText etLowBatt;
    private Glyphs.ModeSlider modeSlider;
    private Glyphs.Toggle tgTask;
    private Glyphs.Toggle tgEmg;
    private Glyphs.Toggle tgFC;
    private TextView[] modeLabs = new TextView[3];
    private LinearLayout allowBody;
    private boolean fcOn = false;
    // 设置/通知页
    private EditText etChat;
    private TextView tvData;
    private TextView tvShz;

    private LinearLayout container;
    private int curTab = -1;
    private int consoleSub = ConsoleUI.SUB_DATA;
    private int rulesTab = 0;
    private int settingsPage = 0;

    // ---- 检查更新 ----
    private static final String GH_API = "https://api.github.com/repos/ASHI-x/jiaji-lock";
    private static volatile String updState = null;     // 状态文案（关于页显示）
    private static volatile String updUrl = "https://github.com/ASHI-x/jiaji-lock/releases";
    private static volatile boolean updChecking = false;
    private TextView aboutUpd;
    // ---- 更新说明（折叠） ----
    private String updNote = "";
    private boolean updHasNew = false;   // 有新版 -> 设置 tab / 关于 文字变黄
    private TextView aboutNoteMore;

    private android.app.AlertDialog curDlg;      // 当前弹窗（[关于] 链接点了好关掉它）

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 没走完初启动就直接进设置页 → 一律先回引导。
        // 不配完不提供服务：通道那边也会拦（PermReceiver.command）。
        AppRepo.addLog(this, "启动：onboarded=" + AppRepo.flag(this, "onboarded", false)
                + " mode=" + AppRepo.getRunMode(this)
                + " tot=" + getSharedPreferences(AppRepo.PREFS, 0).getAll().size());
        if (!AppRepo.isOnboarded(this)) {
            try {
                startActivity(new Intent(this, OnboardActivity.class));
            } catch (Throwable ignored) {
            }
            finish();
            return;
        }
        // 补触发跨天重置：App 被系统杀掉时，服务里那套 checkDay 可能没跑到
        try {
            final String dDay = getSharedPreferences("jiajilock_state", 0)
                    .getString("tot_day", "");
            final String tDay = new java.text.SimpleDateFormat("yyyyMMdd",
                    java.util.Locale.US).format(new java.util.Date());
            if (!dDay.isEmpty() && !dDay.equals(tDay)) {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            // 只做「我们自己的」跨天，不扫全系统 ——
                            // 以前这里调 resetDayPrefs，于是"第二天点开 App 看一眼"
                            // 会把别的工具冻的应用也一起解开（29.3）
                            TrackerService.resetDayData(MainActivity.this);
                        } catch (Throwable ignored) {
                        }
                    }
                }).start();
            }
        } catch (Throwable ignored) {
        }

        // targetSdk 30：POST_NOTIFICATIONS 不是运行时权限，requestPermissions 不会弹窗
        // （直接回调 granted）。这里只在真的被关掉时记一笔，用户到控制台「通知」那行去开。
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            try {
                android.app.NotificationManager nm0 = (android.app.NotificationManager)
                        getSystemService(android.content.Context.NOTIFICATION_SERVICE);
                if (nm0 != null && !nm0.areNotificationsEnabled()) {
                    AppRepo.addLog(this, "通知权限未开启（控制台 → 权限 → 通知）");
                }
            } catch (Throwable ignored) {
            }
        }

        // Shizuku：注册回调；若已连上但没授权，主动申请一次（12 小时最多一次）
        try {
            ShizukuBridge.initListeners();
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                    new Runnable() {
                        @Override
                        public void run() {
                            try {
                                if (!ShizukuBridge.ping()
                                        || ShizukuBridge.hasPermission()) return;
                                long last = getSharedPreferences("jiajilock_prefs", 0)
                                        .getLong("shz_ask_at", 0L);
                                if (System.currentTimeMillis() - last < 12L * 3600L * 1000L) {
                                    return;
                                }
                                getSharedPreferences("jiajilock_prefs", 0).edit()
                                        .putLong("shz_ask_at", System.currentTimeMillis())
                                        .apply();
                                ShizukuBridge.request(1001);
                            } catch (Throwable ignored) {
                            }
                        }
                    }, 2500L);
        } catch (Throwable ignored) {
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(8, 8, 12));
        root.setClipChildren(false);
        root.setClipToPadding(false);

        container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        root.addView(container, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(buildTabBar());

        setContentView(root);

        int t = getIntent() != null ? getIntent().getIntExtra("open_tab", -1) : -1;
        int cs = getIntent() != null ? getIntent().getIntExtra("open_sub", -1) : -1;
        if (cs >= 0 && cs <= 2) consoleSub = cs;
        int sp = getIntent() != null ? getIntent().getIntExtra("open_sp", 0) : 0;
        if (sp > 0 && sp <= 8) settingsPage = sp;      // 调试用：直接开某个设置子页
        // 上次检查到有新版 -> 设置 tab / 关于 保持黄色
        try {
            updHasNew = getSharedPreferences(AppRepo.PREFS, 0).getBoolean("upd_new", false);
        } catch (Throwable ignored) {
        }
        // 自动检查更新：默认开，24 小时最多一次（后台静默，只在控制台留日志）
        try {
            if (AppRepo.flag(this, "auto_upd", true)) {
                long last = getSharedPreferences(AppRepo.PREFS, 0).getLong("upd_at", 0L);
                if (System.currentTimeMillis() - last > 86400000L) checkUpdate(false);
            }
        } catch (Throwable ignored) {
        }
        showTab(t >= 0 && t < TAB_NAME.length ? t : 2);

        // 风险提示：没勾"不再展示"就每次进 App 弹一次
        if (!AppRepo.flag(this, "risk_dismiss", false)) {
            dlg("风险提示与免责声明", DECLARE, riskToggleRow(), null);
        }

        // 打开 App 时把通知面板带回来（之前可能按过「关闭面板」）
        if (TrackerService.isEnabled(this)) {
            try {
                Intent i = new Intent(this, TrackerService.class);
                i.setAction(TrackerService.ACTION_START);
                startService(i);
            } catch (Throwable ignored) {
            }
        }
    }

    private View buildTabBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.rgb(12, 12, 17));
        bar.setPadding(dp(6), dp(4), dp(6), dp(6));
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        int[] icons = {R.drawable.ic_tab_lock, R.drawable.ic_tab_notice,
                R.drawable.ic_tab_console, R.drawable.ic_tab_rules, R.drawable.ic_tab_settings};
        for (int i = 0; i < TAB_NAME.length; i++) {
            final int idx = i;
            boolean sel = (curTab == idx);
            int tint = sel ? Color.rgb(100, 230, 150)
                    : ((idx == 4 && updHasNew) ? Color.rgb(255, 216, 107)
                    : Color.rgb(150, 150, 168));

            if (i == 2) {
                // 控制台：图标放大 + 凸出底栏、不带文字
                FrameLayout cell = new FrameLayout(this);
                cell.setClipChildren(false);
                ImageView big = new ImageView(this);
                big.setImageResource(icons[i]);
                big.setScaleType(ImageView.ScaleType.FIT_CENTER);
                big.setAlpha(sel ? 1f : 0.5f);
                FrameLayout.LayoutParams bigLp = new FrameLayout.LayoutParams(
                        dp(84), dp(84), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                bigLp.topMargin = -dp(26);
                cell.addView(big, bigLp);
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showTab(idx);
                    }
                });
                bar.addView(cell, new LinearLayout.LayoutParams(0, dp(70), 1f));
            } else {
                // 其他：图标 + 文字
                LinearLayout colv = new LinearLayout(this);
                colv.setOrientation(LinearLayout.VERTICAL);
                colv.setGravity(Gravity.CENTER);
                ImageView iv = new ImageView(this);
                iv.setImageResource(icons[i]);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setColorFilter(tint, android.graphics.PorterDuff.Mode.SRC_IN);
                colv.addView(iv, new LinearLayout.LayoutParams(dp(26), dp(26)));
                TextView t = new TextView(this);
                t.setText(TAB_NAME[i]);
                t.setTextSize(8);
                t.setGravity(Gravity.CENTER);
                t.setTextColor(tint);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tlp.topMargin = dp(3);
                colv.addView(t, tlp);
                colv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showTab(idx);
                    }
                });
                bar.addView(colv, new LinearLayout.LayoutParams(0, dp(70), 1f));
            }
        }
        return bar;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // 每个 tab 的上次视图 + 离开时间：4 秒内来回切直接复用，不重建
    // （以前只给锁定页做了，控制台/通知/规则每次切进来都重建几十个 View）
    private final android.util.SparseArray<View> pageCache =
            new android.util.SparseArray<View>();
    private final long[] pageLeftAt = new long[8];
    /** 每个 tab 建页时的"子页状态签名"：子页一变就不能复用（否则点了没反应） */
    private final int[] pageSig = new int[8];

    private void showTab(int idx) {
        curTab = idx;
        // 重建底栏（高亮当前项）
        LinearLayout root = (LinearLayout) container.getParent();
        root.removeViewAt(root.getChildCount() - 1);
        root.addView(buildTabBar());

        container.removeAllViews();
        long now = System.currentTimeMillis();
        // 子页状态签名：控制台/规则/设置的页面内容取决于各自的子页选择，
        // 只按 tab 序号缓存会让"4 秒内切子页点了没反应"
        int sig = (idx == 2) ? consoleSub : (idx == 3) ? rulesTab
                : (idx == 4) ? settingsPage : 0;
        // 展示页（控制台）放宽到 4 秒；带表单/开关的页面缩短到 1.5 秒，
        // 免得缓存命中时显示的是刚才的旧值
        long win = (idx == 2) ? 4000L : 1500L;
        View cached = (idx >= 0 && idx < pageLeftAt.length) ? pageCache.get(idx) : null;
        if (cached != null && pageSig[idx] == sig && now - pageLeftAt[idx] < win) {
            android.view.ViewParent vp = cached.getParent();
            if (vp instanceof ViewGroup) ((ViewGroup) vp).removeView(cached);
            container.addView(cached, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            // 注意：这里**不**更新 pageLeftAt。
            // 它记的是"这个 View 是什么时候建的"，命中就续期的话，
            // 用户来回快切会让缓存永久有效，控制台的今日时长能陈旧好几分钟。
            return;
        }
        View page = buildTab(idx);
        if (idx >= 0 && idx < pageLeftAt.length) {
            pageCache.put(idx, page);
            pageSig[idx] = sig;
            pageLeftAt[idx] = now;
        }
        container.addView(page, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (idx == 2) maybeShowGuide(page);
    }

    /** 手动重看控制台指引（角标菜单里调用） */
    public void replayConsoleGuide() {
        try {
            if (ConsoleUI.guideSteps.size() >= 6) {
                Guide.show(this, ConsoleUI.guideSteps);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 首次进入控制台：弹一次分步指引 */
    private void maybeShowGuide(final View page) {
        page.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    if (AppRepo.guideDone(MainActivity.this)) return;
                    if (page.getWindowToken() == null) return;
                    if (ConsoleUI.guideSteps.size() < 6) return;
                    Guide.show(MainActivity.this, ConsoleUI.guideSteps);
                    AppRepo.setGuideDone(MainActivity.this);
                } catch (Throwable ignored) {
                }
            }
        }, 700);
    }

    private View buildTab(int idx) {
        switch (idx) {
            case 0: return pageLock();
            case 1: return pageNotice();
            case 3: return pageRules();
            case 4:
                if (settingsPage == 1) return pageAbout();
                if (settingsPage == 2) return pageAch();
                if (settingsPage == 3) {
                    View mp = subPage("监控机", R.drawable.ic_monitor, monitorBody());
                    refreshData();          // 子页也要刷状态（不然状态区是空的）
                    return mp;
                }
                if (settingsPage == 4) return subPage("指南", R.drawable.ic_guide, guideBody());
                if (settingsPage == 5) return subPage("语言", R.drawable.ic_lang, langBody());
                if (settingsPage == 6) return subPage("数据", R.drawable.ic_data, dataBody());
                if (settingsPage == 7) return subPage("声明", R.drawable.ic_declare, declareBody());
                if (settingsPage == 8) return subPage("开发者选项", 0, devBody());
                return pageSettings();
            default: return ConsoleUI.build(this, consoleSub);
        }
    }

    // ============ ConsoleUI.Host ============
    @Override
    public void showHelp(String title, String text) {
        dlg(title, text, null, null);
    }

    /** 刷新/重新进入某个 tab：必须重建，不能被 4 秒缓存挡住 */
    private void reloadTab(int idx) {
        pageCache.remove(idx);
        pageLeftAt[idx] = 0;
        showTab(idx);
    }

    @Override
    public void openMonitorSettings() {
        settingsPage = 3;
        reloadTab(4);
    }

    @Override
    public void switchConsoleSub(int sub) {
        consoleSub = sub;
        // 刷新按钮也走这里（sub 不变）：不清缓存的话 4 秒内会命中旧 View，
        // 表现成「点了没反应，过几秒再点又能刷」，比彻底坏更难查
        reloadTab(2);
    }

    @Override
    public void setUserName(String name) {
        AppRepo.setUserName(this, name);
    }

    // ============ 锁定页（按手绘稿重排） ============
    private View pageLock() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(12), dp(18), dp(96));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        Glyphs.Chevron ch = new Glyphs.Chevron(this, Color.WHITE);
        titleRow.addView(ch, new LinearLayout.LayoutParams(dp(22), dp(16)));
        TextView title = new TextView(this);
        title.setText("锁定");
        title.setTextSize(16);
        title.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(7);
        titleRow.addView(title, tlp);
        titleRow.addView(modeBadge());
        root.addView(titleRow, matchWrap());
        root.addView(line());

        // ---- 等级：三档滑块 ----
        root.addView(secQ("等级", "moderate：锁定时必须带上口令\n"
                + "normal：锁定时可选是否带口令\n"
                + "high：锁定时不添加任何口令"));
        modeSlider = new Glyphs.ModeSlider(this, AppRepo.getMode(this));
        modeSlider.setOnPick(new Glyphs.ModeSlider.OnPick() {
            @Override
            public void onPick(int idx) {
                AppRepo.setMode(MainActivity.this, idx);
                refreshModeLabels();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(30));
        slp.topMargin = dp(6);
        root.addView(modeSlider, slp);
        root.addView(modeLabels());

        // ---- 单次锁定 ----
        root.addView(sec("-单次锁定"));
        etMinutes = numEdit("10");
        root.addView(field("时长", etMinutes, "1-120min"));
        etMsg = new EditText(this);
        etMsg.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(100)});
        root.addView(field("留言", etMsg, "100≤"));
        etPassOnce = new EditText(this);
        etPassOnce.setSingleLine();
        etPassOnce.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(50)});
        root.addView(fieldQ("口令", etPassOnce, "50≤", "填写正确的口令后可提前逃脱"));

        // ---- 按钮：锁定 / 任务锁定 / FC ----
        fcOn = AppRepo.TASK_CHARGE.equals(AppRepo.getTask(this));
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, dp(14), 0, dp(4));
        Button btnLock = new Button(this);
        btnLock.setText("锁定");
        btnLock.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startLock(false);
            }
        });
        Button btnTask = new Button(this);
        btnTask.setText("任务锁定");
        btnTask.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!AppRepo.taskEnabled(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "先打开「任务模式」", Toast.LENGTH_SHORT).show();
                    return;
                }
                startLock(true);
            }
        });
        final Button btnFC = new Button(this);
        btnFC.setText("FC");
        btnFC.setTextColor(fcOn ? Color.rgb(100, 230, 150) : Color.LTGRAY);
        btnFC.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!AppRepo.taskEnabled(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "先打开「任务模式」", Toast.LENGTH_SHORT).show();
                    return;
                }
                fcOn = !fcOn;
                AppRepo.setTask(MainActivity.this, fcOn ? AppRepo.TASK_CHARGE : AppRepo.TASK_NONE);
                btnFC.setTextColor(fcOn ? Color.rgb(100, 230, 150) : Color.LTGRAY);
                if (tgFC != null) tgFC.setOn(fcOn);
            }
        });
        btns.addView(btnLock, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(btnTask, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                dp(54), ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.leftMargin = dp(6);
        btns.addView(btnFC, flp);
        root.addView(btns);

        // ---- 任务模式 / 紧急脱离 ----
        root.addView(line());
        tgTask = new Glyphs.Toggle(this, AppRepo.taskEnabled(this));
        tgTask.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setTaskEnabled(MainActivity.this, v);
                if (!v) {
                    // 关掉时清掉已选的任务类型，免得下次莫名生效
                    AppRepo.setTask(MainActivity.this, AppRepo.TASK_NONE);
                    fcOn = false;
                    if (tgFC != null) tgFC.setOn(false);
                }
                if (allowBody != null) allowBody.setAlpha(v ? 1f : 0.35f);
                Toast.makeText(MainActivity.this,
                        v ? "任务模式已开启（机才能派任务）"
                                : "任务模式已关闭：所有任务一律拒绝",
                        Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(switchRowQ("任务模式", tgTask,
                "总开关：开启后，机才可以给你派任务（充电 / 强制使用）。\n"
                        + "关闭时：通道 c.task 一律 DENIED，本地也不会派任务。"));
        TextView tvTaskNow = new TextView(this);
        tvTaskNow.setTextSize(11.5f);
        tvTaskNow.setTextColor(Color.rgb(150, 150, 162));
        tvTaskNow.setPadding(dp(2), dp(2), 0, dp(6));
        tvTaskNow.setText("任务状态："
                + (AppRepo.isTaskRunning(this)
                        ? ("进行中（" + AppRepo.getTask(this) + "）") : "无"));

        tgEmg = new Glyphs.Toggle(this, AppRepo.isEmergency(this));
        tgEmg.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setEmergency(MainActivity.this, v);
            }
        });
        root.addView(switchRowQ("紧急脱离", tgEmg,
                "开启后将提供一个双击可逃脱出口（右上角红点），仅在任务模式下生效"));

        // ---- 允许任务（可折叠）----
        root.addView(line());
        TextView allowHead = new TextView(this);
        allowHead.setText("-允许任务配置  ∨");
        allowHead.setTextSize(13);
        allowHead.setTextColor(Color.WHITE);
        allowHead.setPadding(dp(2), dp(9), dp(2), dp(9));
        allowHead.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = allowBody.getVisibility() != View.VISIBLE;
                allowBody.setVisibility(show ? View.VISIBLE : View.GONE);
                allowHead.setText(show ? "-允许任务配置  ∧" : "-允许任务配置  ∨");
            }
        });
        root.addView(allowHead);

        allowBody = new LinearLayout(this);
        allowBody.setOrientation(LinearLayout.VERTICAL);
        allowBody.setVisibility(View.GONE);
        allowBody.setAlpha(AppRepo.taskEnabled(this) ? 1f : 0.35f);
        tgFC = new Glyphs.Toggle(this, fcOn);
        tgFC.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                fcOn = v;
                AppRepo.setTask(MainActivity.this, v ? AppRepo.TASK_CHARGE : AppRepo.TASK_NONE);
            }
        });
        root.addView(switchRowQ("强制充电", tgFC, "无倒计时的锁定，通过充电来逃脱"));
        etLowBatt = numEdit(String.valueOf(AppRepo.getTaskFloor(this)));
        allowBody.addView(field("低电兜底", etLowBatt, "% (5-40)"));
        root.addView(allowBody);

        TextView foot = new TextView(this);
        foot.setText("更多选项开发中，敬请期待");
        foot.setTextSize(10);
        foot.setTextColor(Color.rgb(118, 118, 128));
        foot.setPadding(dp(2), dp(20), dp(2), 0);
        root.addView(foot);

        scroll.addView(root);
        return scroll;
    }

    /** 1px 白分割线 */
    private View line() {
        View v = new View(this);
        v.setBackgroundColor(Color.WHITE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    /** 小节标题（» 表示附注/说明） */
    private TextView sec(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(13);
        t.setTextColor(Color.WHITE);
        t.setPadding(dp(2), dp(10), dp(2), dp(2));
        return t;
    }

    private EditText numEdit(String init) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(init);
        e.setTextSize(13);
        return e;
    }

    /** 一行：标签 + 输入框 + 右侧小字 */
    private View field(String name, EditText et, String note) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(3));
        TextView lb = new TextView(this);
        lb.setText(name);
        lb.setTextSize(13);
        lb.setTextColor(Color.WHITE);
        row.addView(lb, new LinearLayout.LayoutParams(dp(62),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(et, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView nt = new TextView(this);
        nt.setText(note);
        nt.setTextSize(10);
        nt.setTextColor(Color.rgb(128, 128, 138));
        nt.setGravity(Gravity.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.leftMargin = dp(6);
        row.addView(nt, nlp);
        return row;
    }

    /** 一行：名字 + 折叠符 + 方角开关（折叠符控制下面那排子项） */
    private View switchRowF(String name, final Glyphs.Toggle tg, final View sub) {
        sub.setVisibility(View.GONE);           // 默认收起（点 ∨ 才展开）
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(13);
        t.setIncludeFontPadding(false);
        t.setTextColor(Color.WHITE);
        row.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView fold = new TextView(this);
        fold.setTextSize(13);
        fold.setTextColor(Color.rgb(180, 180, 190));
        fold.setPadding(dp(8), dp(2), dp(10), dp(2));
        fold.setText(sub.getVisibility() == View.VISIBLE ? "∧" : "∨");
        fold.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = sub.getVisibility() != View.VISIBLE;
                sub.setVisibility(show ? View.VISIBLE : View.GONE);
                fold.setText(show ? "∧" : "∨");
            }
        });
        row.addView(fold);
        row.addView(tg, new LinearLayout.LayoutParams(dp(42), dp(21)));
        // 只有开关本身可点（原来整行都能点，误触率太高）
        return row;
    }

    /** 一行：名字 + 方角开关 */
    private View switchRow(String name, final Glyphs.Toggle tg) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(13);
        t.setIncludeFontPadding(false);
        t.setTextColor(Color.WHITE);
        row.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tg, new LinearLayout.LayoutParams(dp(42), dp(21)));
        // 只有开关本身可点（原来整行都能点，误触率太高）
        return row;
    }

    private View modeLabels() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {"Moderate", "normal", "high"};
        for (int i = 0; i < 3; i++) {
            TextView t = new TextView(this);
            t.setText(names[i]);
            t.setTextSize(11);
            t.setGravity(Gravity.CENTER);
            modeLabs[i] = t;
            row.addView(t, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        refreshModeLabels();
        return row;
    }

    private void refreshModeLabels() {
        int m = AppRepo.getMode(this);
        int[] cols = {Color.rgb(80, 210, 130), Color.rgb(235, 205, 80), Color.rgb(245, 125, 60)};
        for (int i = 0; i < 3; i++) {
            if (modeLabs[i] == null) continue;
            modeLabs[i].setTextColor(i == m ? cols[i] : Color.rgb(108, 108, 120));
        }
    }

// ============ 通知页（基础 / 额度通知 / 广播） ============
    private View pageNotice() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(96));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        Glyphs.Chevron ch = new Glyphs.Chevron(this, Color.WHITE);
        titleRow.addView(ch, new LinearLayout.LayoutParams(dp(22), dp(16)));
        TextView title = new TextView(this);
        title.setText("通知");
        title.setTextSize(16);
        title.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(7);
        titleRow.addView(title, tlp);
        titleRow.addView(modeBadge());
        root.addView(titleRow, matchWrap());
        root.addView(line());

        // ---------- 基础 ----------
        root.addView(sec("-基础"));
        Glyphs.Toggle tgPanel = new Glyphs.Toggle(this,
                AppRepo.flag(this, "panel_on", true));
        tgPanel.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "panel_on", v);
                sendTrack(v ? TrackerService.ACTION_START : TrackerService.ACTION_HIDE);
            }
        });
        root.addView(switchRow("○ 监控面板", tgPanel));

        // ---------- 额度通知 ----------
        root.addView(secQ("-额度通知", "本机通知；用于提示你。\n"
                + "临界值范围 1-15 可选；通知方式：普通消息 / 弹窗可选"));

        Glyphs.Toggle tgReset = new Glyphs.Toggle(this,
                AppRepo.flag(this, "notify_reset", false));
        tgReset.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "notify_reset", v);
            }
        });
        root.addView(switchRow("○ 额度重置", tgReset));

        Glyphs.Toggle tgNear = new Glyphs.Toggle(this, AppRepo.isWarnOn(this));
        tgNear.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setWarnOn(MainActivity.this, v);
            }
        });
        final View nearSub = msgPopRow("near", true);
        root.addView(switchRowF("○ 临界值提醒", tgNear, nearSub));
        root.addView(nearSub);

        Glyphs.Toggle tgPct = new Glyphs.Toggle(this,
                AppRepo.flag(this, "pct_on", true));
        tgPct.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "pct_on", v);
            }
        });
        final View pctSub = msgPopRow("pct", false);
        root.addView(switchRowF("○ 百分比额度提醒", tgPct, pctSub));
        root.addView(pctSub);

        // ---------- 广播 ----------
        root.addView(secQ("-广播", "发送广播通知你的机，需选择对应入口并完成对应配置后生效\n"
                + "详细配置请前往 [指南]"));

        final String[] bcNames = {"关闭", "Operit", "其它…", "Operit 2"};
        final TextView bcVal = new TextView(this);
        bcVal.setTextSize(13);
        bcVal.setTextColor(Color.rgb(100, 230, 150));
        bcVal.setText(bcNames[AppRepo.intFlag(this, "bc_mode", 0) % 4]);
        final TextView bcHint = new TextView(this);
        bcHint.setTextSize(11);
        bcHint.setTextColor(Color.rgb(150, 150, 165));
        bcHint.setPadding(dp(14), 0, 0, dp(4));
        final LinearLayout chatBox = new LinearLayout(this);
        chatBox.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout pkgBox = new LinearLayout(this);
        pkgBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bcRow = new LinearLayout(this);
        bcRow.setOrientation(LinearLayout.HORIZONTAL);
        bcRow.setGravity(Gravity.CENTER_VERTICAL);
        bcRow.setPadding(0, dp(7), 0, dp(7));
        TextView bcName = new TextView(this);
        bcName.setText("○ 入口");
        bcName.setTextSize(13);
        bcName.setTextColor(Color.WHITE);
        bcRow.addView(bcName, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bcRow.addView(bcVal);
        bcRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final LinearLayout pick = new LinearLayout(MainActivity.this);
                pick.setOrientation(LinearLayout.VERTICAL);
                pick.setPadding(dp(14), dp(12), dp(14), dp(8));
                TextView pt = new TextView(MainActivity.this);
                pt.setText("回传入口");
                pt.setTextSize(14);
                pt.setTextColor(Color.WHITE);
                pt.setPadding(dp(4), 0, dp(4), dp(8));
                pick.addView(pt);

                final android.app.AlertDialog dlg =
                        new android.app.AlertDialog.Builder(MainActivity.this).setView(pick).create();
                final int curBc = AppRepo.intFlag(MainActivity.this, "bc_mode", 0);
                for (int bi = 0; bi < bcNames.length; bi++) {
                    final int idx = bi;
                    TextView row = new TextView(MainActivity.this);
                    row.setText((bi == curBc ? "● " : "○ ") + bcNames[bi]);
                    row.setTextSize(13);
                    row.setTextColor(bi == curBc ? Color.rgb(100, 230, 150) : Color.WHITE);
                    row.setPadding(dp(4), dp(10), dp(4), dp(10));
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View vv) {
                            AppRepo.setIntFlag(MainActivity.this, "bc_mode", idx);
                            bcVal.setText(bcNames[idx]);
                            bcHint.setText(bcHintText());
                            // chatID 只对 Operit 有意义；目标包名只对"其它"有意义
                            chatBox.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
                            pkgBox.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
                            if (idx == 3) {
                                android.widget.Toast.makeText(MainActivity.this,
                                        "Operit 2：等待未来可能支持",
                                        android.widget.Toast.LENGTH_SHORT).show();
                            }
                            dlg.dismiss();
                        }
                    });
                    pick.addView(row);
                }
                TextView pCancel = new TextView(MainActivity.this);
                pCancel.setText("取消");
                pCancel.setTextSize(13);
                pCancel.setTextColor(Color.rgb(142, 142, 152));
                pCancel.setPadding(dp(4), dp(10), dp(4), dp(6));
                pCancel.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View vv) {
                        dlg.dismiss();
                    }
                });
                pick.addView(pCancel);
                dlg.show();
                try {
                    dlg.getWindow().setBackgroundDrawableResource(R.drawable.panel_frame);
                } catch (Throwable ignored) {
                }
            }
        });
        root.addView(bcRow);
        bcHint.setText(bcHintText());
        root.addView(bcHint);

        etChat = new EditText(this);
        etChat.setSingleLine();
        etChat.setTextSize(13);
        etChat.setText(getSharedPreferences(PREFS, 0).getString("chat_id", ""));
        chatBox.addView(field("chatID", etChat, ""));

        final EditText etPkg = new EditText(this);
        etPkg.setSingleLine();
        etPkg.setTextSize(12);
        etPkg.setHint("例如 com.example.myapp");
        etPkg.setText(AppRepo.bcTarget(this));
        etPkg.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                getSharedPreferences(PREFS, 0).edit()
                        .putString("bc_pkg", s.toString().trim()).apply();
            }
        });
        pkgBox.addView(field("目标包名", etPkg, ""));
        TextView pkgTip = new TextView(this);
        pkgTip.setTextSize(11);
        pkgTip.setTextColor(Color.rgb(140, 140, 155));
        pkgTip.setPadding(dp(14), 0, 0, dp(4));
        pkgTip.setText("填了就用 setPackage() 显式发给你（静态注册的接收方才收得到）");
        pkgBox.addView(pkgTip);

        final EditText etAct = new EditText(this);
        etAct.setTextSize(12);
        etAct.setSingleLine(true);
        etAct.setText(AppRepo.bcAction(this));
        etAct.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                getSharedPreferences(PREFS, 0).edit()
                        .putString("bc_action", s.toString().trim()).apply();
            }
        });
        pkgBox.addView(field("自定义 action", etAct, ""));
        TextView actTip = new TextView(this);
        actTip.setTextSize(11);
        actTip.setTextColor(Color.rgb(140, 140, 155));
        actTip.setPadding(dp(14), 0, 0, dp(4));
        actTip.setText("留空 = 按类型分开发：口令 " + "com.as.jiajilock.PASSCODE"
                + " / 通知 .NOTICE / 成就 .ACHIEVEMENT\n"
                + "填了 = 所有消息都发到你这个 action，"
                + "用 extra「type」区分：passcode / notice / achievement");
        Button btnSave = new Button(this);
        btnSave.setText("保存 chatID");
        btnSave.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                getSharedPreferences(PREFS, 0).edit()
                        .putString("chat_id", etChat.getText().toString().trim()).apply();
                bcHint.setText(bcHintText());
                Toast.makeText(MainActivity.this, "已保存", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(
                dp(120), ViewGroup.LayoutParams.WRAP_CONTENT);
        cblp.leftMargin = dp(14);
        chatBox.addView(btnSave, cblp);
        // 注意：这两个盒子必须真的挂到页面上（之前被误删过，导致 chatID 整块不显示）
        root.addView(chatBox);
        root.addView(pkgBox);
        int bcm0 = AppRepo.intFlag(this, "bc_mode", 0);
        chatBox.setVisibility(bcm0 == 1 ? View.VISIBLE : View.GONE);
        pkgBox.setVisibility(bcm0 == 2 ? View.VISIBLE : View.GONE);

        // ↓↓↓ 这三行是"广播"下面的三个开关（上一版被我误删，现在装回来）
        Glyphs.Toggle tgEcho = new Glyphs.Toggle(this, AppRepo.flag(this, "pass_echo", true));
        tgEcho.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "pass_echo", v);
            }
        });
        root.addView(switchRowQ("○ 口令回传", tgEcho,
                "将你输入的口令回传给机\n通知格式：[passcode to you]{口令}"));

        Glyphs.Toggle tgOver = new Glyphs.Toggle(this, AppRepo.flag(this, "bc_over", true));
        tgOver.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "bc_over", v);
            }
        });
        root.addView(switchRowQ("○ 超额", tgOver,
                "当应用达到上限被锁定时发送一条通知给机\n"
                        + "通知格式：[notices]{应用名}因超额于{时间}被冻结"));

        Glyphs.Toggle tgPctB = new Glyphs.Toggle(this, AppRepo.flag(this, "bc_pct", true));
        tgPctB.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "bc_pct", v);
            }
        });
        root.addView(switchRowQ("○ 百分比阈值", tgPctB,
                "当达到应用额度的百分比时发送一条通知给机\n"
                        + "通知格式：[notices]{应用名}于{时间}已达到额度{百分比}，剩余额度{百分比}"));

        Glyphs.Toggle tgAchB = new Glyphs.Toggle(this, AppRepo.flag(this, "bc_ach", false));
        tgAchB.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "bc_ach", v);
            }
        });
        root.addView(switchRowQ("○ 成就通知", tgAchB,
                "达成成就时通知机\n"
                        + "通知格式：[ACHIEVEMENT]{成就名}{星级}已达成！{达成条件}"));
        root.addView(apiSection());

        scroll.addView(root);
        return scroll;
    }

    /** 广播自检：现在这套设置到底会不会发出去、发去哪 */
    private String bcHintText() {
        int bcm = AppRepo.intFlag(this, "bc_mode", 0);
        String cid = getSharedPreferences(PREFS, 0).getString("chat_id", "");
        boolean noCid = (cid == null || cid.trim().isEmpty());
        if (bcm == 0) return "· 当前：关闭，什么都不会发出去";
        if (bcm == 1) {
            return noCid
                    ? "· 当前：Operit ——但没填 chatID，不会发（填了才会发到那个对话）"
                    : "· 当前：Operit → 对话 " + cid.trim();
        }
        if (bcm == 3) return "· 当前：Operit 2 —— 等待未来可能支持（现在不会发任何东西）";
        return "· 当前：其它 —— 发 com.as.jiajilock.PASSCODE / .NOTICE 广播";
    }

    /** 消息 / 弹窗 两个勾（外加可选的一格分钟数） */
    private View msgPopRow(String key, boolean withMin) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), 0, 0, dp(6));

        Glyphs.Toggle m = new Glyphs.Toggle(this, AppRepo.flag(this, key + "_msg", true));
        m.setTag(key + "_msg");
        m.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, key + "_msg", v);
            }
        });
        TextView ml = new TextView(this);
        ml.setText("消息通知");
        ml.setTextSize(12);
        ml.setTextColor(Color.WHITE);
        row.addView(ml, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(m, new LinearLayout.LayoutParams(dp(42), dp(21)));

        final String k2 = key + "_pop";
        Glyphs.Toggle p = new Glyphs.Toggle(this, AppRepo.flag(this, k2, true));
        p.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, k2, v);
            }
        });
        TextView pl = new TextView(this);
        pl.setText("弹窗通知");
        pl.setTextSize(12);
        pl.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams pllp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pllp.leftMargin = dp(10);
        row.addView(pl, pllp);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(42), dp(21));
        row.addView(p, plp);

        if (withMin) {
            final EditText et = new EditText(this);
            et.setInputType(InputType.TYPE_CLASS_NUMBER);
            et.setTextSize(12);
            et.setText(String.valueOf(AppRepo.getWarnBeforeMin(this)));
            et.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean has) {
                    if (!has) {
                        AppRepo.setWarnBeforeMin(MainActivity.this, parseInt(et, 5, 3, 15));
                    }
                }
            });
            // 输入即保存（原来只在"失焦"时保存，用户打完字直接退出页面就丢了）
            et.addTextChangedListener(new android.text.TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {
                }

                @Override
                public void onTextChanged(CharSequence s, int a, int b, int c) {
                }

                @Override
                public void afterTextChanged(android.text.Editable s) {
                    try {
                        int v2 = Integer.parseInt(s.toString().trim());
                        if (v2 >= 3 && v2 <= 15) {
                            AppRepo.setWarnBeforeMin(MainActivity.this, v2);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            row.addView(et, new LinearLayout.LayoutParams(dp(52),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView unit = new TextView(this);
            unit.setText(" 分");
            unit.setTextSize(12);
            unit.setTextColor(Color.rgb(150, 150, 160));
            row.addView(unit, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return row;
    }

    /** 给监视服务发个指令（没在跑就不发） */
    private void sendTrack(String action) {
        if (!TrackerService.isEnabled(this)) return;
        try {
            Intent i = new Intent(this, TrackerService.class);
            i.setAction(action);
            startService(i);
        } catch (Throwable ignored) {
        }
    }
// ============ 规则页（白名单 / 应用额度 / 数据许可） ============
    private View pageRules() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), 0);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        Glyphs.Chevron ch = new Glyphs.Chevron(this, Color.WHITE);
        titleRow.addView(ch, new LinearLayout.LayoutParams(dp(22), dp(16)));
        TextView title = new TextView(this);
        title.setText("规则");
        title.setTextSize(16);
        title.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(7);
        titleRow.addView(title, tlp);
        titleRow.addView(modeBadge());
        root.addView(titleRow, matchWrap());
        root.addView(line());

        final String[] names = {"白名单", "应用额度", "权利许可"};
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, dp(10), 0, dp(8));
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setText(names[i]);
            boolean sel = (rulesTab == i);
            b.setTextColor(sel ? Color.rgb(100, 230, 150) : Color.rgb(150, 150, 165));
            b.setBackgroundResource(sel ? R.drawable.sq_btn_sel : R.drawable.sq_btn);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    rulesTab = idx;
                    showTab(3);
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.leftMargin = idx == 0 ? 0 : dp(4);
            bar.addView(b, blp);
        }
        root.addView(bar);
        root.addView(line());

        View page;
        if (rulesTab == 0) page = AppPages.whitelist(this);
        else if (rulesTab == 1) page = AppPages.limitsPage(this);
        else page = authPermPage();
        root.addView(page, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    // ============权利许可：机（对方）能读/能控的范围，逐条授权 ============
    /** 一条权利：默认档本来就开（不给开关）；normal / ghost 需自己打开 */
    private View capRow(String name, String lv, String key, boolean always) {
        return capRow(name, lv, key, always, null);
    }

    private View capRow(String name, String lv, String key, boolean always, String help) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));
        TextView t = new TextView(this);
        t.setText("○ " + name);
        t.setTextSize(13);
        t.setTextColor(always ? Color.rgb(120, 200, 255) : Color.WHITE);
        if (help == null) {
            row.addView(t, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        } else {
            row.addView(t, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(q(help));
            row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        }
        if (always) {
            TextView tag = new TextView(this);
            tag.setText("[默认]");
            tag.setTextSize(12);
            tag.setTextColor(Color.rgb(120, 200, 255));
            row.addView(tag, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            TextView lvT = new TextView(this);
            lvT.setText(lv);
            lvT.setTextSize(11);
            lvT.setTextColor(Color.rgb(140, 140, 155));
            lvT.setPadding(0, 0, dp(8), 0);
            row.addView(lvT, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            final Glyphs.Toggle tg = new Glyphs.Toggle(this, AppRepo.flag(this, key, false));
            tg.setOnChange(new Glyphs.Toggle.OnChange() {
                @Override
                public void onChanged(boolean v) {
                    AppRepo.setFlag(MainActivity.this, key, v);
                }
            });
            row.addView(tg, new LinearLayout.LayoutParams(dp(42), dp(21)));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    tg.performClick();
                }
            });
        }
        return row;
    }

    /** 权利许可页 */
    private View authPermPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(6), dp(8), dp(6), dp(24));
        box.addView(secQ("获取", "机可获取的信息权力\n获取通道详细请前往 [指南]"));
        box.addView(capRow("基础状态信息", "默认", "cap_basic", true));
        box.addView(capRow("所有已使用应用时长信息", "normal", "cap_total", false));
        box.addView(capRow("日志信息", "normal", "cap_log", false));
        box.addView(capRow("剩余应用额度", "normal", "cap_left", false));
        box.addView(capRow("读取应用停留时间线（按时段聚合）", "normal", "cap_route", false,
                "按时间顺序列出今天每一段停在哪个应用、停多久。数据来自本机记录，不采集定位。"));
        box.addView(secQ("控制", "机可控制设备的权力\n控制通道详细请前往 [指南]"));
        box.addView(capRow("全屏锁定 / 解除锁定", "默认", "cap_lock", true));
        box.addView(capRow("更改应用额度", "默认", "cap_limit", true));
        box.addView(capRow("锁定应用额度", "normal", "cap_locklimit", false));
        box.addView(capRow("扣减 / 增加应用额度", "normal", "cap_addlimit", false));
        box.addView(capRow("重置应用额度", "normal", "cap_resetlimit", false));
        box.addView(capRow("直接冻结 / 解冻应用", "normal", "cap_freeze", false,
                "可直接执行冻结/解冻应用。解冻方式：每日24点自动解冻/主动解冻\n"
                        + "不受额度更改影响：调高额度不会解开被直接冻结的应用。"));
        box.addView(capRow("检查更新 / 下载安装", "默认", "cap_update", true,
                "允许通道检查 GitHub 新版本，校验（包名/版本/签名）通过后才拉起安装器。\n"
                        + "关掉后 c.update 会回 DENIED。"));
        box.addView(capRow("强制使用应用任务", "ghost", "cap_task", false,
                "一项半强制特殊任务：机可指定你使用某个应用并同时冻结其他非白名单应用。\n"
                        + "直到你达到目标使用时长后解锁其他应用。"));
        scroll.addView(box);
        return scroll;
    }

// ============ 设置页（监控机 / 成就 / 指南 / 语言 / 数据 / 声明 / 关于） ============
    private static final String[][] ACH = AppRepo.ACH_ALL;

// ============ 设置页（监控机 / 成就 / 指南 / 语言 / 数据 / 声明 / 关于[新页面]） ============
    private View pageSettings() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(96));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        Glyphs.Chevron ch = new Glyphs.Chevron(this, Color.WHITE);
        titleRow.addView(ch, new LinearLayout.LayoutParams(dp(22), dp(16)));
        TextView title = new TextView(this);
        title.setText("设置");
        title.setTextSize(16);
        title.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(7);
        titleRow.addView(title, tlp);
        titleRow.addView(modeBadge());
        root.addView(titleRow, matchWrap());
        root.addView(line());

        View monRow = navRowIcon(R.drawable.ic_monitor, "监控机", 3);
        if ("barrier".equals(AppRepo.getRunMode(this))) {
            monRow.setAlpha(0.35f);
            monRow.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Toast.makeText(MainActivity.this,
                            "仅屏障模式下监控机不可用（先到控制台切到监控模式）",
                            Toast.LENGTH_LONG).show();
                }
            });
        }
        root.addView(monRow);
        root.addView(line());
        root.addView(navRowIcon(R.drawable.ic_ach, "成就", 2));
        root.addView(line());
        root.addView(navRowIcon(R.drawable.ic_guide, "指南", 4));
        root.addView(line());
        root.addView(navRowIcon(R.drawable.ic_lang, "语言", 5));
        root.addView(line());
        root.addView(navRowIcon(R.drawable.ic_data, "数据", 6));
        root.addView(line());
        root.addView(navRowIcon(R.drawable.ic_declare, "声明", 7));
        root.addView(line());
        root.addView(navRowIcon(R.drawable.ic_about, "关于", 1));
        root.addView(line());

        if (AppRepo.flag(this, "dev_mode", false)) {
            root.addView(navRowIcon(0, "开发者选项", 8));
            root.addView(line());
        }

        refreshData();
        scroll.addView(root);
        return scroll;
    }

    /** 设置里的入口行：图标 + 文字 + ›（点进去是新页面） */
    private View navRowIcon(int iconRes, final String label, final int page) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(15), dp(4), dp(15));
        if (iconRes != 0) {
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageResource(iconRes);
            row.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));
        } else {
            row.addView(new View(this), new LinearLayout.LayoutParams(dp(22), dp(1)));
        }
        TextView t = new TextView(this);
        t.setText(label + "  ›");
        t.setTextSize(15);
        t.setTextColor(("关于".equals(label) && updHasNew)
                ? Color.rgb(255, 216, 107) : Color.WHITE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(12);
        row.addView(t, tlp);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settingsPage = page;
                showTab(4);
            }
        });
        return row;
    }

    /** 风险提示与免责声明正文（[关于] 会自动高亮可点） */
    private static final String DECLARE = "[人话版]\n1. 本软件是个人设备管理工具，仅限设备所有者本人使用。因滥用、误操作造成的后果，由使用者自行承担。首次启动点击确认，即表示已阅读并同意本声明。\n2. 请从官方渠道获取安装包。非官方渠道的副本可能被人改动过，可能带广告、木马或未知功能，此类版本与开发者无关，也不提供支持。\n3. 本软件无广告、无收费、不上传任何数据。所有设置与记录只保存在您的设备本地；卸载或清除应用数据即可删除。\n4. 为实现不同等级的功能，本软件需获取相关权限，权限与功能由用户自行选择并设置。这些权限只在本机使用，只为实现功能，不用于采集或外传任何信息。\n5. 使用中出现系统异常、误操作锁死或数据异常，可于 [关于] 页面获取联系方式并反馈，开发者会在合理范围内协助。\n────────────────────\n[正经版]\n风险提示与免责声明\n前言\n本声明由本软件开发者（以下简称\"我方\"）与使用本软件的用户（以下简称\"您\"）就本软件（以下简称\"本产品\"）的使用达成。请在阅读、理解并同意本声明全部内容后再使用本产品。您首次启动并确认本声明，即视为已阅读并同意。\n第一条 使用原则与责任划分\n1.1 本产品为个人设备管理工具，仅限设备所有者本人使用。因将本产品用于他人设备、或超出产品设计用途的使用所引发的一切后果与法律责任，由使用者自行承担。\n1.2 用户因自身操作不当、滥用产品功能、违反当地法律法规或违背产品设计初衷所引发的后果、系统异常、数据丢失或设备损坏，由用户自行承担。\n1.3 本产品按\"现状\"提供。我方不对功能的绝对可用、不中断、无错误作出承诺，亦不对因使用或无法使用本产品而造成的间接损失承担责任。\n1.4 上述免责不适用于我方因故意或重大过失造成的损害。依照法律规定不得免除的责任，我方依法承担。\n第二条 关于获取渠道与数据\n2.1 请通过我方指定的官方渠道获取安装包。通过非官方渠道获取的副本可能被修改、植入广告或恶意代码，我方对其安全性不作任何担保，亦不承担由此产生的责任。\n2.2 本产品承诺：无内置广告，无任何商业收费，不上传任何用户数据。\n2.3 本产品产生的设置与记录均存储于用户设备本地。我方不具备远程访问、收集或备份上述数据的能力。用户可通过卸载本产品或清除应用数据自行删除上述内容。\n第三条 关于权限与用途\n3.1 为实现锁定、解锁、定时任务等功能，本产品需申请并使用以下权限：悬浮窗（显示在其他应用上层）、通知、电池优化白名单、使用情况访问；需要更精细的管控时，还可能通过 Shizuku 获取相应系统接口能力。具体以实际开启的为准。\n3.2 上述权限仅在本机范围内使用，仅用于实现产品功能，不用于采集、上传或向任何第三方提供信息。用户可随时在系统设置中撤回授权；撤回后相关功能将不可用。\n第四条 其他\n4.1 本声明未尽事宜，依照相关法律法规及行业惯例执行。\n4.2 本声明如有修订，我方将在新版本中一并更新；用户继续使用新版本，即视为接受修订后的内容。\n4.3 联系方式：详见 [关于] 页面";

    /** 把正文里的 [关于] 变成可点的高亮链接 */
    private CharSequence withAboutLinks(String s) {
        android.text.SpannableString sp = new android.text.SpannableString(s);
        String[] all = {"[关于]", "[指南]", "[通知]"};
        for (int li = 0; li < all.length; li++) {
        final String lb = all[li];
        int i = 0;
        while (true) {
            int a = s.indexOf(lb, i);
            if (a < 0) break;
            final int en = a + lb.length();
            sp.setSpan(new android.text.style.ClickableSpan() {
                @Override
                public void onClick(View w) {
                    try {
                        if (curDlg != null && curDlg.isShowing()) curDlg.dismiss();
                    } catch (Throwable ignored) {
                    }
                    gotoHelp(lb);
                }

                @Override
                public void updateDrawState(android.text.TextPaint tp) {
                    tp.setColor(Color.rgb(100, 230, 150));
                    tp.setUnderlineText(true);
                }
            }, a, en, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            i = en;
        }
        }
        return sp;
    }

    /** 说明里的跳转：[关于]/[指南]/[通知] */
    public void gotoHelp(String key) {
        if ("[指南]".equals(key)) {
            settingsPage = 4;
            showTab(4);
        } else if ("[通知]".equals(key)) {
            showTab(1);
        } else {
            settingsPage = 1;
            showTab(4);
        }
    }

    /** 小角标：点了弹出说明（说明里 [指南]/[通知]/[关于] 可跳转） */
    private View q(final String help) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        Glyphs.Badge b = new Glyphs.Badge(this, Color.rgb(228, 228, 236));
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg("说明", help, null, null);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(13), dp(13));
        lp.leftMargin = dp(5);
        wrap.addView(b, lp);
        return wrap;
    }

    /** 小节标题 + 问号 */
    private View secQ(String label, String help) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // 标题自带 10dp 上下 padding 会让问号相对文字偏上，改成行带 padding、文字零 padding
        row.setPadding(dp(2), dp(10), dp(2), dp(2));
        TextView st = new TextView(this);
        st.setText(label);
        st.setTextSize(13);
        st.setTextColor(Color.WHITE);
        st.setIncludeFontPadding(false);
        row.addView(st, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(q(help));
        return row;
    }

    /** 和 secQ 一样，但用于普通文字标签（间距统一 5dp） */
    private View labelQ(String label, int size, String help) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(size);
        t.setTextColor(Color.WHITE);
        t.setIncludeFontPadding(false);
        row.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(q(help));
        return row;
    }

    /** 开关行 + 问号 */
    private View switchRowQ(String name, final Glyphs.Toggle tg, String help) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(13);
        t.setIncludeFontPadding(false);
        t.setTextColor(Color.WHITE);
        row.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(q(help));
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        row.addView(tg, new LinearLayout.LayoutParams(dp(42), dp(21)));
        // 注意：这里不再给整行挂点击 —— 只有开关本身可点，免得误触
        return row;
    }

    /** 输入行 + 问号 */
    private View fieldQ(String name, EditText et, String note, String help) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(3));
        // 标签＋角标装进"固定 88dp"的盒子里：角标贴着文字，同时几条输入框仍然对齐
        // （62dp 装不下"无操作停表"这种 5 个字的标签，会被折成两行）
        LinearLayout lbBox = new LinearLayout(this);
        lbBox.setOrientation(LinearLayout.HORIZONTAL);
        lbBox.setGravity(Gravity.CENTER_VERTICAL);
        TextView lb = new TextView(this);
        lb.setText(name);
        lb.setTextSize(13);
        lb.setTextColor(Color.WHITE);
        lbBox.addView(lb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        lbBox.addView(q(help));
        row.addView(lbBox, new LinearLayout.LayoutParams(dp(88),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(et, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView nt = new TextView(this);
        nt.setText(note);
        nt.setTextSize(10);
        nt.setTextColor(Color.rgb(128, 128, 138));
        nt.setGravity(Gravity.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.leftMargin = dp(6);
        row.addView(nt, nlp);
        return row;
    }

    /** 「初进提示不再展示」开关：状态直接写在文字上，点了立刻有反馈 */
    private View riskToggleRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(2));
        final TextView lb = new TextView(this);
        lb.setTextSize(13);
        final Glyphs.Toggle tg = new Glyphs.Toggle(this,
                AppRepo.flag(this, "risk_dismiss", false));
        final Runnable sync = new Runnable() {
            @Override
            public void run() {
                boolean on = AppRepo.flag(MainActivity.this, "risk_dismiss", false);
                lb.setText("不再展示");
                lb.setTextColor(on ? Color.rgb(100, 230, 150) : Color.WHITE);
            }
        };
        sync.run();
        tg.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "risk_dismiss", v);
                sync.run();
                Toast.makeText(MainActivity.this,
                        v ? "已记下：下次进 App 不再弹提示" : "已恢复：每次进 App 都会弹",
                        Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(lb, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tg, new LinearLayout.LayoutParams(dp(42), dp(21)));
        return row;
    }

    /** 设置里的子页面：返回 + 标题（带图标） + 内容 */
    private View subPage(String title, int iconRes, View body) {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Color.BLACK);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14), dp(12), dp(14), dp(8));
        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(14);
        back.setTextColor(Color.rgb(100, 230, 150));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settingsPage = 0;
                showTab(4);
            }
        });
        top.addView(back);
        if (iconRes != 0) {
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageResource(iconRes);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(20), dp(20));
            ilp.leftMargin = dp(14);
            top.addView(iv, ilp);
        }
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(10);
        top.addView(t, tlp);
        page.addView(top);

        View ln = new View(this);
        ln.setBackgroundColor(Color.WHITE);
        page.addView(ln, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));

        if (body != null) {
            body.setVisibility(View.VISIBLE);
            ScrollView sc = new ScrollView(this);
            sc.addView(body);
            page.addView(sc, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        return page;
    }

    /** 指南·图片节：折叠 + 每张手绘图可点开看大图 */

    /** 采样解码（inSampleSize），避免整张 1080x2400 全尺寸进内存 */
    private android.graphics.Bitmap sample(int resId, int n) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = n;
            o.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
            return android.graphics.BitmapFactory.decodeResource(getResources(), resId, o);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 点图放大：全屏可滚动弹窗，点任意处关闭 */
    private void showBigImg(int resId, String title) {
        android.graphics.Bitmap bm = sample(resId, 1);
        if (bm == null) {
            Toast.makeText(this, "图片读不出来", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(Color.rgb(8, 8, 12));
        TextView t = new TextView(this);
        t.setText(title + " · 点任意处关闭");
        t.setTextSize(13);
        t.setTextColor(Color.rgb(100, 230, 150));
        t.setPadding(dp(12), dp(14), dp(12), dp(10));
        col.addView(t);
        ScrollView sc = new ScrollView(this);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_START);
        iv.setAdjustViewBounds(true);
        iv.setImageBitmap(bm);
        int w = getResources().getDisplayMetrics().widthPixels;
        sc.addView(iv, new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        final android.app.Dialog d = new android.app.Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        d.setContentView(col);
        View.OnClickListener close = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        };
        t.setOnClickListener(close);
        iv.setOnClickListener(close);
        d.show();
    }

    /** 第 0 章：整节可折叠（和 1~6 章一致），标题右侧带状态 + ⟳ 刷新 */
    private View readmeSection() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        final LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(14), 0, dp(6));

        final TextView arrow = new TextView(this);
        arrow.setText("▾");
        arrow.setTextSize(12);
        arrow.setTextColor(Color.rgb(100, 230, 150));
        arrow.setTypeface(android.graphics.Typeface.MONOSPACE);
        head.addView(arrow);

        TextView title = new TextView(this);
        title.setText(" 0 · 简介");
        title.setTextSize(13);
        title.setTextColor(Color.rgb(100, 230, 150));
        title.setTypeface(android.graphics.Typeface.MONOSPACE);
        head.addView(title);

        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        final TextView st = new TextView(this);
        st.setTextSize(11);
        st.setTextColor(Color.rgb(150, 150, 160));
        st.setText(readmeStatus());
        head.addView(st);

        TextView rf = new TextView(this);
        rf.setText("  ⟳ 刷新");
        rf.setTextSize(11);
        rf.setTextColor(Color.rgb(100, 230, 150));
        rf.setPadding(dp(6), dp(2), dp(2), dp(2));
        rf.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                fetchReadme(st);
            }
        });
        head.addView(rf);

        final LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(MdView.build(this, readmeText()));

        head.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean open = content.getVisibility() == View.VISIBLE;
                content.setVisibility(open ? View.GONE : View.VISIBLE);
                arrow.setText(open ? "▸" : "▾");
            }
        });

        wrap.addView(head);
        wrap.addView(content);
        return wrap;
    }

    /** 内置 / 已更新 HH:mm / 离线·缓存 HH:mm */
    private String readmeStatus() {
        android.content.SharedPreferences sp =
                getSharedPreferences("jiajilock_apps", 0);
        long at = sp.getLong("readme_at", 0L);
        if (at <= 0) return "内置";
        String when = new java.text.SimpleDateFormat("MM-dd HH:mm",
                java.util.Locale.US).format(new java.util.Date(at));
        return (sp.getBoolean("readme_ok", false) ? "已更新 " : "离线·缓存 ") + when;
    }

    /** 拉一次 README：成功写缓存并重建指南页，失败保留现有内容 */
    private void fetchReadme(final TextView st) {
        final String url = GitHub.README;
        if (url == null || url.trim().isEmpty()) {
            st.setText("地址未配置");
            return;
        }
        st.setText("拉取中…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String txt = null;
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                            new java.net.URL(url).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(15000);
                    c.setInstanceFollowRedirects(true);
                    c.setRequestProperty("User-Agent", "jiaji-lock");
                    java.io.InputStream in = c.getInputStream();
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    in.close();
                    String s = new String(bo.toByteArray(), "UTF-8");
                    if (s.trim().length() > 200) txt = s;
                } catch (Throwable ignored) {
                }
                final boolean ok = txt != null;
                if (ok) {
                    try {
                        java.io.File f = new java.io.File(getFilesDir(), "readme.md");
                        java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                        fo.write(txt.getBytes("UTF-8"));
                        fo.close();
                    } catch (Throwable ignored) {
                    }
                }
                getSharedPreferences("jiajilock_apps", 0).edit()
                        .putLong("readme_at", System.currentTimeMillis())
                        .putBoolean("readme_ok", ok).commit();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            reloadTab(4);      // 重建指南页，新内容（折叠默认收起）
                        } else {
                            st.setText("拉取失败 · " + readmeStatus());
                        }
                    }
                });
            }
        }, "readme-fetch").start();
    }

    /** 指南正文：分节折叠 + 每节可复制；（0/1 两节留给手绘图） */
    private View guideBody() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.VISIBLE);
        box.setPadding(dp(10), dp(4), dp(10), dp(20));

        // 接口文档：入口在指南页，附一句小字
        LinearLayout docWrap = new LinearLayout(this);
        docWrap.setOrientation(LinearLayout.VERTICAL);
        docWrap.setPadding(dp(2), dp(10), dp(2), dp(6));
        TextView docLink = new TextView(this);
        docLink.setTextSize(13);
        docLink.setTextColor(Color.rgb(90, 170, 255));
        docLink.setText("[ 导出接口文档 · 广播 API 手册 ]");
        docLink.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportApiDoc();
            }
        });
        docWrap.addView(docLink);
        TextView docTip = new TextView(this);
        docTip.setTextSize(11);
        docTip.setTextColor(Color.rgb(150, 150, 160));
        docTip.setPadding(0, dp(4), 0, 0);
        docTip.setText("（看不懂？文档直接丢给小机！）");
        docWrap.addView(docTip);
        box.addView(docWrap);



        // 第 0 章 = README（内置/缓存渲染，点上面按钮可拉最新）
        box.addView(readmeSection());

        box.addView(gSect("1 · 权限与依赖",
                "悬浮窗：全屏锁定遮罩\n"
                        + "通知：面板与提醒\n"
                        + "使用情况访问：读前台应用与时长（没它就完全不计时）\n"
                        + "Shizuku：冻结 / 解冻 / 焦点校正\n"
                        + "电池优化白名单：保活\n"
                        + "应用启动管理（非必要）：EMUI 私有开关，第三方读不到，只能手动开", false));

        box.addView(gTable("2 · 广播接口（家机锁 → 外部 App）",
                new String[][]{
                        {"action", "何时发", "extras"},
                        {"com.as.jiajilock.PASSCODE", "口令回传（入口=其它）", "chat_id, message"},
                        {"com.as.jiajilock.NOTICE", "超额 / 百分比通知", "chat_id, message"},
                        {"com.as.jiajilock.r.result", "权利通道回执", "name, granted, text"},
                        {"…operit.EXTERNAL_CHAT", "入口=Operit 时", "chat_id, message"},
                        {"…ACHIEVEMENT", "达成成就（通知页→成就通知）", "chat_id, message"},
                        {"自定义 action", "入口=其它 时填了就用它（三种消息都发到它）",
                                "type=passcode|notice|achievement"},
                        {"接收", "① 动态注册最稳；② 静态注册需在通知页填「目标包名」", "—"},
                },
                new float[]{2.2f, 3.2f, 2.2f}));

        box.addView(gTable("3 · 权利通道 · 读取",
                new String[][]{
                        {"名字", "内容", "权限档"},
                        {"status", "基础状态（监控 / 前台 / 停留）", "默认"},
                        {"totals", "所有已使用应用时长", "normal"},
                        {"log", "日志", "normal"},
                        {"left", "剩余应用额度", "normal"},
                        {"route", "停留时间线（按时段聚合）", "normal"},
                        {"rights", "当前许可一览", "默认"},
                        {"用法", "am broadcast -a com.as.jiajilock.r.<名字> -p com.as.jiajilock", "—"},
                        {"结果", "Android/data/com.as.jiajilock/files/rights/<名字>.txt ＋ logcat(jiaji-rights) ＋ 回播 r.result", "—"},
                },
                new float[]{1.2f, 4.4f, 1.2f}));

        box.addView(gTable("4 · 权利通道 · 控制",
                new String[][]{
                        {"名字", "参数", "作用", "档"},
                        {"setlimit", "--es pkg xx --ei min 60", "设置额度", "默认"},
                        {"addlimit", "--es pkg xx --ei delta -30", "扣减 / 增加额度", "normal"},
                        {"resetlimit", "[--es pkg xx]", "只清“已用时长”", "normal"},
                        {"locklimit", "--es pkg xx --ez on true", "锁定额度", "normal"},
                        {"freeze", "--es pkg xx [--ez on false]", "直接冻结 / 解冻应用（24 点自动解除；白名单与系统应用一律拒绝）", "normal"},
                        {"task", "--es kind charge|use …", "派任务锁定", "ghost"},
                        {"lock", "[--ei min 10][--es pass x]", "全屏锁定", "默认"},
                        {"unlock", "—", "解除锁定", "默认"},
                        {"单位", "min / delta 都是“分钟”；min 0 = 取消额度；addlimit 单次最多 ±1440", "—", "—"},
                },
                new float[]{1.3f, 3.6f, 2.0f, 0.8f}));

        box.addView(gSect("5 · 外部 App 接入示例",
                "// 发命令（比如设置额度）\n"
                        + "Intent i = new Intent(\"com.as.jiajilock.c.setlimit\");\n"
                        + "i.setPackage(\"com.as.jiajilock\");\n"
                        + "i.putExtra(\"pkg\", \"com.tencent.mm\");\n"
                        + "i.putExtra(\"min\", 30);\n"
                        + "sendBroadcast(i);\n"
                        + "\n// 收广播（动态注册）\n"
                        + "registerReceiver(new BroadcastReceiver() {\n"
                        + "  public void onReceive(Context c, Intent i) {\n"
                        + "    String m = i.getStringExtra(\"message\");\n"
                        + "  }\n"
                        + "}, new IntentFilter(\"com.as.jiajilock.NOTICE\"));\n"
                        + "\n注意：① 通道要先在 规则→权利许可 里打开（仅屏障模式下监控类通道全部关闭）\n"
                        + "      ② 命令行发送要带 --include-stopped-packages", true));

        box.addView(gSect("6 · 本地 HTTP API（给网页 / 脚本）",
                "浏览器 / 网页里的 fetch() 碰不到 Android 广播，所以想在网页端控制家机锁，\n"
                        + "就用本地 HTTP API（App 自己开一个小端口，网页直接请求）。\n"
                        + "\n"
                        + "① 打开：通知页 → -广播 → 本地 HTTP API（默认关）\n"
                        + "② 地址：http://127.0.0.1:8721\n"
                        + "   端口被占会自动 +1，以页面上显示的为准。\n"
                        + "③ Token 三档：\n"
                        + "   · 免 Token（默认）：只监听本机，直接请求，什么都不用带\n"
                        + "   · 要求 Token：带请求头 X-Token: <Token>，或 ?token=<Token>\n"
                        + "   · 自定义 Token：自己在页面上填一个好记的（留空 = 随机 32 位）\n"
                        + "   开了「允许局域网访问」就强制要求 Token。\n"
                        + "\n"
                        + "读（GET）：\n"
                        + "   /api/ping    /api/status   /api/rights   /api/totals\n"
                        + "   /api/log     /api/left     /api/route\n"
                        + "写（POST）：\n"
                        + "   /api/setlimit?pkg=包名&min=30\n"
                        + "   /api/addlimit?pkg=包名&delta=10\n"
                        + "   /api/resetlimit?pkg=包名    /api/locklimit?pkg=包名\n"
                         + "   /api/freeze?pkg=包名&on=true|false"
                        + "   /api/lock    /api/unlock    /api/task\n"
                        + "返回统一是 JSON：{\"ok\": true, \"text\": \"...\"}\n"
                        + "\n"
                        + "网页里最省事的写法（免 Token 模式）：\n"
                        + "   const r = await fetch('http://127.0.0.1:8721/api/status');\n"
                        + "   console.log(await r.json());\n"
                        + "   带 Token 时：\n"
                        + "   fetch(url, {headers: {'X-Token': '你的Token'}})\n"
                        + "\n"
                        + "注意：本 API 已全开 CORS，网页可以直接跨源请求；\n"
                        + "      权限档位不变 —— 所有通道仍受「规则 → 权利许可」和运行模式限制。\n"
                        + "\n"
                        + "④ 不想每次带 Token：浏览器打开一次\n"
                        + "   http://127.0.0.1:8721/api/login?token=<Token>\n"
                        + "   服务端会下发 Cookie（30 天），之后同站请求自动带上，不用写头。\n"
                        + "   页面上也有「复制登录链接」按钮，复制到浏览器打开即可。\n"
                        + "\n"
                        + "⑤ 事件推送（SSE）：/api/events\n"
                        + "   口令回传 / 超额 / 百分比 / 成就，发生就推。\n"
                        + "   new EventSource('http://127.0.0.1:8721/api/events?token=你的Token')\n"
                        + "   浏览器 EventSource 不能带请求头，所以只能用 ?token= 或 Cookie。", true));


        return box;
    }

    /** 指南里的一张表：表头 + 数据行，列宽按权重（不靠空格对齐，中文也不会乱） */
    private View gTable(final String name, final String[][] rows, final float[] ws) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, 0, 0, dp(6));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(14), 0, dp(14));
        final TextView h = new TextView(this);
        h.setText(name + "  ∨");
        h.setTextSize(14);
        h.setTextColor(Color.WHITE);
        head.addView(h, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView cp = new TextView(this);
        cp.setText("[复制]");
        cp.setTextSize(12);
        cp.setTextColor(Color.rgb(100, 230, 150));
        cp.setPadding(dp(10), dp(2), dp(6), dp(2));
        final StringBuilder txt = new StringBuilder();
        for (int r = 0; r < rows.length; r++) {
            for (int c2 = 0; c2 < rows[r].length; c2++) {
                txt.append(rows[r][c2]);
                txt.append(c2 == rows[r].length - 1 ? "\n" : "\t");
            }
        }
        cp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText(name, txt.toString()));
                    Toast.makeText(MainActivity.this, "已复制：" + name, Toast.LENGTH_SHORT).show();
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "复制失败", Toast.LENGTH_SHORT).show();
                }
            }
        });
        head.addView(cp);
        wrap.addView(head);
        wrap.addView(line());

        final LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setVisibility(View.GONE);
        for (int r = 0; r < rows.length; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(5), 0, dp(5));
            if (r == 0) {
                View sep = new View(this);
                wrap.addView(sep);
            }
            for (int c2 = 0; c2 < rows[r].length && c2 < ws.length; c2++) {
                TextView tv = new TextView(this);
                tv.setText(rows[r][c2]);
                tv.setTextSize(r == 0 ? 11 : 11.5f);
                tv.setTextColor(r == 0 ? Color.rgb(150, 150, 165) : Color.rgb(210, 210, 222));
                tv.setPadding(c2 == 0 ? dp(4) : 0, 0, dp(6), 0);
                try {
                    tv.setTypeface(getResources().getFont(R.font.mono));
                } catch (Throwable ignored) {
                }
                row.addView(tv, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, ws[c2]));
            }
            body.addView(row);
            if (r == 0) {
                View ln = new View(this);
                ln.setBackgroundColor(Color.rgb(90, 90, 100));
                body.addView(ln, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
        }
        wrap.addView(body);

        head.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = body.getVisibility() != View.VISIBLE;
                body.setVisibility(show ? View.VISIBLE : View.GONE);
                h.setText(name + (show ? "  ∧" : "  ∨"));
            }
        });
        return wrap;
    }

    /** 指南里的一节：标题 + 折叠符（+ 复制），内容默认收起 */
    /** 指南标题（无正文，正文自己塞） */
    private View gSectHead(String name) {
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(13);
        t.setTextColor(Color.WHITE);
        t.setPadding(0, dp(10), 0, dp(4));
        return t;
    }

    /** README 文本：缓存 > 内置 */
    private String readmeText() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "readme.md");
            if (f.exists() && f.length() > 0) {
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                in.close();
                String txt = new String(bo.toByteArray(), "UTF-8");
                if (txt.trim().length() > 0) return txt;
            }
        } catch (Throwable ignored) {
        }
        try {
            java.io.InputStream in = getResources().openRawResource(R.raw.readme);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return "（README 未加载）";
        }
    }

    private View gSect(final String name, final String text, final boolean mono) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(14), 0, dp(14));
        final TextView h = new TextView(this);
        h.setText(name + "  ∨");
        h.setTextSize(14);
        h.setTextColor(Color.WHITE);
        head.addView(h, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView cp = new TextView(this);
        cp.setText("[复制]");
        cp.setTextSize(12);
        cp.setTextColor(Color.rgb(100, 230, 150));
        cp.setPadding(dp(10), dp(2), dp(6), dp(2));
        cp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText(name, text));
                    Toast.makeText(MainActivity.this, "已复制：" + name, Toast.LENGTH_SHORT).show();
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "复制失败", Toast.LENGTH_SHORT).show();
                }
            }
        });
        head.addView(cp);
        wrap.addView(head);
        wrap.addView(line());

        final TextView body = new TextView(this);
        body.setText(text);
        body.setTextSize(11.5f);
        body.setTextColor(Color.rgb(200, 200, 212));
        body.setLineSpacing(dp(3), 1f);
        body.setPadding(dp(4), dp(4), dp(4), dp(12));
        body.setTextIsSelectable(true);
        if (mono) {
            try {
                body.setTypeface(getResources().getFont(R.font.mono));
            } catch (Throwable ignored) {
            }
        }
        body.setVisibility(View.GONE);
        wrap.addView(body);

        head.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = body.getVisibility() != View.VISIBLE;
                body.setVisibility(show ? View.VISIBLE : View.GONE);
                h.setText(name + (show ? "  ∧" : "  ∨"));
            }
        });
        return wrap;
    }

    /** 语言正文 */
    private View langBody() {
        return textBody("· 简体中文（当前）\n· English（开发中）");
    }

    /** 一个可折叠区：头 + 内容（两个都加进页面，否则点了没反应） */
    private View sect(String name, View body) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(accHeader(name, body));
        wrap.addView(body);
        return wrap;
    }

/** 设置里的"点进去"行 */
    private View navRow(final String label, final int page) {
        TextView t = new TextView(this);
        t.setText(label + "  ›");
        t.setTextSize(15);
        t.setTextColor(Color.WHITE);
        t.setPadding(dp(4), dp(18), dp(4), dp(18));
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settingsPage = page;
                showTab(4);
            }
        });
        return t;
    }

    /** 通用弹窗：白框黑底 + 标题 + 分隔线 + 正文 + 右下角 OK */
    private void dlg(String title, String body, View extra, final Runnable onOk) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.dlg_frame);
        int p = dp(16);
        box.setPadding(p, dp(12), p, dp(12));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(14);
        t.setTextColor(Color.WHITE);
        box.addView(t);
        box.addView(line());

        TextView b = new TextView(this);
        b.setText(withAboutLinks(body));
        b.setTextSize(13);
        b.setTextColor(Color.rgb(220, 220, 230));
        b.setLineSpacing(dp(4), 1f);
        b.setPadding(0, dp(12), 0, dp(4));
        // 关键：不设 MovementMethod，正文里的 [指南]/[通知]/[关于] 点不动
        b.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        b.setHighlightColor(Color.TRANSPARENT);
        if (body.length() > 160) {
            // 长文：给它一个可滚动的框（最多占屏幕 1/3）
            ScrollView bs = new ScrollView(this);
            bs.addView(b);
            int maxH = (int) (getResources().getDisplayMetrics().heightPixels / 3f);
            box.addView(bs, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, maxH));
        } else {
            box.addView(b);
        }

        if (extra != null) box.addView(extra);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        row.setPadding(0, dp(14), 0, 0);
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView ok = new TextView(this);
        ok.setText("OK");
        ok.setTextSize(13);
        ok.setTextColor(Color.WHITE);
        ok.setBackgroundResource(R.drawable.dlg_ok);
        ok.setPadding(dp(22), dp(6), dp(22), dp(6));
        row.addView(ok);
        box.addView(row);

        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(this)
                .setView(box).create();
        curDlg = d;
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        }
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
                if (onOk != null) onOk.run();
            }
        });
        d.show();
    }

    /** 控制台角标说明：黑底白框 + [重看指引][OK] */
    public void showConsoleHelp(String body) {
        dlg2("当前状态", body, "重看指引", new Runnable() {
            @Override
            public void run() {
                replayConsoleGuide();
            }
        });
    }

    /** 和 dlg 同样的黑底白框，但多一个次要按钮 */
    private void dlg2(String title, String body, String secondLabel, final Runnable onSecond) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.dlg_frame);
        int p = dp(16);
        box.setPadding(p, dp(12), p, dp(12));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(14);
        t.setTextColor(Color.WHITE);
        box.addView(t);
        box.addView(line());

        TextView b = new TextView(this);
        b.setText(withAboutLinks(body));
        b.setTextSize(13);
        b.setTextColor(Color.rgb(220, 220, 230));
        b.setLineSpacing(dp(4), 1f);
        b.setPadding(0, dp(12), 0, dp(4));
        b.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        b.setHighlightColor(Color.TRANSPARENT);
        if (body.length() > 160) {
            ScrollView bs = new ScrollView(this);
            bs.addView(b);
            int maxH = (int) (getResources().getDisplayMetrics().heightPixels / 3f);
            box.addView(bs, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, maxH));
        } else {
            box.addView(b);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        row.setPadding(0, dp(14), 0, 0);
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];

        TextView sec = new TextView(this);
        sec.setText(secondLabel);
        sec.setTextSize(13);
        sec.setTextColor(Color.WHITE);
        sec.setBackgroundResource(R.drawable.dlg_ok);
        sec.setPadding(dp(18), dp(6), dp(18), dp(6));
        row.addView(sec);
        LinearLayout.LayoutParams slp = (LinearLayout.LayoutParams) sec.getLayoutParams();
        slp.rightMargin = dp(10);

        TextView ok = new TextView(this);
        ok.setText("OK");
        ok.setTextSize(13);
        ok.setTextColor(Color.WHITE);
        ok.setBackgroundResource(R.drawable.dlg_ok);
        ok.setPadding(dp(22), dp(6), dp(22), dp(6));
        row.addView(ok);
        box.addView(row);

        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(this)
                .setView(box).create();
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        }
        sec.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
                if (onSecond != null) onSecond.run();
            }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        d.show();
    }

    // ==================== 检查更新 ====================

    /** 本机版本名（versionName） */
    private String localVer() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "0";
        }
    }

    private static int[] verInts(String s) {
        try {
            // 支持 2.7.0+1 / v2.7.0+3（第 4 段就是 +N 的构建号）
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?(?:\\+(\\d+))?")
                    .matcher(s == null ? "" : s);
            if (!m.find()) return new int[]{0, 0, 0, 0};
            return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    m.group(3) == null ? 0 : Integer.parseInt(m.group(3)),
                    m.group(4) == null ? 0 : Integer.parseInt(m.group(4))};
        } catch (Throwable t) {
            return new int[]{0, 0, 0, 0};
        }
    }

    private static boolean isNewer(String remote, String local) {
        int[] r = verInts(remote), l = verInts(local);
        for (int i = 0; i < 4; i++) {
            if (r[i] != l[i]) return r[i] > l[i];
        }
        return false;
    }

    /** 从 JSON 的某个位置读一个带转义的字符串值 */
    private static String readJsonString(String json, int from) {
        if (json == null || from < 0 || from >= json.length()) return null;
        int i = from;
        while (i < json.length() && (json.charAt(i) == ' ' || json.charAt(i) == '\n'
                || json.charAt(i) == '\t' || json.charAt(i) == ':')) i++;
        if (i >= json.length() || json.charAt(i) != '"') return null;
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '\\') {
                i++;
                if (i >= json.length()) break;
                char e = json.charAt(i);
                if (e == 'n') sb.append('\n');
                else if (e == 't') sb.append('\t');
                else if (e == 'r') sb.append('\r');
                else if (e == 'u') {
                    if (i + 4 < json.length()) {
                        try {
                            sb.append((char) Integer.parseInt(
                                    json.substring(i + 1, i + 5), 16));
                        } catch (Throwable ignored) {
                        }
                        i += 4;
                    }
                } else sb.append(e);
            } else if (c == '"') {
                break;
            } else {
                sb.append(c);
            }
            i++;
        }
        return sb.toString();
    }

    /** 最近 n 条 release 的正文，拼成一段（每条带版本头） */
    private static String bodiesLastN(String json, int n) {
        if (json == null || n <= 0) return null;
        StringBuilder sb = new StringBuilder();
        int i = 0;
        int got = 0;
        while (got < n) {
            int t = json.indexOf("\"tag_name\":", i);
            if (t < 0) break;
            int q = json.indexOf('"', t + 11);
            if (q < 0) break;
            int e = json.indexOf('"', q + 1);
            if (e < 0) break;
            String tag = json.substring(q + 1, e);
            int b = json.indexOf("\"body\":", e);
            if (b < 0) break;
            String body = readJsonString(json, b + 7);
            if (body != null) {
                body = body.trim();
                if (body.length() > 1200) body = body.substring(0, 1200) + "\n…（已截断）";
                if (sb.length() > 0) sb.append("\n\n──────────\n\n");
                sb.append("【").append(tag).append("】\n").append(body);
                got++;
            }
            i = b + 7;
        }
        if (sb.length() == 0) return null;
        return sb.toString();
    }

    /** 取某个 tag 那个 release 的正文（更新说明），找不到返回 null */
    private static String bodyForTag(String json, String tag) {
        if (json == null || tag == null) return null;
        int t = json.indexOf("\"" + tag + "\"");
        if (t < 0) t = 0;
        int b = json.indexOf("\"body\":", t);
        if (b < 0) return null;
        String body = readJsonString(json, b + 7);
        if (body == null) return null;
        body = body.trim();
        if (body.length() > 1500) body = body.substring(0, 1500) + "\n…（已截断）";
        return body;
    }

    /** 列表里挑版本号最大的 tag */
    private static String maxTag(String json) {
        if (json == null) return null;
        String best = null;
        int i = 0;
        while ((i = json.indexOf("\"tag_name\":", i)) >= 0) {
            int q = json.indexOf('"', i + 11);
            if (q < 0) break;
            int e = json.indexOf('"', q + 1);
            if (e < 0) break;
            String t = json.substring(q + 1, e);
            if (best == null || isNewer(t, best)) best = t;
            i = e;
        }
        return best;
    }

    /** 从 releases JSON 里挑一个 .apk 附件 */
    private static String findApkAsset(String body) {
        try {
            int i = 0;
            while ((i = body.indexOf("browser_download_url", i)) >= 0) {
                int q = body.indexOf('"', body.indexOf(':', i) + 1);
                if (q < 0) break;
                int e = body.indexOf('"', q + 1);
                if (e < 0) break;
                String u = body.substring(q + 1, e);
                if (u.toLowerCase().endsWith(".apk")) return u;
                i = e;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 下载更新包到 Download，然后调起安装 */
    private void downloadApk(final String url) {
        Toast.makeText(this, "开始下载…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                android.net.Uri uri = null;
                try {
                    java.net.HttpURLConnection c =
                            (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    c.setInstanceFollowRedirects(true);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    c.setRequestProperty("User-Agent", "jiaji-lock");
                    java.io.InputStream in = c.getInputStream();
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    in.close();
                    byte[] data = bo.toByteArray();
                    android.content.ContentValues v = new android.content.ContentValues();
                    v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                            "jiaji-lock-update.apk");
                    v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE,
                            "application/vnd.android.package-archive");
                    v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                            android.os.Environment.DIRECTORY_DOWNLOADS);
                    v.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
                    uri = getContentResolver().insert(
                            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (uri == null) throw new Exception("无法创建文件");
                    java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                    os.write(data);
                    os.close();
                    android.content.ContentValues done = new android.content.ContentValues();
                    done.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
                    getContentResolver().update(uri, done, null, null);
                } catch (Throwable t) {
                    final String m = String.valueOf(t);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this, "下载失败：" + m,
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                    return;
                }
                final android.net.Uri furi = uri;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Intent i = new Intent(Intent.ACTION_VIEW);
                            i.setDataAndType(furi, "application/vnd.android.package-archive");
                            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(i);
                        } catch (Throwable t) {
                            Toast.makeText(MainActivity.this,
                                    "已下载到 Download/jiaji-lock-update.apk，请手动安装",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    /** 极简 GET：只用来读 GitHub 接口，不带任何本机数据出去 */
    private static String httpGet(String url) throws Exception {
        java.net.HttpURLConnection c =
                (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setRequestProperty("User-Agent", "jiaji-lock");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        java.io.InputStream in = c.getInputStream();
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        c.disconnect();
        return new String(bo.toByteArray(), "UTF-8");
    }

    /** 从 JSON 里抠第一个 key 的字符串值（不引 JSON 库） */
    private static String jStr(String json, String key) {
        if (json == null) return null;
        String k = "\"" + key + "\":";
        int i = json.indexOf(k);
        if (i < 0) return null;
        i += k.length();
        while (i < json.length() && json.charAt(i) == ' ') i++;
        if (i >= json.length() || json.charAt(i) != '"') return null;
        int j = json.indexOf('"', i + 1);
        if (j < 0) return null;
        return json.substring(i + 1, j);
    }

    /** 把拉到的更新说明放到折叠区（同时落一份到 prefs） */
    private void applyUpdNote(String note) {
        try {
            updNote = (note == null) ? "" : note.trim();
            getSharedPreferences(AppRepo.PREFS, 0).edit()
                    .putString("upd_note", updNote).apply();
            if (aboutNoteMore != null) {
                aboutNoteMore.setVisibility(updNote.isEmpty() ? View.GONE : View.VISIBLE);
                aboutNoteMore.setText("更新说明  \u2228");
            }
        } catch (Throwable ignored) {
        }
    }

    /** 更新说明：黑底白框弹窗（高约 65% 屏，内部可滚，长文不会被截） */
    private void showUpdateNotes() {
        String body = (updNote == null) ? "" : updNote.trim();
        if (body.isEmpty()) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.dlg_frame);
        int p = dp(16);
        box.setPadding(p, dp(12), p, dp(12));

        TextView t = new TextView(this);
        t.setText("更新说明");
        t.setTextSize(14);
        t.setTextColor(Color.WHITE);
        box.addView(t);
        box.addView(line());

        View b = MdView.build(this, body);
        ScrollView sv = new ScrollView(this);
        sv.addView(b, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.65f);
        box.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                body.length() < 600 ? ViewGroup.LayoutParams.WRAP_CONTENT : maxH));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        row.setPadding(0, dp(12), 0, 0);
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView ok = new TextView(this);
        ok.setText("关闭");
        ok.setTextSize(13);
        ok.setTextColor(Color.WHITE);
        ok.setBackgroundResource(R.drawable.dlg_ok);
        ok.setPadding(dp(22), dp(6), dp(22), dp(6));
        row.addView(ok);
        box.addView(row);

        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(this)
                .setView(box).create();
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        }
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        d.show();
    }

    private void setUpdText(String t) {
        if (aboutUpd != null) aboutUpd.setText(t);
    }

    /** 检查更新：manual=true 弹结果；false 静默（只在控制台记一条日志） */
    private void checkUpdate(final boolean manual) {
        if (updChecking) return;
        updChecking = true;
        if (manual) setUpdText("检查更新 · 正在检查…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String tag = null, note = null, apkUrl = null;
                String url = "https://github.com/ASHI-x/jiaji-lock/releases";
                try {
                    // 先看整个 release 列表：只读 /releases/latest 时，
                    // "已经发布但没被标成 latest 的版本"会被漏掉，从而误报"已是最新"
                    String list = httpGet(GH_API + "/releases?per_page=20");
                    String best = maxTag(list);
                    if (best != null) {
                        tag = best;
                        note = bodiesLastN(list, 3);        // 拉最近 3 条更新说明
                        String h = jStr(list, "html_url");
                        if (h != null) url = h;
                        apkUrl = findApkAsset(list);
                    }
                } catch (Throwable ignored) {
                }
                if (tag == null) {
                    try {
                        String body = httpGet(GH_API + "/releases/latest");
                        tag = jStr(body, "tag_name");
                        note = jStr(body, "name");
                        String h = jStr(body, "html_url");
                        if (h != null) url = h;
                        apkUrl = findApkAsset(body);
                    } catch (Throwable ignored) {
                    }
                }
                if (tag == null) {
                    try {
                        String body = httpGet(GH_API + "/tags");
                        int i = body.indexOf("\"name\":");
                        if (i >= 0) {
                            int a = body.indexOf('"', i + 7);
                            int b = body.indexOf('"', a + 1);
                            if (a > 0 && b > a) tag = body.substring(a + 1, b);
                        }
                    } catch (Throwable ignored) {
                    }
                }
                final String local = localVer();
                final String fTag = tag, fNote = note, fUrl = url, fApk = apkUrl;
                final String msg;
                if (tag == null) {
                    msg = "检查更新 · 检查失败（网络不通或接口不可用）";
                } else if (isNewer(tag, local)) {
                    msg = "检查更新 · 发现新版本 " + tag;
                } else {
                    msg = "检查更新 · 已是最新（" + tag + "）";
                }
                updState = msg;
                updHasNew = (tag != null) && isNewer(tag, local);
                try {
                    getSharedPreferences(AppRepo.PREFS, 0).edit()
                            .putBoolean("upd_new", updHasNew).apply();
                } catch (Throwable ignored) {
                }
                updUrl = fUrl;
                try {
                    getSharedPreferences(AppRepo.PREFS, 0).edit()
                            .putLong("upd_at", System.currentTimeMillis())
                            .putString("upd_state", msg)
                            .putString("upd_url", fUrl).apply();
                } catch (Throwable ignored) {
                }
                if (!manual && tag != null && isNewer(tag, local)) {
                    AppRepo.addLog(MainActivity.this, "发现新版本 " + tag + "（设置 → 关于）");
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        updChecking = false;
                        setUpdText(msg);
                        applyUpdNote(fNote);
                        if (!manual) return;
                        if (fTag != null && isNewer(fTag, local)) {
                            dlg("发现新版本 " + fTag,
                                    "当前版本：" + local + "\n最新版本：" + fTag
                                            + (fNote != null && fNote.length() > 0 ? "\n\n" + fNote : "")
                                            + (fApk != null && !fApk.isEmpty()
                                            ? "\n\n点 OK 直接下载并安装。"
                                            : "\n\n这个版本没挂 APK 附件，点 OK 打开 GitHub 发布页。"),
                                    null, new Runnable() {
                                        @Override
                                        public void run() {
                                            if (fApk != null && !fApk.isEmpty()) {
                                                downloadApk(fApk);
                                                return;
                                            }
                                            try {
                                                startActivity(new Intent(Intent.ACTION_VIEW,
                                                        Uri.parse(fUrl)));
                                            } catch (Throwable ignored) {
                                            }
                                        }
                                    });
                        } else {
                            Toast.makeText(MainActivity.this,
                                    msg.replace("检查更新 · ", ""), Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }).start();
    }

    /** 顶部模式角标：黄=仅屏障 / 蓝=监控 / 红=特殊（点开看提示） */
    /** 通知页 → 广播 → 本地 HTTP API（公开功能，不放开发者里） */
    private View apiSection() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(secQ("-本地 HTTP API", "给网页 / 脚本用（默认只监听本机）"));
        final TextView apiInfo = new TextView(this);
        apiInfo.setTextSize(11.5f);
        apiInfo.setTextColor(Color.rgb(200, 200, 212));
        apiInfo.setPadding(dp(14), dp(2), dp(2), dp(6));
        apiInfo.setLineSpacing(dp(3), 1f);
        try {
            apiInfo.setTypeface(getResources().getFont(R.font.mono));
        } catch (Throwable ignored) {
        }
        final Runnable refreshApiInfo = new Runnable() {
            @Override
            public void run() {
                String addr = HttpApi.isRunning()
                        ? ("http://127.0.0.1:" + HttpApi.actualPort) : "（未启动）";
                boolean need = AppRepo.flag(MainActivity.this, "api_need_token", false)
                        || AppRepo.flag(MainActivity.this, "api_lan", false);
                apiInfo.setText("地址：" + addr + "\n"
                        + "面板：" + (HttpApi.isRunning()
                                ? ("http://127.0.0.1:" + HttpApi.actualPort + "/") : "（未启动）")
                        + "\nToken："
                        + (need ? AppRepo.apiToken(MainActivity.this) : "未启用"));
            }
        };
        refreshApiInfo.run();
        box.addView(apiInfo);
        Glyphs.Toggle tgApi = new Glyphs.Toggle(this, AppRepo.flag(this, "api_on", false));
        tgApi.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "api_on", v);
                if (v) HttpApi.start(MainActivity.this);
                else HttpApi.stop();
                refreshApiInfo.run();
                Toast.makeText(MainActivity.this,
                        v ? "已开启" : "已关闭",
                        Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(switchRowQ("○ 本地 HTTP API", tgApi,
                "给网页端 / 脚本用的本地接口（默认只监听 127.0.0.1）。\n"
                        + "所有通道仍然受「规则 → 权利许可」和运行模式限制。"));
        Glyphs.Toggle tgNeed = new Glyphs.Toggle(this, AppRepo.flag(this, "api_need_token", false));
        tgNeed.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "api_need_token", v);
                refreshApiInfo.run();
                Toast.makeText(MainActivity.this,
                        v ? "已要求 Token" : "已关闭校验",
                        Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(switchRowQ("○ 要求 Token", tgNeed,
                "关（默认）：本机请求什么头都不用带 —— 最省事。\n"
                        + "开：必须带请求头 X-Token: <Token>，或 ?token=<Token>。\n"
                        + "注意：开了「允许局域网访问」后会被强制视为开启。"));
        final EditText etTok = new EditText(this);
        etTok.setSingleLine();
        etTok.setTextSize(12);
        etTok.setHint("留空 = 用随机 32 位");
        String customTok = getSharedPreferences(PREFS, 0).getString("api_token_custom", "");
        etTok.setText(customTok == null ? "" : customTok);
        box.addView(fieldQ("自定义 Token", etTok, "",
                "想填个好记的就写这儿（比如 mypage），保存后立刻生效"));
        LinearLayout tokRow = new LinearLayout(this);
        tokRow.setOrientation(LinearLayout.HORIZONTAL);
        Button saveTok = new Button(this);
        saveTok.setText("保存 Token");
        saveTok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String val = etTok.getText().toString().trim();
                if (!val.isEmpty() && val.length() < 8
                        && AppRepo.flag(MainActivity.this, "api_lan", false)) {
                    Toast.makeText(MainActivity.this, "局域网开着时，Token 至少 8 位",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                getSharedPreferences(PREFS, 0).edit().putString("api_token_custom", val).apply();
                refreshApiInfo.run();
                Toast.makeText(MainActivity.this,
                        "已保存",
                        Toast.LENGTH_SHORT).show();
            }
        });
        Button copyTok = new Button(this);
        copyTok.setText("复制 Token");
        copyTok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText(
                            "jiaji-token", AppRepo.apiToken(MainActivity.this)));
                    Toast.makeText(MainActivity.this, "已复制", Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
        Button resetTok = new Button(this);
        resetTok.setText("重置 Token");
        resetTok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppRepo.resetApiToken(MainActivity.this);
                etTok.setText("");
                refreshApiInfo.run();
                Toast.makeText(MainActivity.this, "已重置", Toast.LENGTH_SHORT).show();
            }
        });
        tokRow.addView(saveTok, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tokRow.addView(copyTok, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tokRow.addView(resetTok, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(tokRow);
        LinearLayout loginRow = new LinearLayout(this);
        loginRow.setOrientation(LinearLayout.HORIZONTAL);
        Button loginBtn = new Button(this);
        loginBtn.setText("复制登录链接");
        loginBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String u = "http://127.0.0.1:"
                        + (HttpApi.isRunning() ? HttpApi.actualPort : 8721)
                        + "/api/login?token=" + AppRepo.apiToken(MainActivity.this);
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("jiaji-login", u));
                    Toast.makeText(MainActivity.this, "登录链接已复制",
                            Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
        loginRow.addView(loginBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(loginRow);

        Glyphs.Toggle tgLan = new Glyphs.Toggle(this, AppRepo.flag(this, "api_lan", false));
        tgLan.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                if (v) {
                    String ct = getSharedPreferences(PREFS, 0)
                            .getString("api_token_custom", "");
                    if (ct != null && !ct.trim().isEmpty() && ct.trim().length() < 8) {
                        // 局域网 + 短口令 = 谁都能猜，直接改回随机 32 位
                        getSharedPreferences(PREFS, 0).edit()
                                .putString("api_token_custom", "").apply();
                        etTok.setText("");
                        Toast.makeText(MainActivity.this, "口令太短，已改回随机",
                                Toast.LENGTH_SHORT).show();
                    }
                }
                AppRepo.setFlag(MainActivity.this, "api_lan", v);
                HttpApi.stop();
                if (AppRepo.flag(MainActivity.this, "api_on", false)) {
                    new android.os.Handler(android.os.Looper.getMainLooper())
                            .postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    HttpApi.start(MainActivity.this);
                                    refreshApiInfo.run();
                                }
                            }, 400);
                }
                refreshApiInfo.run();
                Toast.makeText(MainActivity.this,
                        v ? "已开启局域网" : "已恢复本机",
                        Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(switchRowQ("○ 允许局域网访问", tgLan,
                "关（默认）：只监听 127.0.0.1，手机上的浏览器 / 脚本能用。\n"
                        + "开：监听 0.0.0.0，同一 WiFi 下的电脑也能访问（必须带 Token）。"));
        box.addView(devBtn("导出接口文档到 Download", new Runnable() {
            @Override
            public void run() {
                exportApiDoc();
            }
        }));
        return box;
    }
    /** 把 res/raw/jiaji_api.md（广播接口手册）导出到 Download/ */
    private void exportApiDoc() {
        try {
            java.io.InputStream is = getResources().openRawResource(R.raw.jiaji_api);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            String txt = new String(bo.toByteArray(), "UTF-8");
            boolean asTxt = AppRepo.intFlag(this, "api_doc_txt", 0) == 1;
            String fn = asTxt ? "jiaji-broadcast-api.txt" : "jiaji-broadcast-api.md";
            boolean ok = AppRepo.exportText(this, fn, txt);
            Toast.makeText(this, ok ? ("已导出到 " + AppRepo.exportDir(this) + "/" + fn)
                    : "导出失败（logcat 过滤 jiaji-export 看原因）", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            android.util.Log.e("jiaji-export", "读文档失败", t);
            Toast.makeText(this, "读文档失败：" + t, Toast.LENGTH_LONG).show();
        }
    }

    /** 顶部模式角标：黄=仅屏障 / 蓝=监控 / 红=特殊（点开看提示） */
    private View modeBadge() {
        Glyphs.Badge b = new Glyphs.Badge(this, AppRepo.badgeColor(this));
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg("当前状态", AppRepo.badgeTip(MainActivity.this), null, null);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(13), dp(13));
        lp.leftMargin = dp(7);
        b.setLayoutParams(lp);
        return b;
    }

    /** 顶部模式角标：黄=仅屏障 / 蓝=监控 / 红=特殊（点开看提示） */    /** 关于：独立页面（手稿版） */
    private View pageAbout() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Color.rgb(0, 0, 0));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(16), dp(12), dp(16), 0);

        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(14);
        back.setTextColor(Color.rgb(100, 230, 150));
        back.setPadding(dp(2), dp(6), dp(2), dp(6));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settingsPage = 0;
                showTab(4);
            }
        });
        top.addView(back);
        top.addView(line());

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(120), dp(120));
        llp.gravity = Gravity.CENTER_HORIZONTAL;
        llp.topMargin = dp(30);
        top.addView(logo, llp);

        final TextView name = new TextView(this);
        name.setText("— 家机锁 —");
        name.setTextSize(15);
        name.setTextColor(Color.WHITE);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(14), 0, 0);
        top.addView(name, matchWrap());

        TextView v = new TextView(this);
        v.setTextSize(12);
        v.setTextColor(Color.rgb(200, 200, 210));
        v.setGravity(Gravity.CENTER);
        v.setLineSpacing(dp(4), 1f);
        v.setPadding(0, dp(8), 0, 0);
        v.setText("com.as.jiajilock   V" + localVer());
        top.addView(v, matchWrap());

        TextView gh = new TextView(this);
        gh.setText("github.com/ASHI-x/jiaji-lock");
        gh.setTextSize(13);
        gh.setTextColor(Color.rgb(90, 170, 255));
        gh.setGravity(Gravity.CENTER);
        gh.setPadding(0, dp(8), 0, 0);
        gh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/ASHI-x/jiaji-lock")));
                } catch (Throwable ignored) {
                }
            }
        });
        top.addView(gh, matchWrap());

        TextView star = new TextView(this);
        star.setText("★ 点个 star 支持一下！");
        star.setTextSize(13);
        star.setTextColor(Color.rgb(255, 216, 107));
        star.setGravity(Gravity.CENTER);
        star.setPadding(0, dp(6), 0, 0);
        star.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/ASHI-x/jiaji-lock")));
                } catch (Throwable ignored) {
                }
            }
        });
        top.addView(star, matchWrap());



        TextView au = new TextView(this);
        au.setTextSize(13);
        au.setTextColor(Color.rgb(210, 210, 220));
        au.setGravity(Gravity.CENTER);
        au.setPadding(0, dp(10), 0, 0);
        au.setText("@ASHI   2026.11");
        top.addView(au, matchWrap());

        // 联系方式（折叠）
        final LinearLayout contact = new LinearLayout(this);
        contact.setOrientation(LinearLayout.VERTICAL);
        contact.addView(copyRow("mail：ashi0119@163.com", "mail"), matchWrap());
        contact.addView(copyRow("QQ群：1130657031", "QQ群"), matchWrap());
        contact.addView(copyRow("xhs：95428964120", "xhs"), matchWrap());
        contact.setVisibility(View.GONE);
        final TextView cmore = new TextView(this);
        cmore.setText("联系我们  \u2228");
        cmore.setTextSize(13);
        cmore.setTextColor(Color.rgb(140, 200, 250));
        cmore.setGravity(Gravity.CENTER);
        cmore.setPadding(0, dp(12), 0, dp(4));
        cmore.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean open = contact.getVisibility() == View.VISIBLE;
                contact.setVisibility(open ? View.GONE : View.VISIBLE);
                cmore.setText(open ? "联系我们  \u2228" : "联系我们  \u2227");
            }
        });
        top.addView(cmore, matchWrap());
        top.addView(contact, matchWrap());

        // ---- 检查更新 ----
        LinearLayout uv = new LinearLayout(this);
        uv.setOrientation(LinearLayout.VERTICAL);
        uv.setPadding(0, dp(18), 0, 0);
        uv.addView(line());
        aboutUpd = new TextView(this);
        aboutUpd.setTextSize(13);
        aboutUpd.setTextColor(Color.rgb(200, 200, 212));
        aboutUpd.setGravity(Gravity.CENTER);
        aboutUpd.setPadding(0, dp(14), 0, dp(4));
        String lastUpd = null;
        try {
            lastUpd = getSharedPreferences(AppRepo.PREFS, 0).getString("upd_state", null);
        } catch (Throwable ignored) {
        }
        aboutUpd.setText(updState != null ? updState
                : (lastUpd != null ? lastUpd : "检查更新 · 点我检查"));
        aboutUpd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                checkUpdate(true);
            }
        });
        uv.addView(aboutUpd, matchWrap());

        String savedNote = "";
        try {
            savedNote = getSharedPreferences(AppRepo.PREFS, 0).getString("upd_note", "");
        } catch (Throwable ignored) {
        }
        if (savedNote == null) savedNote = "";
        updNote = savedNote;

        aboutNoteMore = new TextView(this);
        aboutNoteMore.setTextSize(12);
        aboutNoteMore.setTextColor(Color.rgb(140, 200, 250));
        aboutNoteMore.setGravity(Gravity.CENTER);
        aboutNoteMore.setPadding(0, dp(4), 0, dp(10));
        aboutNoteMore.setText("查看更新日志  \u203a");
        aboutNoteMore.setVisibility(updNote.isEmpty() ? View.GONE : View.VISIBLE);
        aboutNoteMore.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showUpdateNotes();
            }
        });
        uv.addView(aboutNoteMore, matchWrap());
        uv.addView(line());
        top.addView(uv);

        // 点 logo 七次开/关开发者选项：只有第七下才提示
        logo.setOnClickListener(new View.OnClickListener() {
            int n = 0;

            @Override
            public void onClick(View v) {
                n++;
                if (n >= 7) {
                    n = 0;
                    boolean dev = !AppRepo.flag(MainActivity.this, "dev_mode", false);
                    AppRepo.setFlag(MainActivity.this, "dev_mode", dev);
                    Toast.makeText(MainActivity.this,
                            dev ? "开发者选项已打开" : "开发者选项已关闭",
                            Toast.LENGTH_SHORT).show();
                }
            }
        });

        page.addView(top);
        page.addView(new View(this), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        WaveView wv = new WaveView(this);
        page.addView(wv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(70)));
        return page;
    }

    /** 一行可点击复制的文字（点自己那一行才复制自己） */
    /** 反馈群号：默认折叠，点一下展开（再点收起），号码可点复制 */
    private View groupFoldRow(final String num) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        final TextView head = new TextView(this);
        head.setText("反馈群号  ∨");
        head.setTextSize(13);
        head.setTextColor(Color.rgb(210, 210, 220));
        head.setGravity(Gravity.CENTER);
        head.setPadding(0, dp(14), 0, dp(2));
        final TextView body = new TextView(this);
        body.setText(num);
        body.setTextSize(13);
        body.setTextColor(Color.rgb(120, 210, 160));
        body.setGravity(Gravity.CENTER);
        body.setPadding(0, dp(6), 0, dp(2));
        body.setVisibility(View.GONE);
        body.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("jiaji-group", num));
                    Toast.makeText(MainActivity.this, "已复制", Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
        head.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = body.getVisibility() != View.VISIBLE;
                body.setVisibility(show ? View.VISIBLE : View.GONE);
                head.setText(show ? "反馈群号  ∧" : "反馈群号  ∨");
            }
        });
        wrap.addView(head);
        wrap.addView(body);
        return wrap;
    }

    private View copyRow(String text, final String what) {
        final TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(Color.rgb(210, 210, 220));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(14), 0, dp(2));
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    int c1 = text.indexOf(':');
                    int c2 = text.indexOf('：');
                    int ci = (c1 >= 0) ? c1 : c2;
                    String val = (ci >= 0) ? text.substring(ci + 1).trim() : text;
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText(what, val));
                    Toast.makeText(MainActivity.this, what + "已复制", Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
        return t;
    }

    /** 成就：独立页面（未达成 = [？？？]，已达成 = 名字 + 达成时间） */
    private View pageAch() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(12), dp(14), dp(96));

        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(14);
        back.setTextColor(Color.rgb(100, 230, 150));
        back.setPadding(dp(2), dp(6), dp(2), dp(6));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settingsPage = 0;
                showTab(4);
            }
        });
        root.addView(back);
        root.addView(line());
        // 成就说明：收进标题右边的小角标，点开才有
        LinearLayout legRow = new LinearLayout(this);
        legRow.setOrientation(LinearLayout.HORIZONTAL);
        legRow.setGravity(Gravity.CENTER_VERTICAL);
        legRow.setPadding(dp(2), dp(10), dp(2), dp(10));
        TextView legend = new TextView(this);
        legend.setTextSize(12);
        legend.setTextColor(Color.WHITE);
        legend.setText("成就");
        legRow.addView(legend);
        Glyphs.Badge lb = new Glyphs.Badge(this, Color.rgb(228, 228, 236));
        lb.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg("成就说明",
                        "颜色 = 这条成就属于哪套功能：\n"
                                + "● 黄 = 仅屏障模式（锁定类）\n"
                                + "全屏锁定、口令、等待时长这些。\n\n"
                                + "● 蓝 = 监控模式（时长类）\n"
                                + "应用额度、自动冻结、使用时长这些。\n\n"
                                + "● 红 = 特殊\n"
                                + "跨两边的元成就。\n\n"
                                + "排序：易 → 难（星越多越难）。\n"
                                + "达成后，条目下面会出现一句歪理（斜体小灰字）。\n"
                                + "没达成的显示 [？？？]，达成后会记下时间。",
                        null, null);
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(13), dp(13));
        blp.leftMargin = dp(7);
        legRow.addView(lb, blp);
        root.addView(legRow, matchWrap());

        for (String[] a : ACH) {
            final boolean got = AppRepo.ach(this, a[0]);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(0, dp(9), 0, dp(9));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView mark = new TextView(this);
            mark.setText(got ? "●" : "○");
            mark.setTextSize(13);
            mark.setTextColor(achColor(a[0], got));
            mark.setPadding(0, 0, dp(6), 0);
            row.addView(mark);

            TextView t1 = new TextView(this);
            t1.setText("[" + (got ? a[1] : "？？？") + "]  " + a[2]);
            t1.setTextSize(13);
            t1.setTextColor(achColor(a[0], got));
            row.addView(t1, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView t2 = new TextView(this);
            t2.setTextSize(11);
            t2.setTextColor(Color.rgb(150, 150, 160));
            t2.setText(got ? AppRepo.achTime(this, a[0]) : "");
            row.addView(t2);
            col.addView(row);

            // 未达成：连条件也不显示（避免剧透）
            TextView cond = new TextView(this);
            cond.setTextSize(11);
            cond.setTextColor(achDim(a[0]));
            cond.setPadding(dp(20), 0, 0, 0);
            cond.setText(got ? ("（" + a[3] + "）") : "（？？？）");
            col.addView(cond);
            if (got && a.length > 4 && a[4] != null && !a[4].isEmpty()) {
                TextView quo = new TextView(this);
                quo.setText(a[4]);
                quo.setTextSize(10.5f);
                quo.setTextColor(Color.rgb(132, 132, 144));
                quo.setTypeface(quo.getTypeface(), android.graphics.Typeface.ITALIC);
                quo.setPadding(dp(2), dp(3), 0, 0);
                col.addView(quo);
            }

            root.addView(col);
            root.addView(line());
        }
        scroll.addView(root);
        return scroll;
    }

    /** 成就配色：黄=仅屏障（锁定类）/ 蓝=监控（时长类）/ 红=特殊 */
    private static boolean achSpecial(String id) {
        return "flowery".equals(id);
    }

    private static boolean achMonitor(String id) {
        return "firstfreeze".equals(id) || "toolong".equals(id) || "deleteme".equals(id)
                || "chubby".equals(id) || "kindgod".equals(id) || "silicon".equals(id)
                || "caught".equals(id) || "extreme".equals(id) || "stubborn".equals(id);
    }

    private static int achColor(String id, boolean got) {
        int r = 240, g = 210, b = 90;                 // 黄：仅屏障模式
        if (achMonitor(id)) {
            r = 130;
            g = 180;
            b = 250;                                  // 蓝：监控模式
        }
        if (achSpecial(id)) {
            r = 232;
            g = 108;
            b = 108;                                  // 红：特殊
        }
        if (got) return Color.rgb(r, g, b);
        return Color.rgb(r * 55 / 100, g * 55 / 100, b * 55 / 100);
    }
    private static int achDim(String id) {
        if (achSpecial(id)) return Color.rgb(152, 80, 80);
        return achMonitor(id) ? Color.rgb(96, 128, 172) : Color.rgb(148, 132, 76);
    }

    /** 开发者选项 */
    private View devBody() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        box.setPadding(dp(6), dp(2), dp(6), dp(14));

        Button onb = new Button(this);
        onb.setText("模拟初启动（清空配置，重走引导）");
        onb.setTextSize(13);
        onb.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppRepo.setFlag(MainActivity.this, "onboarded", false);
                AppRepo.setRunMode(MainActivity.this, "");
                startActivity(new Intent(MainActivity.this, OnboardActivity.class));
            }
        });
        box.addView(onb);

        box.addView(devBtn("自检 & 测试（当场出结果）", new Runnable() {
            @Override
            public void run() {
                SelfTest.show(MainActivity.this);
            }
        }));
        box.addView(devBtn("模拟检测到新版本", new Runnable() {
            @Override
            public void run() {
                updHasNew = true;
                updState = "检查更新 · 发现新版本 9.9.9（模拟）";
                updNote = "【9.9.9】模拟更新说明\n- 用于检查黄色高亮 / 更新日志弹窗\n- 不会真的下载任何东西";
                try {
                    getSharedPreferences(AppRepo.PREFS, 0).edit()
                            .putString("upd_state", updState)
                            .putString("upd_note", updNote)
                            .putBoolean("upd_new", true).apply();
                } catch (Throwable ignored) {
                }
                settingsPage = 0;
                showTab(4);
                Toast.makeText(MainActivity.this, "已模拟：设置 / 关于 应变黄",
                        Toast.LENGTH_SHORT).show();
            }
        }));

        box.addView(devBtn("一键清除所有数据", new Runnable() {
            @Override
            public void run() {
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setMessage("确定清空本应用所有设置与数据？")
                        .setPositiveButton("清空", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                final boolean wasOn = TrackerService.isEnabled(MainActivity.this);
                                // 0) 先让服务把内存里的统计清掉：不然它下一秒会拿内存旧值
                                //    把刚清干净的 prefs 又写回来（表现为"清空了但统计还在"）
                                if (wasOn) {
                                    try {
                                        Intent wi = new Intent(MainActivity.this,
                                                TrackerService.class);
                                        wi.setAction(TrackerService.ACTION_WIPE);
                                        startService(wi);
                                    } catch (Throwable ignored) {
                                    }
                                }
                                // 1) 再把监视停掉（否则内存里的数据每 5 秒又被写回来）
                                try {
                                    Intent si = new Intent(MainActivity.this, TrackerService.class);
                                    si.setAction(TrackerService.ACTION_STOP);
                                    startService(si);
                                } catch (Throwable ignored) {
                                }
                                stopService(new Intent(MainActivity.this, TrackerService.class));
                                // 2) 等它存完这一下，再清三个 prefs（app / prefs / state）都清
                                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                                        new Runnable() {
                                            @Override
                                            public void run() {
                                                getSharedPreferences(AppRepo.PREFS, 0)
                                                        .edit().clear().apply();
                                                getSharedPreferences("jiajilock_prefs", 0)
                                                        .edit().clear().apply();
                                                getSharedPreferences(TrackerService.PREFS, 0)
                                                        .edit().clear().apply();
                                                // 顺手把系统里冻着的应用解开（不然会留下"小红书被冻着"
                                                // 但记录已被清掉、重置也解不开的死锁状态）
                                                new Thread(new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        try {
                                                            for (String p : AppRepo.scanSuspended()) {
                                                                try {
                                                                    AppRepo.unsuspend(p);
                                                                } catch (Throwable ignored) {
                                                                }
                                                            }
                                                        } catch (Throwable ignored) {
                                                        }
                                                    }
                                                }).start();
                                                if (wasOn) {
                                                    // 原来在跑就把它拉回来（不然看着像"监控坏了"）
                                                    try {
                                                        Intent ri = new Intent(MainActivity.this,
                                                                TrackerService.class);
                                                        ri.setAction(TrackerService.ACTION_START);
                                                        try {
                                                            startForegroundService(ri);
                                                        } catch (Throwable t) {
                                                            startService(ri);
                                                        }
                                                    } catch (Throwable ignored) {
                                                    }
                                                }
                                                Toast.makeText(MainActivity.this,
                                                        "已清空（白名单/额度/日志/成就/统计），并解除系统里的冻结"
                                                                + (wasOn ? "，监控已自动恢复" : ""),
                                                        Toast.LENGTH_LONG).show();
                                                showTab(4);
                                            }
                                        }, 600);
                            }
                        })
                        .setNegativeButton("取消", null).show();
            }
        }));
        box.addView(devBtn("一键完成所有成就", new Runnable() {
            @Override
            public void run() {
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setMessage("把全部成就直接点亮？（测试用，不发通知）")
                        .setPositiveButton("点亮", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                int n = 0;
                                for (String[] a : AppRepo.ACH_ALL) {
                                    if (!AppRepo.ach(MainActivity.this, a[0])) n++;
                                    AppRepo.unlockAch(MainActivity.this, a[0]);
                                    AppRepo.setAchTime(MainActivity.this, a[0]);
                                }
                                Toast.makeText(MainActivity.this,
                                        "已点亮 " + n + " 个成就（共 " + AppRepo.ACH_ALL.length + " 个）",
                                        Toast.LENGTH_SHORT).show();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        }));
        box.addView(devBtn("一键清空成就", new Runnable() {
            @Override
            public void run() {
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setMessage("把所有成就清空（连达成时间一起）？")
                        .setPositiveButton("清空", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                int n = 0;
                                for (String[] a : AppRepo.ACH_ALL) {
                                    if (AppRepo.ach(MainActivity.this, a[0])) n++;
                                    AppRepo.clearAch(MainActivity.this, a[0]);
                                }
                                Toast.makeText(MainActivity.this,
                                        "已清空 " + n + " 个成就", Toast.LENGTH_SHORT).show();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        }));
        box.addView(devBtn("测试弹窗", new Runnable() {
            @Override
            public void run() {
                WarnPopup.show(MainActivity.this, "测试弹窗", "这是一条广告式小卡片测试。");
            }
        }));
        box.addView(devBtn("测试普通通知", new Runnable() {
            @Override
            public void run() {
                try {
                    NotificationManager nm = getSystemService(NotificationManager.class);
                    if (nm == null) return;
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        nm.createNotificationChannel(new android.app.NotificationChannel(
                                "dev_test", "开发测试", NotificationManager.IMPORTANCE_DEFAULT));
                    }
                    nm.notify(99, new Notification.Builder(MainActivity.this, "dev_test")
                            .setSmallIcon(android.R.drawable.ic_menu_info_details)
                            .setContentTitle("家机锁 · 测试通知")
                            .setContentText("这是普通通知测试")
                            .setAutoCancel(true)
                            .build());
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "失败: " + t, Toast.LENGTH_LONG).show();
                }
            }
        }));
        box.addView(devBtn("测试冻结 / 解冻", new Runnable() {
            @Override
            public void run() {
                final EditText et = new EditText(MainActivity.this);
                et.setHint("包名");
                et.setTextSize(13);
                et.setText(getSharedPreferences(TrackerService.PREFS, 0).getString("cur_pkg", ""));
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("测试冻结（走 Shizuku）")
                        .setView(et)
                        .setPositiveButton("冻结", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                String tp2 = et.getText().toString().trim();
                                if (AppRepo.isWhitelisted(MainActivity.this, tp2)
                                        || AppRepo.isSystemApp(MainActivity.this, tp2)) {
                                    Toast.makeText(MainActivity.this,
                                            "白名单 / 系统进程不冻结：" + tp2,
                                            Toast.LENGTH_LONG).show();
                                    return;
                                }
                                AppRepo.markLocked(MainActivity.this, tp2);
                                Toast.makeText(MainActivity.this,
                                        AppRepo.suspend(tp2),
                                        Toast.LENGTH_LONG).show();
                            }
                        })
                        .setNeutralButton("解冻", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                String tp2 = et.getText().toString().trim();
                                AppRepo.releaseFreeze(MainActivity.this, tp2);
                                Toast.makeText(MainActivity.this,
                                        "已解冻：" + tp2 + "\n（冻结记录也清了）",
                                        Toast.LENGTH_LONG).show();
                            }
                        })
                        .setNegativeButton("取消", null).show();
            }
        }));
        box.addView(devBtn("解锁测试（解除全屏锁定）", new Runnable() {
            @Override
            public void run() {
                sendCmd(MainActivity.this, "com.as.jiajilock.unlock", 0, null, null);
                Toast.makeText(MainActivity.this, "已发送解除", Toast.LENGTH_SHORT).show();
            }
        }));
        box.addView(devBtn("广播测试 · 口令回传", new Runnable() {
            @Override
            public void run() {
                bcTest("[passcode to you]测试");
            }
        }));
        box.addView(devBtn("广播测试 · 超额", new Runnable() {
            @Override
            public void run() {
                bcTest("[notices]测试应用因超额于" + hm() + "被冻结");
            }
        }));
        box.addView(devBtn("广播测试 · 百分比阈值", new Runnable() {
            @Override
            public void run() {
                bcTest("[notices]测试应用于" + hm() + "已达到额度80%，剩余额度20%");
            }
        }));
        box.addView(devBtn("模拟强制使用应用任务", new Runnable() {
            @Override
            public void run() {
                final EditText et = new EditText(MainActivity.this);
                et.setSingleLine();
                et.setTextSize(13);
                et.setText(getSharedPreferences(TrackerService.PREFS, 0)
                        .getString("cur_pkg", ""));
                et.setHint("要强制使用的应用包名");
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("模拟强制使用任务（2 分钟，可红点逃脱）")
                        .setView(et)
                        .setPositiveButton("开始", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                String p = et.getText().toString().trim();
                                if (p.isEmpty()) {
                                    Toast.makeText(MainActivity.this, "包名不能空",
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                Intent i = new Intent(MainActivity.this, LockService.class);
                                i.setAction("com.as.jiajilock.lock");
                                i.putExtra("minutes", 0);
                                i.putExtra("task", AppRepo.TASK_USE);
                                i.putExtra("taskPkg", p);
                                i.putExtra("taskMin", 2);
                                i.putExtra("emergency", true);
                                try {
                                    startForegroundService(i);
                                    Toast.makeText(MainActivity.this,
                                            "已下发：只能用「" + p + "」2 分钟（其余冻结）",
                                            Toast.LENGTH_LONG).show();
                                } catch (Throwable t) {
                                    Toast.makeText(MainActivity.this, "下发失败：" + t,
                                            Toast.LENGTH_LONG).show();
                                }
                            }
                        })
                        .setNegativeButton("取消", null).show();
            }
        }));
        box.addView(devBtn("跨天重置", new Runnable() {
            @Override
            public void run() {
                if (TrackerService.isEnabled(MainActivity.this)) {
                    Intent i = new Intent(MainActivity.this, TrackerService.class);
                    i.setAction(TrackerService.ACTION_RESET_DAY);
                    try {
                        startService(i);
                    } catch (Throwable t) {
                        startForegroundService(i);
                    }
                } else {
                    TrackerService.resetDayPrefs(MainActivity.this);
                }
                Toast.makeText(MainActivity.this, "已重置", Toast.LENGTH_SHORT).show();
            }
        }));
        box.addView(devBtn("改某应用额度（前台那个 +10 / -10 / 清零）", new Runnable() {
            @Override
            public void run() {
                final String pkg = getSharedPreferences(TrackerService.PREFS, 0)
                        .getString("cur_pkg", "");
                if (pkg == null || pkg.isEmpty()) {
                    Toast.makeText(MainActivity.this, "现在没有前台记录", Toast.LENGTH_SHORT).show();
                    return;
                }
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle(pkg + "（当前 " + AppRepo.getLimit(MainActivity.this, pkg) + " 分）")
                        .setItems(new String[]{"+10 分钟", "-10 分钟", "清零"}, 
                                new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                int cur = AppRepo.getLimit(MainActivity.this, pkg);
                                int nv = w == 0 ? cur + 10 : (w == 1 ? Math.max(0, cur - 10) : 0);
                                AppRepo.setLimit(MainActivity.this, pkg, nv);
                                Toast.makeText(MainActivity.this, "现在 " + nv + " 分", Toast.LENGTH_SHORT).show();
                            }
                        }).show();
            }
        }));
        return box;
    }

    private static String hm() {
        return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                .format(new java.util.Date());
    }

    /** 开发者模式里的广播测试：按「入口」设置发一条 */
    private void bcTest(String msg) {
        String whyBc = AppRepo.bcBlockReason(this);
        if (whyBc != null) {
            Toast.makeText(this, "已拦截：" + whyBc, Toast.LENGTH_LONG).show();
            return;
        }
        int bcm = AppRepo.intFlag(this, "bc_mode", 0);
        Intent i = (bcm == 2) ? new Intent("com.as.jiajilock.NOTICE")
                : new Intent("com.ai.assistance.operit.EXTERNAL_CHAT");
        if (bcm == 1) i.setPackage("com.ai.assistance.operit");
        i.putExtra("chat_id", getSharedPreferences(PREFS, 0).getString("chat_id", ""));
        i.putExtra("message", msg);
        sendBroadcast(i);
        Toast.makeText(this, "已发送：" + msg, Toast.LENGTH_SHORT).show();
    }

    private Button devBtn(String name, final Runnable r) {
        Button b = new Button(this);
        b.setText(name);
        b.setTextSize(12);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                r.run();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        b.setLayoutParams(lp);
        return b;
    }
/** 成就列表（★ 数量 = 难度） */
    private View achBody() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        box.setPadding(dp(6), dp(2), dp(6), dp(14));
        for (String[] a : ACH) {
            boolean got = AppRepo.ach(this, a[0]);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            TextView mark = new TextView(this);
            mark.setText(got ? "●" : "○");
            mark.setTextSize(13);
            mark.setTextColor(achColor(a[0], got));
            mark.setPadding(0, 0, dp(6), 0);
            row.addView(mark);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t1 = new TextView(this);
            t1.setText(a[1] + "  " + a[2]);
            t1.setTextSize(13);
            t1.setTextColor(achColor(a[0], got));
            TextView t2 = new TextView(this);
            t2.setText("（" + a[3] + "）");
            t2.setTextSize(11);
            t2.setTextColor(Color.rgb(140, 140, 150));
            col.addView(t1);
            col.addView(t2);
            row.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            box.addView(row);
        }
        return box;
    }

    /** 数据：导出/导入 + 保留时长 */
    private View dataBody() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        box.setPadding(dp(6), dp(2), dp(6), dp(14));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
                Button exSet = new Button(this);
        exSet.setText("导出完整设置");
        exSet.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean ok = AppRepo.exportText(MainActivity.this, "jiaji-settings.txt",
                        AppRepo.buildSettings(MainActivity.this));
                Toast.makeText(MainActivity.this,
                        ok ? ("已导出到 " + AppRepo.exportDir(MainActivity.this)
                                + "/jiaji-settings.txt")
                                : "导出失败（logcat 过滤 jiaji-export）",
                        Toast.LENGTH_LONG).show();
            }
        });
        Button imSet = new Button(this);
        imSet.setText("导入设置");
        imSet.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("导入设置")
                        .setMessage("从 " + AppRepo.exportDir(MainActivity.this)
                                + "/jiaji-settings.txt 导入？\n\n"
                                + "会先把当前设置备份成 jiaji-settings.prev.txt。\n"
                                + "导入后监控会自动重启一次。")
                        .setPositiveButton("导入", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                String txt = AppRepo.readDownloadText(MainActivity.this,
                                        "jiaji-settings.txt");
                                if (txt == null) {
                                    Toast.makeText(MainActivity.this,
                                            "没找到 jiaji-settings.txt（先导出一次，或用文件管理器放进去）",
                                            Toast.LENGTH_LONG).show();
                                    return;
                                }
                                AppRepo.exportText(MainActivity.this, "jiaji-settings.prev.txt",
                                        AppRepo.buildSettings(MainActivity.this));
                                int n = AppRepo.importSettings(MainActivity.this, txt);
                                Toast.makeText(MainActivity.this,
                                        "已导入 " + n + " 项，正在重启监控…", Toast.LENGTH_LONG).show();
                                try {
                                    Intent si = new Intent(MainActivity.this, TrackerService.class);
                                    si.setAction(TrackerService.ACTION_STOP);
                                    startService(si);
                                } catch (Throwable ignored) {
                                }
                                stopService(new Intent(MainActivity.this, TrackerService.class));
                                new android.os.Handler(android.os.Looper.getMainLooper())
                                        .postDelayed(new Runnable() {
                                            @Override
                                            public void run() {
                                                try {
                                                    Intent ri = new Intent(MainActivity.this,
                                                            TrackerService.class);
                                                    ri.setAction(TrackerService.ACTION_START);
                                                    startForegroundService(ri);
                                                } catch (Throwable ignored) {
                                                }
                                            }
                                        }, 700);
                            }
                        })
                        .setNegativeButton("取消", null).show();
            }
        });
        row.addView(exSet, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(imSet, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(row);

        Button exToday = new Button(this);
        exToday.setText("导出今日统计");
        exToday.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean ok = AppRepo.exportText(MainActivity.this, "jiaji-today.txt",
                        AppRepo.buildToday(MainActivity.this));
                Toast.makeText(MainActivity.this,
                        ok ? ("已导出到 " + AppRepo.exportDir(MainActivity.this)
                                + "/jiaji-today.txt")
                                : "导出失败（logcat 过滤 jiaji-export）",
                        Toast.LENGTH_LONG).show();
            }
        });
        box.addView(exToday, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 导出目录
        final String[] dirs = {"Download", "Download/家机锁"};
        final TextView dv = new TextView(this);
        dv.setTextSize(13);
        dv.setTextColor(Color.rgb(100, 230, 150));
        dv.setText(dirs[AppRepo.intFlag(this, "export_dir", 0)]);
        LinearLayout dr = new LinearLayout(this);
        dr.setOrientation(LinearLayout.HORIZONTAL);
        dr.setGravity(Gravity.CENTER_VERTICAL);
        dr.setPadding(0, dp(10), 0, dp(2));
        TextView dl = new TextView(this);
        dl.setText("导出文件位置");
        dl.setTextSize(13);
        dl.setTextColor(Color.WHITE);
        dr.addView(dl, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dr.addView(dv);
        dr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("导出文件放哪里")
                        .setItems(dirs, new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int which) {
                                AppRepo.setIntFlag(MainActivity.this, "export_dir", which);
                                dv.setText(dirs[which]);
                            }
                        }).show();
            }
        });
        box.addView(dr);

        // 导出接口文档
        Button docBtn = new Button(this);
        docBtn.setText("导出接口文档（广播 API 手册）");
        docBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportApiDoc();
            }
        });
        box.addView(docBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 接口文档导出格式
        final String[] fmts = {"Markdown (.md)", "纯文本 (.txt)"};
        final TextView fv = new TextView(this);
        fv.setTextSize(13);
        fv.setTextColor(Color.rgb(100, 230, 150));
        fv.setText(fmts[AppRepo.intFlag(this, "api_doc_txt", 0)]);
        LinearLayout fr = new LinearLayout(this);
        fr.setOrientation(LinearLayout.HORIZONTAL);
        fr.setGravity(Gravity.CENTER_VERTICAL);
        fr.setPadding(0, dp(10), 0, dp(2));
        TextView fl = new TextView(this);
        fl.setText("接口文档格式");
        fl.setTextSize(13);
        fl.setTextColor(Color.WHITE);
        fr.addView(fl, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        fr.addView(fv);
        fr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("接口文档导出成什么格式")
                        .setItems(fmts, new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int which) {
                                AppRepo.setIntFlag(MainActivity.this, "api_doc_txt", which);
                                fv.setText(fmts[which]);
                            }
                        }).show();
            }
        });
        box.addView(fr);
        return box;
    }

    /** 声明：隐私 / 风险提示（可不再展示） / 版权 / 图标版权 */
    private View declareBody() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        box.setPadding(dp(6), dp(2), dp(6), dp(14));

        TextView t = new TextView(this);
        t.setTextSize(12);
        t.setTextColor(Color.rgb(200, 200, 210));
        t.setLineSpacing(dp(3), 1f);
        t.setText(withAboutLinks(DECLARE));
        t.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        t.setHighlightColor(Color.TRANSPARENT);
        box.addView(t);

        box.addView(riskToggleRow());

        TextView t2 = new TextView(this);
        t2.setTextSize(12);
        t2.setTextColor(Color.rgb(200, 200, 210));
        t2.setLineSpacing(dp(3), 1f);
        t2.setPadding(0, dp(10), 0, 0);
        t2.setText("【图标版权】所有原创图标与 logo 禁止商用 / 抄袭，未经原作者同意禁止二改二传，"
                + "原作者保留所有权利。");
        box.addView(t2);
        return box;
    }

    /** 可折叠项的头（点一下展开/收起，统一 ∨/∧） */
    private TextView accHeader(final String name, final View body) {
        body.setVisibility(View.GONE);          // 默认全部收起
        final TextView t = new TextView(this);
        t.setText(name + "  ∨");
        t.setTextSize(15);
        t.setTextColor(Color.WHITE);
        t.setPadding(dp(4), dp(18), dp(4), dp(18));
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = body.getVisibility() != View.VISIBLE;
                body.setVisibility(show ? View.VISIBLE : View.GONE);
                t.setText(name + (show ? "  ∧" : "  ∨"));
            }
        });
        return t;
    }

    /** 纯文字块作折叠内容 */
    private View textBody(String s) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        box.setPadding(dp(6), dp(2), dp(6), dp(14));
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(Color.rgb(200, 200, 210));
        t.setLineSpacing(dp(3), 1f);
        box.addView(t);
        return box;
    }
    /** 监控机：状态 + 停止/启动/刷新 + 无操作停表 */
    private View monitorBody() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        box.setPadding(dp(4), dp(2), dp(4), dp(18));

        // ---------- 监控状态 ----------
        box.addView(sec("-监控状态"));
        tvData = new TextView(this);
        tvData.setTextSize(12.5f);
        tvData.setTextColor(Color.rgb(205, 205, 218));
        tvData.setLineSpacing(dp(3), 1f);
        tvData.setPadding(dp(2), dp(6), dp(2), dp(10));
        box.addView(tvData, matchWrap());

        LinearLayout row0 = new LinearLayout(this);
        row0.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        Button bStart = new Button(this);
        bStart.setText("启动");
        bStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(MainActivity.this, TrackerService.class);
                i.setAction(TrackerService.ACTION_START);
                startForegroundService(i);
                refreshData();
            }
        });
        Button bStop = new Button(this);
        bStop.setText("停止");
        bStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(MainActivity.this, TrackerService.class);
                i.setAction(TrackerService.ACTION_STOP);
                try {
                    startService(i);
                } catch (Throwable t) {
                    startForegroundService(i);
                }
                refreshData();
            }
        });
        row0.addView(bStart, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half2.leftMargin = dp(8);
        row0.addView(bStop, half2);
        box.addView(row0);

        // ---------- 计时规则 ----------
        box.addView(sec("-计时规则"));

        final EditText etNt = new EditText(this);
        etNt.setInputType(InputType.TYPE_CLASS_NUMBER);
        etNt.setTextSize(12);
        etNt.setText(String.valueOf(AppRepo.getNoTouchSec(this)));
        box.addView(fieldQ("无操作停表", etNt, "秒（60-1800）",
                "在没有操作时停止计时（不包含播放媒体时）。\n"
                        + "默认 5 分钟；游戏（含横屏沉浸类）不受这条限制。"));
        // 输入框短一点，免得“秒（60-1800）”被挤成两排
        try {
            android.view.ViewGroup.LayoutParams vlp = etNt.getLayoutParams();
            if (vlp instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams l2 = (LinearLayout.LayoutParams) vlp;
                l2.width = dp(92);
                l2.weight = 0;
                etNt.setLayoutParams(l2);
            }
        } catch (Throwable ignored) {
        }
        box.addView(labelHint("　　（放媒体时不受这条限制）"));

        final Glyphs.Toggle tgGame = new Glyphs.Toggle(this, AppRepo.gameKeep(this));
        tgGame.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFlag(MainActivity.this, "game_keep", v);
                Toast.makeText(MainActivity.this,
                        v ? "游戏不再被「无操作」掐表" : "游戏也会按「无操作」停表",
                        Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(switchRowQ("○ 游戏不计「无操作」", tgGame,
                "识别游戏或沉浸类横屏 App，一定程度上可减少误判。\n"
                        + "（游戏音频走 OpenSL，系统读不到；渠道包也常不标「游戏」，\n"
                        + "所以补了「主界面横屏」这条判断，比如光遇。）\n"
                        + "打开后：前台是它们时不做「无操作停表」，其他应用照旧。"));


        Glyphs.Toggle tgFocus = new Glyphs.Toggle(this, AppRepo.isFocusCheck(this));
        tgFocus.setOnChange(new Glyphs.Toggle.OnChange() {
            @Override
            public void onChanged(boolean v) {
                AppRepo.setFocusCheck(MainActivity.this, v);
            }
        });
        box.addView(switchRowQ("○ 焦点校正", tgFocus,
                "用于纠正前台应用 / 小窗 / 息屏。\n"
                        + "关掉就只信系统的使用统计。"));
        // 检测超额非正常解除冻结时 → A 重新冻结 / B 重置该应用额度（默认）
        final String[] ufNames = {"A. 直接重新冻结", "B. 直接重置该应用额度"};
        LinearLayout ufRow = new LinearLayout(this);
        ufRow.setOrientation(LinearLayout.HORIZONTAL);
        ufRow.setGravity(Gravity.CENTER_VERTICAL);
        ufRow.setPadding(0, dp(8), 0, dp(8));
        TextView ufName = new TextView(this);
        ufName.setText("○ 检测超额非正常解除冻结时");
        ufName.setTextSize(13);
        ufName.setTextColor(Color.WHITE);
        ufRow.addView(ufName, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView ufVal = new TextView(this);
        ufVal.setTextSize(12.5f);
        ufVal.setTextColor(Color.rgb(100, 230, 150));
        ufVal.setText(ufNames[AppRepo.unfreezePolicy(this) % 2] + "  ›");
        ufRow.addView(ufVal);
        ufRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("检测到超额冻结被非正常解除时")
                        .setItems(ufNames, new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int which) {
                                AppRepo.setUnfreezePolicy(MainActivity.this, which);
                                ufVal.setText(ufNames[which] + "  ›");
                                Toast.makeText(MainActivity.this,
                                        "已设置：" + ufNames[which], Toast.LENGTH_SHORT).show();
                            }
                        })
                        .show();
            }
        });
        box.addView(ufRow);
        TextView ufHint = new TextView(this);
        ufHint.setTextSize(11);
        ufHint.setTextColor(Color.rgb(150, 150, 160));
        ufHint.setPadding(dp(2), 0, 0, dp(2));
        ufHint.setText("应用被别的工具解开时：A = 重新冻回去；"
                + "B = 把它今天已用的清零（放行一整个额度，默认）。");
        box.addView(ufHint);

        Button btnSaveExt = new Button(this);
        btnSaveExt.setText("保存");
        btnSaveExt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppRepo.setFocusCheck(MainActivity.this, AppRepo.isFocusCheck(MainActivity.this));
                AppRepo.setNoTouchSec(MainActivity.this, parseInt(etNt, 300, 60, 1800));
                Toast.makeText(MainActivity.this, "已保存", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                dp(120), ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(10);
        box.addView(btnSaveExt, slp);

        // ---------- 依赖 ----------
        box.addView(sec("-依赖"));
        tvShz = new TextView(this);
        tvShz.setTextSize(12.5f);
        tvShz.setTextColor(Color.rgb(205, 205, 218));
        tvShz.setLineSpacing(dp(3), 1f);
        tvShz.setPadding(dp(2), dp(6), dp(2), dp(6));
        box.addView(tvShz, matchWrap());
        tvShz.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    if (!ShizukuBridge.ping()) {
                        openShizukuApp();
                        return;
                    }
                    if (!ShizukuBridge.hasPermission()) {
                        ShizukuBridge.request(1002);
                        Toast.makeText(MainActivity.this,
                                "已向 Shizuku 申请授权（没弹窗就再点一次）",
                                Toast.LENGTH_LONG).show();
                        refreshData();
                        return;
                    }
                    openShizukuApp();
                } catch (Throwable ignored) {
                }
            }
        });
        tvShz.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                openShizukuApp();
                return true;
            }
        });

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        Button btnShzReq = new Button(this);
        btnShzReq.setText("申请权限");
        btnShzReq.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ShizukuBridge.ping()) {
                    Toast.makeText(MainActivity.this, "Shizuku 没连接，先打开 Shizuku",
                            Toast.LENGTH_SHORT).show();
                    openShizukuApp();
                    return;
                }
                ShizukuBridge.request(1001);
                Toast.makeText(MainActivity.this, "已发起申请", Toast.LENGTH_SHORT).show();
            }
        });
        Button btnShzTest = new Button(this);
        btnShzTest.setText("测试执行");
        btnShzTest.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String out = ShizukuBridge.exec("id; getprop ro.product.model");
                Toast.makeText(MainActivity.this, out, Toast.LENGTH_LONG).show();
            }
        });
        row3.addView(btnShzReq, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams r3b = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        r3b.leftMargin = dp(8);
        row3.addView(btnShzTest, r3b);
        box.addView(row3);

        return box;
    }

    /** 一行灰色小字说明 */
    private TextView labelHint(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11);
        t.setTextColor(Color.rgb(140, 140, 155));
        t.setPadding(dp(2), 0, 0, dp(4));
        return t;
    }

    /** 打开 Shizuku 本体（拿不到就退到它的应用详情页） */
    private void openShizukuApp() {
        try {
            Intent si = getPackageManager()
                    .getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (si != null) {
                si.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(si);
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            startActivity(new Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:moe.shizuku.privileged.api")));
        } catch (Throwable ignored) {
        }
    }

    // ============ 工具 ============
    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.DKGRAY);
        t.setTextSize(15);
        t.setPadding(0, 24, 0, 6);
        return t;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int parseInt(EditText et, int def, int lo, int hi) {
        try {
            int v = Integer.parseInt(et.getText().toString().trim());
            if (v < lo) return lo;
            if (v > hi) return hi;
            return v;
        } catch (Throwable t) {
            return def;
        }
    }

    private int parseMinutes() {
        return parseInt(etMinutes, 10, 1, 120);
    }

    private void refreshData() {
        if (tvData != null) {
            SharedPreferences sp = getSharedPreferences(TrackerService.PREFS, 0);
            long dwell = sp.getLong("cur_dwell", 0);
            long total = sp.getLong("cur_total", 0);
            tvData.setText("使用情况访问：" + (TrackerService.hasUsageAccess(this) ? "已授权" : "未授权")
                    + "\n监视：" + (TrackerService.isEnabled(this) ? "运行中" : "已停止")
                    + "\n当前前台：" + sp.getString("cur_label", "-")
                    + "\n本次停留：" + mmss(dwell) + "   今日累计：" + mmss(total));
        }
        if (tvShz != null) {
            tvShz.setText("状态：" + ShizukuBridge.status());
        }
    }

    private static String mmss(long s) {
        return String.format(java.util.Locale.getDefault(), "%02d:%02d:%02d",
                s / 3600, (s % 3600) / 60, s % 60);
    }

    private int batteryLevel() {
        try {
            Intent bi = registerReceiver(null, new android.content.IntentFilter(
                    Intent.ACTION_BATTERY_CHANGED));
            if (bi == null) return -1;
            int lv = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int sc = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (lv < 0 || sc <= 0) return -1;
            return lv * 100 / sc;
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public void openStartupSettings() {
        String[][] list = {
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"}
        };
        for (String[] c : list) {
            try {
                Intent i = new Intent();
                i.setComponent(new ComponentName(c[0], c[1]));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            } catch (Throwable ignored) {
            }
        }
        Toast.makeText(this, "没找到华为启动管理页，请手动：设置→应用→应用启动管理", Toast.LENGTH_LONG).show();
    }

private void startLock(boolean asTask) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "缺少「显示在其他应用上层」权限，遮罩出不来", Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable ignored) {
            }
            return;
        }

        String msg = etMsg == null ? "" : etMsg.getText().toString();
        String pass = etPassOnce == null ? "" : etPassOnce.getText().toString().trim();
        int mode = AppRepo.getMode(this);
        int floor = parseInt(etLowBatt, 20, 5, 90);
        boolean emg = tgEmg == null || tgEmg.isOn();
        boolean taskOn = tgTask != null && tgTask.isOn();

        AppRepo.setTaskFloor(this, floor);
        AppRepo.setEmergency(this, emg);
        AppRepo.setTaskRunning(this, taskOn);

        String taskKind = AppRepo.TASK_NONE;
        int minutes = parseMinutes();

        if (!asTask) {
            if (mode == AppRepo.MODE_MODERATE && pass.isEmpty()) {
                Toast.makeText(this, "Moderate 等级必须填口令", Toast.LENGTH_LONG).show();
                return;
            }
            if (mode == AppRepo.MODE_HIGH) pass = "";
            if (pass.length() > 50) pass = pass.substring(0, 50);
            if (msg.length() > 100) msg = msg.substring(0, 100);
            AppRepo.setTask(this, AppRepo.TASK_NONE);
        } else {
            if (!fcOn) {
                Toast.makeText(this, "先在「»允许任务」里开启强制充电", Toast.LENGTH_LONG).show();
                return;
            }
            if (mode == AppRepo.MODE_MODERATE) {
                Toast.makeText(this, "强制充电需要 Normal 或 High 等级", Toast.LENGTH_LONG).show();
                return;
            }
            taskKind = AppRepo.TASK_CHARGE;
            AppRepo.setTask(this, taskKind);
            pass = "";
            minutes = 0;   // 充电任务没有倒计时
            int lv = batteryLevel();
            if (lv >= 0 && lv <= floor) {
                Toast.makeText(this, "当前电量 " + lv + "% 已低于兜底 " + floor + "%，未锁定",
                        Toast.LENGTH_LONG).show();
                return;
            }
        }

        Intent i = new Intent(this, LockService.class);
        i.setAction("com.as.jiajilock.lock");
        i.putExtra("minutes", minutes);
        if (!msg.isEmpty()) i.putExtra("message", msg);
        if (!pass.isEmpty()) i.putExtra("passcode", pass);
        // （不再塞 "mode" extra：档位是全局设置，LockService 直接读 AppRepo.getMode()）
        i.putExtra("task", taskKind);
        i.putExtra("taskPkg", "");
        i.putExtra("taskMin", 0);
        i.putExtra("taskFloor", floor);
        i.putExtra("emergency", emg);
        startForegroundService(i);
        Toast.makeText(this, "已下发锁定", Toast.LENGTH_SHORT).show();
    }

    private void sendCmd(Context c, String action, int minutes, String msg, String pass) {
        Intent i = new Intent(c, LockService.class);
        i.setAction(action);
        i.putExtra("minutes", minutes);
        if (msg != null && !msg.isEmpty()) i.putExtra("message", msg);
        if (pass != null && !pass.trim().isEmpty()) i.putExtra("passcode", pass.trim());
        c.startForegroundService(i);
    }
}