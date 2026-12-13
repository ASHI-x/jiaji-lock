package com.as.jiajilock;

import android.app.Activity;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 初启动配置（3 步：模式 → 权限 → 完成）。
 * 没走完：MainActivity 会跳到这里，TrackerService 拒绝启动，通道一律 DENIED。
 */
public class OnboardActivity extends Activity {

    private static final int GREEN = Color.rgb(90, 220, 140);
    private static final int YELLOW = Color.rgb(240, 210, 90);
    private static final int DIM = Color.rgb(142, 142, 152);
    private static final int WHITE = Color.rgb(255, 255, 255);

    private static final int STEPS = 3;

    private int step = 0;
    private LinearLayout body;
    private TextView title;
    private Button bPrev, bNext;
    private ScrollView sv;
    private final View[] segs = new View[STEPS];

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ShizukuBridge.initListeners();
        setContentView(shell());
        step = Math.max(0, Math.min(STEPS - 1,
                getIntent() == null ? 0 : getIntent().getIntExtra("step", 0)));
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (body != null) render();
    }

    private View shell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        title = tv("", 14, WHITE);
        title.setPadding(dp(14), dp(14), dp(14), dp(8));
        root.addView(title);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(14), 0, dp(14), dp(10));
        for (int i = 0; i < STEPS; i++) {
            View v = new View(this);
            v.setBackgroundColor(Color.rgb(52, 52, 52));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(2), 1);
            lp.rightMargin = dp(4);
            v.setLayoutParams(lp);
            segs[i] = v;
            bar.addView(v);
        }
        root.addView(bar);

        sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), 0, dp(14), dp(12));
        sv.addView(body);
        root.addView(sv);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setPadding(dp(14), dp(8), dp(14), dp(16));

        bPrev = new Button(this);
        bPrev.setText("上一步");
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        l1.rightMargin = dp(8);
        bPrev.setLayoutParams(l1);
        bPrev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (step > 0) {
                    step--;
                    render();
                }
            }
        });
        foot.addView(bPrev);

        bNext = new Button(this);
        bNext.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 2f));
        bNext.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                next();
            }
        });
        foot.addView(bNext);
        root.addView(foot);
        return root;
    }

    private void render() {
        body.removeAllViews();
        for (int i = 0; i < STEPS; i++) {
            segs[i].setBackgroundColor(i <= step ? GREEN : Color.rgb(52, 52, 52));
        }
        title.setText(step == 0 ? "选择你需要的模式"
                : (step == 1 ? "授予对应权限" : "确认"));
        bPrev.setVisibility(step == 0 ? View.GONE : View.VISIBLE);

        if (step == 0) {
            bNext.setText("下一步");
            mode();
        } else if (step == 1) {
            bNext.setText("下一步");
            perms();
        } else {
            bNext.setText("完成");
            done();
        }

        boolean ok = !(step == 0 && modeOf().isEmpty())
                && !(step == 1 && !requiredOk());
        bNext.setEnabled(ok);
        bNext.setAlpha(ok ? 1f : 0.4f);

        if (sv != null) {
            sv.post(new Runnable() {
                @Override
                public void run() {
                    sv.scrollTo(0, 0);
                }
            });
        }
    }

    // ---- 1 模式 ----

    private String modeOf() {
        return AppRepo.getRunMode(this);
    }

    private void mode() {
        final String cur = modeOf();
        body.addView(pick("monitoring", "监控模式",
                "完整功能：全屏锁定/计时统计/应用额度与冻结", "monitoring".equals(cur)));
        body.addView(pick("barrier", "仅屏障模式", "只有全屏锁定", "barrier".equals(cur)));
        TextView tip = tv("tips：之后仍可在控制台更改", 11, DIM);
        tip.setPadding(dp(2), dp(10), 0, 0);
        body.addView(tip);
    }

    private View pick(final String mode, String name, String desc, boolean on) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(10), dp(10), dp(10));
        box.setBackgroundResource(R.drawable.panel_frame);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        box.setLayoutParams(lp);

        box.addView(tv((on ? "> " : "  ") + name, 13, on ? GREEN : WHITE));
        TextView d = tv(desc, 11, DIM);
        d.setPadding(dp(11), dp(3), 0, 0);
        box.addView(d);

        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppRepo.setRunMode(OnboardActivity.this, mode);
                render();
            }
        });
        return box;
    }

    // ---- 2 权限 ----

    private boolean isMon() {
        return "monitoring".equals(modeOf());
    }

    private void perms() {
        boolean mon = isMon();
        body.addView(permRow("Shizuku", shizukuOk(), mon, 1));
        if (mon) {
            body.addView(permRow("使用情况访问", usageOk(), true, 2));
        }
        body.addView(permRow("悬浮窗", Settings.canDrawOverlays(this), true, 3));
        body.addView(permRow("通知", notifOk(), false, 4));
        body.addView(permRow("后台管理", battOk(), false, 5));
        body.addView(permLink("应用启动管理", "系统不提供状态，点开手动确认", 6));
    }

    private boolean requiredOk() {
        if (!Settings.canDrawOverlays(this)) return false;
        if (isMon()) return shizukuOk() && usageOk();
        return true;
    }

    /** 系统查不到状态的项：不画勾，只给入口 */
    private View permLink(String name, String note, final int which) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(10), dp(9), dp(10), dp(9));
        box.setBackgroundResource(R.drawable.panel_frame);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        box.setLayoutParams(lp);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        left.addView(tv(name, 13, WHITE));
        left.addView(tv(note, 11, DIM));
        box.addView(left);

        Button b = new Button(this);
        b.setText("去设置");
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                jumpFor(which);
            }
        });
        box.addView(b);
        return box;
    }

    private View permRow(String name, boolean ok, boolean req, final int which) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(10), dp(9), dp(10), dp(9));
        box.setBackgroundResource(R.drawable.panel_frame);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        box.setLayoutParams(lp);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.HORIZONTAL);
        left.setGravity(Gravity.CENTER_VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        left.addView(new Tick(this, ok),
                new LinearLayout.LayoutParams(dp(16), dp(16)));
        TextView nm = tv(name, 13, ok ? GREEN : (req ? YELLOW : WHITE));
        nm.setPadding(dp(8), 0, 0, 0);
        left.addView(nm);
        box.addView(left);

        if (!ok) {
            Button b = new Button(this);
            b.setText("去开启");
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    jumpFor(which);
                }
            });
            box.addView(b);
        }
        return box;
    }

    private void jumpFor(int which) {
        if (which == 1) {
            ShizukuBridge.requestIfNeeded(9001);
            Toast.makeText(this, "先启动 Shizuku 再点一次", Toast.LENGTH_SHORT).show();
            return;
        }
        if (which == 2) {
            jump(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            return;
        }
        if (which == 3) {
            jump(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        if (which == 4) {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            jump(i);
            return;
        }
        if (which == 5) {
            try {
                jump(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable t) {
                jump(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
            return;
        }
        if (!romJump()) {
            Toast.makeText(this, "没匹配到专用页面", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- 3 完成 ----

    private void done() {
        body.addView(kv("模式", isMon() ? "监控模式" : "仅屏障模式"));
        body.addView(kv("Shizuku", shizukuOk() ? "已就绪" : "未就绪"));
        if (isMon()) body.addView(kv("使用情况访问", usageOk() ? "已开启" : "未开启"));
        body.addView(kv("悬浮窗", Settings.canDrawOverlays(this) ? "已开启" : "未开启"));
        body.addView(kv("通知", notifOk() ? "已开启" : "已关闭"));
        body.addView(kv("后台管理", battOk() ? "已开启" : "未开启"));

        Button md = new Button(this);
        md.setText("app详细介绍");
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(8);
        md.setLayoutParams(mlp);
        md.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent mi = new Intent(OnboardActivity.this, MdPageActivity.class);
                mi.putExtra("title", "使用说明");
                mi.putExtra("raw", "readme");
                mi.putExtra("cache", "readme.md");
                mi.putExtra("url", GitHub.README);
                startActivity(mi);
            }
        });
        body.addView(md);
    }

    private View kv(String k, String v) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setBackgroundResource(R.drawable.panel_frame);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);

        TextView a = tv(k, 13, DIM);
        a.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(a);
        row.addView(tv(v, 13, WHITE));
        return row;
    }

    // ---- 动作 ----

    private void next() {
        if (step == 0) {
            if (modeOf().isEmpty()) return;
            step = 1;
        } else if (step == 1) {
            if (!requiredOk()) {
                Toast.makeText(this, "必需项未开启", Toast.LENGTH_SHORT).show();
                return;
            }
            step = 2;
        } else {
            finishOnboard();
            return;
        }
        render();
    }

    private void finishOnboard() {
        AppRepo.setFlag(this, "onboarded", true);
        AppRepo.addLog(this, "初启动完成：" + modeOf());
        if (isMon()) {
            try {
                Intent si = new Intent(this, TrackerService.class);
                si.setAction(TrackerService.ACTION_START);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(si);
                else startService(si);
            } catch (Throwable t) {
                AppRepo.addLog(this, "初启动：监视启动失败 " + t);
            }
        }
        try {
            startActivity(new Intent(this, MainActivity.class));
        } catch (Throwable ignored) {
        }
        finish();
    }

    private void jump(Intent i) {
        try {
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "跳转失败", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean romJump() {
        String pkg = getPackageName();
        String[][] tries = new String[][]{
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"},
                {"com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
                {"com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"},
                {"com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"},
                {"com.meizu.safe", "com.meizu.safe.security.SHOW_APPSEC"},
        };
        for (String[] t : tries) {
            try {
                Intent i = new Intent();
                i.setClassName(t[0], t[1]);
                i.setPackage(pkg);
                startActivity(i);
                return true;
            } catch (Throwable ignored) {
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + pkg)));
            return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    // ---- 状态 ----

    private boolean shizukuOk() {
        try {
            return ShizukuBridge.ping() && ShizukuBridge.hasPermission();
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean usageOk() {
        try {
            AppOpsManager aom = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
            if (aom.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), getPackageName()) == AppOpsManager.MODE_ALLOWED) {
                return true;
            }
            android.app.usage.UsageStatsManager usm =
                    (android.app.usage.UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return false;
            long now = System.currentTimeMillis();
            java.util.List<?> l = usm.queryUsageStats(
                    android.app.usage.UsageStatsManager.INTERVAL_DAILY, now - 3600_000L, now);
            return l != null && !l.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean notifOk() {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            return nm != null && nm.areNotificationsEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean battOk() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- 小工具 ----

    private TextView tv(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    /** 自绘的对勾：开的画绿勾，没开的画暗勾 */
    private static class Tick extends View {
        private final boolean on;
        private final float d;

        Tick(Context c, boolean on) {
            super(c);
            this.on = on;
            this.d = c.getResources().getDisplayMetrics().density;
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            float w = getWidth(), h = getHeight();
            android.graphics.Paint p = new android.graphics.Paint(
                    android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(2f * d);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            p.setColor(on ? GREEN : Color.rgb(70, 70, 76));
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(w * 0.18f, h * 0.52f);
            path.lineTo(w * 0.42f, h * 0.76f);
            path.lineTo(w * 0.84f, h * 0.22f);
            cv.drawPath(path, p);
        }
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}