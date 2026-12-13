package com.as.jiajilock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.Set;

public class LockService extends Service {

    private static final String TAG = "JiajiLock";
    private static final String CHANNEL_ID = "jiajilock";
    private static final String ACH_CHANNEL = "jiajiachieve";
    private static final String ACTION_LOCK = "com.as.jiajilock.lock";
    private static final String ACTION_UNLOCK = "com.as.jiajilock.unlock";
    private static final String PREFS = "jiajilock_prefs";
    private static final String OPERIT_ACTION = "com.ai.assistance.operit.EXTERNAL_CHAT";
    private static final String OPERIT_PKG = "com.ai.assistance.operit";

    private WindowManager wm;
    private View overlay;
    private TextView tv;
    private TextView tvMsg;
    private TextView battTv;
    private LockBar pbBar;
    private EditText etPass;

    private String message = "";
    private String passcode = "";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int totalSeconds = 600;
    private int secondsLeft;
    private long endAt = 0;
    private int lastNotifMin = -1;
    private int lastBattTick = -1;
    private Runnable ticker;

    // 任务模式 / 电量
    private String taskKind = "none";
    // ---- 成就打点 ----
    private long lockStartAt = 0;
    private String endWhy = "other";

    // ---- 对外可读的锁状态（权利通道 status 用） ----
    public static volatile boolean ACTIVE = false;
    public static volatile int LEFT_SEC = 0;
    /** 到期时间戳（毫秒）。息屏/被冻也以它为真，避免"递减计数"停摆 */
    public static volatile long LEFT_UNTIL = 0;
    public static volatile String LOCK_INFO = "";
    private String taskPkg = "";
    private int taskMin = 30;
    private int battFloor = 10;
    private boolean emergencyOn = true;
    private boolean charging = false;
    private int battLevel = -1;
    private BroadcastReceiver battRx;

    private HandlerThread vibThread;
    private Handler vibHandler;

