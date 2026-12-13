package com.as.jiajilock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Set;

/**
 * 权利通道：机（对方）用一条广播来取数据 / 下命令，能不能用由「规则 → 权利许可」逐条决定。
 *
 * 读：am broadcast -a com.as.jiajilock.r.<名字> -p com.as.jiajilock
 *    status 基础状态 / totals 时长 / log 日志 / left 剩余额度 / route 停留时间线 / rights 当前许可
 *
 * 控制：am broadcast -a com.as.jiajilock.c.<名字> -p com.as.jiajilock [...]
 *    setlimit   --es pkg xx --ei min 60设置额度（默认档，常开）
 *    addlimit   --es pkg xx --ei delta -30扣减/增加额度
 *    resetlimit [--es pkg xx]重置已用时长与提醒（不给 pkg =全部）
 *    locklimit  --es pkg xx --ez on true锁定额度（锁了 App 里改不动）
 *    task       --es kind charge|use [--es pkg xx][--ei min 30][--ei floor 10]派任务锁定
 *    lock       [--ei min 10][--es pass 口令][--es msg 留言]全屏锁定
 *    unlock     解除锁定
 *
 * 结果：/sdcard/Android/data/com.as.jiajilock/files/rights/<名字>.txt
 *   ＋ logcat（tag = jiaji-rights）
 *   ＋ 回播 com.as.jiajilock.r.result（extra: name / granted / text）
 * 没授权 → 拒绝，不返回任何内容。
 */
public class PermReceiver extends BroadcastReceiver {

    private static final String TAG = "jiaji-rights";
    /** 回执桥写到 Download/jiaji_bridge/：单线程，避免并发抢 MediaProvider */
    private static final java.util.concurrent.ExecutorService BRIDGE_EX =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    /** HTTP API 用：最近一次 reply 的 tag / 内容（同进程直接读，毫秒级） */
    public static volatile String lastTag = "";
    public static volatile String lastBody = "";
    private static final String PREFIX = "com.as.jiajilock.r.";
    private static final String CMD = "com.as.jiajilock.c.";

    @Override
    public void onReceive(Context c, Intent in) {
        String a = (in == null || in.getAction() == null) ? "" : in.getAction();
        if (a.startsWith(CMD)) {
            command(c, a.substring(CMD.length()), in);
            return;
        }
        if (!a.startsWith(PREFIX)) return;
        String what = a.substring(PREFIX.length());
        boolean granted;
        if ("rights".equals(what) || "status".equals(what)) {
            granted = true;                       // 默认档：本来就开
        } else if ("update".equals(what)) {
            granted = AppRepo.flag(c, "cap_update", true);   // 默认开，可在权利许可里关
        } else if ("totals".equals(what)) {
            granted = AppRepo.flag(c, "cap_total", false);
        } else if ("log".equals(what)) {
            granted = AppRepo.flag(c, "cap_log", false);
        } else if ("left".equals(what)) {
            granted = AppRepo.flag(c, "cap_left", false);
        } else if ("route".equals(what)) {
            granted = AppRepo.flag(c, "cap_route", false);
        } else {
            granted = false;
        }
        String body;
        String blocked = barrierBlock(c, what);
        try {
            body = granted ? (blocked != null ? ("DENIED：" + blocked)
                    : data(c, what,
                            in == null ? 50 : in.getIntExtra("n", 50),
                            in == null ? 0 : in.getIntExtra("h", 0)))
                    : ("DENIED：通道「" + what + "」未授权（规则 → 权利许可）");
        } catch (Throwable t) {
            body = "ERROR：" + t;
        }
        String tag = (in == null) ? "" : in.getStringExtra("tag");
        reply(c, what, granted, body, tag);
    }

