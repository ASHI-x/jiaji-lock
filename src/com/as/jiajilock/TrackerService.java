package com.as.jiajilock;

import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.PendingIntent;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.os.PowerManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.widget.RemoteViews;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Phase1：前台应用识别 + 停留时长统计（秒级）。
 * 数据源：UsageStatsManager 事件（不依赖无障碍）。每秒轮询一次。
 */
public class TrackerService extends Service {

    private static final String TAG = "JiajiTrack";
    private static final String CHANNEL_ID = "jiajitrack2";
    private static final String CHANNEL_WARN = "jiajiawarn";
    /** 重要事件（冻结 / Shizuku 掉线 / 任务完成）：作为一条新消息刷出来 */
    private static final String CHANNEL_EVENT = "jiajievent";
    /** 时间变化类提醒固定用这一个 id：内容更新即覆盖，不再堆成一排 */
    private static final int ID_WARN = 7001;
    /** 重要事件固定用这一个 id：同一时刻只留最新的一条 */
    private static final int ID_EVENT = 7002;


    public static final String ACTION_START = "com.as.jiajilock.track.start";
    public static final String ACTION_STOP = "com.as.jiajilock.track.stop";
    /** 解冻某个应用（清内存里的 autoSus 并刷新面板） */
    public static final String ACTION_UNFREEZE = "com.as.jiajilock.track.unfreeze";
    /** 「一键清除数据」用：把内存里的统计/标记清空并写一份空账，防止旧值被写回来 */
    public static final String ACTION_WIPE = "com.as.jiajilock.track.wipe";
    public static final String ACTION_RESET_DAY = "com.as.jiajilock.track.resetday";
    public static final String ACTION_RESET_PKG = "com.as.jiajilock.track.resetpkg";
    public static final String ACTION_HIDE = "com.as.jiajilock.track.hidepanel";
    public static final String ACTION_FOLD = "com.as.jiajilock.track.foldpanel";
    public static final String ACTION_RESUME = "com.as.jiajilock.track.resume";
    /** 心跳：被系统冻结后靠闹钟把进程叫回来继续计时 */
    public static final String ACTION_HEARTBEAT = "com.as.jiajilock.track.heartbeat";
    /** 给界面读的实时状态 */
    public static final String PREFS = "jiajilock_state";

    private final Handler handler = new Handler(Looper.getMainLooper());
    /** 强制使用任务跨天结转的秒数：跨零点 today 被清空后，昨天已经累计的部分不能丢 */
    private long taskCarry = 0;
    /** 已投递、还没回结果的冻结（只在内存挡重复投递，不落盘） */
    private final Set<String> pendingFreeze = new HashSet<String>();

    private void setTaskCarry(long v) {
        try {
            getSharedPreferences(PREFS, 0).edit().putLong("task_carry", v).apply();
        } catch (Throwable ignored) {
        }
    }
    private UsageStatsManager usm;
    private PackageManager pm;

    private String curPkg = "";
    private long since = 0;
    private int ticks = 0;
    private final Map<String, Long> today = new HashMap<String, Long>();

    private Runnable tick;
    private PowerManager.WakeLock wl;
    private String curDay = "";
    private Set<String> autoSus = new HashSet<String>();
    private int taskSec = 0;
    private boolean taskWasRunning = false;
    private Set<String> warned = new HashSet<String>();
    private String lastLabel = "";
    private long lastDwell = 0;
    private long lastTotal = 0;
    private String notice = "";
    private long noticeUntil = 0;
    private boolean panelHidden = false;
    private boolean panelCollapsed = false;
    private int failN = 0;
    private boolean screenOn = true;
    private String stoppedPkg = "";
    private long stoppedPkgAt = 0;      // stoppedPkg 是什么时候记的（只认 60 秒内的）
    private boolean counting = false;   // 当前这一秒到底在不在计时（用于写停/恢复日志）
    private BroadcastReceiver screenRx;
    private BroadcastReceiver powerRx;      // 拔充电线（成就：虚晃一枪）
    // 「倔犟如碳基」用：强制使用任务起始时间 / 基准时长 / 是否已判过
    // 停表统计：stWhy 1=息屏 2=无操作 3=读不到前台；stTime = 本次停表起点
    private long stTime = 0;
    private int stWhy = 0;
    // 切换防抖：新前台要连续两次读到才认（防系统界面/焦点闪一下重置"本次停留"）
    private String pendingPkg = "";
    private String pendingFocus = "";
    /** 读不到前台时的现场说明（写进"停表"日志，便于排查） */
    /** 面板通知的固定时间戳（见 panel()：防止每秒重建被当成新通知） */
    private long panelWhen = 0;
    private String dbgHint = "";
    private long stubAt = 0;
    private long stubBase = 0;
    private boolean stubDone = false;
    private volatile String focusPkg = "";
    private volatile long focusAt = 0;
    private volatile boolean focusBusy = false;
    /** focus 刷新间隔的上下界（随机抖动，避免和外部任务长期同相位） */
    private static final long FOCUS_IV_MIN = 30000L;
    private static final long FOCUS_IV_MAX = 40000L;
    /** 焦点过期阈值：必须明显大于 FOCUS_IV_MAX + 单轮 shellRun 上限，否则一卡顿就白丢一轮兜底 */
    private static final long FOCUS_STALE_MS = 60000L;
    /** 本轮 focus 刷新的间隔 */
    private long focusIv = FOCUS_IV_MIN;
    /** focus 刷新计数：activity / media_session 这两条重查询按轮次降频 */
    private int focusSeq = 0;
    private volatile long lastUserAct = -1;

    /** 有没有拿到“使用情况访问”权限 */
    public static boolean hasUsageAccess(Context c) {
        try {
            AppOpsManager aom = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int mode = aom.checkOpNoThrow("android:get_usage_stats", Process.myUid(), c.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 监视是不是“应该开着”（点过开始、没点停止） */
    public static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean("track_enabled", false);
    }

    private void setEnabled(boolean v) {
        android.content.SharedPreferences.Editor ed =
                getSharedPreferences(PREFS, 0).edit().putBoolean("track_enabled", v);
        if (!v) {
            // 关闭：必须同步写（commit）。
            // apply() 是异步的，关掉监控后进程若马上被系统杀掉，这次写入就丢了，
            // 盘上还留着关闭前的 last_poll_at —— 下次启动 onCreate 的「空档补记」
            // 会把「监控关闭期间」的用量按 UsageEvents 全算回来，表现为
            // 「重新打开监控 → 直接补记一大段 → 顶到额度 → 应用被锁」。
            // user_stopped 是给 onCreate 的第二道闸：只要它还在，就不许补记。
            ed.putLong("last_poll_at", 0L);
            ed.putBoolean("user_stopped", true);
            ed.commit();
            return;
        }
        // 开启：把基准点直接对齐到「现在」，并清掉停止标记。
        ed.putLong("last_poll_at", System.currentTimeMillis());
        ed.putBoolean("user_stopped", false);
        ed.commit();
    }

    private final ServiceConnection guardConn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
            Log.i(TAG, "guard connected");
        }

        @Override
        public void onServiceDisconnected(ComponentName n) {
            Log.w(TAG, "guard died -> revive");
            try {
                startService(new Intent(TrackerService.this, GuardService.class));
            } catch (Throwable ignored) {}
        }
    };

    private void bindGuard() {
        try {
            bindService(new Intent(this, GuardService.class), guardConn, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            Log.e(TAG, "bind guard failed: " + t);
        }
    }

    private void scheduleJob() {
        ReviveJobService.ensureScheduled(this);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        cur = this;
        usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        pm = getPackageManager();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "家机锁监视", NotificationManager.IMPORTANCE_LOW));
        }
        AppRepo.addLog(this, "监视服务启动");
        try {
            if (AppRepo.flag(this, "api_on", false)) HttpApi.start(this);
        } catch (Throwable ignored) {
        }
        // EMUI 的 PowerGenie 按 WakeLock 标签放行：借系统 LocationManagerService 的标签
        try {
            PowerManager pmgr = (PowerManager) getSystemService(POWER_SERVICE);
            wl = pmgr.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocationManagerService");
            wl.setReferenceCounted(false);
            wl.acquire();
            Log.i(TAG, "wakelock acquired (tag=LocationManagerService)");
        } catch (Throwable t) {
            Log.e(TAG, "wakelock failed: " + t);
        }
        autoSus = AppRepo.getAutoSus(this);
        loadTotals();
        // 孤儿任务清扫：服务被杀 / 停监控 / 切 barrier 之后，taskSus 可能留在盘上，
        // 而 finishTask 再也不会跑 —— 这批应用就会永久冻着。
        try {
            java.util.Set<String> orphan = AppRepo.getTaskSus(this);
            String tp0 = AppRepo.getTaskPkg(this);
            boolean alive = AppRepo.isTaskRunning(this) && tp0 != null && !tp0.isEmpty()
                    && AppRepo.installed(this, tp0);
            if (!orphan.isEmpty() && !alive) {
                AppRepo.setTaskSus(this, new HashSet<String>());
                AppRepo.setTaskRunning(this, false);
                unfreezeStatic(this, orphan, "孤儿任务清扫");
            }
        } catch (Throwable ignored) {
        }
        // Shizuku 恢复 -> 补解冻（事件驱动，不轮询）
        ShizukuBridge.onBinderReady = new Runnable() {
            @Override
            public void run() {
                flushUnfreezePending();
            }
        };
        // 服务刚起来时试一次：上一次跨天可能正好没赶上 Shizuku
        flushUnfreezePending();
        // 老版本允许通过通道给白名单应用设额度，这里清一次残留
        AppRepo.purgeWhitelistLimits(this);
        // 进程被系统杀掉再被拉起时，内存里的 lastPollAt 是 0，重启前的空档以前根本没人补。
        // 这里从落盘的 last_poll_at 补一次（今天之内、6 小时以内）。
        // 两个前提：① 现在确实是「该计时」状态 —— 用户主动停止监控后 last_poll_at 会停住，
        //           不判这一下就会把「监控关闭期间」的用量算回来，违反 ACTION_STOP 的语义；
        //       ② 补出来的结果必须回主线程合并 —— today 是普通 HashMap，后台直接 put
        //           会和主线程的 checkpoint / saveTotals 遍历撞车。
        try {
            long lp = getSharedPreferences(PREFS, 0).getLong("last_poll_at", 0L);
            long now0 = System.currentTimeMillis();
            long gap0 = now0 - lp;
            boolean stopped0 = getSharedPreferences(PREFS, 0).getBoolean("user_stopped", false);
            boolean en0 = isEnabled(this);
            // 所有"不补"的分支都要留痕：以前完全静默，现场根本分不清
            // 「这段时间没有空档」和「空档被吞了」—— 实测一台机器丢了 5.5 小时无记录。
            if (lp > 0 && gap0 > 60000L && (!en0 || stopped0)) {
                AppRepo.addLog(this, "重启空档 " + (gap0 / 1000L) + "s（监控处于"
                        + (en0 ? "暂停" : "停止") + "状态，不计入）");
            } else if (en0 && !stopped0 && lp > 0 && gap0 > 6L * 3600 * 1000L) {
                AppRepo.addLog(this, "重启空档 " + (gap0 / 1000L) + "s（超过 6 小时，不计入）");
            }
            if (en0 && !stopped0 && lp > 0 && gap0 > 60000L && gap0 <= 6L * 3600 * 1000L) {
                final long f0 = Math.max(lp + 1000L, todayStartMs());
                final long t0 = now0;
                if (f0 < t0) {
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                final Map<String, Long> seg = new java.util.HashMap<String, Long>();
                                final BfRes r0 = new BfRes();
                                backfillGapTo(f0, t0, seg, r0);
                                final long fixed = r0.sec;
                                final long gapS0 = (t0 - f0) / 1000L;
                                handler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        try {
                                            if (fixed > 0) {
                                                mergeSeg(seg, today);
                                                AppRepo.addLog(TrackerService.this,
                                                        "重启前空档补记 " + gapS0 + "s（亮屏 " + r0.screenSec
                                                                + "s｜事件 " + r0.events + " 条"
                                                                + (r0.capped ? "｜已封顶" : "")
                                                                + "）内的 " + fixed + "s");
                                                saveTotals();
                                            } else {
                                                AppRepo.addLog(TrackerService.this,
                                                        "重启前空档 " + gapS0 + "s（亮屏 " + r0.screenSec
                                                                + "s｜事件 " + r0.events
                                                                + " 条，无可用事件，不计入）");
                                            }
                                        } catch (Throwable ignored) {
                                        }
                                    }
                                });
                            } catch (Throwable ignored) {
                            }
                        }
                    }, "jiaji-restart-backfill").start();
                }
            }
        } catch (Throwable ignored) {
        }
        // 这台 ROM 到底记不记亮灭屏事件：以前只有"空档里没有屏幕事件"时才会去探，