    private volatile long mainPong;
    private volatile boolean watchdogRun;

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        vibThread = new HandlerThread("jiaji-vib");
        vibThread.start();
        vibHandler = new Handler(vibThread.getLooper());

        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "家机锁", NotificationManager.IMPORTANCE_LOW));
        }
        startForeground(1, buildNotif("等待锁定指令"));

        battRx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                int st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                int plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                charging = (st == BatteryManager.BATTERY_STATUS_CHARGING
                        || st == BatteryManager.BATTERY_STATUS_FULL || plugged != 0);
                int lv = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (lv >= 0 && sc > 0) battLevel = lv * 100 / sc;
            }
        };
        try {
            registerReceiver(battRx, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Throwable t) {
            Log.e(TAG, "reg batt failed: " + t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent == null) ? null : intent.getAction();
        Log.i(TAG, "onStartCommand action=" + action + " startId=" + startId);
        // 前台服务契约：用 startForegroundService() 起来后必须马上 startForeground，
        // 否则 Android 8+ 会掐掉服务 / 报 ANR（从后台广播下发锁定时尤其要紧）
        try {
            startForeground(1, buildNotif("准备中…"));
        } catch (Throwable t) {
            Log.e(TAG, "startForeground fail: " + t);
        }

        if (ACTION_UNLOCK.equals(action)) {
            release();
            return START_NOT_STICKY;
        }
        if (!ACTION_LOCK.equals(action)) {
            Log.w(TAG, "未识别 action=[" + action + "]，不创建锁定，返回 2");
            return START_NOT_STICKY;
        }

        int minutes = intent.getIntExtra("minutes", 10);
        if (minutes <= 0) minutes = 1;
        if (minutes > 120) minutes = 120;
        String msg0 = intent.getStringExtra("message");
        if (msg0 != null && msg0.length() > 100) msg0 = msg0.substring(0, 100);
        message = (msg0 == null) ? "" : msg0;

        String pc = intent.getStringExtra("passcode");
        if (pc != null && pc.length() > 50) pc = pc.substring(0, 50);
        passcode = (pc == null) ? "" : pc;
        // 档位是服务端规则，不能只靠 UI 自觉：
        // HIGH = 纯锁定、不接受口令，UI / 广播 / HTTP / 直接 startService 四个入口都按这条来。
        // 否则 c.lock --es pass 1234 在 HIGH 档下会带出 ">> 口令解锁"，等于给了条逃脱路。
        if (AppRepo.getMode(this) == AppRepo.MODE_HIGH) passcode = "";

        String tk = intent.getStringExtra("task");
        taskKind = (tk == null) ? AppRepo.TASK_NONE : tk;
        String tp = intent.getStringExtra("taskPkg");
        taskPkg = (tp == null) ? "" : tp;
        taskMin = intent.getIntExtra("taskMin", 30);
        battFloor = intent.getIntExtra("taskFloor", 10);
        emergencyOn = intent.getBooleanExtra("emergency", true);

        totalSeconds = minutes * 60;
        secondsLeft = totalSeconds;
        if (minutes > 0) {
            endAt = System.currentTimeMillis() + (long) totalSeconds * 1000L;
            LEFT_UNTIL = endAt;
            scheduleEndAlarm(endAt);
        } else {
            endAt = 0;
            LEFT_UNTIL = 0;
        }

        // moderate 等级：锁定必须带口令 —— 机走通道也不能例外
        boolean isTask = AppRepo.TASK_CHARGE.equals(taskKind) || AppRepo.TASK_USE.equals(taskKind);
        if (AppRepo.getMode(this) == AppRepo.MODE_MODERATE && !isTask
                && (passcode == null || passcode.isEmpty())) {
            Log.w(TAG, "moderate 等级必须带口令，拒绝锁定");
            AppRepo.addLog(this, "拒绝锁定：moderate 等级必须带口令");
            try {
                Toast.makeText(this, "moderate 等级必须带口令，已拒绝锁定", Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {
            }
            release();
            return START_NOT_STICKY;
        }

        // 兜底：充电任务开始时电量就已低于阈值 → 直接不锁
        if (AppRepo.TASK_CHARGE.equals(taskKind) && battLevel >= 0 && battLevel <= battFloor) {
            Log.i(TAG, "电量 " + battLevel + "% 已低于兜底 " + battFloor + "%，不锁定");
            AppRepo.addLog(this, "充电任务：电量 " + battLevel + "% 低于兜底，未锁定");
            updateNotif("电量已低于兜底，未锁定");
            release();
            return START_NOT_STICKY;
        }

        if (AppRepo.TASK_USE.equals(taskKind)) {
            startTaskUse();
            startTicker();
            startWatchdog();
            return START_NOT_STICKY;
        }

        // ---- 成就：被全屏锁定次数 / 52 分钟档（无需等满）----
        lockStartAt = System.currentTimeMillis();
        endWhy = "other";
        AppRepo.addLockSec(this, totalSeconds);
        ACTIVE = true;
        LEFT_SEC = secondsLeft;
        LOCK_INFO = (AppRepo.TASK_CHARGE.equals(taskKind) ? "charge"
                : (AppRepo.TASK_USE.equals(taskKind) ? ("use:" + taskPkg)
                : (minutes + "min")))
                + (passcode == null || passcode.isEmpty() ? "" : " +pass");
        if (AppRepo.bumpAch(this, "lockcnt") >= 6) give("lock6");
        if (minutes == 52) give("m520");
        updateNotif(AppRepo.TASK_CHARGE.equals(taskKind)
                ? ("充电任务：低于 " + battFloor + "% 或插电自动放行")
                : ("已锁定 " + minutes + " 分钟"));
        showOverlay();
        startTicker();
        startWatchdog();
        return START_NOT_STICKY;
    }

    // ---------------- 遮罩 ----------------
    private void showOverlay() {
        if (overlay != null) {
            if (tv != null) tv.setText(format(secondsLeft));
            return;
        }
        final boolean withPass = passcode != null && !passcode.isEmpty();
        final boolean isCharge = AppRepo.TASK_CHARGE.equals(taskKind);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(10, 10, 14));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dpi(26), dpi(26), dpi(26), dpi(40));
        root.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 上留白（把中间那块压到视觉中心）
        col.addView(new View(this), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        if (!isCharge) {
            tv = new TextView(this);
            tv.setText(format(secondsLeft));
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(26);
            tv.setGravity(Gravity.CENTER);
            col.addView(tv, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        if (isCharge) {
            battTv = new TextView(this);
            battTv.setText(batteryLine());
            battTv.setTextColor(Color.rgb(150, 230, 160));
            battTv.setTextSize(18);
            battTv.setGravity(Gravity.CENTER);
            battTv.setPadding(0, 22, 0, 0);
            col.addView(battTv, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        } else {
            pbBar = new LockBar(this);
            pbBar.set(secondsLeft, totalSeconds);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (int) (6 * getResources().getDisplayMetrics().density + 0.5f));
            plp.topMargin = 26;
            col.addView(pbBar, plp);
        }

        // 留言
        if (message != null && !message.isEmpty()) {
            tvMsg = new TextView(this);
            tvMsg.setText(message);
            tvMsg.setTextColor(Color.rgb(225, 225, 235));
            tvMsg.setTextSize(16);
            tvMsg.setGravity(Gravity.CENTER);
            tvMsg.setPadding(0, dpi(20), 0, 0);
            col.addView(tvMsg, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        col.addView(new View(this), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部：口令入口（点击 ">>" 才展开输入框）
        if (withPass) {
            final LinearLayout passRow = new LinearLayout(this);
            passRow.setOrientation(LinearLayout.HORIZONTAL);
            passRow.setGravity(Gravity.CENTER_VERTICAL);
            passRow.setVisibility(View.GONE);

            etPass = new EditText(this);
            etPass.setHint("输入口令");
            etPass.setHintTextColor(Color.rgb(140, 140, 155));
            etPass.setTextColor(Color.WHITE);
            etPass.setSingleLine();
            etPass.setInputType(InputType.TYPE_CLASS_TEXT);
            etPass.setBackgroundResource(R.drawable.sq_edit);
            etPass.setPadding(dpi(10), dpi(9), dpi(10), dpi(9));
            etPass.setTextSize(15);
            // 口令不自动填：让用户自己打（不然没体验感），只在旁边看得见
            etPass.setGravity(Gravity.CENTER_VERTICAL);
            etPass.setPadding(dpi(10), 0, dpi(10), 0);
            passRow.addView(etPass, new LinearLayout.LayoutParams(0, dpi(40), 1f));

            TextView btnUnlock = new TextView(this);
            btnUnlock.setText("解锁");
            btnUnlock.setTextSize(14);
            btnUnlock.setTextColor(Color.WHITE);
            btnUnlock.setBackgroundResource(R.drawable.dlg_ok);
            btnUnlock.setPadding(dpi(18), dpi(8), dpi(18), dpi(8));
            btnUnlock.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    tryUnlock();
                }
            });
            btnUnlock.setGravity(Gravity.CENTER);
            btnUnlock.setPadding(dpi(20), 0, dpi(20), 0);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dpi(40));
            blp.leftMargin = dpi(8);
            passRow.addView(btnUnlock, blp);
            col.addView(passRow, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView passHint = new TextView(this);
            passHint.setText("口令：" + passcode);
            passHint.setVisibility(View.GONE);      // 进"口令解锁"之后再显示
            passHint.setTextColor(Color.rgb(200, 200, 212));
            passHint.setTextSize(15);
            passHint.setGravity(Gravity.CENTER);
            passHint.setPadding(0, 16, 0, 0);
            col.addView(passHint, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            final TextView opener = new TextView(this);
            opener.setText(">> 口令解锁");
            opener.setTextColor(Color.rgb(150, 150, 165));
            opener.setTextSize(14);
            opener.setGravity(Gravity.CENTER);
            opener.setPadding(0, 18, 0, 0);
            opener.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    opener.setVisibility(View.GONE);
                    passHint.setVisibility(View.VISIBLE);
                    passRow.setVisibility(View.VISIBLE);
                    if (etPass != null) etPass.requestFocus();
                }
            });
            col.addView(opener, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        if (isCharge) {
            TextView gh = new TextView(this);
            gh.setText("低于 " + battFloor + "% 自动放行");
            gh.setTextColor(Color.rgb(120, 120, 132));
            gh.setTextSize(12);
            gh.setGravity(Gravity.CENTER);
            gh.setPadding(0, 16, 0, 0);
            col.addView(gh, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        // 吞掉一切触摸：空白处只轻震一下
        col.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (event.getAction() == MotionEvent.ACTION_DOWN) doVibrate();
                return true;
            }
        });

        // 右上角：红色小圆点（任务模式下 = 紧急脱离，双击）
        if (emergencyOn && !AppRepo.TASK_NONE.equals(taskKind)) {
            final long[] last = {0};
            TextView dot = new TextView(this);
            dot.setText("●");
            dot.setTextColor(Color.rgb(225, 60, 60));
            dot.setTextSize(20);
            dot.setPadding(0, 40, 44, 0);
            dot.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    long now = System.currentTimeMillis();
                    if (now - last[0] < 500) {
                        AppRepo.addLog(LockService.this, "紧急脱离");
                        endWhy = "emergency";
                        release();
                    }
                    last[0] = now;
                }
            });
            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            flp.gravity = Gravity.TOP | Gravity.END;
            root.addView(dot, flp);
        }

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                true ? (WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | (withPass ? WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE))
                        : 0,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        try {
            wm.addView(root, lp);
            overlay = root;
            Log.i(TAG, "遮罩已添加 withPass=" + withPass + " charge=" + isCharge);
        } catch (Exception e) {
            Log.e(TAG, "addView failed: " + e);
            release();
        }
    }

    private String batteryLine() {
        String lvl = (battLevel >= 0) ? (battLevel + "%") : "?%";
        return "🔋 " + lvl + (charging ? "  充电中" : "");
    }

    private void tryUnlock() {
        String input = (etPass == null) ? "" : etPass.getText().toString().trim();
        if (passcode != null && !passcode.isEmpty() && passcode.equals(input)) {
            Log.i(TAG, "口令正确，解锁");
            Toast.makeText(this, "口令正确，已解锁", Toast.LENGTH_SHORT).show();
            echoPasscode(input);
            endWhy = "pass";
            release();
        } else {
            Log.w(TAG, "口令错误");
            Toast.makeText(this, "口令错误", Toast.LENGTH_SHORT).show();
            doVibrate();
        }
    }

    private void echoPasscode(String input) {
        SharedPreferences sp = getSharedPreferences(PREFS, 0);
        String chatId = sp.getString("chat_id", "");
        if (!AppRepo.flag(this, "pass_echo", true)) {
            Log.i(TAG, "口令回传已关闭，不回传");
            return;
        }
        // 网页端（SSE）也收一份，不受广播「入口」设置影响
        HttpApi.pub("passcode", "[passcode to you]" + input);
        String why = AppRepo.bcBlockReason(this);
        if (why != null) {
            Log.i(TAG, "口令回传被拦截：" + why);
            return;
        }
        int bcm = AppRepo.intFlag(this, "bc_mode", 0);
        String echoText = "[passcode to you]" + input;
        Intent i = (bcm == 2)
                ? new Intent(AppRepo.bcActionFor(this, "com.as.jiajilock.PASSCODE"))
                : new Intent(OPERIT_ACTION);
        if (bcm == 1) i.setPackage(OPERIT_PKG);
        if (bcm == 2) {
            String bp = AppRepo.bcTarget(this);
            if (bp != null && !bp.trim().isEmpty()) i.setPackage(bp.trim());
        }
        i.putExtra("chat_id", chatId.trim());
        i.putExtra("message", echoText);
        try {
            sendBroadcast(i);
            Log.i(TAG, "已回传口令");
        } catch (Exception e) {
            Log.e(TAG, "回传失败: " + e);
        }
    }

    private void doVibrate() {
        if (vibHandler == null) return;
        vibHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Vibrator vb = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                    if (vb != null && vb.hasVibrator()) {
                        vb.vibrate(VibrationEffect.createOneShot(60, 80));
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "vibrate failed: " + t);
                }
            }
        });
    }

    // ---------------- 秒表 ----------------
    /** 到点唤醒：息屏/Doze 下也能按时解锁 */
    private void scheduleEndAlarm(long at) {
        try {
            android.app.AlarmManager am =
                    (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(this, LockService.class);
            i.setAction(ACTION_UNLOCK);
            int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (android.os.Build.VERSION.SDK_INT >= 23) flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
            android.app.PendingIntent pi = android.app.PendingIntent.getForegroundService(this, 9911, i, flags);
            try { am.cancel(pi); } catch (Throwable ignored) {}
            if (at - System.currentTimeMillis() > 5000) {
                am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Throwable t) {
            Log.w(TAG, "end alarm failed: " + t);
        }
    }

    private void cancelEndAlarm() {
        try {
            android.app.AlarmManager am =
                    (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(this, LockService.class);
            i.setAction(ACTION_UNLOCK);
            int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (android.os.Build.VERSION.SDK_INT >= 23) flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
            android.app.PendingIntent pi = android.app.PendingIntent.getForegroundService(this, 9911, i, flags);
            am.cancel(pi);
        } catch (Throwable ignored) {
        }
    }

    private void startTicker() {
        stopTicker();
        ticker = new Runnable() {
            @Override
            public void run() {
                if (AppRepo.TASK_CHARGE.equals(taskKind)) {
                    // 充电任务没有倒计时：只有"插电解锁 / 低于兜底放行"
                    if (charging) {
                        Log.i(TAG, "已插电 -> 解锁");
                        endWhy = "charge";
                        // 记下完成时刻：10 秒内拔线 = 「虚晃一枪」
                        AppRepo.setChargeDoneAt(LockService.this, System.currentTimeMillis());
                        release();
                        return;
                    }
                    if (battLevel >= 0 && battLevel <= battFloor) {
                        Log.i(TAG, "电量兜底 " + battLevel + "% -> 解锁");
                        endWhy = "charge";
                        AppRepo.giveAch(LockService.this, "notchg");   // 「这都不充？！」
                        release();
                        return;
                    }
                    if (battTv != null) battTv.setText(batteryLine());
                    handler.postDelayed(this, 1000);
                    return;
                }
                if (endAt > 0) {
                    // 以"到期时间"为唯一真值：息屏/主循环被冻后醒来立刻恢复正确
                    long ms = endAt - System.currentTimeMillis();
                    secondsLeft = (int) Math.max(0, (ms + 999) / 1000);
                } else {
                    secondsLeft--;
                }
                LEFT_SEC = secondsLeft > 0 ? secondsLeft : 0;
                if (tv != null) tv.setText(format(secondsLeft));
                if (pbBar != null && secondsLeft % 5 == 0) {
                    pbBar.set(secondsLeft > 0 ? secondsLeft : 0, totalSeconds);
                }
                int battTick = secondsLeft / 10;
                if (battTv != null && battTick != lastBattTick) {
                    lastBattTick = battTick;
                    battTv.setText(batteryLine());
                }
                int nmin = secondsLeft / 60;
                if (secondsLeft > 0 && nmin != lastNotifMin) {
                    lastNotifMin = nmin;
                    updateNotif("锁定中，剩余 " + nmin + " 分钟");
                }
                if (secondsLeft <= 0) {
                    endWhy = "timeout";
                    release();
                } else {
                    handler.postDelayed(this, 1000);
                }
            }
        };
        handler.postDelayed(ticker, 1000);
    }

    private void stopTicker() {
        if (ticker != null) handler.removeCallbacks(ticker);
    }

    // ---------------- 看门狗 ----------------
    private void startWatchdog() {
        if (watchdogRun) return;
        watchdogRun = true;
        final Runnable ping = new Runnable() {
            @Override
            public void run() {
                mainPong = SystemClock.uptimeMillis();
                if (watchdogRun) handler.postDelayed(this, 3000);
            }
        };
        handler.post(ping);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                long lastSeen = 0;
                int stuck = 0;
                while (watchdogRun) {
                    long p = mainPong;
                    if (p == lastSeen) {
                        stuck++;
                        if (stuck == 3) {
                            Log.e(TAG, "主线程疑似卡死 3s，堆栈:\n"
                                    + stackOf(Looper.getMainLooper().getThread()));
                            stuck = 0;
                        }
                    } else {
                        stuck = 0;
                    }
                    lastSeen = p;
                    try {
                        Thread.sleep(3000);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static String stackOf(Thread th) {
        StringBuilder sb = new StringBuilder();
        for (StackTraceElement e : th.getStackTrace()) {
            sb.append("    at ").append(e).append('\n');
        }
        return sb.toString();
    }

    // ---------------- 收尾 ----------------
    private void release() {
        ACTIVE = false;
        endAt = 0;
        LEFT_UNTIL = 0;
        cancelEndAlarm();
        LEFT_SEC = 0;
        LOCK_INFO = "";
        award(endWhy);
        watchdogRun = false;
        stopTicker();
        releaseTask();
        if (overlay != null) {
            try { wm.removeView(overlay); } catch (Exception ignored) {}
            overlay = null;
            tv = null;
            tvMsg = null;
            etPass = null;
            pbBar = null;
            battTv = null;
        }
        stopForeground(true);
        stopSelf();
    }

    /** 成就打点：解锁 / 放行时结算 */
    private void award(String why) {
        if (lockStartAt <= 0) return;
        long startAt = lockStartAt;
        lockStartAt = 0;
        try {
            int waited = totalSeconds - Math.max(0, secondsLeft);
            if (waited < 0) waited = 0;
            if (waited > 0) AppRepo.addWaitSec(this, waited);
            // 传奇坐牢王★★★：总等待时长达到 30min
            if (AppRepo.waitSec(this) >= 30 * 60) give("wait30");
            // 主人的任务罢了~★ / 士可辱不可杀★★★：口令解锁
            if ("pass".equals(why)) {
                give("firstpass");
                if (AppRepo.bumpAch(this, "passcnt") >= 7) give("pass7");
            }
            // 我有的是耐心★：单次等满 5min
            if ("timeout".equals(why) && waited >= 5 * 60) give("patience");
            // 士可杀不可辱★★★：有口令却不用，只等倒计时
            if ("timeout".equals(why) && passcode != null && !passcode.isEmpty()) give("humiliation");
            // 可晚点充真的不会死★：第一次完成充电任务
            if ("charge".equals(why)) give("charge");
            AppRepo.addLog(this, "解锁（" + why + "）：本次等待 " + waited + "s，累计 "
                    + AppRepo.waitSec(this) + "s");
        } catch (Throwable t) {
            Log.e(TAG, "award fail: " + t);
        }
        Log.i(TAG, "release why=" + why + " startAt=" + startAt);
    }

    /** 记成就（统一走 AppRepo.giveAch：达成时间 + 通知 + 广播） */
    private void give(String id) {
        AppRepo.giveAch(this, id);
    }

    private void releaseTask() {
        // 统一收口：清 taskSus + 解冻（可判定，失败入队）+ 清锁定时戳
        AppRepo.endTask(this, "任务中止");
    }

    private void startTaskUse() {
        AppRepo.setTaskRunning(this, true);
        try {
            WarnPopup.show(this, "机给你派了任务",
                    "这段时间只能用「" + taskPkg + "」" + taskMin + " 分钟，"
                            + "其他应用已冻结。用够了自动放行。");
        } catch (Throwable ignored) {
        }
        final String tp = taskPkg;
        final int need = taskMin;
        updateNotif("任务：用「" + tp + "」" + need + " 分钟（其他应用已冻结）");
        new Thread(new Runnable() {
            @Override
            public void run() {
                // 先接管上次任务的残留：否则这批包既不在新集合里、旧集合也被覆盖，
                // 任务结束时不会被解 -> 变成孤儿
                Set<String> done = new HashSet<String>(AppRepo.getTaskSus(LockService.this));
                for (AppRepo.Item it : AppRepo.launchable(LockService.this)) {
                    if (it.system) continue;
                    if (it.pkg.equals(tp)) continue;
                    if (AppRepo.isWhitelisted(LockService.this, it.pkg)) continue;
                    // 已经被「超额冻结」的不动：否则任务结束会把它们一起解冻
                    if (AppRepo.isFrozen(LockService.this, it.pkg)) continue;
                    try {
                        String rr = AppRepo.suspend(it.pkg);
                        if (rr != null) {
                            String low = rr.toLowerCase();
                            if (low.contains("未连接") || low.contains("exec_fail")
                                    || low.contains("error") || low.contains("exception")) {
                                continue;
                            }
                        }
                        AppRepo.markLocked(LockService.this, it.pkg);
                        done.add(it.pkg);
                    } catch (Throwable ignored) {
                    }
                }
                AppRepo.setTaskSus(LockService.this, done);
                AppRepo.addLog(LockService.this,
                        "强制使用：目标「" + tp + "」" + need + " 分钟，冻结其他 " + done.size() + " 个");
                Log.i(TAG, "task use started, suspended " + done.size());
            }
        }).start();
    }

    private int dpi(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private String format(int s) {
        int m = s / 60;
        int sec = s % 60;
        return String.format(java.util.Locale.getDefault(), "锁定中\n%02d:%02d", m, sec);
    }

    /** 倒计时进度条：直角、红黄绿随时间变化（和 App 里那套条统一） */
    private static class LockBar extends View {
        private int cur = 0;
        private int max = 1;

        LockBar(Context c) {
            super(c);
        }

        void set(int c2, int m) {
            cur = c2;
            max = m > 0 ? m : 1;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            android.graphics.Paint p = new android.graphics.Paint();
            p.setColor(Color.rgb(52, 52, 62));
            cv.drawRect(0, 0, w, h, p);
            float rem = (float) cur / (float) max;
            if (rem < 0) rem = 0;
            if (rem > 1) rem = 1;
            p.setColor(rem > 0.5f ? Color.rgb(90, 220, 140)
                    : (rem > 0.2f ? Color.rgb(240, 210, 90) : Color.rgb(240, 90, 90)));
            cv.drawRect(0, 0, w * rem, h, p);
        }
    }

    private Notification buildNotif(String text) {
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("家机锁")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .build();
    }

    private void updateNotif(String text) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(1, buildNotif(text));
        } catch (Exception e) {
            Log.e(TAG, "updateNotif failed: " + e);
        }
    }

    @Override
    public void onDestroy() {
        watchdogRun = false;
        stopTicker();
        if (battRx != null) {
            try { unregisterReceiver(battRx); } catch (Throwable ignored) {}
        }
        if (overlay != null) {
            try { wm.removeView(overlay); } catch (Exception ignored) {}
        }
        overlay = null;
        if (vibThread != null) vibThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}