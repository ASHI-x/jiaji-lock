package com.as.jiajilock;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 应用列表 / 白名单 / suspend 的公共逻辑 */
public class AppRepo {

    public static final String PREFS = "jiajilock_apps";

    /** 最近一次「检查/安装更新」的结果（通道异步执行后由 r.update 读取） */
    public static String getUpdLast(Context c) {
        try {
            return c.getSharedPreferences(PREFS, 0).getString("upd_last", "");
        } catch (Throwable t) {
            return "";
        }
    }

    public static void setUpdLast(Context c, String s) {
        try {
            c.getSharedPreferences(PREFS, 0).edit()
                    .putString("upd_last", s == null ? "" : s).apply();
        } catch (Throwable ignored) {
        }
    }

    /** 控制台首次指引是否已看过 */
    public static boolean guideDone(Context c) {
        try {
            return c.getSharedPreferences(PREFS, 0).getBoolean("guide_console", false);
        } catch (Throwable t) {
            return true;
        }
    }

    public static void setGuideDone(Context c) {
        try {
            c.getSharedPreferences(PREFS, 0).edit().putBoolean("guide_console", true).apply();
        } catch (Throwable ignored) {
        }
    }
    private static final String KEY_WL = "whitelist";
    private static final String KEY_SUS = "suspended";

    /** 强制白名单：这些永远免疫一切锁定 */
    public static final String[] FORCED = {
            "com.ai.assistance.operit",
            "app.operit",              // Operit 2，暂时没装机，先占位免疫
            "moe.shizuku.privileged.api",
            "com.as.jiajilock",
            "com.huawei.android.launcher"
    };

    /** 常见输入法（提醒用户确认；勾选由用户决定） */
    public static boolean looksLikeIme(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase();
        return p.contains("inputmethod") || p.contains("input_method") || p.contains(".ime");
    }

    public static class Item {
        public final String pkg;
        public final String label;
        public final boolean system;

        public Item(String p, String l, boolean s) {
            pkg = p;
            label = l;
            system = s;
        }

        @Override
        public String toString() {
            return label + "  (" + pkg + ")";
        }
    }

    /** 主流输入法：永远免疫（键盘被冻住 = 连字都打不了） */
    public static final String[] IME_PKGS = {
            "com.sohu.inputmethod.sogou",
            "com.sohu.inputmethod.sogou.huawei",
            "com.sohu.inputmethod.sogou.xiaomi",
            "com.sohu.inputmethod.sogou.vivo",
            "com.sohu.inputmethod.sogou.oppo",
            "com.baidu.input",
            "com.baidu.input_huawei",
            "com.baidu.input_mi",
            "com.baidu.input_miui",
            "com.baidu.input_vivo",
            "com.baidu.input_oppo",
            "com.iflytek.inputmethod",
            "com.iflytek.inputmethod.mi",
            "com.iflytek.inputmethod.huawei",
            "com.tencent.qqpinyin",
            "com.tencent.qqpinyin.mi",
            "com.tencent.qqpinyin.huawei",
            "com.google.android.inputmethod.latin",
            "com.google.android.inputmethod.pinyin",
            "com.google.android.inputmethod.japanese",
            "com.android.inputmethod.latin",
            "com.android.inputmethod.pinyin",
            "com.touchtype.swiftkey",
            "com.touchtype.swiftkey.phone.trial",
            "com.cootek.smartinputv5",
            "com.huawei.android.inputmethod",
            "com.huawei.ohos.inputmethod",
            "com.miui.inputmethod",
            "com.miui.inputmethod.inputmethod_miui",
            "com.oppo.inputmethod",
            "com.coloros.inputmethod",
            "com.vivo.inputmethod",
            "com.meizu.inputmethod",
            "com.meizu.flyme.input",
            "com.qingti.inputmethod",
            "com.vivo.hybrid.ime",
    };

    public static boolean isForced(String pkg) {
        for (String f : FORCED) {
            if (f.equals(pkg)) return true;
        }
        return false;
    }

    /** 主流桌面（不同机型） */
    public static final String[] LAUNCHER_PKGS = {
            "com.huawei.android.launcher",
            "com.hihonor.android.launcher",
            "com.miui.home",
            "com.oppo.launcher",
            "com.coloros.launcher",
            "com.vivo.launcher",
            "com.bbk.launcher2",
            "com.sec.android.app.launcher",
            "com.android.launcher",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher",
            "com.oneplus.launcher",
            "com.oneplus.h2launcher",
            "com.asus.launcher",
            "com.meizu.flyme.launcher",
            "com.smartisanos.launcher",
            "com.transsion.XOSLauncher",
            "com.zte.mifavor.launcher",
            "com.android.launcher3u",
    };

    /** 是不是桌面？（当前默认桌面 ＋ 常见厂商列表） */
    public static boolean isLauncher(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        for (String s : LAUNCHER_PKGS) {
            if (s.equals(pkg)) return true;
        }
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = c.getPackageManager().resolveActivity(home, 0);
            if (ri != null && ri.activityInfo != null
                    && pkg.equals(ri.activityInfo.packageName)) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 输入法？（已启用的 ＋ 主流名单） */
    public static boolean isIme(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            if (enabledImePkgs(c).contains(pkg)) return true;
        } catch (Throwable ignored) {
        }
        for (String s : IME_PKGS) {
            if (s.equals(pkg)) return true;
        }
        return false;
    }

    /** 强制白名单（自带 ＋ 输入法）：永远免疫一切锁定/冻结 */
    public static boolean isForced(Context c, String pkg) {
        return isForced(pkg) || isIme(c, pkg) || isLauncher(c, pkg);
    }

    // ---- 额度锁：被机锁定的额度，App 里改不动 ----
    // ---- 额度锁：被机锁定的额度，App 里改不动；到时间自动解 ----
    /** 锁到什么时候（毫秒时间戳，0 = 没锁）；兼容旧布尔值：true 视为 +24h */
    public static long limitLockUntil(Context c, String pkg) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            String k = "limlock:" + pkg;
            Object o = sp.getAll().get(k);
            if (o instanceof Long) return (Long) o;
            if (o instanceof Boolean && (Boolean) o) {
                long v = System.currentTimeMillis() + 24L * 3600L * 1000L;
                sp.edit().putLong(k, v).apply();
                return v;
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    public static boolean limitLocked(Context c, String pkg) {
        return limitLockUntil(c, pkg) > System.currentTimeMillis();
    }

    /** until<=0 表示解锁 */
    public static void setLimitLockUntil(Context c, String pkg, long until) {
        // 锁也只是"不许改额度"，对白名单没有意义；一并拒绝，避免留下脏记录
        if (until > 0 && isWhitelisted(c, pkg)) {
            addLog(c, "拒绝锁额度（白名单免疫）：" + pkg);
            return;
        }
        try {
            SharedPreferences.Editor ed = c.getSharedPreferences(PREFS, 0).edit();
            if (until <= 0) ed.remove("limlock:" + pkg);
            else ed.putLong("limlock:" + pkg, until);
            ed.apply();
        } catch (Throwable ignored) {
        }
    }

    /** 旧接口：on=true 默认锁 24 小时 */
    public static void setLimitLocked(Context c, String pkg, boolean on) {
        setLimitLockUntil(c, pkg, on
                ? System.currentTimeMillis() + 24L * 3600L * 1000L : 0L);
    }

    /** 到期自动解锁；返回清掉几条 */
    public static int clearExpiredLimitLocks(Context c) {
        int n = 0;
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            long now = System.currentTimeMillis();
            SharedPreferences.Editor ed = sp.edit();
            for (String k : new HashSet<String>(sp.getAll().keySet())) {
                if (!k.startsWith("limlock:")) continue;
                String p = k.substring("limlock:".length());
                if (limitLockUntil(c, p) <= now) {
                    ed.remove(k);
                    n++;
                }
            }
            ed.apply();
        } catch (Throwable ignored) {
        }
        return n;
    }