// 于是 status 里常年是 romScreen=? —— 现场没法判断 30 分钟封顶会不会被误触发。
// 服务一起来就后台探一次，之后每次 status 都能直接读到 yes/no。
        if ("?".equals(sRomScreen)) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        romHasScreenEvent();
                    } catch (Throwable ignored) {
                    }
                }
            }, "jiaji-romprobe").start();
        }
        warned = AppRepo.getWarned(this);

        // 息屏 = 不算使用时间（华为有时不发 PAUSED，只能自己看亮灭屏）
        screenRx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                String a = i.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                    screenOn = false;
                } else if (Intent.ACTION_SCREEN_ON.equals(a)
                        || Intent.ACTION_USER_PRESENT.equals(a)) {
                    screenOn = true;
                }
            }
        };
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_USER_PRESENT);
            registerReceiver(screenRx, f);
        } catch (Throwable t) {
            Log.e(TAG, "reg screen failed: " + t);
        }
        // 「虚晃一枪」：充电任务完成后 10 秒内把充电线拔了
        powerRx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                try {
                    if (!Intent.ACTION_POWER_DISCONNECTED.equals(i.getAction())) return;
                    long at = AppRepo.chargeDoneAt(c);
                    if (at > 0 && System.currentTimeMillis() - at <= 10000L) {
                        AppRepo.giveAch(c, "feint");
                    }
                } catch (Throwable ignored) {
                }
            }
        };
        try {
            registerReceiver(powerRx, new IntentFilter(Intent.ACTION_POWER_DISCONNECTED));
        } catch (Throwable t) {
            Log.e(TAG, "reg power failed: " + t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent == null) ? null : intent.getAction();
        Log.i(TAG, "onStartCommand action=" + action);
        if (ACTION_HEARTBEAT.equals(action)) {
            // 被冻过之后靠这个唤醒：先确保前台通知还在，再补一轮，然后排下一次
            try { startForeground(2, panel()); } catch (Throwable ignored) {}
            if (isEnabled(this)) {
                startLoop();
                try { pollOnce(); } catch (Throwable t) { Log.e(TAG, "hb poll: " + t); }
                scheduleHeartbeat();
            }
            return START_STICKY;
        }
        if (ACTION_RESET_DAY.equals(action)) {
            doResetDay();
            if (!isEnabled(this)) {
                stopForeground(true);
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (ACTION_RESET_PKG.equals(action)) {
            resetUse((intent == null) ? "" : intent.getStringExtra("pkg"));
            if (!isEnabled(this)) {
                stopForeground(true);
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (ACTION_FOLD.equals(action)) {
            panelCollapsed = !panelCollapsed;
            refreshPanel();
            return START_STICKY;
        }
        if (ACTION_HIDE.equals(action)) {
            // 「关闭面板」= 把通知页那个「监控面板」开关一起关掉（不然两处状态不一致，
            // 下次进 App 又会被拉回来，看着像"点了没反应"）。监控/服务继续跑。
            AppRepo.setFlag(this, "panel_on", false);
            panelHidden = true;
            // 前台服务的通知只 cancel 会被系统顶回来，必须 stopForeground
            // （服务本身不退出，计时继续；守护进程 + Job 负责活命）
            stopForeground(true);
            Log.i(TAG, "panel hidden, monitor keeps running");
            return START_STICKY;
        }
        if (ACTION_RESUME.equals(action)) {
            // 只恢复计时，面板一直在
            setEnabled(true);
            panelHidden = false;
            // 恢复监控时清掉上一段，别让它跨过暂停期
            curPkg = "";
            since = 0;
            cpAt = 0;
            // 关键：内存里的 lastPollAt 也要清。不清的话，下一次 pollOnce 会看到
            // "距上次轮询过了 N 分钟" → 走空档补记，把【暂停期间】的用量又算回来
            // （实测：暂停 100 分钟、恢复瞬间补了 2186s，还顺手把 b 站顶超限冻了）。
            // prefs 里的 last_poll_at 由 setEnabled(true) 对齐到"现在"，管的是进程重启那条路。
            lastPollAt = 0;
            lastUserAct = 0;
            failN = 0;
            AppRepo.addLog(this, "监控已恢复（暂停期间不计时）");
            startForeground(2, panel());
            if (!AppRepo.flag(this, "panel_on", true)) {
                panelHidden = true;
                stopForeground(true);
            }
            startLoop();
            return START_STICKY;
        }
        if (ACTION_UNFREEZE.equals(action)) {
            String up = (intent == null) ? "" : intent.getStringExtra("pkg");
            if (up == null) up = "";
            if (!up.isEmpty()) {
                autoSus.remove(up);
                AppRepo.setAutoSus(this, autoSus);
                // 批量解冻时逐条写日志会把 200 行窗口刷满，这里 0.8 秒内合并成一条
                pendingRel.add(labelOf(up));
                handler.removeCallbacks(relLog);
                handler.postDelayed(relLog, 800);
            }
            refreshPanel();
            return START_STICKY;
        }
        if (ACTION_WIPE.equals(action)) {
            // 清内存 + 写空账（写的时候会先删掉盘上所有 tot:，并盖上今天的日期戳）
            today.clear();
            warned.clear();
            autoSus.clear();
            AppRepo.setWarned(this, new HashSet<String>());
            AppRepo.setAutoSus(this, new HashSet<String>());
            // 一键清除数据：手动冻结的记录一并清掉（下面还会全量解冻）
            // 先把「本机记录里认为冻着的」快照下来：下面的解冻只解 sys ∩ mine。
            // scanSuspended() 是全系统的，直接拿它去解会把别的工具冻的应用一起放开。
            final Set<String> mineFrozen = new HashSet<String>();
            try {
                mineFrozen.addAll(AppRepo.getHardSus(this));
                mineFrozen.addAll(AppRepo.getAutoSus(this));
                mineFrozen.addAll(AppRepo.getSuspended(this));
                mineFrozen.addAll(AppRepo.getTaskSus(this));
            } catch (Throwable ignored) {
            }
            if (!mineFrozen.isEmpty()) AppRepo.setHardSus(this, new HashSet<String>());
            AppRepo.setReleased(this, new HashSet<String>());
            AppRepo.clearLimitLocks(this);
            AppRepo.setSuspended(this, new HashSet<String>());     // 冻结记录
            AppRepo.setTaskSus(this, new HashSet<String>());       // 任务里冻结的
            AppRepo.clearAllLocked(this);                          // "几点被冻结"的时间戳
            // 只解「本机记录里认为冻着的」，别的东西冻的不碰；
            // 而且整段丢后台 —— scanSuspended 就要 1~2.5 秒，几十个 pm 再叠上去
            // 会把前台服务的启动宽限期吃光（ANR）。
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        java.util.Set<String> sys = AppRepo.scanSuspended();
                        java.util.Set<String> mine = new java.util.HashSet<String>();
                        for (String p : sys) {
                            if (!mineFrozen.contains(p)) continue;     // 只碰自己记过的
                            if (AppRepo.isWhitelisted(TrackerService.this, p)) continue;
                            if (AppRepo.isSystemApp(TrackerService.this, p)) continue;
                            mine.add(p);
                        }
                        java.util.Set<String> fail = AppRepo.unsuspendAllNow(mine);
                        if (!fail.isEmpty()) {
                            AppRepo.addUnfreezePending(TrackerService.this, fail);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "jiaji-wipe-unfreeze").start();
            curPkg = "";
            since = 0;
            cpAt = 0;
            stoppedPkg = "";
            stoppedPkgAt = 0;
            lastUserAct = 0;
            failN = 0;
            saveTotals();
            refreshPanel();
            AppRepo.addLog(this, "数据已清空（统计与标记）");
            Log.i(TAG, "wipe: memory + totals cleared");
            return START_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            cancelHeartbeat();
            // 「被我抓到了吧哼哼？」：某个应用额度已用超 80% 时暂停监控
            try {
                String fp = (curPkg == null) ? "" : curPkg;
                if (!fp.isEmpty() && !getPackageName().equals(fp)) {
                    int lim = AppRepo.getLimit(this, fp);
                    long used = AppRepo.todayUsed(this, fp) + pendingSec(System.currentTimeMillis());
                    if (lim > 0 && used * 100 >= lim * 60L * 80) {
                        AppRepo.giveAch(this, "caught");
                    }
                }
            } catch (Throwable ignored) {
            }
            // 停计时，但面板留着（按钮会变成"开启监控"）
            setEnabled(false);
            panelCollapsed = false;
            if (tick != null) handler.removeCallbacks(tick);
            tick = null;
            // 停之前先把还在跑的这一段结算掉再清空，否则恢复时会一次性把"暂停期间"全算进去
            // → 表现为"暂停后继续用还在计时，一开监控就被冻结"
            if (curPkg != null && !curPkg.isEmpty() && since > 0) {
                long d = pendingSec(System.currentTimeMillis());
                if (d > 0) {
                    Long v = today.get(curPkg);
                    today.put(curPkg, (v == null ? 0L : v) + d);
                }
            }
            curPkg = "";
            since = 0;
            cpAt = 0;
            // 同上：不清的话，"暂停 → 恢复"会被当成一次长空档补记回来
            lastPollAt = 0;
            lastUserAct = 0;
            failN = 0;
            AppRepo.addLog(this, "监控已暂停（暂停期间不计时）");
            // 停监控 = 任务也结束了：taskSus 不清会成孤儿（那批应用一直冻着）
            AppRepo.endTask(this, "停止监控");
            saveTotals();
            refreshPanel();
            return START_STICKY;
        }
        if (action != null && !ACTION_START.equals(action)) {
            Log.w(TAG, "未识别 action，忽略: " + action);
            return START_NOT_STICKY;
        }
        if (!AppRepo.isOnboarded(this)) {
            // 初启动没走完：不进入监控。计时、额度、冻结全都不做。
            Log.i(TAG, "not onboarded -> refuse to start");
            AppRepo.addLog(this, "监视未启动：初启动配置还没完成");
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        // 仅屏障模式：不该跑计时。老逻辑只靠界面按钮去 STOP，
        // sticky 重启 / 守护拉起时没人拦，于是 barrier 模式照样计时。
        boolean stopLike = ACTION_STOP.equals(action) || ACTION_WIPE.equals(action)
                || ACTION_RESET_DAY.equals(action) || ACTION_RESET_PKG.equals(action)
                || ACTION_HIDE.equals(action) || ACTION_FOLD.equals(action)
                || ACTION_UNFREEZE.equals(action);
        if ("barrier".equals(AppRepo.getRunMode(this)) && !stopLike) {
            Log.i(TAG, "barrier mode -> refuse tracking");
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (action == null && !isEnabled(this)) {
            // 系统 sticky 重启，但用户早就点了"停止" → 别再自己站起来
            Log.i(TAG, "sticky 重启但监视已关闭 -> 不再启动");
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean wasEnabled0 = isEnabled(this);
        setEnabled(true);
        panelHidden = false;
        // 开始监控时清掉上一段，别让它跨过上一轮
        curPkg = "";
        since = 0;
        cpAt = 0;
        // 从"暂停/停止"点「开启监控」进来的是 ACTION_START（不是 RESUME）：
        // 同样得清掉内存里的 lastPollAt，否则暂停那段的用量会被当成空档补记回来。
        if (!wasEnabled0) {
            lastPollAt = 0;
            AppRepo.addLog(this, "监控已开始（此前的暂停期间不计时）");
        }
        lastUserAct = 0;
        failN = 0;
        startForeground(2, panel());
        if (!AppRepo.flag(this, "panel_on", true)) {
            // 面板开关关着：启动时不要挂一个"不会更新"的旧面板
            panelHidden = true;
            stopForeground(true);
        }
        startLoop();
        try { startService(new Intent(this, GuardService.class)); } catch (Throwable ignored) {}
        bindGuard();
        scheduleJob();
        return START_STICKY;
    }

    /** 重置某应用（""=全部）的已用时长：落盘 + 清掉内存里的旧值，否则下一秒又写回去 */
    public void resetUse(String pkg) {
        String p = (pkg == null) ? "" : pkg.trim();
        boolean all = p.isEmpty();
        try {
            AppRepo.resetUse(this, p, all);
            if (all) {
                today.clear();
                warned.clear();
                autoSus.clear();
            } else {
                today.remove(p);
                warned.remove(p);
                autoSus.remove(p);
            }
            AppRepo.setAutoSus(this, autoSus);
            refreshPanel();
            AppRepo.addLog(this, "额度已重置：" + (all ? "全部" : labelOf(p)));
            Log.i(TAG, "reset use: " + (all ? "all" : p));
        } catch (Throwable t) {
            Log.e(TAG, "resetUse fail: " + t);
        }
    }

    /** 60 秒一次的保底心跳：系统冻结 handler 也能把进程叫回来补计时 */
    private void scheduleHeartbeat() {
        try {
            android.app.AlarmManager am =
                    (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(this, TrackerService.class);
            i.setAction(ACTION_HEARTBEAT);
            int f = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                f |= android.app.PendingIntent.FLAG_IMMUTABLE;
            }
            android.app.PendingIntent pi =
                    android.app.PendingIntent.getForegroundService(this, 7788, i, f);
            long at = System.currentTimeMillis() + 60000L;
            try {
                am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi);
            } catch (Throwable t) {
                am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    private void cancelHeartbeat() {
        try {
            android.app.AlarmManager am =
                    (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(this, TrackerService.class);
            i.setAction(ACTION_HEARTBEAT);
            int f = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                f |= android.app.PendingIntent.FLAG_IMMUTABLE;
            }
            android.app.PendingIntent pi =
                    android.app.PendingIntent.getForegroundService(this, 7788, i, f);
            am.cancel(pi);
        } catch (Throwable ignored) {
        }
    }

    private void startLoop() {
        if (tick != null) return;
        scheduleHeartbeat();
        tick = new Runnable() {
            @Override
            public void run() {
                try {
                    pollOnce();
                } catch (Throwable t) {
                    Log.e(TAG, "poll error: " + t);
                }
                handler.postDelayed(this, 1000);
            }
        };
        handler.post(tick);
    }
    // ---- 对外只读状态（权利通道用） ----
    /** 最后一次写进 route 的段起点（onDestroy 兜底时防重） */
    private long lastRouteSince = -1;
    private long lastPollAt = 0;
    private long susCheckAt = 0;
    private long cpAt = 0;                 // 上次"入账"的时刻（since 只用于显示本次停留，不动它）            // 上次轮询时刻（用来识别"循环被冻过"）
    private volatile boolean screenHold = false;   // 有应用持着"屏幕常亮"锁（在看视频/玩游戏）
    private volatile boolean mediaPlaying = false;
    private volatile boolean shizukuDown = false;   // Shizuku 掉线（焦点/冻结会失效）
    private int shFail = 0;                         // 连续读失败次数
    private boolean shEverOk = false;               // 本轮有没有成功读过 // 有媒体会话处于"播放中"（dumpsys media_session）

    public static volatile String sLabel = "";
    public static volatile String sPkg = "";
    public static volatile long sDwell = 0;
    public static volatile long sTotal = 0;
    /** 任务目标是否存在，上一次检查时间（checkTask 每秒跑，别每次都问 PackageManager） */
    private long taskPkgCheckAt = 0;
    /** 上次读前台失败的具体原因（窗口内无事件 / 刚退后台 / 异常），给排查用 */
    public static volatile String sHint = "";

    /** 面板是不是被"关闭面板"收起来了（排查用） */
    public static boolean panelHiddenNow() {
        return cur == null ? false : cur.panelHidden;
    }

    private static TrackerService cur;

    /** 当前这一段"还没入账"的秒数 */
    private long pendingSec(long now) {
        if (since <= 0) return 0;
        long base = cpAt > since ? cpAt : since;
        if (base > now) base = now;
        long d = (now - base) / 1000;
        return d > 0 ? d : 0;
    }

    /** 把"还没入账"的部分写进 today 并落盘；不动 since，所以"本次停留"照常显示 */
    // 冻结状态快照（后台线程刷，主线程只读）
    // 全量扫描结果（后台线程每 120s 刷一次）。改成 static：控制台切页要读它，
    // 以前控制台是自己同步跑一次 dumpsys package，把 UI 线程卡 1~2 秒。
    private static volatile java.util.Set<String> susCache = null;
    private static volatile long susCacheAt = 0;

    /** 最近一次全量扫描的系统冻结快照；没扫过返回 null */
    public static java.util.Set<String> susSnapshot() {
        long at = susCacheAt;
        if (at <= 0 || System.currentTimeMillis() - at > 300000L) return null;
        java.util.Set<String> s = susCache;
        return (s == null) ? null : new java.util.HashSet<String>(s);
    }
    private volatile boolean susBusy = false;
    /**
     * 冻结/解冻那一瞬会同时打 pm 操作和全量 dumpsys package，两者都抢 PackageManager 锁；
     * 外部插件（截屏/读前台）恰好在这时调用就会超时。这里给全量扫描一个 8 秒的退避窗口。
     * 时间戳放在 AppRepo（静态），这样经过通道（广播/HTTP）的手动冻结也能触发退避 ——
     * 原来它是本类的私有字段，doFreeze 那条路拿不到。
     * 注意：不要改 susCacheAt 来达到这个目的 —— 它同时是"缓存新鲜度"判据。
     */
    private static final long SCAN_BACKOFF_MS = 8000L;

    private void refreshSuspendedAsync() {
        if (susBusy) return;
        if (AppRepo.pmBackoffActive(SCAN_BACKOFF_MS)) return;
        if (System.currentTimeMillis() - susCacheAt < 120000L) return;
        susBusy = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    susCache = AppRepo.scanSuspended();
                    susCacheAt = System.currentTimeMillis();
                } catch (Throwable ignored) {
                } finally {
                    susBusy = false;
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private void checkpoint(long now) {
        long base = cpAt > since ? cpAt : since;
        if (base > now) base = now;
        long d = (now - base) / 1000L;
        if (curPkg != null && !curPkg.isEmpty()
                && !getPackageName().equals(curPkg) && d > 0) {
            Long v = today.get(curPkg);
            today.put(curPkg, (v == null ? 0L : v) + d);
        }
        // 只前进"整秒"那么远，余下的毫秒留到下一次，避免每 5 秒丢 0~1 秒
        if (d > 0) cpAt = base + d * 1000L;
        else if (cpAt < since) cpAt = since;
        // 把"最后一轮跑到的时刻"落盘：进程被杀后重启时靠它补空档（原来只在内存里，一杀就没了）
        getSharedPreferences(PREFS, 0).edit().putLong("last_poll_at", now).apply();
    }
    /**
     * 只把"还没入账的部分"结算到 ts（不落盘、不动 since）。
     * 空档分支用它把 [cpAt, lastPollAt] 这段先入账，再清 since ——
     * checkpoint 每 5 秒才走一次，不补这一下，每次空档都会白丢 0~5 秒。
     */
    private void settleTo(long ts) {
        if (curPkg == null || curPkg.isEmpty() || since <= 0) return;
        if (getPackageName().equals(curPkg)) return;
        long base = cpAt > since ? cpAt : since;
        if (ts <= base) return;
        long d = (ts - base) / 1000L;
        if (d <= 0) return;
        Long v = today.get(curPkg);
        today.put(curPkg, (v == null ? 0L : v) + d);
    }

    private long lastScrSyncAt = 0;
    private long lkSweepAt = 0;   // 额度锁到期扫描（小时级，5 分钟一次）

    private long todayStartMs() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** 补记结果 + 诊断字段（现场判断「少补」到底是不是息屏用的） */
    static final class BfRes {
        long sec = 0;            // 补回的秒数
        long screenSec = 0;      // 区间内亮屏秒数
        int events = 0;          // 扫到的事件条数
        boolean capped = false;  // 是否命中 30 分钟封顶
    }
    /**
     * 用 UsageStats 事件把一段被冻结的时间补算回来（返回补上的秒数）。
     * 结果先收进局部 Map（毫秒），最后一次性并进 into（也是毫秒）——
     * 后台线程调用时必须传临时 Map：直接写 today 会和主线程的
     * checkpoint / saveTotals（遍历 entrySet）撞车：ConcurrentModificationException 或丢更新。
     */
    private long backfillGapTo(long from, long to, Map<String, Long> into, BfRes out) {
        if (usm == null || to <= from || into == null) return 0;
        long accMs = 0;
        Map<String, Long> seg = new java.util.HashMap<String, Long>();
        // 这个 ROM 到底记不记「亮屏 / 息屏」事件：不记的话没法判断中间有没有睡过去
        boolean sawScreen = false;
        // 诊断用：区间内亮屏多少秒。判「空档 2929s 只补 1002s」到底是
        // 算法漏了，还是这 2929s 里本来就有 1900s 是息屏 —— 光看日志分不出来。
        long scrMs = 0;
        long onAt = from;          // 先按「区间开始时亮着」算，遇到第一条亮屏事件再纠正
        boolean firstScreen = false;
        try {
            // 区间开始那一刻「已经在前台」的应用：它的「切到前台」事件发生在 from 之前。
            // 只要一直没切走，区间内就一条事件都没有 —— 旧实现 cur 从空串开始，
            // 于是这种「一直在用同一个应用」的空档被整段判成 0（实测只补回空档的 20%）。
            String pre = lastFgBefore(from);
            UsageEvents ev = usm.queryEvents(from, to);
            if (ev == null) return 0;
            UsageEvents.Event e = new UsageEvents.Event();
            String cur = pre;
            long since2 = from;
            boolean any = false;
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                any = true;
                if (out != null) out.events++;
                int t = e.getEventType();
                String p = e.getPackageName();
                long ts = e.getTimeStamp();
                boolean fg = (t == UsageEvents.Event.MOVE_TO_FOREGROUND)
                        || (android.os.Build.VERSION.SDK_INT >= 29
                        && t == UsageEvents.Event.ACTIVITY_RESUMED);
                boolean bg = (t == UsageEvents.Event.MOVE_TO_BACKGROUND)
                        || (android.os.Build.VERSION.SDK_INT >= 29
                        && (t == UsageEvents.Event.ACTIVITY_STOPPED
                        || t == UsageEvents.Event.ACTIVITY_PAUSED));
                // 息屏必须切断，否则睡觉那几小时会被算成「在用最后一个应用」
                boolean screenOff = (t == UsageEvents.Event.SCREEN_NON_INTERACTIVE);
                boolean screenOnEv = (t == UsageEvents.Event.SCREEN_INTERACTIVE);
                if (screenOff || screenOnEv) {
                    sawScreen = true;
                    if (!firstScreen) {
                        firstScreen = true;
                        // 区间开始时其实是灭的（第一条屏幕事件是「亮屏」）→ 前面那段不算
                        if (screenOnEv) { onAt = -1; scrMs = 0; }
                    }
                    if (screenOff) {
                        if (onAt >= 0 && ts > onAt) scrMs += ts - onAt;
                        onAt = -1;
                    } else {
                        onAt = ts;
                    }
                }
                if (screenOff) {
                    if (!cur.isEmpty() && ts > since2) accMs += addSegTo(seg, cur, ts - since2);
                    cur = "";
                    since2 = ts;
                } else if (fg) {
                    if (!cur.isEmpty() && ts > since2) accMs += addSegTo(seg, cur, ts - since2);
                    // 判据必须和主循环（readForeground）一致：输入法、SystemUI（锁屏 / 通知栏）
                    // 都不是「应用使用」。以前这里只排除了自己和输入法，锁屏时段会被
                    // 记成 com.android.systemui 的使用时间 —— 该记的时候不记，不该记的记了。
                    cur = (isRealApp(p) && !getPackageName().equals(p)
                            && !isSystemUi(p) && !AppRepo.isIme(this, p)) ? p : "";
                    since2 = ts;
                } else if (bg && p != null && p.equals(cur)) {
                    if (ts > since2) accMs += addSegTo(seg, cur, ts - since2);
                    cur = "";
                    since2 = ts;
                }
            }
            if (!cur.isEmpty() && to > since2) accMs += addSegTo(seg, cur, to - since2);
            if (onAt >= 0 && to > onAt) scrMs += to - onAt;
            if (out != null) out.screenSec = scrMs / 1000L;
            if (!any && pre.isEmpty()) return 0;
        } catch (Throwable t) {
            return 0;
        }
        if (out != null) out.screenSec = scrMs / 1000L;
        // seg 里现在存的是毫秒：每段都先截成秒再累加会少记（碎段越多丢得越多），
        // 改成落账那一刻才取整。
        long totalMs = 0;
        for (Long v : seg.values()) totalMs += (v == null ? 0L : v);
        if (totalMs <= 0) return 0;
        if (!sawScreen && !romHasScreenEvent() && totalMs > 30L * 60L * 1000L) {
            // 只有确认「这台 ROM 压根不记亮灭屏事件」时才封顶。
            // 单纯「这个窗口里没有屏幕事件」不算 —— 长会话冻结就是那样，压了会少记一大截。
            long capSec = 30L * 60L;
            double k = (double) capSec / ((double) totalMs / 1000.0);
            Map<String, Long> scaled = new java.util.HashMap<String, Long>();
            for (Map.Entry<String, Long> en : seg.entrySet()) {
                long v = en.getValue() == null ? 0L : en.getValue();
                if (v > 0) scaled.put(en.getKey(), (long) (v * k));
            }
            seg = scaled;
            if (out != null) out.capped = true;
        }
        long fixedSec = 0;
        for (Map.Entry<String, Long> en : seg.entrySet()) {
            long v = en.getValue() == null ? 0L : en.getValue();
            if (v <= 0) continue;
            long sec = v / 1000L;
            if (sec <= 0) continue;
            fixedSec += sec;
            // 并入时保持毫秒：调用方最后会走 mergeSeg（毫秒→秒）落进 today，
            // 这里先取整的话调用方会把毫秒当秒再除一次，结果归零。
            Long old = into.get(en.getKey());
            into.put(en.getKey(), (old == null ? 0L : old) + v);
        }
        if (out != null) out.sec = fixedSec;
        return fixedSec;
    }


    // ---- 「这台 ROM 到底记不记亮灭屏事件」：一次探测，长期复用 ----
    // 修订 11.2：以前用「本窗口内有没有 SCREEN_* 事件」反推 ROM 能力，
    // 于是「冻结 2 小时、期间一直看同一个应用、屏幕常亮」这种窗口零事件，
    // 会被误判成 ROM 不支持 -> 补记被压到 30 分钟，正好打回上一轮刚修好的长会话。
    private boolean romHasScreenEvt = false;
    /** 连续探测「本 ROM 不记亮灭屏事件」的次数（>=3 后放宽到 1 小时一次） */
    private int romProbeMiss = 0;   // 一旦探到 true 就永久有效
    private long romScreenProbeAt = 0;
    /** status 里报一行，方便现场判断「补记封顶」到底会不会触发 */
    public static String sRomScreen = "?";

    private boolean romHasScreenEvent() {
        if (romHasScreenEvt) return true;
        long now = System.currentTimeMillis();
        // 真不记这类事件的 ROM（连续 3 次都没探到）：别每 5 分钟扫一遍当天事件流，
        // 直接拉到 1 小时。探到一次就永久缓存，不再进来。
        long iv = romProbeMiss >= 3 ? 3600000L : 300000L;
        if (now - romScreenProbeAt < iv) return false;
        romScreenProbeAt = now;
        try {
            // 别看"今天所有事件"：忙的时候几万条，binder 事务会被撑爆，
            // 抛出来又被 catch 成 false —— 于是这台 ROM 被永久误判成"不记亮灭屏"，
            // 之后每个长空档都被 30 分钟封顶（少记一大截）。改成最多看 6 小时，
            // 撑不住再退到 1 小时。
            int r = probeScreenEvents(now - 6L * 3600 * 1000L, now);
            if (r < 0) r = probeScreenEvents(now - 60L * 60 * 1000L, now);
            if (r > 0) {
                romHasScreenEvt = true;
                sRomScreen = "yes";
            }
        } catch (Throwable ignored) {
        }
        if (!romHasScreenEvt) {
            sRomScreen = "no";
            if (romProbeMiss < 99) romProbeMiss++;
        }
        return romHasScreenEvt;
    }
    /** 1 = 这段里有亮灭屏事件；0 = 没有；-1 = 查询失败（区间太大 / 被系统拦） */
    private int probeScreenEvents(long begin, long end) {
        try {
            UsageEvents ev = usm.queryEvents(begin, end);
            if (ev == null) return -1;
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                int t = e.getEventType();
                if (t == UsageEvents.Event.SCREEN_INTERACTIVE
                        || t == UsageEvents.Event.SCREEN_NON_INTERACTIVE) return 1;
            }
            return 0;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 把一个补记结果并进目标 Map（值用毫秒），返回并入的秒数 */
    private long mergeSeg(Map<String, Long> seg, Map<String, Long> into) {
        long total = 0;
        for (Map.Entry<String, Long> en : seg.entrySet()) {
            long ms = en.getValue() == null ? 0L : en.getValue();
            if (ms <= 0) continue;
            long sec = ms / 1000L;      // 累加用毫秒、落账才取整：以前每段都截断，碎段越多少记越多
            if (sec <= 0) continue;
            Long old = into.get(en.getKey());
            into.put(en.getKey(), (old == null ? 0L : old) + sec);
            total += sec;
        }
        return total;
    }

    /** 查 from 那一刻正在前台的应用（往前最多找 6 小时，取最后一条前台事件） */
    private String lastFgBefore(long from) {
        // 6 小时的事件区间在忙的时候可能几万条，能把 binder 事务撑爆
        // （TransactionTooLarge → 整个查询失败 → 空档开头那段没主人，白丢）。
        // 失败就退到 1 小时再试一次。
        String r = scanFgBefore(from - 6L * 3600 * 1000L, from);
        if (r == null) r = scanFgBefore(from - 60L * 60 * 1000L, from);
        return r == null ? "" : r;
    }
    /** 返回 null = 查询失败；"" = 这段里没有正在前台的应用 */
    private String scanFgBefore(long begin, long end) {
        String pre = "";
        try {
            UsageEvents ev = usm.queryEvents(begin, end);
            if (ev == null) return null;
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                int t = e.getEventType();
                String p = e.getPackageName();
                boolean fg = (t == UsageEvents.Event.MOVE_TO_FOREGROUND)
                        || (android.os.Build.VERSION.SDK_INT >= 29
                        && t == UsageEvents.Event.ACTIVITY_RESUMED);
                boolean bg = (t == UsageEvents.Event.MOVE_TO_BACKGROUND)
                        || (android.os.Build.VERSION.SDK_INT >= 29
                        && (t == UsageEvents.Event.ACTIVITY_STOPPED
                        || t == UsageEvents.Event.ACTIVITY_PAUSED));
                if (t == UsageEvents.Event.SCREEN_NON_INTERACTIVE) {
                    pre = "";
                } else if (fg) {
                    pre = (isRealApp(p) && !getPackageName().equals(p)) ? p : "";
                } else if (bg && p != null && p.equals(pre)) {
                    pre = "";
                }
            }
        } catch (Throwable ignored) {
            return null;
        }
        return pre;
    }

    /** 补记一段，按毫秒累加（落账时才取整）；返回累计毫秒 */
    private long addSegTo(Map<String, Long> into, String pkg, long ms) {
        if (pkg == null || pkg.isEmpty() || into == null || ms <= 0) return 0;
        Long v = into.get(pkg);
        into.put(pkg, (v == null ? 0L : v) + ms);
        return ms;
    }

    private void pollOnce() {
        checkDay();
        long now = System.currentTimeMillis();
        // 服务可能在息屏时被重启：之后再亮屏不一定收到 SCREEN_ON 广播，
        // 会一直当成"息屏"（表现为 foreground 一直是 -）。这里定期用系统状态校正。
        if (now - lkSweepAt > 300000L) {
            lkSweepAt = now;
            int nLk = AppRepo.clearExpiredLimitLocks(this);
            if (nLk > 0) AppRepo.addLog(this, "额度锁到期：自动解锁 " + nLk + " 个");
        }
        if (now - lastScrSyncAt > 3000) {
            lastScrSyncAt = now;
            try {
                PowerManager pm0 = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm0 != null) {
                    boolean sc = pm0.isInteractive();
                    if (sc && !screenOn) focusAt = 0;   // 刚亮屏：立刻重读一次焦点
                    screenOn = sc;
                }
            } catch (Throwable ignored) {
            }
        }

        // 异步刷新"窗口焦点 + 最后操作时间"（走 Shizuku，2 秒一次，不阻塞主循环）
        refreshFocusAsync();

        // 循环要是被系统冻过 / 卡过（两次轮询间隔远超 1 秒），这段空档不算使用时间：
        // 把"当前这段"的起点往后挪，而不是砍掉整段（上一版砍错，导致长会话只记 60 秒）
        if (lastPollAt > 0 && now - lastPollAt > 60000L) {
            final long gapFrom = lastPollAt;
            final long gapTo = now;
            final long gapSec = (gapTo - gapFrom) / 1000L;
            // 空档前最后一段先结算到 gapFrom：cpAt 每 5 秒才走一次，
            // 以前这里直接 since=0，把 [cpAt, lastPollAt] 整段吞了，每次空档固定丢 0~5 秒。
            // 只结算到 gapFrom —— 补记区间从 gapFrom+1000 起，不会双算。
            settleTo(gapFrom);
            // 被系统冻结过：用这段时间里的用量事件按时间戳补算，而不是白扔。
            // 这一步要扫事件（最多 6 小时）+ 找空档起点时的前台，放后台线程：
            // 以前跑在主线程，正好卡在"解冻后第一帧"，还会连带拖慢 enforceLimits。
            final long from0 = Math.max(gapFrom + 1000L, todayStartMs());
            if (gapTo - gapFrom <= 6L * 3600L * 1000L && from0 < gapTo) {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final Map<String, Long> tmp = new java.util.HashMap<String, Long>();
                            final BfRes r = new BfRes();
                            backfillGapTo(from0, gapTo, tmp, r);
                            handler.post(new Runnable() {
                                @Override
                                public void run() {
                                    try {
                                        if (r.sec > 0) {
                                            mergeSeg(tmp, today);
                                            AppRepo.addLog(TrackerService.this,
                                                    "空档补记 " + gapSec + "s（亮屏 " + r.screenSec
                                                            + "s｜事件 " + r.events + " 条"
                                                            + (r.capped ? "｜已封顶" : "")
                                                            + "）内的 " + r.sec + "s");
                                            saveTotals();
                                        } else {
                                            AppRepo.bumpStop(TrackerService.this, "gap", gapSec);
                                            AppRepo.addLog(TrackerService.this,
                                                    "轮询空档 " + gapSec + "s（亮屏 " + r.screenSec
                                                            + "s｜事件 " + r.events
                                                            + " 条，无可用事件，不计入）");
                                        }
                                    } catch (Throwable ignored) {
                                    }
                                }
                            });
                        } catch (Throwable ignored) {
                        }
                    }
                }, "jiaji-gap-backfill").start();
            } else {
                AppRepo.bumpStop(this, "gap", gapSec);
                AppRepo.addLog(this, "轮询空档 " + gapSec + "s（超过 6 小时，不计入）");
            }
            // 补记已覆盖空档，当前段从现在重新开始，避免和 pendingSec 双算
            curPkg = "";
            since = 0;
            cpAt = 0;
        }
        lastPollAt = now;
        int nts = AppRepo.getNoTouchSec(this);
        boolean noTouch = (nts > 0 && lastUserAct > 0
                && (SystemClock.uptimeMillis() - lastUserAct) > nts * 1000L);
        // Shizuku 掉线 / 从没读到过"最后操作时间"：差值不可信，不能判"人走了"
        if (shizukuDown || lastUserAct <= 0) noTouch = false;
        // A 方案：正在放声音（视频/音乐/直播），或前台应用自己申请了"屏幕常亮"→
        // 判定为"人在看"，不做"无操作停表"
        if (noTouch && isMediaPlaying()) noTouch = false;
        // 游戏豁免：游戏的音频多走 OpenSL ES（上面那些信号全读不到），
        // 看剧情 / 挂机 / 等队友时很容易被"无操作"误停表。
        // 默认豁免（可在 设置 → 监控机 里关掉）
        if (noTouch && AppRepo.gameKeep(this) && !curPkg.isEmpty()
                && AppRepo.isGamePkg(this, curPkg)) {
            noTouch = false;
        }

        String pkg;
        if (!screenOn || noTouch) {
            pkg = "";                       // 息屏 / 长时间没人操作 → 停表
        } else {
            pkg = readForeground(now);
            // Shizuku 掉了 / 焦点读失败时 focusPkg 是"过期数据"：超过 30 秒就不采信
            if (System.currentTimeMillis() - focusAt > FOCUS_STALE_MS) focusPkg = "";
            // 焦点只在 UsageStats 读不到时才兜底；读到了就以用量事件为准
            // （以前是无条件用焦点覆盖，dumpsys 给 null 时会一直停在旧应用）
            if (pkg.isEmpty()) {
                if (AppRepo.isFocusCheck(this) && focusPkg != null && !focusPkg.isEmpty()) {
                    if (focusPkg.equals(pendingFocus)) {
                        pkg = focusPkg;
                        pendingFocus = "";
                    } else {
                        pendingFocus = focusPkg;
                    }
                }
            } else {
                pendingFocus = "";
            }
        }
        if (pkg == null) pkg = "";
        // 这一轮 UsageStats 有没有给出前台（bilibili 这类播放时会误发退后台事件）
        final boolean rawEmpty = pkg.isEmpty();
        // 停表统计：这一秒是谁在让表停
        int whyNow = 0;
        if (!screenOn) whyNow = 1;                     // 息屏
        else if (noTouch) whyNow = 2;                  // 长时间没操作
        if (whyNow != 0) {
            if (stWhy == 0) stTime = now;
            stWhy = whyNow;
        } else if (stWhy != 0) {
            long sd = (now - stTime) / 1000;
            if (sd > 0) {
                AppRepo.bumpStop(this, stWhy == 1 ? "screen"
                        : (stWhy == 2 ? "notouch" : "nofg"), sd);
                Log.i(TAG, "停表结束：原因=" + stWhy + " 时长=" + sd + "s");
            }
            stWhy = 0;
        }
        boolean selfFg = getPackageName().equals(pkg);   // 自己的界面：显示名字但停表
        if (selfFg) pkg = getPackageName();


        // 只有"屏幕亮着、人还在"才允许沿用上一次的应用。
        // 以前这里没判 screenOn，息屏后 pkg 会被改回 curPkg → 整夜继续计时。
        // 注意：这里已经没有 failN 门槛了（原来那半截 (failN < 120 || !noTouch)
        // 在本条件成立时恒为真，是死代码，删掉免得误读）
        // 「确实离开了」的判据要加上焦点：小红书 / B 站在视频、预览页切换时
        // 会频繁误发一条 MOVE_TO_BACKGROUND，只凭 stoppedPkg 会把正常使用判成离开，
        // 表现就是「开始计时 1~2 秒 → 无前台」反复抖。
        // 只要窗口焦点还是它（focusPkg == curPkg），就当误报，照旧沿用。
        boolean justLeft = !curPkg.isEmpty() && curPkg.equals(stoppedPkg)
                && (now - stoppedPkgAt < 60000L)
                && focusPkg != null && !focusPkg.isEmpty()
                && !focusPkg.equals(curPkg);
        if (screenOn && !noTouch && pkg.isEmpty() && !curPkg.isEmpty() && !justLeft) {
            // 读不到就沿用上一次并继续计时。
            // 原来只给 2 分钟（120 次）缓冲，结果 Shizuku 掉线 / 系统一时读不到的时候
            // 整段会被判成"人走了"（凌晨那次就丢了 16 分钟）。
            // 现在：只要屏幕还亮着、也没触发"无操作停表"（=人还在操作/在看），就一直沿用。
            failN++;
            pkg = curPkg;
            if (failN % 300 == 0) {
                AppRepo.addLog(this, "读前台失败 " + failN + "s，仍按上一轮（"
                        + labelOf(curPkg) + "）继续计时");
            }
        } else if (pkg.isEmpty()) {
            // 息屏 / 无操作时 pkg 本来就该是空（这是"停表"，不是"读不到"）。
            // 以前这里无条件 failN++，于是整夜息屏每 5 分钟刷一条
            // "读前台暂时失败 300s（继续按上一次计时）"，看起来像全是故障。
            if (screenOn && !noTouch) failN++;
        } else {
            failN = 0;
        }
        // 只有"连续 5 秒都读不到、而且连上一次的应用也沿用不上"才算停表；
        // 单帧误报（B 站视频播放时经常发一条退后台事件）不再打断计时
        if (whyNow == 0 && rawEmpty && pkg.isEmpty() && failN >= 5) whyNow = 3;
        if (!pkg.equals(curPkg)) {
            // 防抖：新前台必须"连续两次都读到"才算真切换。
            // 以前一闪就换（系统界面/焦点校正抖一下），since 被重置，
            // 表现就是"本次停留从来超不过几分钟"，其实人一直在用同一个应用。
            if (!pkg.equals(pendingPkg)) {
                pendingPkg = pkg;
                pkg = curPkg;                    // 这一秒仍按原来的算
            } else {
                pendingPkg = "";
                // 结算上一段
                if (!curPkg.isEmpty() && since > 0) {
                    long d = pendingSec(now);    // 只补"还没入账"的部分，不会双算
                    if (d > 0) {
                        Long v = today.get(curPkg);
                        today.put(curPkg, (v == null ? 0L : v) + d);
                    }
                    // 诊断：记下"上一段到底停留了多久"
                    AppRepo.bumpDwell(this, (now - since) / 1000, labelOf(curPkg));
                    AppRepo.addLog(this, "切换：" + labelOf(curPkg) + "（停留 "
                            + ((now - since) / 1000) + "s）→ "
                            + (pkg.isEmpty() ? "无前台" : labelOf(pkg)));
                    // route 通道的数据源：每段停留的起点与时长（log 只记"发生过"，这里记"多久"）
                    // 用整段 (now - since)，不能用 d：d 只是"还没入账"的余数
                    // （每 5 秒结算一次，所以 d 通常只有几秒）。和日志里的"停留 Ns"保持一致。
                    long seg = (now - since) / 1000L;
                    if (seg > 0) {
                        AppRepo.addRoute(this, since, curPkg, seg);
                        lastRouteSince = since;      // 防止 onDestroy 把同一段再写一遍
                    }
                }
            // 「蓟县！！」：离开时剩余额度只剩 2% 以内
            try {
                if (!curPkg.isEmpty() && !getPackageName().equals(curPkg)) {
                    int lim = AppRepo.getLimit(this, curPkg);
                    long used = today.containsKey(curPkg) ? today.get(curPkg) : 0L;
                    // 必须是"还没到 100%（没被冻）就自己退出来"才算；
                    // 被冻结之后才退出不算（额度已经用光，没什么可"极限"的）
                    if (lim > 0 && used < lim * 60L && used * 50 >= lim * 60L * 49) {
                        AppRepo.giveAch(this, "extreme");
                    }
                }
            } catch (Throwable ignored) {
            }
                curPkg = pkg;
                // 读不到前台（Shizuku 掉了 / 无焦点）→ since 归零，别空转计时
                since = (pkg.isEmpty() || getPackageName().equals(pkg)) ? 0 : now;
                cpAt = since;                        // 新一段的入账起点
            }
        } else {
            pendingPkg = "";
        }

        // 停表 / 恢复都留证据：事后能在控制台日志里看到"几点断的、为什么"
        boolean nowCounting = !curPkg.isEmpty() && since > 0;
        if (nowCounting != counting) {
            if (nowCounting) {
                counting = true;
                AppRepo.addLog(this, "开始计时：" + labelOf(curPkg));
            } else {
                counting = false;
                String whyStop;
                if (!screenOn) whyStop = "息屏";
                else if (noTouch) whyStop = "无操作超时";
                else if (getPackageName().equals(curPkg)) whyStop = "回到家机锁";
                else if (curPkg.isEmpty()) {
                    whyStop = "读不到前台（failN=" + failN + " since="
                            + (since > 0 ? ((now - since) / 1000) + "s" : "0")
                            + " screen=" + screenOn + " noTouch=" + noTouch
                            + " focus=" + ((focusPkg == null || focusPkg.isEmpty())
                                    ? "-" : focusPkg)
                            + "｜" + dbgHint + "）";
                }
                else whyStop = "其他";
                // curPkg 空 + since=0 = 还没开始计时（服务刚起来 / 刚结算完），
                // 这时候记"停表"纯属噪声
                if (!(since == 0 && (curPkg == null || curPkg.isEmpty()))) {
                    AppRepo.addLog(this, "停表：" + whyStop);
                }
            }
        }

        long dwell = since > 0 ? (now - since) / 1000 : 0;      // 本次停留（完整一段，不清零）
        long total = (today.containsKey(curPkg) ? today.get(curPkg) : 0L)
                + pendingSec(now);                             // 总时长（已入账 + 还没入账）
        String label = labelOf(curPkg);

        sHint = (dbgHint == null) ? "" : dbgHint;
        saveState(label, curPkg, dwell, total);

        ticks++;
        lastLabel = label;
        lastDwell = dwell;
        lastTotal = total;
        sLabel = label;
        sPkg = curPkg;
        sDwell = dwell;
        sTotal = total;
        refreshPanel();
        enforceLimits();
        checkTask();
        checkWarn();
        // 每 5 秒把"当前这一段"结算进 today 并落盘。
        // 否则进程被系统杀掉时，整个会话（可能几十分钟）都会丢 —— 只有切应用/停表时才结算
        if (ticks % 5 == 0) {
            checkpoint(now);          // 只动入账点，不动 since
            saveTotals();
        }
        if (ticks % 30 == 0) {
            Log.i(TAG, "状态快照 pkg=" + curPkg + " focus=" + focusPkg
                    + " noTouch=" + noTouch + " playing=" + isMediaPlaying()
                    + " failN=" + failN + " 计时中=" + (since > 0));
        }
        if (ticks % 5 == 0) {
            Log.i(TAG, "前台=" + label + "(" + curPkg + ") 停留=" + dwell + "s 今日=" + total + "s");
        }
    }

    /** Shizuku 掉线/恢复：掉线时提示一次，恢复时再说一声 */
    private void markShizuku(boolean ok) {
        if (ok) {
            shFail = 0;
            boolean wasDown = shizukuDown;
            shizukuDown = false;
            if (wasDown) {
                AppRepo.addLog(this, "Shizuku 已恢复");
                eventNotif("Shizuku 已恢复", "冻结解冻继续生效");
                notice = "";
                noticeUntil = 0;
                refreshPanel();
                retryPendingFreeze();          // 把"该冻却没冻上"的补上
            }
            shEverOk = true;
            return;
        }
        shFail++;
        if (shFail < 5 || shizukuDown) return;      // 连续 5 次（约 20 秒）才算掉线
        shizukuDown = true;
        AppRepo.addLog(this, "Shizuku 掉线：焦点校正 / 冻结解冻已失效");
        eventNotif("Shizuku 掉线", "焦点校正 / 冻结解冻已失效，请重新打开 Shizuku");
        refreshPanel();                             // 黄字常驻（由 refreshPanel 兜着显示）
    }

    /** 每个包上次补冻尝试时间（防抖：120 秒内不重复） */
    private final java.util.HashMap<String, Long> retryAt =
            new java.util.HashMap<String, Long>();

    /**
     * Shizuku 恢复后补冻：只补"额度仍超、且系统里没冻着"的，
     * 不去碰"意外解冻→重置额度"的结果（重置后 used < limit，条件不成立）。
     */
    private void retryPendingFreeze() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    java.util.Set<String> sus = AppRepo.getSuspended(TrackerService.this);
                    for (String[] row : AppRepo.limitedApps(TrackerService.this)) {
                        final String p = row[1];
                        int lim = AppRepo.getLimit(TrackerService.this, p);
                        if (lim <= 0) continue;
                        // 白名单绝对不动：这条补冻路径以前没判白名单，
                        // 白名单应用一旦被设了额度又超额，Shizuku 恢复后会被真的冻结。
                        if (AppRepo.isWhitelisted(TrackerService.this, p)) continue;
                        long used = AppRepo.todayUsed(TrackerService.this, p);
                        if (used < lim * 60L) continue;        // 没超（含已重置额度）
                        if (sus.contains(p)) continue;         // 已经冻着
                        long now = System.currentTimeMillis();
                        Long last = retryAt.get(p);
                        if (last != null && now - last < 120000L) continue;   // 防抖
                        retryAt.put(p, now);
                        // 冻结 + 改集合都走主线程回调：
                        // 以前直接在后台线程 autoSus.add，会和 checkDay / enforceLimits 并发改同一个 HashSet
                        AppRepo.freezeAsync(p, new AppRepo.FreezeCb() {
                            @Override
                            public void done(boolean ok, String raw) {
                                if (!ok) {
                                    AppRepo.addLog(TrackerService.this, "补冻失败：" + p + " " + raw);
                                    return;
                                }
                                autoSus.add(p);
                                AppRepo.setAutoSus(TrackerService.this, autoSus);
                                AppRepo.addSuspended(TrackerService.this, p);
                                AppRepo.markLocked(TrackerService.this, p);
                                AppRepo.addLog(TrackerService.this, "恢复后补冻：" + p);
                            }
                        });
                    }
                } catch (Throwable t) {
                    AppRepo.addLog(TrackerService.this, "补冻异常：" + t);
                }
            }
        }).start();
    }

    /** pm suspend 的执行结果算不算成功（成功通常没有输出） */
    /** 单一真源：所有"pm 成功/失败"判断都走 AppRepo.pmOk（含 EXEC_TIMEOUT） */
    private static boolean suspendOk(String r) {
        return AppRepo.pmOk(r);
    }

    /** 异步读"当前焦点窗口"和"最后一次操作时间"（都要走 Shizuku） */
    /**
     * 有没有"在放东西"：1) 音频流活跃（本地 API，看视频/听歌/直播基本全覆盖）
     * 2) 有应用持着 SCREEN_BRIGHT/DIM 锁（要带 WorkSource，才算某个应用申请了常亮）
     * 3) 有媒体会话处于播放中（能区分"暂停"，静音播放也能识别）
     */
    private boolean isMediaPlaying() {
        try {
            android.media.AudioManager am = (android.media.AudioManager)
                    getSystemService(AUDIO_SERVICE);
            if (am != null) {
                if (am.isMusicActive()) return true;
                // 更广的信号：任何"正在播放"的音频流（ExoPlayer / AudioTrack，
                // B 站这种视频、以及一部分游戏音效都在这里，isMusicActive 读不到）
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    java.util.List<android.media.AudioPlaybackConfiguration> l =
                            am.getActivePlaybackConfigurations();
                    if (l != null) {
                        for (android.media.AudioPlaybackConfiguration p : l) {
                            if (p == null) continue;
                            // isActive() 是隐藏 API，反射调（失败就当"没在放"，不会误判）
                            try {
                                Object r = p.getClass().getMethod("isActive").invoke(p);
                                if (Boolean.TRUE.equals(r)) return true;
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return screenHold || mediaPlaying;
    }

    private void refreshFocusAsync() {
        if (focusBusy) return;
        // 30~40 秒，带抖动：固定节拍容易和外部定时任务（巡检 / 截图工作流）长期同相位，
        // 一旦撞上就一直撞。抖动后争用被打散。
        // 息屏时不计时，也就没必要每 30 秒问一次前台是谁：拉到 5 分钟。
        // 夜里 8 小时从「约 1440 次」降到「约 96 次」，亮屏时下面 pollOnce 会立刻把 focusAt 归零。
        long ivNow = screenOn ? focusIv : 300000L;
        if (System.currentTimeMillis() - focusAt < ivNow) return;
        focusBusy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    // 省 Shizuku：dumpsys power 只跑一次；本地已确认有音频在放就不查 media_session
                    boolean musicNow = false;
                    try {
                        android.media.AudioManager am0 = (android.media.AudioManager)
                                getSystemService(AUDIO_SERVICE);
                        musicNow = am0 != null && am0.isMusicActive();
                    } catch (Throwable ignored) {
                    }
                    // Shizuku 只有一条线，跟外部插件（截屏 / 读前台 / 读用量）抢的是同一个 shell。
                    // 所以这里只保留每轮都需要的两条，另两条重查询按轮次降频：
                    //   dumpsys activity activities 输出巨大，只当 window 焦点读不出来时校准；
                    //   dumpsys media_session 也不是每轮都必须（本地 isMusicActive 已能兜住"在放歌"）。
                    int seq;
                    synchronized (TrackerService.this) {
                        seq = focusSeq++;
                    }
                    StringBuilder cmd = new StringBuilder("echo jiaji_ok;");
                    cmd.append(" dumpsys window | grep -m1 mCurrentFocus;");
                    // 自适应：平时 1/3 轮就够；但一旦 window 焦点读不出来（focusPkg 为空），
                    // 说明正处在需要兜底的场景，这时每轮都查，别让兜底反而变慢。
                    if (seq % 3 == 0 || focusPkg.isEmpty()) {
                        cmd.append(" dumpsys activity activities | grep -m1 mResumedActivity;");
                    }
                    cmd.append(" dumpsys power | grep -E ")
                            .append("'mLastUserActivityTime|SCREEN_BRIGHT_WAKE_LOCK|SCREEN_DIM_WAKE_LOCK';");
                    // 和 activity 的 %3==0 错开：保证两条重查询永不落在同一轮
                    if (!musicNow && seq % 3 == 1) {
                        cmd.append(" dumpsys media_session | grep PlaybackState;");
                    }
                    String out = ShizukuBridge.shellRun(cmd.toString());
                    screenHold = false;
                    mediaPlaying = false;
                    boolean shOk = out != null && out.contains("jiaji_ok");
                    markShizuku(shOk);
                    if (out != null) {
                        for (String line : out.split("\n")) {
                            String s = line.trim();
                            // 屏幕常亮锁：只有带 WorkSource（=某个应用申请的）才算
                            if ((s.contains("SCREEN_BRIGHT_WAKE_LOCK")
                                    || s.contains("SCREEN_DIM_WAKE_LOCK"))
                                    && s.contains("ws=WorkSource")) {
                                screenHold = true;
                            }
                            // 媒体会话：state=3(PLAYING) / 4 / 5 / 6(BUFFERING) / 8(CONNECTING)
                            // 才算"在放"。2=PAUSED、0=NONE、1=STOPPED 都不算（能区分暂停）
                            if (s.contains("PlaybackState")) {
                                for (int si = s.indexOf("state="); si >= 0;
                                        si = s.indexOf("state=", si + 1)) {
                                    int sj = si + 6;
                                    if (sj >= s.length()
                                            || !Character.isDigit(s.charAt(sj))) continue;
                                    int sk = sj;
                                    while (sk < s.length()
                                            && Character.isDigit(s.charAt(sk))) sk++;
                                    int st = 0;
                                    try {
                                        st = Integer.parseInt(s.substring(sj, sk));
                                    } catch (Throwable ignored) {
                                    }
                                    if (st == 3 || st == 4 || st == 5 || st == 6 || st == 8) {
                                        mediaPlaying = true;
                                    }
                                    break;
                                }
                            }
                            int fi = s.indexOf("mCurrentFocus=");
                            if (fi >= 0) {
                                int u = s.indexOf(" u0 ", fi);
                                if (u < 0) {
                                    // mCurrentFocus=null / 格式不认 -> 明确置空，绝不沿用上一次
                                    focusPkg = "";
                                } else if (u >= 0) {
                                    String rest = s.substring(u + 4).trim();
                                    int j = rest.indexOf('/');
                                    if (j > 0) rest = rest.substring(0, j);
                                    int k = rest.indexOf('}');
                                    if (k > 0) rest = rest.substring(0, k);
                                    String fp = rest.trim();
                                    // 只认"真应用"：通知栏/状态栏/输入法这些窗口名不能算
                                    if (isRealApp(fp) && !getPackageName().equals(fp)) focusPkg = fp;
                                    else focusPkg = "";
                                }
                            }
                            // window 的 mCurrentFocus 在部分 ROM 上会长期为空/滞后，
                            // 再用 activity 的 mResumedActivity 兜一次（只在上面没拿到时用）
                            int ri = s.indexOf("mResumedActivity");
                            if (ri >= 0 && (focusPkg == null || focusPkg.isEmpty())) {
                                int ru = s.indexOf(" u0 ", ri);
                                if (ru >= 0) {
                                    String rest = s.substring(ru + 4).trim();
                                    int rj = rest.indexOf('/');
                                    if (rj > 0) rest = rest.substring(0, rj);
                                    int rk = rest.indexOf('}');
                                    if (rk > 0) rest = rest.substring(0, rk);
                                    String rp = rest.trim();
                                    if (isRealApp(rp) && !getPackageName().equals(rp)) focusPkg = rp;
                                }
                            }
                            int li = s.indexOf("mLastUserActivityTime");
                            if (li >= 0) {
                                int eq = s.indexOf('=', li);
                                if (eq > 0) {
                                    String num = s.substring(eq + 1).trim();
                                    int sp = num.indexOf(' ');
                                    if (sp > 0) num = num.substring(0, sp);
                                    try {
                                        lastUserAct = Long.parseLong(num);
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable t) {
                    markShizuku(false);
                }
                focusAt = System.currentTimeMillis();
                focusIv = FOCUS_IV_MIN
                        + (long) (Math.random() * (FOCUS_IV_MAX - FOCUS_IV_MIN));
                focusBusy = false;
            }
        }).start();
    }

    /**
     * 找"当前正在前台"的包名。
     * 关键：不仅看 RESUMED，还看 PAUSED/STOPPED —— 否则小窗关掉后我们会一直给那个应用计时。
     */
    private String readForeground(long now) {
        if (usm == null) return "";
        try {
            String last = "";            // 最后一个"真应用进入前台"的
            String evtPkg = "";          // 最后一条事件属于谁
            int evtType = 0;             // 1=进前台 2=退后台
            boolean any = false;
            UsageEvents ev = usm.queryEvents(now - 10 * 60 * 1000L, now);
            if (ev != null) {
                UsageEvents.Event e = new UsageEvents.Event();
                while (ev.hasNextEvent()) {
                    ev.getNextEvent(e);
                    any = true;
                    int t = e.getEventType();
                    String p = e.getPackageName();
                    if (t == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                        if (p != null && p.equals(stoppedPkg)) stoppedPkg = "";
                        // 只认"真应用"：输入法 / 桌面 / 系统界面 / 自己 都不算前台
                        // 只认"真应用"：输入法 / 通知栏（SystemUI）不算前台。
                        // 但桌面和自己要算 —— 以前把这两个也排除掉，于是
                        // "微信 → 回桌面"时最后一条事件是桌面的 FOREGROUND，
                        // last 却还是微信，函数照样 return last，表现就是
                        // 退到桌面 / 进了家机锁，面板依然显示微信并继续计时。
                        if (isRealApp(p) && !AppRepo.isIme(this, p) && !isSystemUi(p)) {
                            last = p;
                        }
                        evtType = 1;
                        evtPkg = (p == null) ? "" : p;
                    } else if (t == UsageEvents.Event.MOVE_TO_BACKGROUND
                            || t == UsageEvents.Event.ACTIVITY_STOPPED) {
                        // ACTIVITY_STOPPED 比 MOVE_TO_BACKGROUND 更"贴近退出"（小窗被直接关掉时
                        // 有些 ROM 不发 BACKGROUND，但会发 STOPPED）。纯本地事件，不花 Shizuku。
                        evtType = 2;
                        evtPkg = (p == null) ? "" : p;
                    }
                }
            }
            if (last != null && !last.isEmpty()) {
                // 只有"窗口里最后一条事件正好是它自己退到后台"才算离开。
                // 老写法是"集合里出现过退后台"→游戏切场景/弹系统窗抖一下就被误判成
                // "它已经退出了"，之后一直返回空，直到那条事件滚出 10 分钟窗口
                // —— 表现就是"每隔一两分钟重新开始计时"、计时缺斤少两。
                if (evtType == 2 && evtPkg != null && evtPkg.equals(last)) {
                    stoppedPkg = last;
                    stoppedPkgAt = now;
                    dbgHint = "最后一条事件是它退后台(" + last + ")";
                    return "";
                }
                dbgHint = "";
                return last;
            }

            // last 为空有两种情况：① 窗口内一条事件都没有 ② 只有"非真应用"（下拉通知栏 =
            // 系统界面）在前台。两种都退回 lastTimeUsed 找最近使用的真应用，
            // 免得面板一拉下来就显示"Stopped"（其实一直在计时）
            if (last == null || last.isEmpty()) {
                //窗口内一条事件都没有：退回 lastTimeUsed；但如果是"我们认定已停止"的那个，就不算
                List<UsageStats> list = usm.queryUsageStats(
                        UsageStatsManager.INTERVAL_DAILY, now - 6 * 3600 * 1000L, now);
                if (list != null && !list.isEmpty()) {
                    UsageStats best = null;
                    for (UsageStats s : list) {
                        String sn = s.getPackageName();
                        // 输入法 / 系统界面 / 自己 不参与"谁在前台"的竞争（桌面是参与的，见 ARCH 第 12 条）
                        if (!isRealApp(sn) || getPackageName().equals(sn)
                                || AppRepo.isIme(this, sn)) continue;
                        if (best == null || s.getLastTimeUsed() > best.getLastTimeUsed()) best = s;
                    }
                    if (best != null) {
                        String b = best.getPackageName();
                        // stoppedPkg 只认 60 秒内的：一次误判不能把计时永久掐死
                        if (b != null && b.equals(stoppedPkg)
                                && now - stoppedPkgAt < 60000L) {
                            dbgHint = "近一分钟内刚看到它退后台(" + b + ")";
                            return "";
                        }
                        return (b == null) ? "" : b;
                    }
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "readForeground error: " + t);
            dbgHint = "读前台异常: " + t;
        }
        if (dbgHint == null || dbgHint.isEmpty()) dbgHint = "窗口内没有可用记录";
        return "";
    }

    private String labelOf(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "-";
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = pm.getApplicationLabel(ai);
            if (l != null) return l.toString();
        } catch (Throwable ignored) {}
        return pkg;
    }

    private void saveState(String label, String pkg, long dwell, long total) {
        SharedPreferences.Editor e = getSharedPreferences(PREFS, 0).edit();
        e.putString("cur_label", label);
        e.putString("cur_pkg", pkg == null ? "" : pkg);
        e.putLong("cur_dwell", dwell);
        e.putLong("cur_total", total);
        e.putLong("updated", System.currentTimeMillis());
        e.apply();
    }

    private static String mmss(long s) {
        return String.format(Locale.getDefault(), "%02d:%02d", s / 60, s % 60);
    }

    /** 通知栏面板：常态=信息+三个键，折叠后只留信息 */
    private Notification panel() {
        boolean lost = curPkg == null || curPkg.isEmpty();
        String cur;
        if (!lost) {
            cur = "当前前台：" + (lastLabel == null || lastLabel.isEmpty() ? "—" : lastLabel);
        } else if (!isEnabled(this)) {
            cur = "已停止（未监控）";                 // 真的是没在监控
        } else {
            cur = "当前前台：—（暂时读不到）";        // 监视在跑，只是这一下读不到
        }
        boolean alive = isEnabled(this) && tick != null;   // 只看"到底有没有在跑"
        boolean on = isEnabled(this);

        RemoteViews rv = new RemoteViews(getPackageName(), R.layout.panel);
        rv.setTextViewText(R.id.p_cur, cur);
        rv.setImageViewBitmap(R.id.p_dot, dotBmp(alive));
        rv.setImageViewBitmap(R.id.p_icon, iconBmp());
        rv.setTextViewText(R.id.p_dwell, "本次停留：" + hms(lastDwell));
        rv.setTextViewText(R.id.p_total, "总使用时长：" + hms(lastTotal));

        // 折叠：只把那一排键收起来
        int more = panelCollapsed ? android.view.View.GONE : android.view.View.VISIBLE;
        rv.setViewVisibility(R.id.p_actions, more);
        rv.setTextViewText(R.id.p_fold, panelCollapsed ? "∨" : "∧");
        rv.setTextViewText(R.id.p_stop, on ? "停止监控" : "开启监控");

        int lim = (curPkg == null || curPkg.isEmpty()) ? 0 : AppRepo.getLimit(this, curPkg);
        int qvis = (lim > 0 && !panelCollapsed)
                ? android.view.View.VISIBLE : android.view.View.GONE;
        rv.setViewVisibility(R.id.p_quota, qvis);
        rv.setViewVisibility(R.id.p_bar, qvis);
        rv.setViewVisibility(R.id.p_pct, qvis);
        if (lim > 0) {
            long cap = lim * 60L;
            int pct = cap <= 0 ? 0 : (int) Math.min(100, lastTotal * 100 / cap);
            rv.setTextViewText(R.id.p_quota, "额度：" + hms(lastTotal) + "/" + hms(cap));
            rv.setProgressBar(R.id.p_bar, 100, pct, false);
            rv.setTextViewText(R.id.p_pct, pct + "%");
        } else {
            rv.setTextViewText(R.id.p_quota, "额度：∞");
        }

        if (shizukuDown) {
            // Shizuku 掉线：黄字常驻，恢复了才消失
            rv.setViewVisibility(R.id.p_notice, android.view.View.VISIBLE);
            rv.setTextViewText(R.id.p_notice, "⚠ Shizuku 掉线：焦点校正 / 冻结解冻已失效");
        } else if (notice != null && !notice.isEmpty()
                && System.currentTimeMillis() < noticeUntil) {
            rv.setViewVisibility(R.id.p_notice, android.view.View.VISIBLE);
            rv.setTextViewText(R.id.p_notice, notice);
        } else {
            rv.setViewVisibility(R.id.p_notice, android.view.View.GONE);
        }

        int f2 = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pOpen = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), f2);
        PendingIntent pToggle = PendingIntent.getService(this, 1,
                new Intent(this, TrackerService.class)
                        .setAction(on ? ACTION_STOP : ACTION_RESUME), f2);
        PendingIntent pHide = PendingIntent.getService(this, 2,
                new Intent(this, TrackerService.class).setAction(ACTION_HIDE), f2);
        PendingIntent pFold = PendingIntent.getService(this, 3,
                new Intent(this, TrackerService.class).setAction(ACTION_FOLD), f2);
        rv.setOnClickPendingIntent(R.id.p_icon, pOpen);
        rv.setOnClickPendingIntent(R.id.p_open, pOpen);
        rv.setOnClickPendingIntent(R.id.p_stop, pToggle);
        rv.setOnClickPendingIntent(R.id.p_hide, pHide);
        rv.setOnClickPendingIntent(R.id.p_fold, pFold);

        // 抢栏的根：以前没设 when，每次重建 when 都等于"刚刚"，
        // 系统就认为每秒都是新通知，排序权重永远最新，把别的常驻通知全挤下去。
        // 固定 when + 固定 sortKey + 单独分组，内容每秒变也不会再往上跳。
        if (panelWhen <= 0) panelWhen = System.currentTimeMillis();
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_recent_history)
                .setCustomContentView(rv)
                .setStyle(new Notification.DecoratedCustomViewStyle())
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setWhen(panelWhen)
                .setShowWhen(false)
                .setGroup("jiajilock")
                .setSortKey("jiaji")
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
    }

    private static String hms(long s) {
        return String.format(Locale.getDefault(), "%02d:%02d:%02d",
                s / 3600, (s % 3600) / 60, s % 60);
    }

    // 面板两颗图只有两个/一个状态，必须缓存：原来每秒 new 两个 Bitmap
    // （iconBmp 还要 getApplicationIcon + draw），1Hz 分配纯属给 GC 和电量添堵。
    private static Bitmap sDotOn = null;
    private static Bitmap sDotOff = null;
    private static Bitmap sIcon = null;

    /** 状态点（代码画的小圆点，不依赖字体） */
    private Bitmap dotBmp(boolean on) {
        if (on && sDotOn != null) return sDotOn;
        if (!on && sDotOff != null) return sDotOff;
        int d = (int) (10 * getResources().getDisplayMetrics().density);
        if (d < 6) d = 6;
        Bitmap b = Bitmap.createBitmap(d, d, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(on ? 0xFF64E696 : 0xFFF05050);
        c.drawCircle(d / 2f, d / 2f, d / 2f, p);
        if (on) sDotOn = b;
        else sDotOff = b;
        return b;
    }

    /** 面板左边那个图标（用本 App 的图标=控制台猫） */
    private Bitmap iconBmp() {
        if (sIcon != null) return sIcon;
        try {
            android.graphics.drawable.Drawable dr = getPackageManager()
                    .getApplicationIcon(getPackageName());
            int d = (int) (40 * getResources().getDisplayMetrics().density);
            Bitmap b = Bitmap.createBitmap(d, d, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            dr.setBounds(0, 0, d, d);
            dr.draw(c);
            sIcon = b;
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 按「通知页」选的入口，把 [notices] 消息广播出去 */
    private void sendNotice(String msg) {
        // 网页端（SSE）：按内容分 notice / pct，不受广播「入口」设置影响
        HttpApi.pub(msg != null && msg.contains("已达到额度") ? "pct" : "notice", msg);
        String why = AppRepo.bcBlockReason(this);
        if (why != null) {
            Log.i(TAG, "通知广播被拦截：" + why);
            return;
        }
        int bcm = AppRepo.intFlag(this, "bc_mode", 0);
        String cid = getSharedPreferences("jiajilock_prefs", 0).getString("chat_id", "");
        Intent i = (bcm == 2)
                ? new Intent(AppRepo.bcActionFor(this, "com.as.jiajilock.NOTICE"))
                : new Intent("com.ai.assistance.operit.EXTERNAL_CHAT");
        if (bcm == 1) i.setPackage("com.ai.assistance.operit");
        if (bcm == 2) {
            // 显式发给你填的那个包名：静态注册的接收方在 Android 8+ 只认显式广播
            String bp = AppRepo.bcTarget(this);
            if (bp != null && !bp.trim().isEmpty()) i.setPackage(bp.trim());
        }
        i.putExtra("chat_id", cid == null ? "" : cid.trim());
        i.putExtra("message", msg);
        i.putExtra("type", "notice");
        try {
            sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    /** 真通知（「消息通知」开关用）：默认重要性，会弹横幅 */
    private void warnNotif(String title, String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(
                        CHANNEL_WARN, "额度提醒", NotificationManager.IMPORTANCE_DEFAULT));
            }
            Notification n = new Notification.Builder(this, CHANNEL_WARN)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.ic_menu_info_details)
                    .setAutoCancel(true)
                    .setWhen(System.currentTimeMillis())
                    .build();
            // 固定 id：以前用文本哈希，"还剩 5/4/3 分钟"会变成三条独立通知堆在一起。
            // 这类"随时间变化"的提醒只需要覆盖更新，不需要堆叠。
            nm.notify(ID_WARN, n);
        } catch (Throwable t) {
            Log.e(TAG, "warnNotif fail: " + t);
        }
    }

    /**
     * 重要事件通知：冻结、Shizuku 掉线/恢复、任务完成这类。
     * 和 warnNotif 的区别是它"应该被看见一次"：
     *   - 独立 channel（IMPORTANCE_DEFAULT，会出横幅）
     *   - 不设 group，避免和常驻面板折叠到一起
     *   - 固定 id，同一时刻只留最新一条，不会越攒越多
     */
    // ---- 事件通知的合并窗口 ----
    // 三个应用同时超额冻结时，原来会在几秒内连发 3 条 IMPORTANCE_DEFAULT -> 3 次横幅。
    // 这里 1.5 秒内的多次调用只保留最后一条，实际只弹一次。
    private String evPendTitle = null;
    private String evPendText = null;
    private boolean evPendPosted = false;

    private void eventNotif(String title, String text) {
        evPendTitle = title;
        evPendText = text;
        if (evPendPosted) return;
        evPendPosted = true;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                evPendPosted = false;
                String ti = evPendTitle;
                String tx = evPendText;
                evPendTitle = null;
                evPendText = null;
                if (ti != null) postEventNow(ti, tx);
            }
        }, 1500);
    }

    private void postEventNow(String title, String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(
                        CHANNEL_EVENT, "重要事件", NotificationManager.IMPORTANCE_DEFAULT));
            }
            PendingIntent pOpen = PendingIntent.getActivity(this, 0,
                    new Intent(this, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(this, CHANNEL_EVENT)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.ic_menu_recent_history)
                    .setContentIntent(pOpen)
                    .setAutoCancel(true)
                    .setWhen(System.currentTimeMillis())   // 新事件 -> 浮上来，这就是"刷出来"
                    .setCategory(Notification.CATEGORY_EVENT)
                    .build();
            nm.notify(ID_EVENT, n);
        } catch (Throwable t) {
            Log.e(TAG, "eventNotif fail: " + t);
        }
    }

    private static String nowHM() {
        return new java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(new java.util.Date());
    }

    /** 事件提示：显示在一行黄字上，30 秒后自动消失 */
    private void updateNotif(String a, String b) {
        notice = (a == null ? "" : a) + (b == null || b.isEmpty() ? "" : ("　" + b));
        noticeUntil = System.currentTimeMillis() + 30000L;
        refreshPanel();
    }

    /** 按当前状态重画面板 */
    private void refreshPanel() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null || panelHidden || !AppRepo.flag(this, "panel_on", true)) return;
            // 这是「前台服务通知」：用 startForeground 更新最稳（有的 ROM 对 notify 同 id
            // 更新前台通知不生效，就会一直停在最初那一版）
            try {
                startForeground(2, panel());
            } catch (Throwable t) {
                nm.notify(2, panel());
            }
        } catch (Throwable ignored) {
        }
    }

    private static String dayStamp() {
        return new java.text.SimpleDateFormat("yyyyMMdd", Locale.US)
                .format(new java.util.Date());
    }

    /** 跨天：清空累计 + 解除所有"到点自动冻结" */
    private void checkDay() {
        String d = dayStamp();
        if (curDay.isEmpty()) {
            curDay = d;
            return;
        }
        if (d.equals(curDay)) return;
        Log.i(TAG, "day rollover " + curDay + " -> " + d);
        if (AppRepo.flag(this, "notify_reset", false)) {
            updateNotif("额度已重置", "新的一天");
        }
        AppRepo.addLog(this, "跨天重置：自动解除 " + autoSus.size() + " 个");
        // 解完才写标记：成功的不必再记，失败的（多半是 Shizuku 掉线）写进
        // unfreeze_pending，等 Shizuku 恢复的那一刻由 onBinderReady 补做。
        unfreezeTracked(new HashSet<String>(autoSus), "自动冻结");
        Set<String> sus = AppRepo.getSuspended(this);
        sus.removeAll(autoSus);
        AppRepo.setSuspended(this, sus);
        autoSus.clear();
        AppRepo.setAutoSus(this, autoSus);
        // 手动冻结（机主动冻的）：同样 24 点解除。
        // 这一段之前错落在 ACTION_WIPE 里，checkDay 反而没有 —— 服务整夜活着时
        // 手动冻结的应用跨零点不会解，界面还看不到它，只能靠通道手动救。
        Set<String> hsus = AppRepo.getHardSus(this);
        if (!hsus.isEmpty()) {
            AppRepo.addLog(this, "跨天重置：解除手动冻结 " + hsus.size() + " 个");
            unfreezeTracked(new HashSet<String>(hsus), "手动冻结");
            AppRepo.setHardSus(this, new HashSet<String>());
        }
        AppRepo.setReleased(this, new HashSet<String>());
        warned.clear();
        AppRepo.setWarned(this, warned);
        // 正在跑的强制使用任务：把零点前已累计的进度转到 taskCarry，
        // 否则 today 一清空 used 变负 -> 任务从 0 重新计时（跨零点任务永远做不完）
        if (AppRepo.isTaskRunning(this)) {
            String tpv = AppRepo.getTaskPkg(this);
            if (tpv != null && !tpv.isEmpty()) {
                long done = AppRepo.todayUsed(this, tpv)
                        + pendingSec(System.currentTimeMillis()) - stubBase;
                if (done > 0) taskCarry += done;
                stubBase = 0;
                setTaskCarry(taskCarry);
                getSharedPreferences(PREFS, 0).edit().putLong("task_stub", 0L).apply();
                AppRepo.addLog(this, "跨天：任务进度结转 " + taskCarry + "s");
            }
        }
        saveHistArchive(new java.util.HashMap<String, Long>(today), curDay);
        today.clear();
        saveTotals();
        AppRepo.clearLimitLocks(this);       // 跨天 -> 额度锁自动解除
        curDay = d;
    }

    /**
     * 跨天归档：把今天每个应用的秒数写成 hist/yyyyMMdd.txt。
     * 统计页就靠这些文件画趋势；不归档的话跨天就彻底没历史了。
     */
    private void saveHistArchive(final java.util.Map<String, Long> data, final String day) {
        if (data == null || data.isEmpty() || day == null || day.isEmpty()) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    java.io.File dir = new java.io.File(getFilesDir(), "hist");
                    if (!dir.exists()) dir.mkdirs();
                    StringBuilder sb = new StringBuilder();
                    for (java.util.Map.Entry<String, Long> e : data.entrySet()) {
                        Long v = e.getValue();
                        if (v == null || v <= 0) continue;
                        sb.append(e.getKey()).append((char) 9).append(v).append((char) 10);
                    }
                    java.io.File f = new java.io.File(dir, day + ".txt");
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                    fo.write(sb.toString().getBytes("UTF-8"));
                    fo.close();
                    pruneHist(dir);
                } catch (Throwable ignored) {
                }
            }
        }, "jiaji-hist").start();
    }

    /** 只保留最近 hist_days 天（默认 7，上限 30） */
    private void pruneHist(java.io.File dir) {
        try {
            int keep = AppRepo.intFlag(this, "hist_days", 7);
            if (keep < 1) keep = 1;
            if (keep > 30) keep = 30;
            java.io.File[] fs = dir.listFiles();
            if (fs == null || fs.length <= keep) return;
            java.util.Arrays.sort(fs, new java.util.Comparator<java.io.File>() {
                @Override
                public int compare(java.io.File a, java.io.File b) {
                    return a.getName().compareTo(b.getName());
                }
            });
            for (int i = 0; i < fs.length - keep; i++) {
                fs[i].delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private void loadTotals() {
        curDay = dayStamp();
        taskCarry = getSharedPreferences(PREFS, 0).getLong("task_carry", 0L);
        SharedPreferences sp = getSharedPreferences(PREFS, 0);
        if (!dayStamp().equals(sp.getString("tot_day", ""))) {
            // 盘上没有"今天"的账（新的一天 / 刚被「一键清除数据」清过）：
            // 先把内存里的旧值丢掉再写盘，否则会把旧数据原样写回来
            //
            // 但清之前必须把「昨天那份」归档掉：整夜关机 / 服务被杀到第二天 /
            // 零点后才开机时，checkDay 跑不到，历史就少了一整天。
            // 注意不能调 AppRepo.todayTotals()：它一开头就判断 tot_day 是不是今天，
            // 跨天场景恒返回空 —— 直接扫 tot:* 才拿得到旧账。
            try {
                String oldDay = sp.getString("tot_day", "");
                if (!oldDay.isEmpty()) {
                    java.util.Map<String, Long> old = new java.util.HashMap<String, Long>();
                    for (java.util.Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                        String k = e.getKey();
                        if (!k.startsWith("tot:")) continue;
                        if (!(e.getValue() instanceof Integer)) continue;
                        old.put(k.substring(4), ((Integer) e.getValue()).longValue());
                    }
                    if (!old.isEmpty()) {
                        saveHistArchive(old, oldDay);
                        Log.i(TAG, "restart archive " + oldDay + " apps=" + old.size());
                    }
                }
            } catch (Throwable ignored) {
            }
            today.clear();
            saveTotals();
            // 服务是跨过零点重启的（App 没开过）：额度锁 + 昨天的自动冻结都要解
            java.util.Set<String> oldAuto = AppRepo.getAutoSus(this);
            int un = oldAuto.size();
            // 失败要入队：开机初期 Shizuku 常常还没起来，直接 fire-and-forget 会
            // 造成「记录清了、系统里还冻着、也没人重试」的永久僵尸冻结
            unfreezeTracked(oldAuto, "跨天重启·自动");
            AppRepo.setAutoSus(this, new java.util.HashSet<String>());
            AppRepo.clearLimitLocks(this);      // 跨天重启：额度锁也要解（以前注释写了但没真清）
            // 手动冻结的也要解 + 清记录：跨天重启时系统里还是 suspended 的，
            // 只清记录会让"记录没了但应用还打不开"（反过来只解冻不清记录同样留脏数据）
            java.util.Set<String> oldHard = AppRepo.getHardSus(this);
            int unh = oldHard.size();
            if (unh > 0) {
                unfreezeTracked(oldHard, "跨天重启·手动");
                AppRepo.setHardSus(this, new java.util.HashSet<String>());
            }
            AppRepo.addLog(this, "新的一天：解除 " + (un + unh) + " 个冻结"
                    + (unh > 0 ? "（含手动 " + unh + " 个）" : "") + "，额度锁已解除");
            return;
        }
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            String k = e.getKey();
            if (k.startsWith("tot:") && e.getValue() instanceof Integer) {
                today.put(k.substring(4), ((Integer) e.getValue()).longValue());
            }
        }
    }

    private void saveTotals() {
        SharedPreferences sp = getSharedPreferences(PREFS, 0);
        SharedPreferences.Editor ed = sp.edit();
        // 关键：先把旧的 tot: 全部删掉再写。否则 today.clear() 之后旧值还留在
        // prefs 里 —— 界面（读 prefs）看起来没重置，重启后 loadTotals() 又把它读回来。
        java.util.ArrayList<String> old = new java.util.ArrayList<String>();
        for (String k : sp.getAll().keySet()) {
            if (k.startsWith("tot:")) old.add(k);
        }
        for (String k : old) ed.remove(k);
        for (Map.Entry<String, Long> e : today.entrySet()) {
            long v = e.getValue() == null ? 0 : e.getValue();
            if (v <= 0) continue;
            ed.putInt("tot:" + e.getKey(), (int) Math.min(Integer.MAX_VALUE, v));
        }
        ed.putString("tot_day", dayStamp());
        // 同步写：更新安装时进程随时被杀，异步写丢掉的就是今天整天的量
        ed.commit();
    }

    /** 到点自动冻结（白名单免疫；手动放出来的今天不再动；含"当前前台"的实时秒数） */
    private void enforceLimits() {
        long nowMs = System.currentTimeMillis();
        // 每 30 秒核对一次：autoSus 里记着"已冻结"的，如果系统里其实已经不冻了
        //（被特殊手段/别的工具解开了），就摘掉它的"已冻结"标记 ——
        // 否则它会永远不再被冻（突破上限继续用）
        if (nowMs - susCheckAt > 120000L) {
            susCheckAt = nowMs;
            // 没有任何"冻结记录"时完全不调 Shizuku（dumpsys package 很重）
            boolean nothingFrozen = autoSus.isEmpty() && AppRepo.getSuspended(this).isEmpty();
            try {
                if (!nothingFrozen && ShizukuBridge.ping() && ShizukuBridge.hasPermission()) {
                    // dumpsys package 很重：后台刷快照，主线程只用缓存
                    refreshSuspendedAsync();
                    Set<String> real = null;
                    if (susCache != null && nowMs - susCacheAt < 180000L) {
                        real = susCache;
                        if (real.isEmpty()) real = null;   // 没拿到就当没查
                    }
                    for (String p : (real == null ? new HashSet<String>()
                            : new HashSet<String>(autoSus))) {
                        if (!real.contains(p)) {
                            autoSus.remove(p);
                            AppRepo.setAutoSus(this, autoSus);
                            if (AppRepo.unfreezePolicy(this) == 1) {
                                // 策略二：重置该应用今日已用（相当于放行它一整个额度）
                                today.remove(p);
                                AppRepo.resetUse(this, p, false);
                                AppRepo.addLog(this, "被解开：" + labelOf(p) + "（已按设置重置今日已用）");
                            } else {
                                AppRepo.addLog(this, "被解开：" + labelOf(p) + "（马上重新冻回去）");
                            }
                        }
                    }
                    // 顺手清掉"记录说冻着、系统里其实没冻"的陈旧记录。
                    // 不清的话：① 控制台"已冻结 N 个"长期虚高；
                    // ② 改额度时会被误判成"它冻着"→ 刷出一串假的"已解冻"。
                    // （real 为空说明解析没拿到东西，保守起见一律不动）
                    if (real != null && !real.isEmpty()) {
                        Set<String> sus = AppRepo.getSuspended(this);
                        if (sus != null && !sus.isEmpty()) {
                            Set<String> keep = new HashSet<String>();
                            for (String sp : sus) {
                                if (real.contains(sp)) keep.add(sp);
                            }
                            if (keep.size() != sus.size()) {
                                AppRepo.setSuspended(this, keep);
                                AppRepo.addLog(this, "清理陈旧冻结记录 "
                                        + (sus.size() - keep.size()) + " 条");
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        Set<String> released = AppRepo.getReleased(this);
        Set<String> all = new HashSet<String>(today.keySet());
        if (curPkg != null && !curPkg.isEmpty()) all.add(curPkg);
        for (String p : all) {
            int lim = AppRepo.getLimit(this, p);
            if (lim <= 0) continue;
            if (AppRepo.isWhitelisted(this, p)) continue;
            if (released.contains(p)) continue;
            long secs = (today.containsKey(p) && today.get(p) != null) ? today.get(p) : 0L;
            if (p.equals(curPkg)) secs += pendingSec(nowMs);
            if (secs >= lim * 60L && !autoSus.contains(p) && !pendingFreeze.contains(p)) {
                // 「额度已锁」的应用不受"只提醒"开关影响：锁了就是要冻
                boolean limLocked = AppRepo.limitLocked(this, p);
                if (!AppRepo.flag(this, "limit_freeze", true) && !limLocked) {
                    // 「只提醒，不冻结」模式：每天每个应用提醒一次
                    String wk = "over:" + dayStamp() + ":" + p;
                    if (!warned.contains(wk)) {
                        warned.add(wk);
                        AppRepo.setWarned(this, warned);
                        updateNotif("已超额度：" + labelOf(p), "今日 " + mmss(secs));
                        eventNotif("已超额度", "「" + labelOf(p) + "」今天用完了 " + lim + " 分钟");
                        if (AppRepo.flag(this, "bc_over", true)) {
                            sendNotice("[notices]" + labelOf(p) + "于" + nowHM()
                                    + "已用完额度 " + lim + " 分钟（仅提醒，未冻结）");
                        }
                        AppRepo.addLog(this, "超限（仅提醒，未冻结）：" + p);
                    }
                    continue;
                }
                Log.i(TAG, "超限 " + p + " " + secs + "s >= " + lim + "min -> suspend(async)");
                // pm suspend 丢到后台线程，主线程不碰 IPC：
                // 以前在这一行同步等 Shizuku，system_server 一卡主线程就挂住 -> ANR -> 服务被杀。
                final String fp = p;
                final int flim = lim;
                final long fsecs = secs;
                // 只放内存挡重复投递，成功回调后再落盘：
                // 以前先 setAutoSus 再异步冻结，进程在这几秒内被杀就会留下"已冻结"的假记录
                pendingFreeze.add(fp);
                // 退避时间戳由 AppRepo.freezeAsync 内部记，这里不用再设
                AppRepo.freezeAsync(fp, new AppRepo.FreezeCb() {
                    @Override
                    public void done(boolean ok, String raw) {
                        pendingFreeze.remove(fp);
                        if (!ok) {
                            // 冻结没成功（Shizuku 掉线等）：不作记录，等恢复后由 retryPendingFreeze() 补
                            AppRepo.addLog(TrackerService.this,
                                    "冻结失败（Shizuku 不可用？）：" + fp + " " + raw);
                            updateNotif("到上限，冻结失败：" + labelOf(fp), "恢复 Shizuku 后会自动补冻");
                            eventNotif("冻结失败：" + labelOf(fp), "恢复 Shizuku 后会自动补冻");
                            return;
                        }
                        autoSus.add(fp);                               // 真成功才落盘
                        AppRepo.setAutoSus(TrackerService.this, autoSus);
                        AppRepo.addSuspended(TrackerService.this, fp);
                        AppRepo.markLocked(TrackerService.this, fp);   // 记下锁定时间（成功后）
                        AppRepo.giveAch(TrackerService.this, "firstfreeze");
                        // 「你滴胆子真是肥嘟嘟的」：一天内把三个已设额度的应用用光
                        AppRepo.addFrozeSet(TrackerService.this, fp);
                        if (AppRepo.frozeCount(TrackerService.this) >= 3
                                && AppRepo.flag(TrackerService.this, "bc_over", true)) {
                            AppRepo.giveAch(TrackerService.this, "chubby");
                        }
                        if (AppRepo.flag(TrackerService.this, "bc_over", true)) {
                            sendNotice("[notices]" + labelOf(fp) + "因超额于" + nowHM() + "被冻结");
                        }
                        AppRepo.addLog(TrackerService.this, "超限冻结 " + fp + "（" + flim + "分钟）");
                        updateNotif("到上限，已冻结：" + labelOf(fp), "今日 " + mmss(fsecs));
                        eventNotif("已冻结：" + labelOf(fp), "今日已用 " + mmss(fsecs) + "，到上限了");
                    }
                });
            }
        }
    }

    /** 强制使用任务：累计目标应用的前台时间，够了就放行 */
    private void checkTask() {
        boolean running = AppRepo.isTaskRunning(this);
        SharedPreferences tsp = getSharedPreferences(PREFS, 0);
        long taskStart = tsp.getLong("task_start", 0L);
        if (running && taskStart <= 0) {
            // 真正的新任务：把起点 / 基准一起落盘，
            // 这样进程重启后还能接着算（以前用内存的 taskWasRunning 判断，一重启就清零）
            taskStart = System.currentTimeMillis();
            long usedNow = AppRepo.todayUsed(this, AppRepo.getTaskPkg(this));
            tsp.edit().putLong("task_start", taskStart)
                    .putLong("task_stub", usedNow)
                    .putLong("task_carry", 0L).apply();
            taskCarry = 0;
            stubBase = usedNow;
            stubAt = taskStart;
            stubDone = false;
            taskWasRunning = true;
            taskSec = 0;
        }
        if (!running) {
            if (taskStart > 0) {
                tsp.edit().remove("task_start").remove("task_stub").remove("task_carry").apply();
            }
            taskWasRunning = false;
            stubAt = 0;
            stubDone = false;
            return;
        }
        if (!taskWasRunning) {
            // 进程重启后第一次进来：沿用落盘的基准，别把已完成的进度抹掉
            taskWasRunning = true;
            stubAt = taskStart;
            stubDone = false;
        }
        stubBase = tsp.getLong("task_stub", stubBase);
        taskCarry = tsp.getLong("task_carry", taskCarry);
        String tp = AppRepo.getTaskPkg(this);
        if (tp == null || tp.isEmpty()) return;
        // 目标被卸载 / 改名：完成条件永远不成立，其他应用会一直冻着。每分钟查一次就够。
        long nowChk = System.currentTimeMillis();
        if (nowChk - taskPkgCheckAt > 60000L) {
            taskPkgCheckAt = nowChk;
            if (!AppRepo.installed(this, tp)) {
                AppRepo.addLog(this, "任务目标已不存在，自动结束：" + tp);
                finishTask(tp);
                return;
            }
        }
        // 「倔犟如碳基」：被派"强制使用"任务后 10min 都没碰那个应用
        try {
            if (stubAt > 0 && !stubDone && System.currentTimeMillis() - stubAt >= 600000L
                    && AppRepo.TASK_USE.equals(AppRepo.getTask(this))) {
                stubDone = true;
                if (AppRepo.todayUsed(this, tp) <= stubBase) AppRepo.giveAch(this, "stubborn");
            }
        } catch (Throwable ignored) {
        }
        if (tp.equals(curPkg)) {
            // 用"今天用了多少 - 任务开始时的基准"算进度：进程被杀重启也不会归零
            long used = AppRepo.todayUsed(this, tp) + pendingSec(System.currentTimeMillis())
                    - stubBase + taskCarry;
            if (used < 0) used = 0;
            taskSec = (int) used;
            if (taskSec % 10 == 0) {
                updateNotif("任务进行中：" + labelOf(tp) + " " + mmss(taskSec)
                        + " / " + AppRepo.getTaskMin(this) + " 分钟", "");
            }
            if (taskSec >= AppRepo.getTaskMin(this) * 60) {
                finishTask(tp);
            }
        }
    }

    /** 上限提醒：快到点了就弹一张小卡片（像广告那样） */
    private void checkWarn() {
        if (!AppRepo.isWarnOn(this)) return;
        String p = curPkg;
        if (p == null || p.isEmpty()) return;
        int lim = AppRepo.getLimit(this, p);
        if (lim <= 0) return;
        long used = (today.containsKey(p) && today.get(p) != null) ? today.get(p) : 0L;
        used += pendingSec(System.currentTimeMillis());
        long total = lim * 60L;
        long left = total - used;
        if (left <= 0) return;
        String base = dayStamp() + "|" + p + "|";

        int before = AppRepo.getWarnBeforeMin(this);
        if (before >= 3 && left <= before * 60L && !warned.contains(base + "left")) {
            updateNotif("还剩 " + Math.max(1, left / 60) + " 分钟", labelOf(p));   // 面板行：默认就有
            if (AppRepo.flag(this, "near_msg", true)) {                            // 消息通知：真弹一条
                warnNotif("还剩 " + Math.max(1, left / 60) + " 分钟",
                        "「" + labelOf(p) + "」今天还能用 " + Math.max(1, left / 60) + " 分钟");
            }
            if (AppRepo.flag(this, "near_pop", true)) {
                WarnPopup.show(this, "还剩 " + Math.max(1, left / 60) + " 分钟",
                        "「" + labelOf(p) + "」今天还能用 " + Math.max(1, left / 60) + " 分钟，用完就被冻了。");
            }
            warned.add(base + "left");
            AppRepo.setWarned(this, warned);
            AppRepo.addLog(this, "上限提醒(剩余)： " + p);
            return;
        }

        if (!AppRepo.flag(this, "pct_on", true)) return;
        int pct = AppRepo.getPct(this, p);
        if (pct > 0 && used * 100 >= total * pct && !warned.contains(base + "pct")) {
            updateNotif("已用 " + pct + "%", labelOf(p));                       // 面板行：默认就有
            if (AppRepo.flag(this, "pct_msg", true)) {                          // 消息通知：真弹一条
                int usedPct2 = (int) (used * 100 / total);
                warnNotif("已用 " + usedPct2 + "%",
                        "「" + labelOf(p) + "」已达到额度 " + pct + "%，"
                                + "还剩约 " + Math.max(1, left / 60) + " 分钟");
            }
            if (AppRepo.flag(this, "bc_pct", true)) {
                int usedPct = (int) (used * 100 / total);
                sendNotice("[notices]" + labelOf(p) + "于" + nowHM() + "已达到额度" + usedPct
                        + "%，剩余额度" + Math.max(0, 100 - usedPct) + "%");
            }
            if (AppRepo.flag(this, "pct_pop", true)) {
                WarnPopup.show(this, "注意",
                        "「" + labelOf(p) + "」还可以使用 " + Math.max(1, left / 60) + " 分钟（已用 "
                                + pct + "%）。");
            }
            warned.add(base + "pct");
            AppRepo.setWarned(this, warned);
            AppRepo.addLog(this, "上限提醒(" + pct + "%)： " + p);
        }
    }

    private void finishTask(String tp) {
        try {
            eventNotif("任务完成", "「" + labelOf(tp) + "」已用满 "
                    + AppRepo.getTaskMin(this) + " 分钟，其他应用已放行");
        } catch (Throwable ignored) {
        }
        // 走 endTask：解冻可判定 + 失败入队（以前 unsuspendAllAsync 失败完全无痕）
        AppRepo.endTask(this, "任务结束");
        AppRepo.addLog(this, "强制使用完成：目标「" + labelOf(tp) + "」，其他应用已放行");
        updateNotif("任务完成，应用已解锁", "");
    }

    /** 模拟"到了次日 0 点"：清空累计 + 解除自动冻结 + 清掉"今天已放行/已提醒" */
    /** 跨天重置的"落盘部分"：可以脱离服务单独调用（不启动前台服务 → 不会弹通知） */
    /**
     * 跨天解冻：解完再看哪些没解成，失败才写标记。
     * 标记由 ShizukuBridge.onBinderReady（Shizuku 恢复）和 服务 onCreate 消费，
     * 不做轮询 —— 没恢复就一直冻着，恢复了立刻补。
     */
    private void unfreezeTracked(java.util.Set<String> list, String kind) {
        unfreezeStatic(this, list, kind);
    }

    /** 消费待解冻标记：只在「Shizuku 恢复」和「服务刚起来」两个时机跑，不轮询 */
    private volatile boolean flushing = false;

    /** 待写日志的解冻项（0.8 秒内的合并成一条） */
    private final java.util.List<String> pendingRel = new java.util.ArrayList<String>();
    private final Runnable relLog = new Runnable() {
        @Override
        public void run() {
            if (pendingRel.isEmpty()) return;
            int n = pendingRel.size();
            if (n == 1) {
                AppRepo.addLog(TrackerService.this, "已解冻：" + pendingRel.get(0));
            } else {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < n && i < 6; i++) {
                    if (sb.length() > 0) sb.append('、');
                    sb.append(pendingRel.get(i));
                }
                if (n > 6) sb.append(" 等");
                AppRepo.addLog(TrackerService.this, "已解冻 " + n + " 个：" + sb);
            }
            pendingRel.clear();
        }
    };

    private void flushUnfreezePending() {
        if (flushing) return;                 // onCreate 与 binder 回调可能撞车
        final java.util.Set<String> list = AppRepo.getUnfreezePending(this);
        if (list.isEmpty()) return;
        flushing = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    java.util.Set<String> fail = AppRepo.unsuspendAllNow(list);
                    AppRepo.setUnfreezePending(TrackerService.this, fail);
                    if (fail.isEmpty()) {
                        AppRepo.addLog(TrackerService.this, "Shizuku 恢复，补解冻完成 " + list.size() + " 个");
                    } else {
                        AppRepo.addLog(TrackerService.this, "补解冻仍有 " + fail.size()
                                + " 个失败（继续留着，下次恢复再试）");
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "flush failed", t);
                } finally {
                    flushing = false;      // 异常也必须复位，否则以后再也不补解冻
                }
            }
        }, "jiaji-unfreeze-flush").start();
    }

    /** 跨天只做"我们自己的"：解记录里的冻结、清账、落日期戳（不扫全系统） */
    public static void resetDayData(Context c) {
        final Set<String> auto = new HashSet<String>(AppRepo.getAutoSus(c));
        final Set<String> hard = new HashSet<String>(AppRepo.getHardSus(c));
        AppRepo.addUnfreezePending(c, auto);
        AppRepo.addUnfreezePending(c, hard);
        unfreezeStatic(c, auto, "跨天·自动");
        unfreezeStatic(c, hard, "跨天·手动");
        Set<String> sus = AppRepo.getSuspended(c);
        sus.removeAll(auto);
        AppRepo.setSuspended(c, sus);
        AppRepo.setAutoSus(c, new HashSet<String>());
        AppRepo.setHardSus(c, new HashSet<String>());
        AppRepo.setReleased(c, new HashSet<String>());
        AppRepo.setWarned(c, new HashSet<String>());
        AppRepo.clearLimitLocks(c);          // 跨天 → 额度锁自动解除

        SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
        SharedPreferences.Editor ed = sp.edit();
        for (String k : new java.util.ArrayList<String>(sp.getAll().keySet())) {
            if (k.startsWith("tot:")) ed.remove(k);
        }
        ed.putString("tot_day", dayStamp());
        // commit：这里用 apply 的话，用户"开一下就走"进程被杀，
        // 日期戳没落盘 -> 下次开又判定跨天 -> 每开一次解冻一次
        ed.commit();
        AppRepo.addLog(c, "跨天重置：本机记录 自动 " + auto.size() + " / 手动 " + hard.size());
    }

    /**
     * 开发者页「跨天重置」：resetDayData + 一次系统对账。
     * 对账只解「我们记录里该冻着 且 系统里确实还冻着」的交集，
     * 别的工具冻的（小黑屋 / 冰箱 / 系统暂停）一律不碰。
     */
    public static void resetDayPrefs(final Context c) {
        final java.util.Set<String> mine = new HashSet<String>(AppRepo.getAutoSus(c));
        mine.addAll(AppRepo.getHardSus(c));
        resetDayData(c);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    java.util.Set<String> sys = AppRepo.scanSuspended();
                    java.util.Set<String> target = new HashSet<String>();
                    for (String p : mine) {
                        if (!sys.contains(p)) continue;
                        if (AppRepo.isWhitelisted(c, p)) continue;
                        if (AppRepo.isSystemApp(c, p)) continue;
                        target.add(p);
                    }
                    if (target.isEmpty()) return;
                    AppRepo.addUnfreezePending(c, target);
                    java.util.Set<String> fail = AppRepo.unsuspendAllNow(target);
                    AppRepo.addLog(c, "跨天对账：系统里仍冻结 " + target.size() + " 个"
                            + (fail.isEmpty() ? "，已全部解开" : "，失败 " + fail.size() + " 个（已排队）"));
                } catch (Throwable ignored) {
                }
            }
        }, "jiaji-resetday-recon").start();
    }

    /** 静态版解冻：解完再看失败，失败的入队等 Shizuku 恢复补 */
    public static void unfreezeStatic(Context c, java.util.Set<String> list, String kind) {
        if (list == null || list.isEmpty()) return;
        final Context ctx = c.getApplicationContext();
        final java.util.Set<String> src = new HashSet<String>(list);
        final String k = kind;
        new Thread(new Runnable() {
            @Override
            public void run() {
                java.util.Set<String> fail = AppRepo.unsuspendAllNow(src);
                if (fail.isEmpty()) {
                    AppRepo.addLog(ctx, "解冻完成 " + src.size() + " 个（" + k + "）");
                } else {
                    AppRepo.addUnfreezePending(ctx, fail);
                    AppRepo.addLog(ctx, "解冻未完成 " + fail.size() + " 个（" + k
                            + "，Shizuku 不可用？）已排队，恢复后自动补");
                }
            }
        }, "jiaji-unfreeze-static").start();
    }

    private void doResetDay() {
        resetDayPrefs(this);
        autoSus.clear();
        warned.clear();
        today.clear();
        curPkg = "";
        since = 0;
        stoppedPkg = "";
        curDay = dayStamp();
        updateNotif("已模拟跨天重置", "");
        Log.i(TAG, "force day reset");
    }

    /** 是不是"真应用"（排除通知栏/状态栏/输入法这类窗口名） */
    /** 下拉通知栏 / 音量条这类系统界面：不该被当成"当前应用" */
    private boolean isSystemUi(String p) {
        if (p == null) return false;
        String lp = p.toLowerCase();
        return lp.contains("systemui") || lp.equals("android");
    }

    private boolean isRealApp(String p) {
        if (p == null || p.isEmpty()) return false;
        if (!p.contains(".")) return false;
        String lp = p.toLowerCase();
        if (lp.contains("inputmethod") || lp.contains("input_method")) return false;
        try {
            getPackageManager().getApplicationInfo(p, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void onDestroy() {
        // 服务被停 / 进程要退：把「当前这一段」补进 route。
        // 以前只在切换时写，最后一段（可能几十分钟）永远不会出现在时间线里。
        try {
            long now0 = System.currentTimeMillis();
            if (since > 0 && curPkg != null && !curPkg.isEmpty() && since != lastRouteSince) {
                long seg = (now0 - since) / 1000L;
                if (seg > 0) {
                    AppRepo.addRoute(this, since, curPkg, seg);
                    lastRouteSince = since;
                }
            }
        } catch (Throwable ignored) {
        }
        if (tick != null) handler.removeCallbacks(tick);
        tick = null;
        if (screenRx != null) {
            try { unregisterReceiver(screenRx); } catch (Throwable ignored) {}
        }
        try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) {}
        Log.i(TAG, "tracker stopped");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}