    // ---------------- 控制通道 ----------------
    private static void command(Context c, String what, Intent in) {
        // 没选运行模式 = 没完成初启动配置：不提供任何服务。
        // 以前只靠界面引导，模式为空时通道照样能改额度、冻结、锁定。
        String rm = AppRepo.getRunMode(c);
        if (rm == null || rm.trim().isEmpty()) {
            reply(c, what, false, "DENIED：还没选运行模式。"
                    + "请先在 App 里完成初启动配置（选模式 + 配权限），之后才会提供服务。");
            return;
        }
        boolean granted;
        if ("setlimit".equals(what) || "lock".equals(what) || "unlock".equals(what)) {
            granted = true;                       // 默认档：全屏锁定 / 更改应用额度
        } else if ("addlimit".equals(what)) {
            granted = AppRepo.flag(c, "cap_addlimit", false);
        } else if ("resetlimit".equals(what)) {
            granted = AppRepo.flag(c, "cap_resetlimit", false);
        } else if ("locklimit".equals(what)) {
            granted = AppRepo.flag(c, "cap_locklimit", false);
        } else if ("freeze".equals(what)) {
            granted = AppRepo.flag(c, "cap_freeze", false);
        } else if ("task".equals(what)) {
            granted = AppRepo.flag(c, "cap_task", false);
        } else if ("update".equals(what)) {
            // 签名校验兜底，默认放行；但任何本机应用都能触发一次下载，可在权利许可里关掉
            granted = AppRepo.flag(c, "cap_update", true);
        } else {
            granted = false;
        }
        if (!granted) {
            reply(c, what, false, "DENIED：控制通道「" + what + "」未授权（规则 → 权利许可）");
            return;
        }
        if ("task".equals(what) && !AppRepo.taskEnabled(c)) {
            reply(c, what, false, "DENIED：任务模式未开启（锁定页 → 任务模式）");
            return;
        }
        // 写命令幂等：插件在“没读到回执”时会重发（广播 -> 唤醒 -> act），
        // addlimit / task / lock 这类非幂等操作会被执行 2~3 次。带 tid 的命令只认第一次。
        String tid = (in == null) ? "" : in.getStringExtra("tid");
        tid = (tid == null) ? "" : tid.trim();
        if (tidDuplicate(c, tid)) {
            reply(c, what, true, "OK\ncmd=" + what + "\ndedup=1\t同一 tid 已执行过，不重复执行");
            return;
        }
        String blocked = barrierBlock(c, what);
        if (blocked != null) {
            reply(c, what, false, "DENIED：" + blocked);
            return;
        }
        String pkg = in.getStringExtra("pkg");
        pkg = (pkg == null) ? "" : pkg.trim();
        StringBuilder sb = new StringBuilder("OK\n");
        sb.append("cmd=").append(what).append('\n');
        try {
            if ("setlimit".equals(what)) {
                if (pkg.isEmpty()) {
                    reply(c, what, true, "ERR：缺 --es pkg");
                    return;
                }
                int min = clamp(in.getIntExtra("min", 0));
                int oldLim0 = AppRepo.getLimit(c, pkg);
                AppRepo.setLimitByBot(c, pkg, min);
                // 读回实际值：白名单 / 系统进程会被 setLimitRaw 拒绝，
                // 以前回执照样写 "limit=5"，与事实不符
                int afterLim = AppRepo.getLimit(c, pkg);
                // 「会不会有点太长了？」「...你要不把我删了吧？」：额度 ≤10min / =1min 且已被锁
                if (min > 0 && min <= 10 && AppRepo.limitLocked(c, pkg)) {
                    AppRepo.giveAch(c, "toolong");
                }
                if (min == 1 && AppRepo.limitLocked(c, pkg)) {
                    AppRepo.giveAch(c, "deleteme");
                }
                // 额度被调高（新上限 > 今日已用）→ 自动解冻放行
                if (min > oldLim0 && AppRepo.releaseIfUnderLimit(c, pkg)) {
                    sb.append("auto=已解冻（新上限 ").append(min).append("min > 今日已用）\n");
                }
                sb.append("pkg=").append(pkg).append("\tlimit=").append(afterLim)
                        .append("\tunit=minute").append(afterLim == 0 && min == 0 ? "（0 = 取消额度）" : "")
                        .append('\n');
                if (afterLim != min) {
                    sb.append("effective=false\tnote=未生效（白名单免疫 / 系统进程不参与额度）\n");
                }
            } else if ("addlimit".equals(what)) {
                if (pkg.isEmpty()) {
                    reply(c, what, true, "ERR：缺 --es pkg");
                    return;
                }
                int cur = AppRepo.getLimit(c, pkg);
                int delta = in.getIntExtra("delta", 0);
                if (delta > 1440) delta = 1440;          // 防呆：最多 ±1 天
                if (delta < -1440) delta = -1440;
                int now = clamp(cur + delta);
                AppRepo.setLimitByBot(c, pkg, now);   // 额度锁只拦界面，机（通道/HTTP）要能改
                int afterAdd = AppRepo.getLimit(c, pkg);   // 读回实际值（可能被白名单/系统进程拒绝）
                sb.append("pkg=").append(pkg).append("\t").append(cur).append(" -> ")
                        .append(afterAdd).append("\tunit=minute\n");
                if (afterAdd != now) {
                    sb.append("effective=false\tnote=未生效（白名单免疫 / 系统进程不参与额度）\n");
                }
                // 「心软的神！」加额度 /「心狠的硅基」扣额度
                if (delta > 0) AppRepo.giveAch(c, "kindgod");
                else if (delta < 0) AppRepo.giveAch(c, "silicon");
            } else if ("resetlimit".equals(what)) {
                // 「全部」必须显式声明：漏传 pkg 时以前会当成"清所有"，很容易误触发
                boolean all = pkg.isEmpty() && (in != null && in.getBooleanExtra("all", false));
                if (pkg.isEmpty() && !all) {
                    reply(c, what, false, "DENIED：缺 pkg。要重置全部请显式传 all=true"
                            + "（--ez all true / ?all=true）");
                    return;
                }
                // 关键顺序：resetUse 里会把 autoSus 清空，集合必须**先取出来**
                java.util.Set<String> autoBefore = all
                        ? new java.util.HashSet<String>(AppRepo.getAutoSus(c)) : null;
                AppRepo.resetUse(c, all ? "" : pkg, all);
                // 解冻一律丢后台：广播跑在主线程，一次解几十个 IPC 会顶到 ANR
                if (all) {
                    // 手动冻结不归"额度重置"管
                    try {
                        autoBefore.removeAll(AppRepo.getHardSus(c));
                    } catch (Throwable ignored) {
                    }
                    if (!autoBefore.isEmpty()) {
                        TrackerService.unfreezeStatic(c, autoBefore, "额度重置");
                    }
                    sb.append("unfreeze=").append(autoBefore.size()).append("（后台解冻）\n");
                } else if (!pkg.isEmpty()) {
                    // 手动冻结的不要被额度操作顺手解开（记录还在、应用能开 = 脏状态）
                    boolean isHard = false;
                    try {
                        isHard = AppRepo.getHardSus(c).contains(pkg);
                    } catch (Throwable ignored) {
                    }
                    if (!isHard) {
                        AppRepo.unsuspendAsync(pkg);
                        sb.append("unfreeze=ok\n");
                    } else {
                        sb.append("unfreeze=skip\tnote=手动冻结不归额度重置管\n");
                    }
                }
                // 让在跑的监视立刻忘掉内存里的旧值
                if (TrackerService.isEnabled(c)) {
                    Intent ii = new Intent(c, TrackerService.class);
                    ii.setAction(TrackerService.ACTION_RESET_PKG);
                    ii.putExtra("pkg", all ? "" : pkg);
                    sb.append(startServiceSafe(c, ii)).append('\n');
                }
                sb.append(all ? "reset=all\n" : ("reset=" + pkg + "\n"));
                sb.append("note=只清「已用时长」，不动上限\n");
            } else if ("locklimit".equals(what)) {
                boolean on = in.getBooleanExtra("on", true);
                int hours = in.getIntExtra("hours", 24);
                long until = clampLockUntil(on, hours, in.getLongExtra("until", 0L));
                String when = on ? new java.text.SimpleDateFormat("MM-dd HH:mm",
                        java.util.Locale.US).format(new java.util.Date(until)) : "";
                if (pkg.isEmpty() || "all".equals(pkg)) {
                    int nAll = 0;
                    for (String[] rr : AppRepo.limitedApps(c)) {
                        if (AppRepo.isWhitelisted(c, rr[0])) continue;
                        AppRepo.setLimitLockUntil(c, rr[0], on ? until : 0L);
                        nAll++;
                    }
                    sb.append("all=").append(nAll).append('\t')
                            .append(on ? ("until=" + when) : "locked=false").append('\n');
                } else {
                    AppRepo.setLimitLockUntil(c, pkg, on ? until : 0L);
                    sb.append("pkg=").append(pkg).append("\tlocked=").append(on)
                            .append(on ? ("\tuntil=" + when) : "").append('\n');
                    if (on) {
                        int lim2 = AppRepo.getLimit(c, pkg);
                        if (lim2 > 0 && lim2 <= 10) AppRepo.giveAch(c, "toolong");
                        if (lim2 == 1) AppRepo.giveAch(c, "deleteme");
                    }
                }
            } else if ("freeze".equals(what)) {
                String out2 = doFreeze(c, pkg, in.getBooleanExtra("on", true));
                if (out2.startsWith("DENIED")) {
                    reply(c, what, false, out2);
                    return;
                }
                sb.append(out2).append('\n');
            } else if ("task".equals(what)) {
                String kind = in.getStringExtra("kind");
                kind = (kind == null) ? "" : kind.trim();
                if (kind.isEmpty()) {
                    reply(c, what, true,
                            "ERR：缺 --es kind\n用法：--es kind charge|use [--es pkg xx]"
                                    + " [--ei min 30] [--ei floor 10]\n"
                                    + "  charge = 充电任务（插电或低于 floor 放行）\n"
                                    + "  use = 强制使用某应用（必须带 --es pkg）");
                    return;
                }
                if (!"charge".equals(kind) && pkg.isEmpty()) {
                    reply(c, what, true,
                            "ERR：kind=use 必须带 --es pkg（要强制使用哪个应用）");
                    return;
                }
                // kind 只认这两个：写错时原来会当 TASK_USE 派下去，taskPkg 为空 ->
                // 把所有非系统应用全冻上，而完成条件（curPkg 等于空串）永远不成立。
                if (!"charge".equals(kind) && !"use".equals(kind)) {
                    reply(c, what, true, "ERR：kind 只能是 charge 或 use（收到“" + kind + "”）");
                    return;
                }
                boolean charge = "charge".equals(kind);
                int tmin = Math.max(1, in.getIntExtra("min", 30));
                if (tmin > 1440) tmin = 1440;          // 一天封顶
                Intent ii = new Intent(c, LockService.class);
                ii.setAction("com.as.jiajilock.lock");
                // 充电任务没有倒计时；强制使用任务必须带时长，否则锁定服务 1 秒后就自己收工
                ii.putExtra("minutes", charge ? 0 : tmin);
                ii.putExtra("task", charge ? AppRepo.TASK_CHARGE : AppRepo.TASK_USE);
                ii.putExtra("taskPkg", pkg);
                ii.putExtra("taskMin", tmin);
                // 通道派任务以前不写持久状态：status.task 会一直停在旧的 charge
                AppRepo.setTask(c, charge ? AppRepo.TASK_CHARGE : AppRepo.TASK_USE);
                AppRepo.setTaskPkg(c, pkg);
                AppRepo.setTaskMin(c, tmin);
                AppRepo.setTaskRunning(c, true);
                int floorV = Math.max(1, in.getIntExtra("floor", 10));
                if (floorV > 100) floorV = 100;
                ii.putExtra("taskFloor", floorV);
                ii.putExtra("emergency", true);
                sb.append(startServiceSafe(c, ii)).append('\n');
                sb.append("task=").append(charge ? "charge" : "use").append('\n');
            } else if ("lock".equals(what)) {
                // moderate 等级：通道层就拒绝，并回执（不再只靠 Service 里的 Toast）
                String pre = in.getStringExtra("pass");
                if (pre == null || pre.isEmpty()) pre = in.getStringExtra("passcode");
                if (AppRepo.getMode(c) == AppRepo.MODE_MODERATE
                        && (pre == null || pre.isEmpty())) {
                    reply(c, what, false,
                            "DENIED: moderate 等级必须带口令（pass 或 passcode）");
                    return;
                }
                Intent ii = new Intent(c, LockService.class);
                ii.setAction("com.as.jiajilock.lock");
                ii.putExtra("minutes", Math.max(1, Math.min(120, in.getIntExtra("min", 10))));
                String ps = in.getStringExtra("pass");
                if (ps == null || ps.isEmpty()) ps = in.getStringExtra("passcode");
                if (ps != null && !ps.isEmpty()) ii.putExtra("passcode", ps);
                String mg = in.getStringExtra("msg");
                if (mg == null || mg.isEmpty()) mg = in.getStringExtra("message");
                if (mg != null && !mg.isEmpty()) ii.putExtra("message", mg);
                ii.putExtra("emergency", true);
                sb.append(startServiceSafe(c, ii)).append('\n');
                sb.append("lock dispatched")
                        .append("\tmin=").append(Math.max(1, Math.min(120,
                                in.getIntExtra("min", 10))))
                        .append("\tpass=").append(
                                (ps != null && !ps.isEmpty()
                                        && AppRepo.getMode(c) != AppRepo.MODE_HIGH) ? "yes" : "no")
                        .append("\tmsg=").append(mg != null && !mg.isEmpty() ? "yes" : "no")
                        .append('\n');
                        sb.append("verify=请读 r.status 的 locked / lockLeftSec\n");
                if (AppRepo.getMode(c) == AppRepo.MODE_MODERATE
                        && (ps == null || ps.isEmpty())) {
                    sb.append("note=moderate 必须带口令\n");
                }
            } else if ("update".equals(what)) {
                String act = in.getStringExtra("action");
                act = (act == null) ? "check" : act.trim();
                if (act.isEmpty()) act = "check";
                if ("verify".equals(act)) {
                    String path = in.getStringExtra("path");
                    path = (path == null) ? "" : path.trim();
                    if (!path.startsWith("/storage/") && !path.startsWith("/sdcard/")) {
                        sb.append("ERR：path 必须是外部存储下的路径\n");
                    } else {
                        // 解析 APK 可能要几百毫秒到几秒（取决于包大小），不能在广播主线程里跑
                        final Context app = c.getApplicationContext();
                        final String vp = path;
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                String r = UpdateSvc.verifyLocal(app, vp);
                                AppRepo.setUpdLast(app, r);
                                AppRepo.addLog(app, "更新verify：" + r.replace('\n', ' '));
                            }
                        }, "jiaji-verify").start();
                        sb.append("action=verify\n");
                        sb.append("started=1\n");
                        sb.append("note=后台校验中，稍后用 r.update 读结果\n");
                    }
                } else if ("result".equals(act)) {
                    String last = AppRepo.getUpdLast(c);
                    sb.append(last.isEmpty() ? "（还没有结果）" : last).append('\n');
                } else {
                    final Context app = c.getApplicationContext();
                    final boolean doInstall = "install".equals(act);
                    final boolean dlOnly = "download".equals(act);   // 只下载 + 校验，不装
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                String r = dlOnly ? UpdateSvc.install(app, false)
                                        : (doInstall ? UpdateSvc.install(app, true)
                                        : UpdateSvc.check(app));
                                AppRepo.setUpdLast(app, r);
                                AppRepo.addLog(app, "更新" + (doInstall ? "安装" : "检查")
                                        + "：" + r.replace('\n', ' '));
                            } catch (Throwable t) {
                                AppRepo.setUpdLast(app, "ERR：" + t);
                            }
                        }
                    }).start();
                    sb.append("action=").append(act).append('\n');
                    sb.append("started=1\n");
                    sb.append("note=后台执行中，稍后用 r.update 读结果\n");
                }
            } else if ("unlock".equals(what)) {
                Intent ii = new Intent(c, LockService.class);
                ii.setAction("com.as.jiajilock.unlock");
                sb.append(startServiceSafe(c, ii)).append('\n');
                sb.append("unlock dispatched").append("\ttarget=")
                        .append(LockService.ACTIVE ? "locked" : "none").append('\n');
            } else {
                reply(c, what, true, "ERR：未知控制通道");
                return;
            }
        } catch (Throwable t) {
            sb.append("ERR: ").append(t).append('\n');
        }
        reply(c, what, true, sb.toString());
    }

    /**
     * 起服务。Android 12+ 对"后台启动前台服务"有限制：
     * 应用没有任何可见界面 / 前台服务时，startForegroundService 会被
     * ForegroundServiceStartNotAllowedException 挡掉（悬浮窗权限是官方豁免之一）。
     * 所以这里逐级退让，并在失败时把现场原因一并写进回执，避免只看到一句 FAILED。
     */
    private static String startServiceSafe(Context c, Intent i) {
        try {
            c.startForegroundService(i);
            return "start=startForegroundService ok";
        } catch (Throwable t) {
            Log.w(TAG, "startForegroundService 被挡: " + t);
            try {
                // 后台起前台服务可能被系统拒绝（Android 12+），能退化成 startService 就先试
                c.startService(i);
                return "start=startForegroundService BLOCKED(" + t.getClass().getSimpleName()
                        + ") -> startService ok" + startHint(c);
            } catch (Throwable t2) {
                Log.e(TAG, "startService 也失败: " + t2);
                return "start=FAILED " + t2 + startHint(c);
            }
        }
    }

    /** 服务起不来时，把最可能的原因直接写进回执（省得用户只看到 FAILED） */
    private static String startHint(Context c) {
        StringBuilder sb = new StringBuilder();
        try {
            if (!android.provider.Settings.canDrawOverlays(c)) {
                sb.append("\nHINT：没有「悬浮窗」权限。安卓 12+ 在 App 处于后台时")
                        .append("启动锁定服务会被系统拒绝，请在 App 里授予悬浮窗权限。");
            }
        } catch (Throwable ignored) {
        }
        try {
            if (!TrackerService.isEnabled(c)) {
                sb.append("\nHINT：当前没有开启监控（进程/服务不在），")
                        .append("建议打开监控，或先手动启动一次 App。");
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    /** 仅屏障模式下，跟"监控 / 额度"有关的通道一律不可用（返回原因，可用则返回 null） */
    private static String barrierBlock(Context c, String what) {
        if ("monitoring".equals(AppRepo.getRunMode(c))) return null;
        String[] need = {"totals", "log", "left", "route",
                "setlimit", "addlimit", "resetlimit", "locklimit", "task", "freeze"};
        for (String s : need) {
            if (s.equals(what)) {
                return "当前是「仅屏障模式」，通道「" + what + "」不可用（额度/监控属于 monitoring）";
            }
        }
        return null;
    }

    /**
     * 直接冻结 / 解冻的唯一实现：广播（command）和 HTTP（execCmd）共用这一份，
     * 免得又出现「两处副本只改一半」。
     * 规则：
     *   - 白名单（含 FORCED 强制名单）绝对不冻
     *   - 包名必须合法
     *   - 冻结记进 hard_sus，跨天自动解除
     */
    private static String doFreeze(Context c, String pkg, boolean on) {
        String p = (pkg == null) ? "" : pkg.trim();
        if (p.isEmpty()) return "ERR：缺 pkg";
        if (!AppRepo.validPkg(p)) return "ERR：包名无效（" + p + "）";
        // 两条限制只针对"冻结"。解冻是"放出来"，任何情况下都必须允许，
        // 否则白名单/系统应用一旦被旧 bug 或别的工具冻住，就没有救急通道了。
        if (on) {
            // 「免疫一切」先于“装没装”：白名单里的包（含 Operit 2 这种还没装的）直接拒
            if (AppRepo.isWhitelisted(c, p)) {
                return "DENIED：白名单应用免疫，不冻结（" + p + "）";
            }
            if (!AppRepo.installed(c, p)) return "ERR：未安装（" + p + "）";
            if (AppRepo.isSystemApp(c, p)) {
                return "DENIED：系统进程不允许直接冻结（" + p + "）";
            }
        }
        // 解冻前先把 hardSus 摘掉：releaseFreeze 见到 hardSus 会直接返回，
        // 记录不掉，下一个 tick 又会被 enforceLimits 冻回去。
        if (!on) {
            try {
                Set<String> hs = AppRepo.getHardSus(c);
                hs.remove(p);
                AppRepo.setHardSus(c, hs);
            } catch (Throwable ignored) {
            }
        }
        // 主线程（广播 onReceive）不能长等：超时多给一半就会 ANR。
        boolean onMain = android.os.Looper.myLooper() == android.os.Looper.getMainLooper();
        String[] r = AppRepo.pmSync(on, p, onMain ? 1500L : 3000L);
        String st = r[0];
        String raw = (r.length > 1 && r[1] != null) ? r[1] : "";
        String head = firstLine(raw);
        if (on) {
            if ("ok".equals(st)) {
                try {
                    Set<String> hs = AppRepo.getHardSus(c);
                    hs.add(p);
                    AppRepo.setHardSus(c, hs);
                } catch (Throwable ignored) {
                }
                AppRepo.addLog(c, "手动冻结：" + p + "（24 点自动解除）");
                return "pkg=" + p + "\tfreeze=on\tnote=24 点自动解除";
            }
            if ("pending".equals(st)) {
                // pm 卡住：结果未知，不能回 freeze=on 骗调用方
                AppRepo.addLog(c, "手动冻结待确认：" + p + "（pm 超时）");
                return "pkg=" + p + "\tfreeze=on-pending\tnote=pm 超时，结果见 status";
            }
            AppRepo.addLog(c, "手动冻结失败：" + p + " " + raw);
            return "pkg=" + p + "\tfreeze=failed\t" + head;
        }
        if ("ok".equals(st)) {
            // 服务在跑时由 ACTION_UNFREEZE 记一条（批量时会合并），这里只在它没跑时补
            boolean run = TrackerService.isEnabled(c);
            AppRepo.clearFreezeRecords(c, p);
            if (!run) AppRepo.addLog(c, "已解冻：" + p);
            return "pkg=" + p + "\tfreeze=off";
        }
        if ("pending".equals(st)) {
            // 结果未知：本地记录先留着（宁可下次再解一次，也不留僵尸冻结）
            AppRepo.addLog(c, "解冻待确认：" + p + "（pm 超时，记录保留）");
            return "pkg=" + p + "\tfreeze=off-pending\tnote=pm 超时，记录保留，结果见 status";
        }
        // 真失败：入队重试，别把记录清空
        try {
            Set<String> pend = AppRepo.getUnfreezePending(c);
            pend.add(p);
            AppRepo.setUnfreezePending(c, pend);
        } catch (Throwable ignored) {
        }
        AppRepo.addLog(c, "解冻失败：" + p + " " + raw);
        return "pkg=" + p + "\tfreeze=failed\t" + head;
    }

    /** pm 原始输出只取首行，回执里不塞整段堆栈 */
    private static String firstLine(String s) {
        if (s == null) return "(无输出)";
        int i = s.indexOf('\n');
        String t = (i < 0 ? s : s.substring(0, i)).trim();
        if (t.isEmpty()) return "(无输出)";
        return t.length() > 80 ? t.substring(0, 80) : t;
    }

    private static final Object TID_LOCK = new Object();

    /** 记一条 tid（只保留最近 20 个）；返回 true = 这个 tid 已经处理过 */
    private static boolean tidDuplicate(Context c, String tid) {
        if (tid == null || tid.isEmpty()) return false;
        try {
            synchronized (TID_LOCK) {
                android.content.SharedPreferences sp =
                        c.getSharedPreferences("jiajilock_apps", 0);
                String all = sp.getString("tid_done", "");
                java.util.LinkedList<String> keep = new java.util.LinkedList<String>();
                if (all != null && !all.isEmpty()) {
                    for (String x : all.split(",")) {
                        x = x.trim();
                        if (x.isEmpty()) continue;
                        if (x.equals(tid)) return true;
                        keep.add(x);
                    }
                }
                keep.add(tid);
                while (keep.size() > 20) keep.removeFirst();
                StringBuilder sb = new StringBuilder();
                for (String x : keep) {
                    if (sb.length() > 0) sb.append(',');
                    sb.append(x);
                }
                sp.edit().putString("tid_done", sb.toString()).apply();
                return false;
            }
        } catch (Throwable t) {
            return false;
        }
    }

    private static int clamp(int v) {
        if (v < 0) return 0;
        return Math.min(v, 24 * 60);
    }

    /** 结果三连：logcat + 文件 + 回播 */
    /**
     * locklimit 的 hours / until 统一收口：界面滑条是 1~168 小时，通道不能绕过。
     * 广播（command）和 HTTP（execCmd）两份副本共用这一份 —— 之前两次都是「只改了广播那份」。
     */
    private static long clampLockUntil(boolean on, int hours, long until) {
        if (!on) return 0L;
        if (hours < 1) hours = 1;
        if (hours > 168) hours = 168;
        long now = System.currentTimeMillis();
        if (until <= 0) until = now + (long) hours * 3600000L;
        long maxUntil = now + 168L * 3600000L;
        if (until > maxUntil) until = maxUntil;   // 别让通道把某个应用锁到「人永远解不开」
        return until;
    }

    private static void reply(Context c, String name, boolean granted, String body) {
        reply(c, name, granted, body, "");
    }

    private static void reply(Context c, String name, boolean granted, String body, String tag) {
        lastBody = body;
        lastTag = (tag == null) ? "" : tag;
        Log.i(TAG, name + (granted ? " OK" : " DENIED") + "\n" + body);
        try {
            File dir = new File(c.getExternalFilesDir(null), "rights");
            if (!dir.exists()) dir.mkdirs();
            // name 白名单：广播 action 写成 com.as.jiajilock.r../../upd/x 时不能越出 rights/
            String safeName = (name != null && name.matches("[A-Za-z0-9_.]+")) ? name : "unknown";
            FileOutputStream fo = new FileOutputStream(new File(dir, safeName + ".txt"));
            fo.write((body + "\n").getBytes("UTF-8"));
            fo.close();
            if (tag != null && !tag.trim().isEmpty()) {
                // 并发读会互相盖：可以用 --es tag xxx 指定一个唯一后缀
                String safe = tag.trim().replaceAll("[^A-Za-z0-9_.-]", "_");
                FileOutputStream fo2 = new FileOutputStream(
                        new File(dir, safeName + "_" + safe + ".txt"));
                fo2.write((body + "\n").getBytes("UTF-8"));
                fo2.close();
            }
        } catch (Throwable t) {
            Log.e(TAG, "write fail: " + t);
        }
        // 回执桥：部分 ROM 把 Android/data 锁得连 Shizuku shell 都读不到，
        // 插件那边会改读 Download/jiaji_bridge/。这里两份都写，尽力而为。
        try {
            String sn = (name != null && name.matches("[A-Za-z0-9_.]+")) ? name : "unknown";
            final String bn = sn + ".txt";
            final String bt = (tag != null && !tag.trim().isEmpty())
                    ? sn + "_" + tag.trim().replaceAll("[^A-Za-z0-9_.-]", "_") + ".txt" : null;
            final String bBody = body + "\n";
            final Context appCtx = c.getApplicationContext();
            BRIDGE_EX.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        AppRepo.bridgeExport(appCtx, bn, bBody);
                        if (bt != null) AppRepo.bridgeExport(appCtx, bt, bBody);
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
        try {
            Intent r = new Intent("com.as.jiajilock.r.result");
            String bp = AppRepo.bcTarget(c);
            if (bp != null && !bp.trim().isEmpty()) r.setPackage(bp.trim());
            r.putExtra("name", name);
            r.putExtra("granted", granted);
            r.putExtra("text", body);
            c.sendBroadcast(r);
        } catch (Throwable ignored) {
        }
    }

    private static String data(Context c, String what) {
        return data(c, what, 50, 0);
    }

    private static String data(Context c, String what, int n) {
        return data(c, what, n, 0);
    }

    private static String data(Context c, String what, int n, int h) {
        StringBuilder sb = new StringBuilder();
        sb.append("time=").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date())).append('\n');
        sb.append("# 时间单位：秒（min/delta 参数单位：分钟）\n");
        if ("rights".equals(what)) {
            sb.append("默认(常开)：基础状态信息 / 全屏锁定·解除锁定 / 更改应用额度\n");
            String[][] caps = {
                    {"cap_total", "所有已使用应用时长信息"},
                    {"cap_log", "日志信息"},
                    {"cap_left", "剩余应用额度"},
                    {"cap_route", "读取某时段完整移动路线及停留时长"},
                    {"cap_locklimit", "锁定应用额度"},
                    {"cap_addlimit", "扣减 / 增加应用额度"},
                    {"cap_resetlimit", "重置应用额度"},
                    {"cap_task", "强制使用应用任务"},
                    {"cap_freeze", "直接冻结 / 解冻应用"},
                    {"cap_update", "检查更新 / 下载安装"},
            };
            for (String[] k : caps) {
                // cap_update 是默认档（没写过就是开），其余默认关
                boolean def = "cap_update".equals(k[0]);
                sb.append(AppRepo.flag(c, k[0], def) ? "[开] " : "[关] ").append(k[1]).append('\n');
            }
        } else if ("status".equals(what)) {
            sb.append("monitor=").append(TrackerService.isEnabled(c) ? "running" : "stopped").append('\n');
            sb.append("foreground=").append(TrackerService.sLabel == null
                    || TrackerService.sLabel.isEmpty() ? "-" : TrackerService.sLabel).append('\n');
            sb.append("dwellSec=").append(TrackerService.sDwell).append('\n');
            sb.append("todaySec=").append(TrackerService.sTotal).append('\n');
            sb.append("logCount=").append(AppRepo.getLogCount(c)).append('\n');
            sb.append("mode=").append(AppRepo.getRunMode(c)).append('\n');            sb.append("level=").append(AppRepo.getMode(c)).append('\n');
            sb.append("task=").append(AppRepo.isTaskRunning(c)
                    ? AppRepo.getTask(c) : AppRepo.TASK_NONE).append('\n');
            sb.append("panelOn=").append(AppRepo.flag(c, "panel_on", true)).append('\n');
            sb.append("panelHidden=").append(TrackerService.panelHiddenNow()).append('\n');
            sb.append("locked=").append(LockService.ACTIVE).append('\n');
            long leftS = LockService.LEFT_SEC;
            if (LockService.LEFT_UNTIL > 0) {
                long d = (LockService.LEFT_UNTIL - System.currentTimeMillis() + 999) / 1000;
                leftS = d > 0 ? d : 0;
            }
            sb.append("lockLeftSec=").append(leftS).append('\n');
            sb.append("lockInfo=").append(LockService.LOCK_INFO).append('\n');
            sb.append("stop_sec_screen=").append(AppRepo.stopSec(c, "screen")).append('\n');
            sb.append("stop_sec_notouch=").append(AppRepo.stopSec(c, "notouch")).append('\n');
            sb.append("stop_sec_nofg=").append(AppRepo.stopSec(c, "nofg")).append('\n');
            sb.append("stop_sec_gap=").append(AppRepo.stopSec(c, "gap")).append('\n');
            sb.append("noTouchSec=").append(AppRepo.getNoTouchSec(c)).append('\n');
            sb.append("fgIsGame=").append(AppRepo.isGamePkg(c, TrackerService.sPkg)).append('\n');
            sb.append("fgPkg=").append(TrackerService.sPkg).append('\n');
            sb.append("fgOrient=").append(AppRepo.fgOrientation(c, TrackerService.sPkg)).append('\n');
            sb.append("dwellMaxToday=").append(AppRepo.dwellMax(c)).append('\n');
            sb.append("dwellMaxWho=").append(AppRepo.dwellMaxLabel(c)).append('\n');
            sb.append("switchCntToday=").append(AppRepo.dwellCnt(c)).append('\n');
            sb.append("dbg=").append(TrackerService.sHint).append('\n');
            // Shizuku 压力诊断：本进程启动以来跑了多少次 shell、最近一次耗时
            sb.append("shCalls=").append(ShizukuBridge.shCalls)
                    .append(" shFail=").append(ShizukuBridge.shFailCnt)
                    .append(" shLastMs=").append(ShizukuBridge.shLastMs)
                    .append(" shPerMin=").append(ShizukuBridge.shPerMin()).append('\n');
            // romScreen=yes 时「补记封顶 30 分钟」永不触发（说明这台 ROM 记亮灭屏事件）
            sb.append("romScreen=").append(TrackerService.sRomScreen);
            if ("?".equals(TrackerService.sRomScreen)) sb.append("（服务刚起来还没探到，稍等再看）");
            sb.append('\n');
            // 冻结现状：通道说"冻上了"，用户自己也能用三项数字核对
            sb.append("autoSus=").append(AppRepo.getAutoSus(c).size())
                    .append(" hardSus=").append(AppRepo.getHardSus(c).size())
                    .append(" suspended=").append(AppRepo.getSuspended(c).size()).append('\n');
            java.util.Set<String> sys = TrackerService.susSnapshot();
            sb.append("sysSuspended=").append(sys == null ? "-" : String.valueOf(sys.size()))
                    .append('\n');
            sb.append("pendingUnfreeze=").append(AppRepo.getUnfreezePending(c).size()).append('\n');

        } else if ("totals".equals(what)) {
            List<String[]> t = AppRepo.todayTotals(c);
            if (t.isEmpty()) sb.append("(今天没有记录)\n");
            for (String[] r : t) {
                sb.append(name(c, r[0])).append('\t').append(r[0]).append('\t')
                        .append(r[1]).append("s\n");
            }
        } else if ("log".equals(what)) {
            String s = AppRepo.getLog(c);
            if (s == null || s.isEmpty()) {
                sb.append("(日志为空)\n");
            } else {
                int lim = n <= 0 ? 50 : Math.min(n, 200);      // 1~200，默认 50
                String[] lines = s.split("\n");
                int show = Math.min(lim, lines.length);
                sb.append("log=最近 ").append(show).append(" 条（共 ").append(lines.length)
                        .append(" 条，可用 n 参数调整 1~200）\n");
                for (int i = 0; i < show; i++) sb.append(lines[i]).append('\n');
            }
        } else if ("left".equals(what)) {
            List<String[]> lim = AppRepo.limitedApps(c);
            if (lim.isEmpty()) sb.append("(没有设置额度的应用)\n");
            java.util.Map<String, Integer> used = new java.util.HashMap<String, Integer>();
            for (String[] r : AppRepo.todayTotals(c)) used.put(r[0], Integer.parseInt(r[1]));
            for (String[] r : lim) {
                int cap = Integer.parseInt(r[1]) * 60;
                Integer u = used.get(r[0]);
                int uu = u == null ? 0 : u;
                sb.append(name(c, r[0])).append('\t').append(r[0]).append("\t已用=")
                        .append(uu).append("s\t上限=").append(cap).append("s\t剩余=")
                        .append(Math.max(0, cap - uu)).append("s");
                // 额度锁状态：人改不动 / 机还能改，解锁时间也一并给出来
                long lu = AppRepo.limitLockUntil(c, r[0]);
                if (lu > System.currentTimeMillis()) {
                    sb.append("\tlocked=1\tuntil=")
                            .append(new java.text.SimpleDateFormat("MM-dd HH:mm",
                                    java.util.Locale.US).format(new java.util.Date(lu)));
                } else {
                    sb.append("\tlocked=0");
                }
                sb.append('\n');
            }
        } else if ("route".equals(what)) {
            List<String[]> rt = AppRepo.todayRoutes(c);
            long from = 0;
            int hh = h;                                  // "今天"最多 24 小时，超出的按全天算
            if (hh < 0) hh = 0;
            if (hh > 24) hh = 24;
            if (hh > 0) from = System.currentTimeMillis() - (long) hh * 3600000L;
            List<String[]> pick = new java.util.ArrayList<String[]>();
            for (String[] r : rt) {
                if (from > 0 && AppRepo.routeTs(r[0]) < from) continue;
                pick.add(r);
            }
            sb.append("route=今天的应用停留时间线（按时段聚合；本机不采集定位）")
                    .append(hh > 0 ? ("，只看最近 " + hh + " 小时") : "，全天").append('\n');
            if (pick.isEmpty()) {
                sb.append("(该时段没有记录)\n");
            } else {
                int lim = n <= 0 ? 50 : Math.min(n, 400);     // 1~400，默认 50（同 log 的 n）
                int show = Math.min(lim, pick.size());
                long sum = 0;
                for (String[] r : pick) {
                    try { sum += Long.parseLong(r[2]); } catch (Throwable t) { }
                }
                sb.append("count=").append(show).append(" total=").append(pick.size())
                        .append("，可用 n 调整 1~400").append('\n');
                sb.append("sum=").append(AppRepo.fmtDur(sum)).append("（该时段全部 ")
                        .append(pick.size()).append(" 段）\n");
                sb.append("# 开始 \t应用\t停留\t包名（最新在前）\n");
                for (int i = 0; i < show; i++) {
                    String[] r = pick.get(i);
                    long d;
                    try { d = Long.parseLong(r[2]); } catch (Throwable t) { d = 0; }
                    sb.append(r[0]).append('\t').append(name(c, r[1])).append('\t')
                            .append(AppRepo.fmtDur(d)).append('\t').append(r[1]).append('\n');
                }
            }
        } else if ("update".equals(what)) {
            String last = AppRepo.getUpdLast(c);
            sb.append(last.isEmpty() ? "(还没有结果，先发 c.update action=check|install)" : last);
        } else {
            sb.append("(未知通道)");
        }
        return sb.toString();
    }

    // ================= HTTP API 用的直调入口（不经过广播） =================

    private static String[] R(String name, boolean ok, String body) {
        return new String[]{name, ok ? "1" : "0", body};
    }

    /** 直接执行一次"读取/控制"，返回 {name, granted(1/0), body}。逻辑与广播路径一致。 */
    public static String[] exec(Context c, Intent in) {
        String a = (in == null || in.getAction() == null) ? "" : in.getAction();
        if (a.startsWith(CMD)) return execCmd(c, a.substring(CMD.length()), in);
        if (!a.startsWith(PREFIX)) return R("", false, "ERR：未知 action");
        String what = a.substring(PREFIX.length());
        boolean granted;
        if ("rights".equals(what) || "status".equals(what) || "update".equals(what)) {
            granted = true;
        } else if ("totals".equals(what)) {
            granted = AppRepo.flag(c, "cap_total", false);
        } else if ("log".equals(what)) {
            granted = AppRepo.flag(c, "cap_log", false);
        } else if ("left".equals(what)) {
            granted = AppRepo.flag(c, "cap_left", false);
        } else if ("route".equals(what)) {
            granted = AppRepo.flag(c, "cap_route", false);
        } else {
            granted = false;
        }
        String body;
        String blocked = barrierBlock(c, what);
        try {
            body = granted ? (blocked != null ? ("DENIED：" + blocked)
                    : data(c, what,
                            in == null ? 50 : in.getIntExtra("n", 50),
                            in == null ? 0 : in.getIntExtra("h", 0)))
                    : ("DENIED：通道「" + what + "」未授权（规则 → 权利许可）");
        } catch (Throwable t) {
            body = "ERROR：" + t;
        }
        return R(what, granted, body);
    }

    private static String[] execCmd(Context c, String what, Intent in) {
        boolean granted;
        if ("setlimit".equals(what) || "lock".equals(what) || "unlock".equals(what)) {
            granted = true;
        } else if ("addlimit".equals(what)) {
            granted = AppRepo.flag(c, "cap_addlimit", false);
        } else if ("resetlimit".equals(what)) {
            granted = AppRepo.flag(c, "cap_resetlimit", false);
        } else if ("locklimit".equals(what)) {
            granted = AppRepo.flag(c, "cap_locklimit", false);
        } else if ("freeze".equals(what)) {
            granted = AppRepo.flag(c, "cap_freeze", false);
        } else if ("task".equals(what)) {
            granted = AppRepo.flag(c, "cap_task", false);
        } else if ("update".equals(what)) {
            granted = true;   // 更新安装有签名校验兜底，默认放行
        } else {
            granted = false;
        }
        if (!granted) {
            return R(what, false, "DENIED：控制通道「" + what + "」未授权（规则 → 权利许可）");
        }
        if ("task".equals(what) && !AppRepo.taskEnabled(c)) {
            return R(what, false, "DENIED：任务模式未开启（锁定页 → 任务模式）");
        }
        String blocked = barrierBlock(c, what);
        if (blocked != null) {
            return R(what, false, "DENIED：" + blocked);
        }
        String pkg = in.getStringExtra("pkg");
        pkg = (pkg == null) ? "" : pkg.trim();
        StringBuilder sb = new StringBuilder("OK\n");
        sb.append("cmd=").append(what).append('\n');
        try {
            if ("setlimit".equals(what)) {
                if (pkg.isEmpty()) return R(what, true, "ERR：缺 pkg");
                int min = clamp(in.getIntExtra("min", 0));
                int oldLim0 = AppRepo.getLimit(c, pkg);
                AppRepo.setLimitByBot(c, pkg, min);
                if (min > 0 && min <= 10 && AppRepo.limitLocked(c, pkg)) {
                    AppRepo.giveAch(c, "toolong");
                }
                if (min == 1 && AppRepo.limitLocked(c, pkg)) {
                    AppRepo.giveAch(c, "deleteme");
                }
                if (min > oldLim0 && AppRepo.releaseIfUnderLimit(c, pkg)) {
                    sb.append("auto=已解冻（新上限 ").append(min).append("min > 今日已用）\n");
                }
                sb.append("pkg=").append(pkg).append("\tlimit=").append(min)
                        .append("\tunit=minute").append(min == 0 ? "（0 = 取消额度）" : "")
                        .append('\n');
            } else if ("addlimit".equals(what)) {
                if (pkg.isEmpty()) return R(what, true, "ERR：缺 pkg");
                int cur = AppRepo.getLimit(c, pkg);
                int delta = in.getIntExtra("delta", 0);
                if (delta > 1440) delta = 1440;
                if (delta < -1440) delta = -1440;
                int now2 = clamp(cur + delta);
                // 和广播那份保持一致：额度锁只拦界面，HTTP / 插件也要改得动
                AppRepo.setLimitByBot(c, pkg, now2);
                sb.append("pkg=").append(pkg).append("\t").append(cur).append(" -> ")
                        .append(now2).append("\tunit=minute\n");
                if (delta > 0) AppRepo.giveAch(c, "kindgod");
                else if (delta < 0) AppRepo.giveAch(c, "silicon");
            } else if ("resetlimit".equals(what)) {
                // 与广播版同一套约定：全部必须显式 all=true；先取集合再 resetUse；手动冻结不碰
                boolean all = pkg.isEmpty() && (in != null && in.getBooleanExtra("all", false));
                if (pkg.isEmpty() && !all) {
                    return R(what, false, "DENIED：缺 pkg。要重置全部请显式传 all=true（?all=true）");
                }
                java.util.Set<String> autoBefore = all
                        ? new java.util.HashSet<String>(AppRepo.getAutoSus(c)) : null;
                AppRepo.resetUse(c, all ? "" : pkg, all);
                if (all) {
                    try {
                        autoBefore.removeAll(AppRepo.getHardSus(c));
                    } catch (Throwable ignored) {
                    }
                    if (!autoBefore.isEmpty()) {
                        TrackerService.unfreezeStatic(c, autoBefore, "额度重置");
                    }
                    sb.append("unfreeze=").append(autoBefore.size()).append("\n");
                } else {
                    boolean hardOne = false;
                    try {
                        hardOne = AppRepo.getHardSus(c).contains(pkg);
                    } catch (Throwable ignored) {
                    }
                    if (!hardOne) {
                        AppRepo.unsuspendAsync(pkg);
                        sb.append("unfreeze=ok\n");
                    } else {
                        sb.append("unfreeze=skip\tnote=手动冻结不归额度重置管\n");
                    }
                }
                if (TrackerService.isEnabled(c)) {
                    Intent ii = new Intent(c, TrackerService.class);
                    ii.setAction(TrackerService.ACTION_RESET_PKG);
                    ii.putExtra("pkg", all ? "" : pkg);
                    sb.append(startServiceSafe(c, ii)).append('\n');
                }
                sb.append(all ? "reset=all\n" : ("reset=" + pkg + "\n"));
                sb.append("note=只清「已用时长」，不动上限\n");
            } else if ("locklimit".equals(what)) {
                boolean on = in.getBooleanExtra("on", true);
                int hours = in.getIntExtra("hours", 24);
                long until = clampLockUntil(on, hours, in.getLongExtra("until", 0L));
                String when = on ? new java.text.SimpleDateFormat("MM-dd HH:mm",
                        java.util.Locale.US).format(new java.util.Date(until)) : "";
                if (pkg.isEmpty() || "all".equals(pkg)) {
                    for (String[] rr : AppRepo.limitedApps(c)) {
                        if (AppRepo.isWhitelisted(c, rr[0])) continue;
                        AppRepo.setLimitLockUntil(c, rr[0], on ? until : 0L);
                    }
                    sb.append("all=").append(on ? ("until=" + when) : "locked=false").append('\n');
                } else {
                    AppRepo.setLimitLockUntil(c, pkg, on ? until : 0L);
                    sb.append("pkg=").append(pkg).append("\tlocked=").append(on)
                            .append(on ? ("\tuntil=" + when) : "").append('\n');
                }
                if (on && !pkg.isEmpty() && !"all".equals(pkg)) {
                    int lim2 = AppRepo.getLimit(c, pkg);
                    if (lim2 > 0 && lim2 <= 10) AppRepo.giveAch(c, "toolong");
                    if (lim2 == 1) AppRepo.giveAch(c, "deleteme");
                }
            } else if ("freeze".equals(what)) {
                sb.append(doFreeze(c, pkg, in.getBooleanExtra("on", true))).append((char) 10);
            } else if ("task".equals(what)) {
                String kind = in.getStringExtra("kind");
                kind = (kind == null) ? "" : kind.trim();
                if (kind.isEmpty()) {
                    return R(what, true, "ERR：缺 kind（charge|use）");
                }
                if (!"charge".equals(kind) && !"use".equals(kind)) {
                    return R(what, true, "ERR：kind 只能是 charge 或 use（收到 “" + kind + "”）");
                }
                if (!"charge".equals(kind) && pkg.isEmpty()) {
                    return R(what, true, "ERR：kind=use 必须带 pkg");
                }
                boolean charge = "charge".equals(kind);
                int tmin = Math.max(1, in.getIntExtra("min", 30));
                Intent ii = new Intent(c, LockService.class);
                ii.setAction("com.as.jiajilock.lock");
                // 充电任务没有倒计时；强制使用任务必须带时长，否则锁定服务 1 秒后就自己收工
                ii.putExtra("minutes", charge ? 0 : tmin);
                ii.putExtra("task", charge ? AppRepo.TASK_CHARGE : AppRepo.TASK_USE);
                ii.putExtra("taskPkg", pkg);
                ii.putExtra("taskMin", tmin);
                // 通道派任务以前不写持久状态：status.task 会一直停在旧的 charge
                AppRepo.setTask(c, charge ? AppRepo.TASK_CHARGE : AppRepo.TASK_USE);
                AppRepo.setTaskPkg(c, pkg);
                AppRepo.setTaskMin(c, tmin);
                AppRepo.setTaskRunning(c, true);
                ii.putExtra("taskFloor", Math.max(1, in.getIntExtra("floor", 10)));
                ii.putExtra("emergency", true);
                sb.append(startServiceSafe(c, ii)).append('\n');
                sb.append("task=").append(charge ? "charge" : "use").append('\n');
            } else if ("lock".equals(what)) {
                // moderate 等级：通道层就拒绝，并回执（不再只靠 Service 里的 Toast）
                String pre = in.getStringExtra("pass");
                if (pre == null || pre.isEmpty()) pre = in.getStringExtra("passcode");
                if (AppRepo.getMode(c) == AppRepo.MODE_MODERATE
                        && (pre == null || pre.isEmpty())) {
                    return R(what, false,
                            "DENIED: moderate 等级必须带口令（pass 或 passcode）");
                }
                Intent ii = new Intent(c, LockService.class);
                ii.setAction("com.as.jiajilock.lock");
                ii.putExtra("minutes", Math.max(1, Math.min(120, in.getIntExtra("min", 10))));
                String ps = in.getStringExtra("pass");
                if (ps == null || ps.isEmpty()) ps = in.getStringExtra("passcode");
                if (ps != null && !ps.isEmpty()) ii.putExtra("passcode", ps);
                String mg = in.getStringExtra("msg");
                if (mg == null || mg.isEmpty()) mg = in.getStringExtra("message");
                if (mg != null && !mg.isEmpty()) ii.putExtra("message", mg);
                ii.putExtra("emergency", true);
                sb.append(startServiceSafe(c, ii)).append('\n');
                sb.append("lock dispatched").append("\tmin=")
                        .append(Math.max(1, Math.min(120, in.getIntExtra("min", 10))))
                        .append("\tpass=").append(
                                (ps != null && !ps.isEmpty()
                                        && AppRepo.getMode(c) != AppRepo.MODE_HIGH) ? "yes" : "no")
                        .append("\tmsg=").append(mg != null && !mg.isEmpty() ? "yes" : "no")
                        .append('\n');
                        sb.append("verify=请读 r.status 的 locked / lockLeftSec\n");
            } else if ("update".equals(what)) {
                String act = in.getStringExtra("action");
                act = (act == null) ? "check" : act.trim();
                if (act.isEmpty()) act = "check";
                if ("result".equals(act)) {
                    String last = AppRepo.getUpdLast(c);
                    sb.append(last.isEmpty() ? "（还没有结果，先发 check / install）" : last)
                            .append('\n');
                } else {
                    final Context app = c.getApplicationContext();
                    final boolean doInstall = "install".equals(act);
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                String r = doInstall
                                        ? UpdateSvc.install(app) : UpdateSvc.check(app);
                                AppRepo.setUpdLast(app, r);
                                AppRepo.addLog(app, "更新" + (doInstall ? "安装" : "检查")
                                        + "：" + r.replace('\n', ' '));
                            } catch (Throwable t) {
                                AppRepo.setUpdLast(app, "ERR：" + t);
                            }
                        }
                    }).start();
                    sb.append("action=").append(act).append('\n');
                    sb.append("started=1\n");
                    sb.append("note=后台执行中，稍后用 action=result 读结果\n");
                }
            } else if ("unlock".equals(what)) {
                Intent ii = new Intent(c, LockService.class);
                ii.setAction("com.as.jiajilock.unlock");
                sb.append(startServiceSafe(c, ii)).append('\n');
                sb.append("unlock dispatched\n");
            } else {
                return R(what, true, "ERR：未知控制通道");
            }
        } catch (Throwable t) {
            sb.append("ERR: ").append(t).append('\n');
        }
        return R(what, true, sb.toString());
    }

    private static String name(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }
}