    /** 次日刷新：把所有被锁的额度解锁（"今天不能再改"只到今天为止） */
    public static void clearLimitLocks(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            SharedPreferences.Editor ed = sp.edit();
            for (String k : new HashSet<String>(sp.getAll().keySet())) {
                if (k.startsWith("limlock:")) ed.remove(k);
            }
            ed.apply();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 被意外解开（特殊手段/别的工具）时怎么办：
     * 0 = 马上重新冻回去（默认），1 = 重置该应用今日已用（放行一整个额度）
     */
    public static int unfreezePolicy(Context c) {
        return intFlag(c, "unfreeze_policy", 1);   // 默认 B：重置该应用额度
    }

    public static void setUnfreezePolicy(Context c, int v) {
        setIntFlag(c, "unfreeze_policy", v);
    }

    /** 重置某应用（""=全部）今天的已用时长与提醒/冻结记忆 */
    public static void resetUse(Context c, String pkg, boolean all) {
        try {
            SharedPreferences sp = c.getSharedPreferences(TrackerService.PREFS, 0);
            SharedPreferences.Editor ed = sp.edit();
            if (all) {
                for (String k : new HashSet<String>(sp.getAll().keySet())) {
                    if (k.startsWith("tot:")) ed.remove(k);
                }
            } else {
                ed.remove("tot:" + pkg);
            }
            ed.apply();
            Set<String> w = getWarned(c);
            Set<String> a = getAutoSus(c);
            Set<String> r = getReleased(c);
            if (all) {
                w.clear();
                a.clear();
                r.clear();
            } else {
                w.remove(pkg);
                a.remove(pkg);
                r.remove(pkg);
            }
            setWarned(c, w);
            setAutoSus(c, a);
            setReleased(c, r);
        } catch (Throwable ignored) {
        }
    }

    public static Set<String> getWhitelist(Context c) {
        Set<String> raw = c.getSharedPreferences(PREFS, 0)
                .getStringSet(KEY_WL, new HashSet<String>());
        Set<String> s = new HashSet<String>(raw);
        for (String f : FORCED) s.add(f);
        return s;
    }

    public static void setWhitelist(Context c, Set<String> s) {
        c.getSharedPreferences(PREFS, 0).edit()
                .putStringSet(KEY_WL, new HashSet<String>(s)).apply();
    }

    public static boolean isWhitelisted(Context c, String pkg) {
        return isForced(c, pkg) || getWhitelist(c).contains(pkg);
    }

    /** 手动冻结（机主动冻的，跨天自动解除）。与"超额自动冻结"的 auto_sus 分开记 */
    private static final String KEY_HSUS = "hard_sus";

    public static Set<String> getHardSus(Context c) {
        return new HashSet<String>(
                c.getSharedPreferences(PREFS, 0).getStringSet(KEY_HSUS, new HashSet<String>()));
    }

    public static void setHardSus(Context c, Set<String> s) {
        c.getSharedPreferences(PREFS, 0).edit()
                .putStringSet(KEY_HSUS, new HashSet<String>(s)).apply();
    }

    public static Set<String> getSuspended(Context c) {
        return new HashSet<String>(
                c.getSharedPreferences(PREFS, 0).getStringSet(KEY_SUS, new HashSet<String>()));
    }

    public static void setSuspended(Context c, Set<String> s) {
        c.getSharedPreferences(PREFS, 0).edit()
                .putStringSet(KEY_SUS, new HashSet<String>(s)).apply();
    }

    /** 有启动图标的第三方应用（系统应用已排除） */
    public static List<Item> launchable(Context c) {
        PackageManager pm = c.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list;
        try {
            list = pm.queryIntentActivities(i, 0);
        } catch (Throwable t) {
            return new ArrayList<Item>();
        }
        List<Item> out = new ArrayList<Item>();
        for (ResolveInfo r : list) {
            if (r.activityInfo == null) continue;
            String pkg = r.activityInfo.packageName;
            ApplicationInfo ai = r.activityInfo.applicationInfo;
            boolean sys = ai != null && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            String label;
            try {
                label = String.valueOf(r.loadLabel(pm));
            } catch (Throwable t) {
                label = pkg;
            }
            out.add(new Item(pkg, label, sys));
        }
        Collections.sort(out, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        return out;
    }

    /** 用 Shizuku 执行 pm suspend / unsuspend */
    /** 只允许合法包名字符，避免拼进 sh -c 时被注入 */
    public static boolean validPkg(String p) {
        return p != null && p.matches("[A-Za-z0-9._]+");
    }

    // ---------------- pm 操作线程池 ----------------
    // suspend/unsuspend 都走 Shizuku IPC，慢 ROM 上一条能卡好几秒；
    // 绝不能在主线程 / 1 秒轮询线程里同步等（以前就是，冻 40 个应用时任务结束那刻直接卡 2~5 秒）。
    private static final java.util.concurrent.ExecutorService PM_POOL =
            single("jiaji-pm-freeze");
    // 解冻单独一个池：任务结束时要一次解几十个，不能把"到点冻结"堵在后面
    private static final java.util.concurrent.ExecutorService PM_UNFREEZE =
            single("jiaji-pm-unfreeze");

    // 交互式（通道 / HTTP / 界面点一下）的 pm 操作单独一个池：
    // 跨天那刻批量解冻会排几十个（每个先 sleep 0~1.2s），
    // 手动解冻排在它后面必然超时 -> 一直回 freeze=off-pending。
    private static final java.util.concurrent.ExecutorService PM_INTERACTIVE =
            single("jiaji-pm-interactive");

    private static java.util.concurrent.ExecutorService single(final String name) {
        return java.util.concurrent.Executors.newSingleThreadExecutor(
                new java.util.concurrent.ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, name);
                        t.setDaemon(true);
                        return t;
                    }
                });
    }

    public interface FreezeCb {
        void done(boolean ok, String raw);
    }

    /**
     * pm 输出判定（单一真源）：wantSuspended=true 判"冻结成功"，false 判"解冻成功"。
     * 白名单式：只认空输出 / success / "new suspended state: <期望值>"，
     * 超时、未连接、异常、failure 一律失败。
     */
    public static boolean pmState(String out, boolean wantSuspended) {
        if (out == null) return false;
        String t = out.trim();
        if (t.isEmpty()) return true;
        String l = t.toLowerCase();
        if (l.contains("exception") || l.contains("error") || l.contains("failure")
                || l.contains("denied") || l.contains("unknown") || l.contains("not installed")
                || l.contains("未连接") || l.contains("exec_timeout") || l.contains("exec_fail")) {
            return false;
        }
        if (l.contains("new suspended state: false")) return !wantSuspended;
        if (l.contains("new suspended state: true")) return wantSuspended;
        return l.contains("success");
    }

    /** 兼容旧调用点：pm suspend 的回执判定 */
    public static boolean pmOk(String r) {
        return pmState(r, true);
    }

    // ---- 「最近一次 pm 操作」的全局时间戳 ----
    // scanDelayUntil 原来是 TrackerService 的私有字段，通道（广播/HTTP）手动冻结时拿不到，
    // 于是手动冻结不会触发全量扫描退避，仍可能和 dumpsys package 抢 PackageManager 锁。
    private static volatile long lastPmOpAt = 0;

    public static void notePmOp() {
        lastPmOpAt = System.currentTimeMillis();
    }

    /** 距离上一次 pm 操作是否还在退避窗口内 */
    public static boolean pmBackoffActive(long windowMs) {
        long t = lastPmOpAt;
        return t > 0 && System.currentTimeMillis() - t < windowMs;
    }

    /** 异步冻结；结果回调投递到主线程 */
    public static void freezeAsync(final String pkg, final FreezeCb cb) {
        PM_POOL.execute(new Runnable() {
            @Override
            public void run() {
                // 0~1.2 秒抖动：冻结是"事件型"操作，固定 0 延迟容易和外部定时任务撞在同一毫秒
                try {
                    Thread.sleep((long) (Math.random() * 1200D));
                } catch (InterruptedException ignored) {
                }
                notePmOp();
                String r;
                try {
                    r = suspend(pkg);
                } catch (Throwable t) {
                    r = "EXEC_FAIL: " + t;
                }
                final boolean ok = pmOk(r);
                final String raw = r;
                if (cb != null) {
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                        @Override
                        public void run() {
                            cb.done(ok, raw);
                        }
                    });
                }
            }
        });
    }

    public static String suspend(String pkg) {
        if (!validPkg(pkg)) return "Error: invalid pkg";
        notePmOp();      // 任何路径（含 LockService.startTaskUse 的 N 次串行 fork）都要标记
        return ShizukuBridge.exec("pm suspend --user 0 " + pkg);
    }

    /** 清掉某应用的锁定时间记录 */
    public static void clearLocked(Context c, String pkg) {
        try {
            c.getSharedPreferences(PREFS, 0).edit().remove("lt:" + pkg).apply();
        } catch (Throwable ignored) {
        }
    }

    /** 单条异步解冻（主线程调用，立刻返回） */
    public static void unsuspendAsync(final String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        PM_UNFREEZE.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep((long) (Math.random() * 1200D));
                } catch (InterruptedException ignored) {
                }
                notePmOp();
                try {
                    unsuspend(pkg);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 批量解冻：整串丢后台线程，主线程只负责调用（任务结束时会一次解几十个） */
    public static void unsuspendAllAsync(final java.util.Collection<String> pkgs) {
        if (pkgs == null || pkgs.isEmpty()) return;
        final java.util.ArrayList<String> list = new java.util.ArrayList<String>(pkgs);
        PM_UNFREEZE.execute(new Runnable() {
            @Override
            public void run() {
                // 整批只抖一次：逐条抖会让"几十个应用一起解冻"拖成几十秒
                try {
                    Thread.sleep((long) (Math.random() * 1200D));
                } catch (InterruptedException ignored) {
                }
                for (String p : list) {
                    notePmOp();
                    try {
                        unsuspend(p);
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    /**
     * pm 输出判定：白名单式成功。
     *
     * 以前是黑名单（"不含 error 就算成功"），结果 Shizuku 掉线时
     * exec 返回的「未连接」「EXEC_TIMEOUT(6000ms)」「EXEC_FAIL: xxx」
     * 全被判成功 —— 记录被清、系统里其实还冻着、又没有人重试，
     * 那些应用就永久打不开了。现在只认"空输出"或"success"。
     */
    public static boolean pmOutOk(String out) {
        return pmState(out, false);
    }

    /**
     * 同步批量解冻，返回「没解成功」的那批。
     * 调用方必须在后台线程（每条都是一次 pm）。
     */
    public static java.util.Set<String> unsuspendAllNow(java.util.Collection<String> pkgs) {
        java.util.Set<String> failed = new java.util.HashSet<String>();
        if (pkgs == null) return failed;
        for (String p : pkgs) {
            if (!validPkg(p)) continue;
            String out;
            try {
                out = unsuspend(p);
            } catch (Throwable t) {
                out = "Exception: " + t;
            }
            if (!pmOutOk(out)) {
                // 包已经被卸载：不是「解冻失败」，是没这个包了，别把它永久留在队列里
                String t = (out == null) ? "" : out.toLowerCase();
                if (t.contains("unknown") || t.contains("not installed")) continue;
                failed.add(p);
            }
        }
        return failed;
    }

    /**
     * 同步冻结 / 解冻，等真实结果。返回 {state, raw}：
     *   ok      —— pm 明确成功
     *   failed  —— pm 明确失败（raw 里有原因）
     *   pending —— 等超时了，结果未知
     */
    public static String[] pmSync(final boolean suspend, final String pkg, long timeoutMs) {
        if (!validPkg(pkg)) return new String[]{"failed", "invalid pkg"};
        java.util.concurrent.FutureTask<String> ft =
                new java.util.concurrent.FutureTask<String>(new java.util.concurrent.Callable<String>() {
                    @Override
                    public String call() {
                        notePmOp();
                        try {
                            return suspend ? suspend(pkg) : unsuspend(pkg);
                        } catch (Throwable t) {
                            return "EXEC_FAIL: " + t;
                        }
                    }
                });
        PM_INTERACTIVE.execute(ft);
        try {
            String r = ft.get(Math.max(300L, timeoutMs), java.util.concurrent.TimeUnit.MILLISECONDS);
            return new String[]{pmState(r, suspend) ? "ok" : "failed", r == null ? "" : r};
        } catch (java.util.concurrent.TimeoutException te) {
            return new String[]{"pending", "timeout"};
        } catch (Throwable t) {
            return new String[]{"failed", String.valueOf(t)};
        }
    }

    /** 解冻已经确认成功之后，只清本地记账（不再发 pm） */
    public static void clearFreezeRecords(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        try {
            Set<String> s = getSuspended(c);
            s.remove(pkg);
            setSuspended(c, s);
            Set<String> a = getAutoSus(c);
            a.remove(pkg);
            setAutoSus(c, a);
            clearLocked(c, pkg);
        } catch (Throwable ignored) {
        }
        try {
            if (TrackerService.isEnabled(c)) {
                android.content.Intent i = new android.content.Intent(c, TrackerService.class);
                i.setAction(TrackerService.ACTION_UNFREEZE);
                i.putExtra("pkg", pkg);
                c.startService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    // ---- 跨天解冻没做完的队列：Shizuku 掉线时先记下来，之后自动补 ----
    public static java.util.Set<String> getUnfreezePending(Context c) {
        java.util.Set<String> r = new java.util.HashSet<String>();
        String v = c.getSharedPreferences(PREFS, 0).getString("unfreeze_pending", "");
        if (v == null || v.isEmpty()) return r;
        for (String x : v.split(",")) {
            x = x.trim();
            if (validPkg(x)) r.add(x);
        }
        return r;
    }

    public static void setUnfreezePending(Context c, java.util.Collection<String> s) {
        StringBuilder sb = new StringBuilder();
        if (s != null) {
            for (String x : s) {
                if (!validPkg(x)) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(x);
            }
        }
        // 同步写：这条丢了就等于「应用永久冻着没人管」
        c.getSharedPreferences(PREFS, 0).edit()
                .putString("unfreeze_pending", sb.toString()).commit();
    }

    public static void addUnfreezePending(Context c, java.util.Collection<String> ps) {
        if (ps == null || ps.isEmpty()) return;
        java.util.Set<String> cur = getUnfreezePending(c);
        cur.addAll(ps);
        setUnfreezePending(c, cur);
    }

    public static String unsuspend(String pkg) {
        if (!validPkg(pkg)) return "Error: invalid pkg";
        notePmOp();      // 同上：底层入口统一标记，任何调用路径都不会漏
        return ShizukuBridge.exec("pm unsuspend --user 0 " + pkg);
    }

    public static String listSuspended() {
        // Android 12 上 `pm list packages --suspended` 会报 Unknown option，
        // 只能用 dumpsys package 里每个包的 suspended=true 字段判断。
        return ShizukuBridge.exec(
                "dumpsys package | awk '/^  Package /{p=$2} /suspended=true/{print substr(p,2,length(p)-2)}'");
    }

    // ---- 每日使用上限（分钟；0=不限制）----
    public static int getLimit(Context c, String pkg) {
        return c.getSharedPreferences(PREFS, 0).getInt("limit:" + pkg, 0);
    }

    public static void setLimit(Context c, String pkg, int minutes) {
        // 界面入口：额度被机锁定时改不动
        if (limitLocked(c, pkg)) {
            addLog(c, "额度已锁（界面不可改）：" + pkg);
            return;
        }
        setLimitRaw(c, pkg, minutes);
    }

    /** 机（AI / 通道）入口：额度锁不拦它，锁只限制"人"在界面上改 */
    public static void setLimitByBot(Context c, String pkg, int minutes) {
        setLimitRaw(c, pkg, minutes);
    }

    private static void setLimitRaw(Context c, String pkg, int minutes) {
        // 白名单（含 FORCED 强制名单：Operit / Shizuku / 家机锁自己 / 桌面）绝对不参与额度。
        // 以前只有界面层跳过白名单，通道（广播 / HTTP / 插件）可以照样设 —— 设完虽然
        // enforceLimits 会拦住不冻，但 retryPendingFreeze 那条补冻路径没判白名单，会真冻。
        // 这里放在唯一的写入口，从根上断掉。
        if (minutes > 0 && isWhitelisted(c, pkg)) {
            addLog(c, "拒绝设额度（白名单免疫）：" + pkg);
            return;
        }
        // 系统进程也不能设额度：额度满了会自动 suspend，SystemUI 被冻同样会让设备半残
        if (minutes > 0 && isSystemApp(c, pkg)) {
            addLog(c, "拒绝设额度（系统进程不参与额度）：" + pkg);
            return;
        }
        if (minutes <= 0) {
            c.getSharedPreferences(PREFS, 0).edit().remove("limit:" + pkg).apply();
            // 取消额度 -> 顺手解除该应用的冻结（不然会出现"额度删了但应用还打不开"）
            try {
                releaseFreeze(c, pkg);
            } catch (Throwable ignored) {
            }
        } else {
            c.getSharedPreferences(PREFS, 0).edit().putInt("limit:" + pkg, minutes).apply();
        }
    }

    // ---- 被「到点自动冻结」的应用（次日自动解除）----
    public static Set<String> getAutoSus(Context c) {
        return new HashSet<String>(
                c.getSharedPreferences(PREFS, 0).getStringSet("auto_sus", new HashSet<String>()));
    }

    public static void setAutoSus(Context c, Set<String> s) {
        c.getSharedPreferences(PREFS, 0).edit()
                .putStringSet("auto_sus", new HashSet<String>(s)).apply();
    }

    // ---- 手动"放出来"的应用（今天不再自动冻）----
    public static Set<String> getReleased(Context c) {
        return new HashSet<String>(
                c.getSharedPreferences(PREFS, 0).getStringSet("released", new HashSet<String>()));
    }

    public static void setReleased(Context c, Set<String> s) {
        c.getSharedPreferences(PREFS, 0).edit()
                .putStringSet("released", new HashSet<String>(s)).apply();
    }

    public static void addSuspended(Context c, String pkg) {
        Set<String> s = getSuspended(c);
        s.add(pkg);
        setSuspended(c, s);
    }

    /** 手动 + 自动，合并后的"当前被冻结"集合（界面要读这个） */
    public static Set<String> getAllSuspended(Context c) {
        Set<String> s = getSuspended(c);
        s.addAll(getAutoSus(c));
        s.addAll(getHardSus(c));     // 手动冻结的也要能被列表/状态看到，否则"打不开又找不到入口"
        return s;
    }

    /** 已启用的输入法包名（它们通常没有启动图标，但对白名单很重要） */
    public static Set<String> enabledImePkgs(Context c) {
        Set<String> out = new HashSet<String>();
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                            c.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm == null) return out;
            for (android.view.inputmethod.InputMethodInfo m : imm.getEnabledInputMethodList()) {
                if (m != null && m.getPackageName() != null) out.add(m.getPackageName());
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    // ---- 扫描系统里"已经处于 suspend 状态"的包（包括不是本 App 冻的）----
    /** 当前"真的被冻着"的应用：本 App 记录 ∪ 系统里实际 suspend 的（含别的工具冻的） */
    public static Set<String> allSuspendedNow(Context c) {
        Set<String> s = getAllSuspended(c);
        Set<String> real = new HashSet<String>();
        boolean ok = false;
        try {
            String out = listSuspended();
            if (out != null) {
                ok = true;
                String u = out.toUpperCase();
                if (out.contains("未连接") || u.contains("EXEC_") || u.contains("EXEC_TIMEOUT")
                        || out.contains("Exception") || out.contains("Error")
                        || out.contains("Unknown option") || out.startsWith("sh:")
                        || out.contains("Permission denied")) {
                    ok = false;
                } else {
                    for (String line : out.split("\n")) {
                        if (pkgLine(line)) real.add(line.trim());
                    }
                    if (real.isEmpty()) ok = false;   // 一条都没解析出来 = 这次不可信
                }
            }
        } catch (Throwable ignored) {
        }
        if (ok) {
            // 记录里有、系统里已经没有 = 残留（早被解开 / 重启丢了 / 被清理工具解了）
            Set<String> task = getTaskSus(c);
            Set<String> dead = new HashSet<String>();
            for (String p : s) {
                if (!real.contains(p) && !task.contains(p)) dead.add(p);
            }
            if (!dead.isEmpty()) {
                Set<String> sus = getSuspended(c);
                sus.removeAll(dead);
                setSuspended(c, sus);
                Set<String> auto = getAutoSus(c);
                auto.removeAll(dead);
                setAutoSus(c, auto);
                for (String p : dead) clearLocked(c, p);
            }
            s.removeAll(dead);
            // 反向：系统里确实被冻着、本机却没记录（被清理过 / 别的工具冻的）-> 补回列表
            Set<String> rec = getSuspended(c);
            boolean added = false;
            for (String p : real) {
                if (!rec.contains(p) && !task.contains(p)) {
                    rec.add(p);
                    added = true;
                }
            }
            if (added) {
                setSuspended(c, rec);
                addLog(c, "补录锁定记录：" + rec);
            }
            s.addAll(real);
        } else {
            // 以前这里 fallback 到 scanSuspended()，等于"失败再来一遍全量 dump"，
            // 最坏 2×6s 超时叠加。现在直接返回本地记录，并留一行日志。
            addLog(c, "系统冻结状态读取失败，本次只显示本地记录");
        }
        return s;
    }

    /**
     * 只读展示用：本地记录 + 内存里的扫描快照，不碰 Shizuku。
     * 控制台切页以前调 allSuspendedNow()，那会在 UI 线程跑一次全量 dumpsys package
     * （200~300 个包的机器上 0.8~2.5 秒），所以切一次卡一次。
     */
    public static Set<String> suspendedForDisplay(Context c) {
        Set<String> s = getAllSuspended(c);
        try {
            Set<String> snap = TrackerService.susSnapshot();
            if (snap != null) s.addAll(snap);
        } catch (Throwable ignored) {
        }
        return s;
    }

    /** 广播目标包名（入口=其它 时用它做"显式发送"，静态注册的接收方才收得到） */
    /** 自定义广播 action（留空 = 按类型用默认的那三个） */
    public static String bcAction(Context c) {
        try {
            return c.getSharedPreferences("jiajilock_prefs", 0)
                    .getString("bc_action", "");
        } catch (Throwable t) {
            return "";
        }
    }

    /** 真正要用的 action：填了自定义就用它，否则用该类型的默认值 */
    public static String bcActionFor(Context c, String def) {
        String s = bcAction(c);
        return (s == null || s.trim().isEmpty()) ? def : s.trim();
    }

    public static String bcTarget(Context c) {
        try {
            return c.getSharedPreferences("jiajilock_prefs", 0)
                    .getString("bc_pkg", "");
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 是不是一行"合法包名"。包名只可能是 [A-Za-z0-9._]。
     * 6.1 的教训：exec 超时返回 "EXEC_TIMEOUT(6000ms)"，它不含 Error/空格，
     * 于是被当成包名塞进 real 集合 -> autoSus 全被"已解开" -> 额度被清零。
     */
    public static boolean pkgLine(String s) {
        if (s == null) return false;
        String p = s.trim();
        if (p.isEmpty() || p.length() > 200) return false;
        if (!p.matches("[A-Za-z0-9._]+")) return false;
        if (p.startsWith("EXEC")) return false;
        // 段校验：不许空段 / 前后点 / 连续点（com.as. / com..as 都要挡）
        if (p.startsWith(".") || p.endsWith(".") || p.contains("..")) return false;
        String[] parts = p.split("\\.");
        if (parts.length < 2) return false;
        for (String part : parts) {
            if (part.isEmpty()) return false;
            if (!part.matches("[A-Za-z0-9_]+")) return false;
        }
        return true;
    }

    public static Set<String> scanSuspended() {
        Set<String> out = new HashSet<String>();
        try {
            // 原来的 grep -B1 在 EMUI 上永远匹配不到（suspended=true 在 "User 0:" 那行，
            // 上一行不是 Package 行）→ 改成 awk 记住当前 Package，遇到 suspended=true 再输出
            String cmd = "dumpsys package 2>/dev/null"
                    + " | awk '/^  Package \\[/{p=$0} /suspended=true/{print p}'"
                    + " | sed -e 's/.*Package \\[//' -e 's/\\].*//' | sort -u";
            String r = ShizukuBridge.exec(cmd);
            if (r == null) return out;
            for (String line : r.split("\n")) {
                if (!pkgLine(line)) continue;
                out.add(line.trim());
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 这个应用现在真的被本 App 冻着吗（自动冻结 ∪ 手动冻结） */
    /**
     * "能不能冻"的判据。
     * 不能用 FLAG_SYSTEM：国产 ROM 普遍把微信 / QQ / 淘宝 / 抖音 预装成 system app，
     * 用户更新后 flags 是 FLAG_SYSTEM|FLAG_UPDATED_SYSTEM_APP —— 那几个最想冻的反而全被拒。
     * 真正该拦的是「系统进程」（uid < 10000：system / systemui / phone 这些共享 system uid 的），
     * 再叠一份硬名单兜底（某些 ROM 的关键组件 uid 可能不是 1000）。
     */
    private static final String[] CORE_PKGS = {
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.phone",
            "com.android.server.telecom",
            "com.android.telephony",
            "com.android.providers.telephony",
            "com.android.providers.contacts",
            "com.android.shell"
    };

    public static boolean isSystemApp(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        for (String p : CORE_PKGS) {
            if (p.equals(pkg)) return true;
        }
        try {
            android.content.pm.ApplicationInfo ai =
                    c.getPackageManager().getApplicationInfo(pkg, 0);
            return ai.uid < 10000;      // 系统进程；普通应用（含预装三方）都是 10000+
        } catch (Throwable t) {
            return true;                // 查不到就不动，宁可保守
        }
    }

    /** 包是否真的装着（isSystemApp 把"查不到"也当系统应用，报错时会误导） */
    public static boolean installed(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            c.getPackageManager().getApplicationInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isFrozen(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return getAutoSus(c).contains(pkg) || getSuspended(c).contains(pkg)
                || getHardSus(c).contains(pkg);
    }

    // ---- 解冻（彻底）：系统解冻 + 清两套集合 + 清"什么时候冻结的" ----
    public static void releaseFreeze(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        // 白名单（含强制名单：Operit / Shizuku / 家机锁自己 / 桌面）不该被"解冻"操作波及 ——
        // 之前的日志里出现过"已解冻：家机锁"，就是某个批量路径把全部应用都过了一遍
        try {
            if (isWhitelisted(c, pkg)) return;
        } catch (Throwable ignored) {
        }
        // 「强制使用任务」期间的冻结不能这么解（要等任务结束统一放开）
        try {
            if (getTaskSus(c).contains(pkg)) return;
        } catch (Throwable ignored) {
        }
        // 手动冻结（机主动冻的）有自己的解除时机：24 点跨天 / 显式 freeze on=false。
        // 「取消额度」不该顺手把它解开 —— 明确选这一种语义，不留半途状态。
        try {
            if (getHardSus(c).contains(pkg)) return;
        } catch (Throwable ignored) {
        }
        // 解冻丢后台：这个调用点常在广播/界面主线程上，同步等 IPC 最长要几秒
        unsuspendAsync(pkg);
        // 清两套集合 + 清"什么时候冻结的" + 通知监视刷新
        clearFreezeRecords(c, pkg);
    }

    /**
     * 额度被调高之后：如果"新的上限 > 今天已用"，就把它放行。
     * 返回 true = 刚刚被放行了（调用方可以 Toast 提示）。
     */
    public static boolean releaseIfUnderLimit(Context c, String pkg) {
        // 手动冻结不归"额度变化"管：这里先挡掉，否则调用方会写出
        // "auto=已解冻（新上限 X > 今日已用）"这种与实际不符的回执
        try {
            if (getHardSus(c).contains(pkg)) return false;
        } catch (Throwable ignored) {
        }
        try {
            if (pkg == null || pkg.isEmpty()) return false;
            // 关键：没被冻着就什么都别做（以前这里无脑调 releaseFreeze，
            // 于是"保存一次额度"就把所有应用刷成一串"已解冻"，看着像集体解冻）
            if (!isFrozen(c, pkg)) return false;
            if (getTaskSus(c).contains(pkg)) return false;
            int lim = getLimit(c, pkg);
            if (lim <= 0) return false;
            long used = todayUsed(c, pkg);
            if (used < lim * 60L) {
                releaseFreeze(c, pkg);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    // ---- 诊断：今天最长的一次"本次停留" +切换次数 ----
    public static void bumpDwell(Context c, long sec, String label) {
        try {
            if (sec < 0) sec = 0;
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            boolean same = day.equals(sp.getString("dwell_day", ""));
            int mx = same ? sp.getInt("dwell_max", 0) : 0;
            int cnt = same ? sp.getInt("dwell_cnt", 0) : 0;
            String who = same ? sp.getString("dwell_who", "") : "";
            if (sec > mx) {
                mx = (int) Math.min(86400, sec);
                who = (label == null) ? "" : label;
            }
            sp.edit().putString("dwell_day", day)
                    .putInt("dwell_max", mx).putInt("dwell_cnt", cnt + 1)
                    .putString("dwell_who", who).apply();
        } catch (Throwable ignored) {
        }
    }

    public static int dwellMax(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            if (!day.equals(sp.getString("dwell_day", ""))) return 0;
            return sp.getInt("dwell_max", 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    public static String dwellMaxLabel(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            if (!day.equals(sp.getString("dwell_day", ""))) return "";
            return sp.getString("dwell_who", "");
        } catch (Throwable t) {
            return "";
        }
    }

    public static int dwellCnt(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            if (!day.equals(sp.getString("dwell_day", ""))) return 0;
            return sp.getInt("dwell_cnt", 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---- 游戏识别：游戏里的音频走 OpenSL，system 的"在放媒体"读不到 ----
    public static boolean isGamePkg(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            android.content.pm.ApplicationInfo ai =
                    c.getPackageManager().getApplicationInfo(pkg, 0);
            if ((ai.flags & android.content.pm.ApplicationInfo.FLAG_IS_GAME) != 0) return true;
            if (ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME) return true;
        } catch (Throwable ignored) {
        }
        // 华为/渠道包很多不标 IS_GAME（光遇就是），所以再加一条：
        // 主界面是"横屏"的应用 ≈ 游戏/沉浸类（它们在挂机时没有触摸也没有音频信号）
        try {
            android.content.Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                android.content.pm.ActivityInfo a = c.getPackageManager()
                        .getActivityInfo(i.getComponent(), 0);
                int o = a.screenOrientation;
                if (o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        || o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        || o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                        || o == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 诊断用：主界面的 screenOrientation 值（-1 = 读不到） */
    public static int fgOrientation(Context c, String pkg) {
        try {
            android.content.Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return -1;
            android.content.pm.ActivityInfo a = c.getPackageManager()
                    .getActivityInfo(i.getComponent(), 0);
            return a.screenOrientation;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 游戏是否豁免"无操作停表"（默认开） */
    public static boolean gameKeep(Context c) {
        return flag(c, "game_keep", true);
    }

    // ---- 停表统计（排查"计时缺斤少两"用）：按天累计各原因的秒数 ----
    public static void bumpStop(Context c, String k, long sec) {
        try {
            if (sec <= 0) return;
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            String kd = "stopd_" + k;
            int cur = day.equals(sp.getString("stop_day", "")) ? sp.getInt(kd, 0) : 0;
            sp.edit().putString("stop_day", day)
                    .putInt(kd, cur + (int) Math.min(86400, sec)).apply();
        } catch (Throwable ignored) {
        }
    }

    public static int stopSec(Context c, String k) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            if (!day.equals(sp.getString("stop_day", ""))) return 0;
            return sp.getInt("stopd_" + k, 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 后台写日志：三份
     *    1) Android/data/.../log_now.txt        实时，200 行滚动窗口（现状不变）
     *    2) Android/data/.../log_day_<day>.txt  当天全量，追加写（跨天自动换文件，旧文件删掉）
     *    3) Download/jiaji_log_<day>.txt        第 2 份的镜像，最多 60 秒写一次
     *  以前第 3 份写的也是 200 行窗口，按天命名却只有最后一两小时，
     *  用户早上出问题晚上才看日志，早上的记录早就被挤掉了。
     */
    private static final java.util.concurrent.ExecutorService LOG_EX =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final Object DAY_LOCK = new Object();
    /** Download 镜像的补写定时器 */
    private static final java.util.concurrent.ScheduledExecutorService PUB_SCH =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    private static volatile boolean pubScheduled = false;
    private static volatile String logPending = null;
    private static volatile boolean logBusy = false;
    private static volatile long pubLastAt = 0;
    private static String dayTag = "";
    /** 镜像已经写到第几个字节（对应 log_day 的偏移）。-1 = 还没和文件对齐过 */
    private static volatile long pubLen = -1;
    /** log_day 单天上限：超过就不再追加，防止某个死循环把闪存写满 */
    private static final long DAY_MAX_BYTES = 16L * 1024 * 1024;

    private static String todayTag() {
        return new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(new java.util.Date());
    }

    /** 往「当天全量」文件追加一行；跨天换文件并清理旧文件（每天只扫一次目录） */
    private static void appendDayLog(Context c, String line) {
        try {
            String day = todayTag();
            java.io.File dir = c.getExternalFilesDir(null);
            synchronized (DAY_LOCK) {
                boolean rolled = !day.equals(dayTag);
                if (rolled) {
                    dayTag = day;
                    pubLen = -1;      // 换天：镜像重新和文件对齐
                }
                if (dir != null) {
                    if (!dir.exists()) dir.mkdirs();
                    java.io.File f = new java.io.File(dir, "log_day_" + day + ".txt");
                    if (rolled) pruneDayFiles(dir, day);   // 目录扫描只放在换天这一次
                    if (f.length() < DAY_MAX_BYTES) {
                        java.io.FileOutputStream fo = new java.io.FileOutputStream(f, true);
                        fo.write((line + "\n").getBytes("UTF-8"));
                        fo.close();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 安排一次 Download 镜像刷新。
     * 以前是每分钟把「当天全量」整个重写一遍 —— 一天 300KB 就是 432MB/天 的写入放大，
     * 达到上限更夸张。现在改成**只追加增量**：比对 log_day 的当前长度和已写偏移，
     * 只把新增的那一段 append 到镜像里。
     */
    private static void schedulePublicLog(final Context app) {
        if (pubScheduled) return;
        pubScheduled = true;
        long wait = 60000L - (System.currentTimeMillis() - pubLastAt);
        if (wait < 0) wait = 0;
        try {
            PUB_SCH.schedule(new Runnable() {
                @Override
                public void run() {
                    pubScheduled = false;
                    pubLastAt = System.currentTimeMillis();
                    try {
                        flushMirror(app);
                    } catch (Throwable ignored) {
                    }
                }
            }, wait, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            pubScheduled = false;
        }
    }

    /** 把 log_day 里「还没进镜像」的那一段追加过去 */
    private static void flushMirror(Context app) {
        String day;
        synchronized (DAY_LOCK) { day = dayTag; }
        if (day == null || day.isEmpty()) return;
        java.io.File dir = app.getExternalFilesDir(null);
        if (dir == null) return;
        java.io.File src = new java.io.File(dir, "log_day_" + day + ".txt");
        long srcLen = src.length();
        if (srcLen <= 0) return;
        String name = "jiaji_log_" + day + ".txt";

        if (pubLen < 0) pubLen = mirrorSize(app, name);   // 进程重启后按文件实际大小对齐
        if (pubLen > srcLen) pubLen = 0;                  // 镜像比源还长：重来一遍

        long start = pubLen;
        if (srcLen <= start) return;                      // 没有增量
        long delta = srcLen - start;
        try {
            // 一律按字节处理，不再 string -> bytes 往返：
            // read() 少读时若按「重编码后的长度」记账，pubLen 会和源文件错开几个字节，
            // 之后每次追加都从错位处开始，镜像里会出现半行乱码 —— 静默且不可逆。
            byte[] buf;
            if (delta <= 1024L * 1024L) {
                buf = new byte[(int) delta];
            } else {
                if (srcLen <= 0 || srcLen > Integer.MAX_VALUE - 8) return;
                buf = new byte[(int) srcLen];             // 一次补太多就整份重来
                start = 0;
            }
            int n = 0;
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(src, "r");
            raf.seek(start);
            while (n < buf.length) {
                int r = raf.read(buf, n, buf.length - n);
                if (r <= 0) break;
                n += r;
            }
            raf.close();
            if (n <= 0) return;
            boolean ok;
            if (start == 0) {
                ok = writePublicLogBytes(app, buf, n);
            } else {
                ok = appendPublicLog(app, name, buf, n, src);
            }
            if (ok) pubLen = start + n;                   // 记原始字节数
        } catch (Throwable ignored) {
        }
    }

    private static String readAll(java.io.File f) throws Exception {
        java.io.FileInputStream fi = new java.io.FileInputStream(f);
        byte[] b = new byte[(int) f.length()];
        int off = 0;
        while (off < b.length) {
            int n = fi.read(b, off, b.length - off);
            if (n <= 0) break;
            off += n;
        }
        fi.close();
        return new String(b, 0, off, "UTF-8");
    }

    /** 镜像文件的绝对路径（日志镜像固定在 Download 根目录，和 writePublicLog 的 File 路径一致） */
    private static java.io.File mirrorFile(String fileName) {
        try {
            java.io.File dir = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS);
            return dir == null ? null : new java.io.File(dir, fileName);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 是不是日志镜像所在的相对目录（严格 Download 根，不匹配 Download/家机锁） */
    private static boolean isDownloadRoot(String rel) {
        return rel != null && (rel.equals("Download/") || rel.equals("Download"));
    }

    /** 镜像文件当前字节数；不存在返回 0 */
    private static long mirrorSize(Context c, String fileName) {
        // 先走 File：writePublicLog 的第一条路径就是 File 直写，
        // 两条路径必须看同一个介质，否则 MediaStore 索引滞后会让偏移量错位。
        try {
            java.io.File f = mirrorFile(fileName);
            if (f != null && f.exists()) {
                long len = f.length();
                if (len > 0) return len;
            }
        } catch (Throwable ignored) {
        }
        try {
            android.content.ContentResolver cr = c.getContentResolver();
            android.database.Cursor cur = cr.query(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{android.provider.MediaStore.MediaColumns.SIZE,
                            android.provider.MediaStore.MediaColumns.RELATIVE_PATH},
                    android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                    new String[]{fileName}, null);
            long sz = 0;
            if (cur != null) {
                while (cur.moveToNext()) {
                    if (isDownloadRoot(cur.getString(1))) {
                        sz = cur.getLong(0);
                        break;
                    }
                }
                cur.close();
            }
            return sz;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 追加写镜像；不支持 append 或没有这个文件时，退回「读全文 + 整份覆盖」 */
    private static boolean appendPublicLog(Context c, String fileName, byte[] data, int len,
                                           java.io.File src) {
        if (android.os.Build.VERSION.SDK_INT < 29) return false;
        // 1) File 追加优先：writePublicLog 成功直写时，镜像也在同一个文件上，
        //    走 File 就不经 MediaStore，既不会因为索引滞后重复，也真的只写增量。
        try {
            java.io.File f = mirrorFile(fileName);
            if (f != null && f.exists()) {
                java.io.FileOutputStream fo = new java.io.FileOutputStream(f, true);
                fo.write(data, 0, len);
                fo.close();
                return true;
            }
        } catch (Throwable ignored) {
        }
        // 2) 退回 MediaStore 追加
        android.net.Uri target = null;
        try {
            android.content.ContentResolver cr = c.getContentResolver();
            android.net.Uri col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            android.database.Cursor cur = cr.query(col,
                    new String[]{android.provider.MediaStore.MediaColumns._ID,
                            android.provider.MediaStore.MediaColumns.RELATIVE_PATH},
                    android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                    new String[]{fileName}, null);
            if (cur != null) {
                while (cur.moveToNext()) {
                    if (isDownloadRoot(cur.getString(1))) {
                        target = android.content.ContentUris.withAppendedId(col, cur.getLong(0));
                        break;
                    }
                }
                cur.close();
            }
        } catch (Throwable ignored) {
        }
        if (target == null) {
            try { return writePublicLog(c, readAll(src)); } catch (Throwable t) { return false; }
        }
        try {
            java.io.OutputStream os = c.getContentResolver().openOutputStream(target, "wa");
            if (os != null) {
                os.write(data, 0, len);
                os.close();
                return true;
            }
        } catch (Throwable ignored) {
        }
        // append 不被支持：整份重写，不然文件里只剩增量、历史就没了
        try { return writePublicLog(c, readAll(src)); } catch (Throwable t) { return false; }
    }

    private static void writeLogsAsync(Context ctx, String text) {
        try {
            final Context app = ctx.getApplicationContext();
            logPending = text;
            if (logBusy) return;                 // 已经在跑，等它把最新的写掉
            logBusy = true;
            LOG_EX.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        while (true) {
                            String t = logPending;
                            if (t == null) break;
                            logPending = null;

                            java.io.File dir = null;
                            try { dir = app.getExternalFilesDir(null); } catch (Throwable ignored) {}
                            try { if (dir != null && !dir.exists()) dir.mkdirs(); } catch (Throwable ignored) {}

                            // 1) 200 行滚动窗口（现状保留）
                            if (t != null && dir != null) {
                                try {
                                    java.io.FileWriter fw = new java.io.FileWriter(
                                            new java.io.File(dir, "log_now.txt"), false);
                                    fw.write(t);
                                    fw.close();
                                } catch (Throwable ignored) {
                                }
                            }
                            // 2) 当天全量已在 appendDayLog() 里同步落地，这里不再处理
                            // 3) Download 镜像（只追加增量）
                            schedulePublicLog(app);
                            try {
                                Thread.sleep(2000);
                            } catch (Throwable ignored) {
                            }
                        }
                    } finally {
                        logBusy = false;
                    }
                }
            });
        } catch (Throwable t) {
            logBusy = false;
        }
    }

    /** 只留当天那份 log_day_<day>.txt（用户要的「第二天自动覆盖」） */
    private static void pruneDayFiles(java.io.File dir, String day) {
        try {
            java.io.File[] all = dir.listFiles();
            if (all == null) return;
            String keep = "log_day_" + day + ".txt";
            for (java.io.File f : all) {
                String n = f.getName();
                if (n == null || !n.startsWith("log_day_") || n.equals(keep)) continue;
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 清掉所有"锁定时间"记录（lt: 开头），一键清空时用 */
    public static void clearAllLocked(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            SharedPreferences.Editor ed = sp.edit();
            for (String k : new HashSet<String>(sp.getAll().keySet())) {
                if (k.startsWith("lt:")) ed.remove(k);
            }
            ed.apply();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 把日志写一份到公共目录 Download/jiaji_log.txt（覆盖式）。
     * 走 MediaStore，App 不需要任何存储权限；关键是——
     * 这样"看日志"不再需要 Shizuku（任何文件管理器都能打开）。
     */
    private static boolean writePublicLog(Context c, String text) {
        try {
            return writePublicLogBytes(c, text.getBytes("UTF-8"), -1);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean writePublicLogBytes(Context c, byte[] data, int len) {
        if (len < 0) len = data.length;
        // 按天一个文件（jiaji_log_yyyyMMdd.txt），只留当天，换天自动换新并删旧；
        // 以前固定一个 jiaji_log.txt 并且只写最近 60 条，出问题当天就查不回去。
        // 落盘策略：先 File 直写（本机实测可行），被拒再退回 MediaStore（exportText）。
        try {
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            java.io.File dir = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) return false;
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, "jiaji_log_" + day + ".txt");
            try {
                java.io.FileOutputStream fo = new java.io.FileOutputStream(f, false);
                fo.write(data, 0, len);
                fo.close();
            } catch (Throwable denied) {
                // 部分 ROM / 更高 Android 版本会禁掉 File API 直写 Download（scoped storage），
                // 这时退回 MediaStore 写同一个文件名；以前这里吞掉异常，注释还写着"走 MediaStore"。
                if (exportText(c, "jiaji_log_" + day + ".txt",
                        new String(data, 0, len, "UTF-8"))) return true;
                throw denied;
            }
            // 只留当天那一个：用户要的是「第二天自动覆盖」，不攒 7 份快照
            String keepName = "jiaji_log_" + day + ".txt";
            java.io.File[] all = dir.listFiles();
            if (all != null) {
                for (java.io.File x : all) {
                    String n = x.getName();
                    // 不带日期的老文件 jiaji_log.txt 也要清（以前只匹配 "jiaji_log_"）
                    if (n == null || !n.startsWith("jiaji_log") || !n.endsWith(".txt")) continue;
                    if (n.equals(keepName)) continue;
                    if (!x.delete()) prunePublicLogs(c, keepName);
                }
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // （exportText 见上）

    /** HTTP API 的 token（没有就生成一个 32 位的） */
    public static String apiToken(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            // 自定义 Token 优先（方便手填一个短口令）
            String custom = sp.getString("api_token_custom", "");
            if (custom != null && !custom.trim().isEmpty()) return custom.trim();
            String t = sp.getString("api_token", "");
            if (t == null) t = "";
            if (t.trim().isEmpty()) {
                t = newToken();
                sp.edit().putString("api_token", t).apply();
            }
            return t;
        } catch (Throwable t2) {
            return "";
        }
    }

    /** 重置 token */
    public static String resetApiToken(Context c) {
        try {
            String t = newToken();
            // 重置 = 连自定义 Token 一起清掉，回到随机 32 位
            c.getSharedPreferences(PREFS, 0).edit()
                    .putString("api_token", t)
                    .remove("api_token_custom")
                    .apply();
            return t;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String newToken() {
        String abc = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        java.util.Random r = new java.util.Random();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 32; i++) s.append(abc.charAt(r.nextInt(abc.length())));
        return s.toString();
    }

    /** 导出目录：0 = Download 根目录（默认），1 = Download/家机锁/ */
    public static String exportDir(Context c) {
        return intFlag(c, "export_dir", 0) == 1 ? "Download/家机锁" : "Download";
    }

    /** 把一个文本文件写到公共目录（覆盖式）；App 不需要任何存储权限 */
    public static boolean exportText(Context c, String fileName, String text) {
        if (android.os.Build.VERSION.SDK_INT < 29) return false;
        try {
            android.content.ContentResolver cr = c.getContentResolver();
            android.net.Uri col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            // 把"同名前缀"的旧文件全删掉：不然 MediaStore 会堆出 xxx(1).txt、xxx(2).txt…
            String base = fileName.contains(".")
                    ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;
            try {
                android.database.Cursor cur = cr.query(col,
                        new String[]{android.provider.MediaStore.MediaColumns._ID},
                        android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=? OR "
                                + android.provider.MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?",
                        new String[]{fileName, base + "%"}, null);
                if (cur != null) {
                    while (cur.moveToNext()) {
                        cr.delete(android.content.ContentUris.withAppendedId(col, cur.getLong(0)),
                                null, null);
                    }
                    cur.close();
                }
            } catch (Throwable ignored) {
            }
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, exportDir(c));
            v.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
            android.net.Uri u = cr.insert(col, v);
            if (u == null) {
                android.util.Log.e("jiaji-export", "insert 返回 null: " + fileName);
                return false;
            }
            java.io.OutputStream os = cr.openOutputStream(u);
            if (os == null) {
                android.util.Log.e("jiaji-export", "openOutputStream 返回 null: " + fileName);
                return false;
            }
            os.write(text.getBytes("UTF-8"));
            os.close();
            android.content.ContentValues done = new android.content.ContentValues();
            done.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(u, done, null, null);
            android.util.Log.i("jiaji-export", "已导出 " + fileName + " (" + text.length() + " 字)");
            return true;
        } catch (Throwable t) {
            android.util.Log.e("jiaji-export", "导出失败 " + fileName, t);
            return false;
        }
    }

    /**
     * 回执桥：把文件写到公共目录 Download/jiaji_bridge/（同名精确覆盖）。
     * 给插件用 —— 部分 ROM 把 Android/data 锁得连 Shizuku shell 都读不到，
     * 那样插件就永远拿不到回执。公共目录是 shell 一定能读的。
     * API 29 以下没有 Downloads 集合，返回 false，调用方回退 Android/data。
     */
    private static volatile long bridgeSweepAt = 0;

    /**
     * 清掉 jiaji_bridge 里超过 2 分钟的旧文件。
     * 为什么会有残留：App 写桥是异步的，插件常常先在 Android/data 里读到结果就 return 并 rm，
     * 这时桥还没写出来，文件就成了没人收的垃圾。
     */
    private static void sweepBridge(Context c) {
        long now = System.currentTimeMillis();
        if (now - bridgeSweepAt < 60000L) return;   // 一分钟最多扫一次
        bridgeSweepAt = now;
        try {
            android.content.ContentResolver cr = c.getContentResolver();
            android.net.Uri col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            android.database.Cursor cur = cr.query(col,
                    new String[]{android.provider.MediaStore.MediaColumns._ID,
                            android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                            android.provider.MediaStore.MediaColumns.DATE_ADDED},
                    android.provider.MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                    new String[]{"%jiaji_bridge%"}, null);
            if (cur == null) return;
            long cut = System.currentTimeMillis() / 1000L - 120L;   // DATE_ADDED 是秒
            while (cur.moveToNext()) {
                String rel = cur.getString(1);
                if (rel == null || !rel.contains("jiaji_bridge")) continue;
                long added = 0;
                try { added = cur.getLong(2); } catch (Throwable ignored) {}
                if (added > 0 && added < cut) {
                    cr.delete(android.content.ContentUris.withAppendedId(col, cur.getLong(0)),
                            null, null);
                }
            }
            cur.close();
        } catch (Throwable ignored) {
        }
    }

    public static boolean bridgeExport(Context c, String fileName, String text) {
        if (android.os.Build.VERSION.SDK_INT < 29) return false;
        try {
            sweepBridge(c);
            android.content.ContentResolver cr = c.getContentResolver();
            android.net.Uri col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            String rel = "Download/jiaji_bridge/";
            // 按「文件名精确 + 目录在 jiaji_bridge」删旧的。
            // 不能用 LIKE 前缀：name 会误删 name_<tag>.txt 的兄弟文件。
            try {
                android.database.Cursor cur = cr.query(col,
                        new String[]{android.provider.MediaStore.MediaColumns._ID,
                                android.provider.MediaStore.MediaColumns.RELATIVE_PATH},
                        android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[]{fileName}, null);
                if (cur != null) {
                    while (cur.moveToNext()) {
                        String r = cur.getString(1);
                        if (r != null && r.contains("jiaji_bridge")) {
                            cr.delete(android.content.ContentUris.withAppendedId(col, cur.getLong(0)),
                                    null, null);
                        }
                    }
                    cur.close();
                }
            } catch (Throwable ignored) {
            }
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, rel);
            v.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
            android.net.Uri u = cr.insert(col, v);
            if (u == null) return false;
            java.io.OutputStream os = cr.openOutputStream(u);
            if (os == null) return false;
            os.write(text.getBytes("UTF-8"));
            os.close();
            android.content.ContentValues done = new android.content.ContentValues();
            done.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(u, done, null, null);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** File.delete 在 scoped storage 下对公共目录常常静默失败，退回 MediaStore 删 */
    private static void prunePublicLogs(Context c, String keepName) {
        try {
            android.content.ContentResolver cr = c.getContentResolver();
            android.net.Uri col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            android.database.Cursor cur = cr.query(col,
                    new String[]{android.provider.MediaStore.MediaColumns._ID,
                            android.provider.MediaStore.MediaColumns.DISPLAY_NAME},
                    android.provider.MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?",
                    new String[]{"jiaji_log%"}, null);
            if (cur == null) return;
            while (cur.moveToNext()) {
                String n = cur.getString(1);
                if (n == null || n.equals(keepName)) continue;
                // (1)(2) 这类副本也要清掉
                if (!n.startsWith("jiaji_log_")) continue;
                cr.delete(android.content.ContentUris.withAppendedId(col, cur.getLong(0)), null, null);
            }
            cur.close();
        } catch (Throwable ignored) {
        }
    }

    /** 导出一份"设置 + 今日统计"的文本备份（给「数据 → 导出」用） */
    public static String buildBackup(Context c) {
        StringBuilder s = new StringBuilder();
        s.append("# 家机锁备份（设置是文本，可以直接看/改）\n");
        s.append("time=").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date())).append('\n');
        s.append("version=").append("2.7.0+1").append('\n');
        s.append("\n# ---- 设置 ----\n");
        SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
        for (java.util.Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            String k = e.getKey();
            if ("log".equals(k) || k.startsWith("rt:")) continue;   // 日志 / 时段线不备份
            Object v = e.getValue();
            if (v instanceof java.util.Set) continue;      // 集合类跳过，避免格式歧义
            s.append("set\t").append(k).append('\t').append(v).append('\n');
        }
        SharedPreferences ap = c.getSharedPreferences(TrackerService.PREFS, 0);
        s.append("\n# ---- 今日统计（秒）----\n");
        for (java.util.Map.Entry<String, ?> e : ap.getAll().entrySet()) {
            String k = e.getKey();
            if (k.startsWith("tot:")) {
                s.append("today\t").append(k.substring(4)).append('\t')
                        .append(e.getValue()).append('\n');
            }
        }
        s.append("\n# ---- 今天设了额度的应用（分钟）----\n");
        for (String[] row : limitedApps(c)) {
            s.append("limit\t").append(row[0]).append('\t').append(row[1]).append('\n');
        }
        return s.toString();
    }

    /** 完整设置备份（含 白名单/冻结集合 这类 Set） */
    public static String buildSettings(Context c) {
        StringBuilder s = new StringBuilder();
        s.append("# 家机锁 · 完整设置备份（可以看/改，再导入回去）\n");
        s.append("time=").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date())).append('\n');
        s.append("version=2.7.0+1\n");
        s.append("# 格式：类型 TAB 文件:键 TAB 值（s=字符串 i=整数 b=布尔 l=长整 S=集合，用 | 分隔）\n");
        s.append("# 文件：apps=设置/额度/成就  prefs=入口·口令等  state=今日统计\n");
        String[][] files = {{"apps", PREFS}, {"prefs", "jiajilock_prefs"},
                {"state", TrackerService.PREFS}};
        for (String[] f : files) {
            SharedPreferences sp = c.getSharedPreferences(f[1], 0);
            for (java.util.Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                String k = e.getKey();
                if ("log".equals(k)) continue;            // 日志不备份
                Object v = e.getValue();
                String head = "\t" + f[0] + ':' + k + '\t';
                if (v instanceof String) {
                    s.append("s").append(head).append(v).append('\n');
                } else if (v instanceof Integer) {
                    s.append("i").append(head).append(v).append('\n');
                } else if (v instanceof Boolean) {
                    s.append("b").append(head).append(v).append('\n');
                } else if (v instanceof Long) {
                    s.append("l").append(head).append(v).append('\n');
                } else if (v instanceof java.util.Set) {
                    StringBuilder j = new StringBuilder();
                    for (Object o : (java.util.Set<?>) v) {
                        if (j.length() > 0) j.append('|');
                        j.append(o);
                    }
                    s.append("S").append(head).append(j).append('\n');
                }
            }
        }
        // 成就：额外给一段人能读的（导入时会忽略）
        s.append("\n# ---- 成就（只读）----\n");
        for (String[] x : ACH_ALL) {
            if (!ach(c, x[0])) continue;
            s.append("# ").append(x[1]).append('\t').append(x[2])
                    .append("\t达成于 ").append(achTime(c, x[0])).append('\n');
        }
        return s.toString();
    }

    /** 今日统计 + 额度 单独导出 */
    public static String buildToday(Context c) {
        StringBuilder s = new StringBuilder();
        s.append("# 家机锁 · 今日统计\n");
        s.append("time=").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date())).append('\n');
        s.append("\n# 应用 / 包名 / 今天已用（秒）\n");
        for (String[] row : todayTotals(c)) {
            s.append(row[0]).append('\t').append(row[1]).append("s\n");
        }
        s.append("\n# 设了额度的应用 / 包名 / 上限（分钟）\n");
        for (String[] row : limitedApps(c)) {
            s.append(row[0]).append('\t').append(row[1]).append('\n');
        }
        return s.toString();
    }

    /** 从文本导入设置（覆盖同名键），返回写入条数；-1 = 没内容 */
    public static int importSettings(Context c, String text) {
        if (text == null || text.trim().isEmpty()) return -1;
        int n = 0;
        java.util.HashMap<String, SharedPreferences.Editor> eds =
                new java.util.HashMap<String, SharedPreferences.Editor>();
        for (String line : text.split("\n")) {
            if (line.isEmpty() || line.startsWith("#")
                    || line.startsWith("time=") || line.startsWith("version=")) continue;
            String[] p = line.split("\t", 3);
            if (p.length < 3) continue;
            String ty = p[0], fk = p[1], v = p[2];
            String file = "apps", key = fk;
            int ci = fk.indexOf(':');
            if (ci > 0) {
                file = fk.substring(0, ci);
                key = fk.substring(ci + 1);
            }
            // 今日统计不导入（避免拿旧快照覆盖今天）；成就“只增不减”合并
            if ("state".equals(file)) continue;
            if ("log".equals(key) || key.startsWith("tot:")) continue;
            String fname = "prefs".equals(file) ? "jiajilock_prefs" : PREFS;
            SharedPreferences.Editor ed = eds.get(fname);
            if (key.startsWith("ach_")
                    && c.getSharedPreferences(fname, 0).getAll().containsKey(key))
                continue;                                   // 已有的成就保留，不清不覆盖
            if (ed == null) {
                ed = c.getSharedPreferences(fname, 0).edit();
                eds.put(fname, ed);
            }
            try {
                if ("s".equals(ty)) {
                    ed.putString(key, v);
                } else if ("i".equals(ty)) {
                    ed.putInt(key, Integer.parseInt(v.trim()));
                } else if ("b".equals(ty)) {
                    ed.putBoolean(key, "true".equals(v.trim()));
                } else if ("l".equals(ty)) {
                    ed.putLong(key, Long.parseLong(v.trim()));
                } else if ("S".equals(ty)) {
                    java.util.Set<String> set = new java.util.HashSet<String>();
                    for (String x : v.split("\\|")) {
                        if (!x.isEmpty()) set.add(x);
                    }
                    ed.putStringSet(key, set);
                } else {
                    continue;
                }
                n++;
            } catch (Throwable ignored) {
            }
        }
        for (SharedPreferences.Editor ed : eds.values()) {
            try {
                ed.apply();
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    /** 从 Download/ 里读一个自己导出的文本文件（读不到返回 null） */
    public static String readDownloadText(Context c, String name) {
        if (android.os.Build.VERSION.SDK_INT < 29) return null;
        try {
            android.content.ContentResolver cr = c.getContentResolver();
            android.net.Uri col = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            android.database.Cursor cur = cr.query(col,
                    new String[]{android.provider.MediaStore.MediaColumns._ID},
                    android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                    new String[]{name}, null);
            if (cur == null) return null;
            try {
                if (!cur.moveToFirst()) return null;
                android.net.Uri u = android.content.ContentUris.withAppendedId(col, cur.getLong(0));
                java.io.InputStream is = cr.openInputStream(u);
                if (is == null) return null;
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                is.close();
                return new String(bo.toByteArray(), "UTF-8");
            } finally {
                cur.close();
            }
        } catch (Throwable t) {
            android.util.Log.e("jiaji-export", "读 Download 失败 " + name, t);
            return null;
        }
    }

    // ---- 最近操作日志（最多 6 条，最新在前）----
    public static void addLog(Context c, String s) {
        try {
            String old = c.getSharedPreferences(PREFS, 0).getString("log", "");
            String ts = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date());
            String all = ts + " " + s + (old.isEmpty() ? "" : ("\n" + old));
            String[] parts = all.split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length && i < 200; i++) {
                if (i > 0) sb.append('\n');
                sb.append(parts[i]);
            }
            c.getSharedPreferences(PREFS, 0).edit().putString("log", sb.toString()).apply();
            // 落盘放后台（log_now.txt 实时写；Download 那份最多 60 秒一次）。
            // 原来这两步都在主线程里做，MediaStore 一忙就把主线程卡死 →
            // TrackerService 启动超时 → ANR / App 打不开。
            appendDayLog(c, ts + " " + s);
            writeLogsAsync(c, sb.toString());
        } catch (Throwable ignored) {
        }
    }

    public static String getLog(Context c) {
        return c.getSharedPreferences(PREFS, 0).getString("log", "");
    }

    /** 今日各应用累计（秒），已按降序排好；返回 {包名, 秒数} */
    public static List<String[]> todayTotals(Context c) {
        List<String[]> out = new ArrayList<String[]>();
        try {
            SharedPreferences sp = c.getSharedPreferences(TrackerService.PREFS, 0);
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            if (!day.equals(sp.getString("tot_day", ""))) return out;
            for (java.util.Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                String k = e.getKey();
                if (!k.startsWith("tot:")) continue;
                if (!(e.getValue() instanceof Integer)) continue;
                int v = (Integer) e.getValue();
                if (v <= 0) continue;
                out.add(new String[]{k.substring(4), String.valueOf(v)});
            }
            Collections.sort(out, new Comparator<String[]>() {
                @Override
                public int compare(String[] x, String[] y) {
                    return Integer.parseInt(y[1]) - Integer.parseInt(x[1]);
                }
            });
        } catch (Throwable ignored) {
        }
        return out;
    }

    // ---------------- 停留时间线（route 通道） ----------------
    /** 记一段停留：切换 / 停表时调用。存成 "HH:mm:ss\t包名\t秒"，最新在前，一天最多 400 段 */
    public static void addRoute(Context c, long startTs, String pkg, long durSec) {
        try {
            if (pkg == null || pkg.isEmpty() || durSec <= 0) return;
            if (c.getPackageName().equals(pkg)) return;      // 自己不计
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            String key = "rt:" + day;
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            String old = sp.getString(key, "");
            String line = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date(startTs)) + "\t" + pkg + "\t" + durSec;
            // 相邻同包合并：桌面 / 同一应用来回切几下就会刷出一堆几秒的碎片，
            // 400 段的上限会被这些碎片挤满，把早上真正的段挤掉。
            // 新段包名和「最新那条」一样时，直接把秒数加上去，并保留最早的开始时间。
            String firstPkg = "";
            long firstDur = 0;
            String firstTime = "";
            if (!old.isEmpty()) {
                String first = old.split("\n")[0];
                String[] fp = first.split("\t");
                if (fp.length >= 3) {
                    firstTime = fp[0];
                    firstPkg = fp[1];
                    try { firstDur = Long.parseLong(fp[2]); } catch (Throwable ignored) { }
                }
            }
            boolean joined = false;
            String all = "";
            if (!firstPkg.isEmpty() && firstPkg.equals(pkg)) {
                // 只有"首尾相接"才合并（2 分钟容差）。
                // 否则 桌面5s → 息屏2小时 → 桌面3s 会并成一条"早上10点 8s"，
                // 而 route --ei h 是按起始时刻过滤的，这条就会被整段漏掉。
                long firstEnd = routeTs(firstTime) + firstDur * 1000L;
                if (firstEnd > 0 && Math.abs(startTs - firstEnd) <= 120000L) {
                    int nl = old.indexOf('\n');
                    String rest = nl >= 0 ? old.substring(nl + 1) : "";
                    String merged = firstTime + "\t" + pkg + "\t" + (firstDur + durSec);
                    all = rest.isEmpty() ? merged : (merged + "\n" + rest);
                    joined = true;
                }
            }
            if (!joined) {
                all = old.isEmpty() ? line : (line + "\n" + old);
            }
            String[] parts = all.split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length && i < 400; i++) {
                if (i > 0) sb.append('\n');
                sb.append(parts[i]);
            }
            SharedPreferences.Editor ed = sp.edit();
            ed.putString(key, sb.toString());
            // 只留当天
            for (String k : new HashSet<String>(sp.getAll().keySet())) {
                if (k.startsWith("rt:") && !k.equals(key)) ed.remove(k);
            }
            ed.apply();
        } catch (Throwable ignored) {
        }
    }

    /** 今天的停留时间线：[HH:mm:ss, 包名, 秒]，最新在前 */
    public static List<String[]> todayRoutes(Context c) {
        List<String[]> out = new ArrayList<String[]>();
        try {
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            String all = c.getSharedPreferences(PREFS, 0).getString("rt:" + day, "");
            if (all == null || all.isEmpty()) return out;
            for (String line : all.split("\n")) {
                String[] p = line.split("\t");
                if (p.length < 3) continue;
                out.add(new String[]{p[0], p[1], p[2]});
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** "HH:mm:ss"（今天的时刻）-> 毫秒时间戳；解析失败返回 0 */
    public static long routeTs(String hhmmss) {
        try {
            String[] p = hhmmss.split(":");
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.set(java.util.Calendar.HOUR_OF_DAY, Integer.parseInt(p[0]));
            c.set(java.util.Calendar.MINUTE, Integer.parseInt(p[1]));
            c.set(java.util.Calendar.SECOND, Integer.parseInt(p[2]));
            c.set(java.util.Calendar.MILLISECOND, 0);
            return c.getTimeInMillis();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 秒 -> mm:ss（超过一小时给 h:mm:ss） */
    public static String fmtDur(long sec) {
        if (sec < 0) sec = 0;
        long h = sec / 3600L, m = (sec % 3600L) / 60L, sec2 = sec % 60L;
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, sec2)
                : String.format(java.util.Locale.US, "%02d:%02d", m, sec2);
    }

    // ---- 锁定模式：0=Moderate(必带口令·默认) 1=Normal(口令可选) 2=High(纯锁定/无口令) ----
    public static final int MODE_MODERATE = 0;
    public static final int MODE_NORMAL = 1;
    public static final int MODE_HIGH = 2;

    public static int getMode(Context c) {
        return c.getSharedPreferences(PREFS, 0).getInt("mode", MODE_MODERATE);
    }

    public static void setMode(Context c, int m) {
        c.getSharedPreferences(PREFS, 0).edit().putInt("mode", m).apply();
    }

    // ---- 任务模式 ----
    public static final String TASK_NONE = "none";
    public static final String TASK_CHARGE = "charge";
    public static final String TASK_USE = "use";

    public static String getTask(Context c) {
        return c.getSharedPreferences(PREFS, 0).getString("task", TASK_NONE);
    }

    public static void setTask(Context c, String t) {
        c.getSharedPreferences(PREFS, 0).edit().putString("task", t).apply();
    }

    public static String getTaskPkg(Context c) {
        return c.getSharedPreferences(PREFS, 0).getString("task_pkg", "");
    }

    public static void setTaskPkg(Context c, String p) {
        c.getSharedPreferences(PREFS, 0).edit().putString("task_pkg", p).apply();
    }

    public static int getTaskMin(Context c) {
        return c.getSharedPreferences(PREFS, 0).getInt("task_min", 30);
    }

    public static void setTaskMin(Context c, int m) {
        c.getSharedPreferences(PREFS, 0).edit().putInt("task_min", m).apply();
    }

    public static int getTaskFloor(Context c) {
        return c.getSharedPreferences(PREFS, 0).getInt("task_floor", 10);
    }

    public static void setTaskFloor(Context c, int p) {
        c.getSharedPreferences(PREFS, 0).edit().putInt("task_floor", p).apply();
    }

    public static boolean isEmergency(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean("emergency", true);
    }

    // ---- 成就总表：{id, 名字, 星级, 达成条件}；加新成就只在这里加一行 ----
    public static final String[][] ACH_ALL = {
            // {id, 名字, 星级, 达成条件, 语录}；语录按当前顺序一一对应
            // ★
            {"kindgod", "心软的神！", "★", "哄机让 ta 为你增加额度",
                    "碳基拿捏硅基，信手拈来"},
            {"silicon", "心狠的硅基（不神了！）", "★", "机扣减你的应用额度",
                    "不爱了吗？（哭）"},
            {"feint", "虚晃一枪", "★", "完成充电任务后 10 秒内拔掉充电线",
                    "不是我不充是充电线自己跑走了"},
            {"firstpass", "主人的任务罢了~", "★", "第一次使用口令解锁",
                    "第一次哦......"},
            {"charge", "可晚点充真的不会死", "★", "第一次完成充电任务",
                    "皇帝不急太监急，碳基不急硅基急"},
            {"patience", "我有的是耐心", "★", "单次等满 5min",
                    "不会有人真的干等五分钟吧？"},
            // ★★
            {"toolong", "会不会有点太长了？", "★★", "被机设置一个应用额度 10min 以内且锁定",
                    "你不想我用又不情愿地留个口 be like："},
            {"caught", "被我抓到了吧哼哼？", "★★", "某个应用额度已用超 80% 时暂停监控",
                    "没想到吧，日防夜防，家贼难防"},
            {"deleteme", "...你要不把我删了吧？", "★★", "给一个应用设置 1 分钟的额度并锁定",
                    "你究竟是爱我还是恨我？"},
            {"firstfreeze", "碳基！不许玩了！", "★★", "第一次应用超额被冻结",
                    "下次还敢~"},
            {"m520", "幸好不是520", "★★", "被锁定 52min（无需等满）",
                    "很浪漫，怎么不算一种强制爱呢？"},
            {"lock6", "你说你老惹ta干嘛", "★★", "被全屏锁定 6 次",
                    "喜欢你，惹一下，讨厌你，惹一下，没事干，惹一下"},
            // ★★★
            {"chubby", "你滴胆子真是肥嘟嘟的", "★★★",
                    "一天内把三个已设额度的应用额度用完（且广播额度通知开着）",
                    "设都设了，不能浪费嘛。"},
            {"notchg", "这都不充？！", "★★★", "充电任务等到低电兜底自动放行",
                    "不会有人既没开紧急脱离又没法充电吧？"},
            {"extreme", "蓟县！！", "★★★", "在应用额度仅剩 2% 以内时退出",
                    "极限！！"},
            {"wait30", "传奇坐牢王", "★★★", "总等待时长达到 30min",
                    "这种时候我一般是真睡觉去了"},
            {"humiliation", "士可杀不可辱", "★★★", "有口令却不使用、只等倒计时解锁",
                    "傲娇不会退环境的！不会的！！（大哭）"},
            {"pass7", "士可辱不可杀", "★★★", "累计 7 次使用口令解锁",
                    "傲娇退环境了（不————！）"},
            // ★★★★
            {"stubborn", "倔犟如碳基", "★★★★", "被派强制使用任务后 10min 内没用那个应用",
                    "也许不是我倔，而是我在白名单的怀抱之中"},
            // ★★★★★
            {"flowery", "玩挺花？", "★★★★★", "达成全部成就",
                    "什么？！真的能有人完成？OMG 你吓到我了，我要给你们颁奖🏆！！"},
    };

    public static String[] achRow(String id) {
        for (String[] r : ACH_ALL) {
            if (r[0].equals(id)) return r;
        }
        return new String[]{id, id, "", "", ""};
    }

    /** 成就名 + 星级（通知/广播用） */
    public static String achName(String id) {
        String[] x = achRow(id);
        return x[1] + " " + x[2];
    }

    public static String achCond(String id) {
        return achRow(id)[3];
    }

    /** 成就语录（达成后显示的小字） */
    public static String achQuote(String id) {
        String[] x = achRow(id);
        return x.length > 4 ? x[4] : "";
    }

    /** 全成就（不含"玩挺花"自己） */
    public static boolean allAchDone(Context c) {
        for (String[] x : ACH_ALL) {
            if ("flowery".equals(x[0])) continue;
            if (!ach(c, x[0])) return false;
        }
        return true;
    }

    /** 今天某应用已用时长（秒） */
    public static long todayUsed(Context c, String pkg) {
        try {
            if (pkg == null || pkg.isEmpty()) return 0;
            SharedPreferences sp = c.getSharedPreferences(TrackerService.PREFS, 0);
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            if (!day.equals(sp.getString("tot_day", ""))) return 0;
            return sp.getInt("tot:" + pkg, 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 今天"被用光额度"的应用集合（成就：肥嘟嘟） */
    public static Set<String> getFrozeSet(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            if (!day.equals(sp.getString("froze_day", ""))) return new HashSet<String>();
            return new HashSet<String>(sp.getStringSet("froze_set", new HashSet<String>()));
        } catch (Throwable t) {
            return new HashSet<String>();
        }
    }

    public static void addFrozeSet(Context c, String pkg) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(new java.util.Date());
            Set<String> s = day.equals(sp.getString("froze_day", ""))
                    ? new HashSet<String>(sp.getStringSet("froze_set", new HashSet<String>()))
                    : new HashSet<String>();
            s.add(pkg);
            sp.edit().putString("froze_day", day).putStringSet("froze_set", s).apply();
        } catch (Throwable ignored) {
        }
    }

    public static int frozeCount(Context c) {
        return getFrozeSet(c).size();
    }

    /** 充电任务完成时刻（成就：虚晃一枪） */
    public static void setChargeDoneAt(Context c, long t) {
        c.getSharedPreferences(PREFS, 0).edit().putLong("charge_done_at", t).apply();
    }

    public static long chargeDoneAt(Context c) {
        return c.getSharedPreferences(PREFS, 0).getLong("charge_done_at", 0L);
    }

    /**
     * 记成就：解锁 + 达成时间 + 一条通知 +（「成就通知」开关开着时）广播给机。
     * 全成就「玩挺花」在这里自动结算。
     */
    public static void giveAch(Context c, String id) {
        if (ach(c, id)) return;
        unlockAch(c, id);
        setAchTime(c, id);
        achNotify(c, id);
        achBroadcast(c, id);
        try {
            if (!"flowery".equals(id) && allAchDone(c)) giveAch(c, "flowery");
        } catch (Throwable ignored) {
        }
    }

    /** 成就通知（真通知，会弹横幅） */
    private static void achNotify(Context c, String id) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new android.app.NotificationChannel(
                        "jiaji_ach", "成就", android.app.NotificationManager.IMPORTANCE_DEFAULT));
            }
            android.app.Notification n = new android.app.Notification.Builder(c, "jiaji_ach")
                    .setContentTitle("成就解锁")
                    .setContentText(achName(id) + "\n" + achQuote(id))
                    .setSmallIcon(android.R.drawable.ic_menu_info_details)
                    .setAutoCancel(true)
                    .setWhen(System.currentTimeMillis())
                    .build();
            nm.notify(9000 + Math.abs(id.hashCode() % 900), n);
        } catch (Throwable ignored) {
        }
    }

    /** 成就广播给机：格式 [ACHIEVEMENT]{成就名}{星级}已达成！{达成条件} */
    private static void achBroadcast(Context c, String id) {
        try {
            if (!flag(c, "bc_ach", false)) return;       // 通知页→成就通知（默认关）
            String[] x = achRow(id);
            String msg = "[ACHIEVEMENT]" + x[1] + x[2] + "已达成！" + x[3];
            // 网页端（SSE）也收一份，不受广播「入口」设置影响
            HttpApi.pub("achievement", msg);
            if (bcBlockReason(c) != null) return;        // 入口=关闭 / 没填 chatID → 不发
            int bcm = intFlag(c, "bc_mode", 0);
            android.content.Intent i;
            if (bcm == 2) {
                i = new android.content.Intent(
                        bcActionFor(c, "com.as.jiajilock.ACHIEVEMENT"));
                String bp = bcTarget(c);
                if (bp != null && !bp.trim().isEmpty()) i.setPackage(bp.trim());
            } else {
                i = new android.content.Intent("com.ai.assistance.operit.EXTERNAL_CHAT");
                if (bcm == 1) i.setPackage("com.ai.assistance.operit");
            }
            String cid = c.getSharedPreferences("jiajilock_prefs", 0)
                    .getString("chat_id", "");
            i.putExtra("chat_id", cid == null ? "" : cid.trim());
            i.putExtra("message", msg);
            i.putExtra("type", "achievement");
            c.sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    // ---- 成就 ----
    public static boolean ach(Context c, String id) {
        return flag(c, "ach_" + id, false);
    }

    public static void unlockAch(Context c, String id) {
        if (ach(c, id)) return;
        setFlag(c, "ach_" + id, true);
        setFlag(c, "ach_t_" + id, true);
    }

    /** 达成时间（没达成返回空串） */
    public static String achTime(Context c, String id) {
        long t = c.getSharedPreferences(PREFS, 0).getLong("ach_ts_" + id, 0);
        if (t <= 0) return "";
        return new java.text.SimpleDateFormat("yyyy.MM.dd HH:mm", java.util.Locale.US)
                .format(new java.util.Date(t));
    }

    /** 清掉一个成就（开发者「一键清空成就」用） */
    public static void clearAch(Context c, String id) {
        try {
            c.getSharedPreferences(PREFS, 0).edit()
                    .remove("ach_" + id).remove("ach_t_" + id).remove("ach_ts_" + id)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static void setAchTime(Context c, String id) {
        c.getSharedPreferences(PREFS, 0).edit().putLong("ach_ts_" + id,
                System.currentTimeMillis()).apply();
    }

    public static int achCnt(Context c, String k) {
        return intFlag(c, "cnt_" + k, 0);
    }

    /** 计数 +1，返回新值 */
    public static int bumpAch(Context c, String k) {
        int v = achCnt(c, k) + 1;
        setIntFlag(c, "cnt_" + k, v);
        return v;
    }

    public static int waitSec(Context c) {
        return intFlag(c, "wait_sec", 0);
    }

    /** 被锁定总时长（秒，累计每次锁定的时长） */
    public static int lockSec(Context c) {
        return intFlag(c, "lock_sec", 0);
    }

    public static void addLockSec(Context c, long sec) {
        setIntFlag(c, "lock_sec", lockSec(c) + (int) Math.max(0, sec));
    }

    public static void addWaitSec(Context c, long sec) {
        setIntFlag(c, "wait_sec", waitSec(c) + (int) Math.max(0, sec));
    }

    /**
     * 广播闸门：能发返回 null，不能发返回原因。
     * 规则：入口=关闭 → 不发；入口=Operit 而 chatID 为空 → 不发（否则会落到你当前那个对话）
     */
    public static String bcBlockReason(Context c) {
        int bcm = intFlag(c, "bc_mode", 0);
        if (bcm == 0) return "入口=关闭";
        try {
            String cid = c.getSharedPreferences("jiajilock_prefs", 0)
                    .getString("chat_id", "");
            if (bcm == 1 && (cid == null || cid.trim().isEmpty())) {
                return "入口=Operit 但没填 chatID（会落到当前对话，已拦截）";
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ---- 顶部模式角标：黄=仅屏障 / 蓝=监控 / 红=特殊（有需要处理的） ----
    public static int badgeColor(Context c) {
        String iss = badgeIssue(c);
        if (iss != null) {
            // 仅屏障模式下：Shizuku 掉线只影响冻结/焦点，锁定照常 → 用黄色，不标红
            boolean onlyShizuku = iss.contains("Shizuku")
                    && "barrier".equals(getRunMode(c));
            if (!onlyShizuku) return android.graphics.Color.rgb(232, 108, 108);
        }
        if ("barrier".equals(getRunMode(c))) return android.graphics.Color.rgb(240, 210, 90);
        return android.graphics.Color.rgb(130, 180, 250);
    }

    /** 有需要处理的异常就返回原因，否则 null（角标转红） */
    public static String badgeIssue(Context c) {
        try {
            if (!ShizukuBridge.ping() || !ShizukuBridge.hasPermission()) {
                if ("barrier".equals(getRunMode(c))) {
                    return "Shizuku 未连接（仅屏障模式：只影响冻结 / 焦点校正；"
                            + "锁定、口令、倒计时都正常）";
                }
                return "Shizuku 未连接 / 未授权（冻结、解冻、焦点校正会失效）";
            }
        } catch (Throwable t) {
            return "Shizuku 状态读不到（可以重启一次 Shizuku）";
        }
        try {
            if ("monitoring".equals(getRunMode(c))) {
                if (!TrackerService.hasUsageAccess(c)) {
                    return "没开「使用情况访问」（在读不到前台时完全不计时）";
                }
                if (!TrackerService.isEnabled(c)) {
                    return "监视没在运行（去 设置 → 监控机 → 启动）";
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 点角标弹出来的说明 */
    public static String badgeTip(Context c) {
        StringBuilder s = new StringBuilder();
        if ("barrier".equals(getRunMode(c))) {
            s.append("● 仅屏障模式（黄）\n")
                    .append("只做锁定类：全屏锁定、口令解锁、任务锁。\n")
                    .append("应用额度、使用统计这些监控功能不生效。\n")
                    .append("切换：控制台 → 模式\n");
        } else {
            s.append("● 监控模式（蓝）\n")
                    .append("统计各应用使用时长，超额度自动冻结。\n")
                    .append("额度/提醒在 规则 → 应用额度；状态看 控制台。\n")
                    .append("切换：控制台 → 模式\n");
        }
        String iss = badgeIssue(c);
        if (iss != null) s.append("\n⚠ 需要处理（红）：").append(iss);
        s.append("\n详细说明见 [指南]");
        return s.toString();
    }

    /** 通用开关（通知页用） */
    public static boolean flag(Context c, String k, boolean def) {
        return c.getSharedPreferences(PREFS, 0).getBoolean(k, def);
    }

    /**
     * 是否已完成初启动。
     * 老版本没有这个键，但 run_mode 非空说明用户早就选过模式、配过权限 ——
     * 直接认定为已完成并写回，否则升级后服务会静默停摆、App 弹引导。
     */
    public static boolean isOnboarded(Context c) {
        if (flag(c, "onboarded", false)) return true;
        String m = getRunMode(c);
        if (m != null && !m.trim().isEmpty()) {
            setFlag(c, "onboarded", true);
            addLog(c, "初启动状态迁移：已有模式 " + m + "，视为已完成配置");
            return true;
        }
        return false;
    }

    public static void setFlag(Context c, String k, boolean v) {
        // 同步写：onboarded 这类标记丢了会让用户重走一遍引导，
        // 而 apply() 是异步的，安装/更新时进程被 kill 就可能丢。
        c.getSharedPreferences(PREFS, 0).edit().putBoolean(k, v).commit();
    }

    public static int intFlag(Context c, String k, int def) {
        return c.getSharedPreferences(PREFS, 0).getInt(k, def);
    }

    public static void setIntFlag(Context c, String k, int v) {
        c.getSharedPreferences(PREFS, 0).edit().putInt(k, v).apply();
    }

    public static void setEmergency(Context c, boolean b) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean("emergency", b).apply();
    }

    // ---- 手动项（例：已去系统里开过"应用启动管理"）----
    public static boolean isManualDone(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean("manual_startup", false);
    }

    public static void setManualDone(Context c, boolean b) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean("manual_startup", b).apply();
    }

    // ---- "强制使用"期间被冻结的集合（够时间后统一放开）----
    public static Set<String> getTaskSus(Context c) {
        return new HashSet<String>(
                c.getSharedPreferences(PREFS, 0).getStringSet("task_sus", new HashSet<String>()));
    }

    public static void setTaskSus(Context c, Set<String> s) {
        c.getSharedPreferences(PREFS, 0).edit()
                .putStringSet("task_sus", new HashSet<String>(s)).apply();
    }

    /** 任务模式（总开关）：关掉 → 任何任务通道/本地派任务一律拒绝 */
    public static boolean taskEnabled(Context c) {
        return flag(c, "task_enabled", true);
    }

    public static void setTaskEnabled(Context c, boolean v) {
        setFlag(c, "task_enabled", v);
    }

    public static boolean isTaskRunning(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean("task_running", false);
    }

    public static void setTaskRunning(Context c, boolean b) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean("task_running", b).apply();
        if (b) return;
        // 任务“非正常结束”的唯一收口：界面关任务 / 切 barrier / 开发者重置……
        // 只要把 task_running 置 false，就把 taskSus 一起解掉，
        // 否则那批应用会一直冻着，而 finishTask 再也不会跑（孤儿）。
        endTask(c, "任务中止");
    }

    /**
     * 结束强制使用任务：清 taskSus + 解冻 + 清锁定时戳 + 落 task_running=false。
     * 解冻走 unfreezeStatic（可判定、失败入 unfreeze_pending），不再 fire-and-forget。
     */
    public static void endTask(Context c, String kind) {
        java.util.Set<String> t;
        try {
            t = getTaskSus(c);
            setTaskSus(c, new java.util.HashSet<String>());
        } catch (Throwable th) {
            return;
        }
        try {
            for (String p : t) clearLocked(c, p);
        } catch (Throwable ignored) {
        }
        c.getSharedPreferences(PREFS, 0).edit().putBoolean("task_running", false).apply();
        if (!t.isEmpty()) TrackerService.unfreezeStatic(c, t, kind);
    }

    // ---- 强制充电·倒计时（分钟，默认 20）----
    public static int getChargeMin(Context c) {
        return c.getSharedPreferences(PREFS, 0).getInt("charge_min", 20);
    }

    public static void setChargeMin(Context c, int m) {
        c.getSharedPreferences(PREFS, 0).edit().putInt("charge_min", m).apply();
    }

    // ---- 上限提醒 ----
    public static boolean isWarnOn(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean("warn_on", false);
    }

    public static void setWarnOn(Context c, boolean b) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean("warn_on", b).apply();
    }

    /** 剩余多少分钟提醒（3~15，默认 5） */
    public static int getWarnBeforeMin(Context c) {
        return c.getSharedPreferences(PREFS, 0).getInt("warn_before", 5);
    }

    public static void setWarnBeforeMin(Context c, int m) {
        c.getSharedPreferences(PREFS, 0).edit().putInt("warn_before", m).apply();
    }

    /** 该应用"用到上限的百分之几"时提醒（0/未设=不提醒） */
    public static int getPct(Context c, String pkg) {
        return c.getSharedPreferences(PREFS, 0).getInt("pct:" + pkg, 0);
    }

    public static void setPct(Context c, String pkg, int pct) {
        if (pct <= 0) {
            c.getSharedPreferences(PREFS, 0).edit().remove("pct:" + pkg).apply();
        } else {
            if (pct > 100) pct = 100;
            c.getSharedPreferences(PREFS, 0).edit().putInt("pct:" + pkg, pct).apply();
        }
    }

    public static Set<String> getWarned(Context c) {
        return new HashSet<String>(
                c.getSharedPreferences(PREFS, 0).getStringSet("warned", new HashSet<String>()));
    }

    public static void setWarned(Context c, Set<String> s) {
        c.getSharedPreferences(PREFS, 0).edit()
                .putStringSet("warned", new HashSet<String>(s)).apply();
    }

    // ---- 前台识别增强（走 Shizuku 读窗口焦点 / 最后操作时间）----
    /** 用窗口焦点校正前台应用（默认开） */
    public static boolean isFocusCheck(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean("focus_check", true);
    }

    public static void setFocusCheck(Context c, boolean b) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean("focus_check", b).apply();
    }

    /** 无操作多少秒后停止计时（兜底；0=关，默认 60） */
    /** 无操作停表：默认 300 秒（5 分钟）。旧默认 60 视为"没改过"，一并迁到新默认 */
    public static int getNoTouchSec(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, 0);
            int v = sp.getInt("no_touch_sec", 300);
            if (v == 60) {
                v = 300;
                sp.edit().putInt("no_touch_sec", 300).apply();
            }
            return v;
        } catch (Throwable t) {
            return 300;
        }
    }

    public static void setNoTouchSec(Context c, int s) {
        if (s < 0) s = 0;
        if (s > 0 && s < 60) s = 60;
        if (s > 1800) s = 1800;
        c.getSharedPreferences(PREFS, 0).edit().putInt("no_touch_sec", s).apply();
    }

    // ---- 运行模式：""=未选 / "barrier"=仅屏障 / "monitoring"=监控 ----
    public static String getRunMode(Context c) {
        return c.getSharedPreferences(PREFS, 0).getString("run_mode", "");
    }

    public static void setRunMode(Context c, String m) {
        c.getSharedPreferences(PREFS, 0).edit().putString("run_mode", m).apply();
    }

    public static String modeLetter(Context c) {
        String m = getRunMode(c);
        if ("monitoring".equals(m)) return "M";
        if ("barrier".equals(m)) return "B";
        return "?";
    }

    // ---- 用户名（可改）----
    public static String getUserName(Context c) {
        return c.getSharedPreferences(PREFS, 0).getString("user_name", "User");
    }

    public static void setUserName(Context c, String n) {
        if (n == null || n.trim().isEmpty()) n = "User";
        c.getSharedPreferences(PREFS, 0).edit().putString("user_name", n.trim()).apply();
    }

    // ---- "什么时候被锁的" ----
    public static void markLocked(Context c, String pkg) {
        String t = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                .format(new java.util.Date());
        c.getSharedPreferences(PREFS, 0).edit().putString("lt:" + pkg, t).apply();
    }

    public static java.util.Map<String, String> getLockTimes(Context c) {
        java.util.Map<String, String> m = new java.util.HashMap<String, String>();
        for (java.util.Map.Entry<String, ?> e : c.getSharedPreferences(PREFS, 0).getAll().entrySet()) {
            if (e.getKey().startsWith("lt:") && e.getValue() instanceof String) {
                m.put(e.getKey().substring(3), (String) e.getValue());
            }
        }
        return m;
    }

    /** 设了每日上限的应用：{包名, 分钟} */
    public static List<String[]> limitedApps(Context c) {
        List<String[]> out = new ArrayList<String[]>();
        for (java.util.Map.Entry<String, ?> e : c.getSharedPreferences(PREFS, 0).getAll().entrySet()) {
            String k = e.getKey();
            if (!k.startsWith("limit:")) continue;
            if (!(e.getValue() instanceof Integer)) continue;
            int v = (Integer) e.getValue();
            if (v <= 0) continue;
            out.add(new String[]{k.substring(6), String.valueOf(v)});
        }
        return out;
    }

    /**
     * 清掉"白名单应用身上残留的额度"。
     * 出现在旧版本里通过通道给白名单应用设过额度的情况：额度还在盘上，
     * 虽然冻结路径已经会跳过，但列表 / left 里还会显示，容易误导。启动时清一次。
     */
    public static void purgeWhitelistLimits(Context c) {
        try {
            // 白名单身上不该有额度，也不该被冻着（老版本的漏洞可能留下这两种）
            java.util.ArrayList<String> bad = new java.util.ArrayList<String>();
            for (String[] row : limitedApps(c)) {
                if (isWhitelisted(c, row[0])) bad.add(row[0]);
            }
            Set<String> frozenWl = new HashSet<String>();
            for (String p : getAllSuspended(c)) {
                if (isWhitelisted(c, p)) frozenWl.add(p);
            }
            if (bad.isEmpty() && frozenWl.isEmpty()) return;
            if (!bad.isEmpty()) {
                SharedPreferences.Editor ed = c.getSharedPreferences(PREFS, 0).edit();
                for (String p : bad) {
                    ed.remove("limit:" + p);
                    ed.remove("limlock:" + p);
                }
                ed.apply();
                addLog(c, "已清除白名单应用上的遗留额度：" + bad.size() + " 个");
            }
            if (!frozenWl.isEmpty()) {
                // 被旧 bug 真冻住的白名单应用（Operit / Shizuku / 桌面…）要立刻放出来，
                // 否则 purge 只删记录，它们仍然是 suspended，要等 0 点才解
                // 白名单保命路径：解不掉要留痕（入队等 Shizuku 恢复再补），不能发完就算
                final java.util.Set<String> wl = new java.util.HashSet<String>(frozenWl);
                final Context fc = c;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        java.util.Set<String> fail = unsuspendAllNow(wl);
                        if (!fail.isEmpty()) addUnfreezePending(fc, fail);
                    }
                }, "jiaji-unfreeze-wl").start();
                Set<String> s = getSuspended(c);
                s.removeAll(frozenWl);
                setSuspended(c, s);
                Set<String> a = getAutoSus(c);
                a.removeAll(frozenWl);
                setAutoSus(c, a);
                Set<String> h = getHardSus(c);
                h.removeAll(frozenWl);
                setHardSus(c, h);
                addLog(c, "白名单应用被误冻结，已解冻：" + frozenWl.size() + " 个");
            }
        } catch (Throwable ignored) {
        }
    }

    public static int getLogCount(Context c) {
        String s = getLog(c);
        if (s == null || s.isEmpty()) return 0;
        return s.split("\n").length;
    }
}