package com.as.jiajilock;

import android.content.pm.PackageManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;

import rikka.shizuku.Shizuku;

/** Shizuku 桥：可用性 / 申请权限 / 以 shell 身份执行命令 */
public class ShizukuBridge {

    private static final String TAG = "JiajiShizuku";

    public static boolean ping() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPermission() {
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Shizuku 恢复时要做的事（TrackerService 启动时挂上来，退出时置空） */
    public static volatile Runnable onBinderReady = null;

    /** 注册 Shizuku 的 binder / 授权结果回调（只注册一次） */
    private static boolean listenersAdded = false;

    public static void initListeners() {
        if (listenersAdded) return;
        listenersAdded = true;
        try {
            Shizuku.addBinderReceivedListenerSticky(new Shizuku.OnBinderReceivedListener() {
                @Override
                public void onBinderReceived() {
                    Log.i(TAG, "binder received");
                    // 事件驱动：Shizuku 一恢复就通知监听方（跨天没解成的冻结靠这一下补）
                    Runnable r = onBinderReady;
                    if (r != null) {
                        try {
                            r.run();
                        } catch (Throwable t) {
                            Log.w(TAG, "onBinderReady failed", t);
                        }
                    }
                }
            });
            Shizuku.addBinderDeadListener(new Shizuku.OnBinderDeadListener() {
                @Override
                public void onBinderDead() {
                    Log.i(TAG, "binder dead");
                }
            });
            Shizuku.addRequestPermissionResultListener(
                    new Shizuku.OnRequestPermissionResultListener() {
                        @Override
                        public void onRequestPermissionResult(int requestCode, int grantResult) {
                            Log.i(TAG, "perm result code=" + requestCode
                                    + " grant=" + grantResult);
                        }
                    });
        } catch (Throwable t) {
            Log.e(TAG, "addListener failed: " + t);
        }
    }

    /**
     * 只有 ping 通、且还没授权时才发起申请。
     * 以前 request() 从来没被调用过，所以 Shizuku 的「已授权应用」列表里
     * 根本不会出现本 App（它只列请求过权限的应用）。
     */
    public static boolean requestIfNeeded(int code) {
        try {
            if (!ping()) return false;
            if (hasPermission()) return false;
            request(code);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void request(int code) {
        try {
            Shizuku.requestPermission(code);
        } catch (Throwable t) {
            Log.e(TAG, "requestPermission failed: " + t);
        }
    }

    public static String status() {
        if (!ping()) return "未连接（Shizuku 没在跑，或本进程还没拿到 binder）";
        String v;
        try {
            v = "API " + Shizuku.getVersion();
        } catch (Throwable t) {
            v = "";
        }
        return "已连接 " + v + (hasPermission() ? " · 已授权" : " · 未授权");
    }

    /** 拿到的 shizuku 身份信息（证明 binder 真的通了） */
    public static String describe() {
        if (!ping()) return "未连接";
        if (!hasPermission()) return "已连接但未授权";
        try {
            return "uid=" + Shizuku.getUid()
                    + "\nAPI=" + Shizuku.getVersion()
                    + "\nSELinux=" + Shizuku.getSELinuxContext();
        } catch (Throwable t) {
            return "读取失败: " + t;
        }
    }

    /** 通过 Shizuku 服务以 shell 身份执行命令（api 的 newProcess 被收起来了，这里直接走 aidl 接口） */
    public static String exec(String cmd) {
        return exec(cmd, 6000L);
    }

    /**
     * 带超时的 exec：读输出放在工作线程里做。
     * 以前是主线程直接 read() + waitFor()，Shizuku/system_server 一卡就永久挂住
     * （enforceLimits 跑在主线程 -> FGS ANR -> 服务被杀 -> 计时中断）。
     */
    public static String exec(String cmd, long timeoutMs) {
        try {
            android.os.IBinder b = Shizuku.getBinder();
            if (b == null) return "未连接";
            moe.shizuku.server.IShizukuService svc =
                    moe.shizuku.server.IShizukuService.Stub.asInterface(b);
            final moe.shizuku.server.IRemoteProcess p =
                    svc.newProcess(new String[]{"sh", "-c", cmd}, null, null);
            final android.os.ParcelFileDescriptor in = p.getInputStream();
            final android.os.ParcelFileDescriptor err = p.getErrorStream();
            final StringBuilder sb = new StringBuilder();
            Thread rd = new Thread(new Runnable() {
                @Override
                public void run() {
                    sb.append(read(in));
                    sb.append(read(err));
                }
            }, "jiaji-exec-read");
            rd.setDaemon(true);
            rd.start();
            try {
                rd.join(timeoutMs);
            } catch (InterruptedException ignored) {
            }
            if (rd.isAlive()) {
                try { p.destroy(); } catch (Throwable ignored) {}
                // 只 destroy 不够：读线程还阻塞在 read(pfd) 上，线程 + fd 会一路泄漏。
                // 关掉两端，read 立刻抛异常，守护线程自然退出。
                try { in.close(); } catch (Throwable ignored) {}
                try { err.close(); } catch (Throwable ignored) {}
                return "EXEC_TIMEOUT(" + timeoutMs + "ms)";
            }
            try { p.waitFor(); } catch (Throwable ignored) {}
            return sb.toString().trim();
        } catch (Throwable t) {
            return "EXEC_FAIL: " + t;
        }
    }

    // ---------------- 常驻 shell ----------------
    // 反复 exec 会不断 spawn 进程，把 Shizuku 服务的内存拖爆（实测 OOM）。
    // 这里保持"一个常驻 sh 进程"，把命令写进它的 stdin，用哨兵行收结果。
    private static moe.shizuku.server.IRemoteProcess shProc;
    private static java.io.OutputStream shIn;
    private static java.io.Reader shOut;
    private static long lastFailAt = 0;
    private static final String SENTINEL = "__JIAJI_DONE__";

    private static void ensureShell() throws Exception {
        if (shProc != null) return;
        android.os.IBinder b = Shizuku.getBinder();
        if (b == null) throw new IllegalStateException("no binder");
        moe.shizuku.server.IShizukuService svc =
                moe.shizuku.server.IShizukuService.Stub.asInterface(b);
        shProc = svc.newProcess(new String[]{"sh"}, null, null);
        shIn = new android.os.ParcelFileDescriptor.AutoCloseOutputStream(shProc.getOutputStream());
        shOut = new java.io.InputStreamReader(
                new android.os.ParcelFileDescriptor.AutoCloseInputStream(shProc.getInputStream()),
                "UTF-8");
    }

    // ---- 压力诊断（status 里输出）----
    private static final long SH_SINCE = System.currentTimeMillis();
    public static volatile long shCalls = 0;
    public static volatile long shFailCnt = 0;
    public static volatile long shLastMs = 0;

    /** 本进程启动以来平均每分钟跑了几次 shell */
    public static long shPerMin() {
        long mins = Math.max(1L, (System.currentTimeMillis() - SH_SINCE) / 60000L);
        return shCalls / mins;
    }

    /** 用常驻 shell 跑一条命令（线程安全；失败自动降级并退避 30 秒） */
    public static synchronized String shellRun(String cmd) {
        long t0 = System.currentTimeMillis();
        // 30 秒退避期内 shellRun0 直接返回空串 —— 那不是一次真实失败，
        // 不排除的话一次真失败之后，退避期内每次调用都会 +1，shFail 直接虚高。
        boolean backoff = System.currentTimeMillis() - lastFailAt < 30000L;
        String r = shellRun0(cmd);
        shCalls++;
        shLastMs = System.currentTimeMillis() - t0;
        if (!backoff && (r == null || r.isEmpty())) shFailCnt++;
        return r;
    }

    /** 调用方（shellRun）已经持有锁，这里不再重复 synchronized */
    private static String shellRun0(String cmd) {
        if (System.currentTimeMillis() - lastFailAt < 30000L) return "";
        try {
            ensureShell();
            shIn.write(("(" + cmd + ") 2>&1; echo " + SENTINEL + "\n").getBytes("UTF-8"));
            shIn.flush();
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int guard = 0;
            boolean done = false;
            long deadline = System.currentTimeMillis() + 4000L;
            while (!done) {
                // 以前是 if (shOut.ready()) readLine()：
                // ready() 只代表"有字节"，半行时 readLine() 会一直阻塞，deadline 形同虚设。
                // 现在自己按块读、自己找哨兵，绝不调用 readLine。
                if (shOut.ready()) {
                    int n = shOut.read(buf, 0, buf.length);
                    if (n <= 0) break;
                    sb.append(buf, 0, n);
                    int idx = sb.indexOf(SENTINEL);
                    if (idx >= 0) {
                        sb.setLength(idx);
                        done = true;
                    }
                    if (++guard > 800) break;
                } else {
                    if (System.currentTimeMillis() > deadline) {
                        throw new java.io.IOException("shell timeout");
                    }
                    try {
                        Thread.sleep(15);
                    } catch (InterruptedException ie) {
                        break;
                    }
                }
            }
            String out = sb.toString();
            int cut = out.indexOf(SENTINEL);
            if (cut >= 0) out = out.substring(0, cut);
            return out.trim();
        } catch (Throwable t) {
            Log.e(TAG, "shellRun failed: " + t);
            try { if (shProc != null) shProc.destroy(); } catch (Throwable ignored) {}
            try { if (shOut != null) shOut.close(); } catch (Throwable ignored) {}
            shProc = null;
            shIn = null;
            shOut = null;
            lastFailAt = System.currentTimeMillis();
            return "";
        }
    }

    private static String read(android.os.ParcelFileDescriptor pfd) {
        StringBuilder sb = new StringBuilder();
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd)));
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
            r.close();
        } catch (Throwable t) {
            sb.append("[read err] ").append(t);
        }
        return sb.toString();
    }
}