package com.as.jiajilock;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * 更新：检查 / 下载 / 校验签名 / 拉起安装。
 * 供广播通道 c.update 使用（插件与外部脚本都走这里）。
 *
 * 校验策略（因为 GitHub release 不一定有 digest 字段）：
 *   1) 下载包的包名必须等于本包
 *   2) 下载包的签名 SHA-256 必须与本机一致（防替换 / 防第三方重签）
 *   3) versionCode 必须大于当前
 * 三者全过才允许拉起安装。
 */
public class UpdateSvc {

    private static final String API = "https://api.github.com/repos/ASHI-x/jiaji-lock";
    /** 节流：GitHub 未认证 API 只有 60 次/小时 */
    private static final long CHECK_GAP = 60L * 1000L;
    private static final long INSTALL_GAP = 10L * 60L * 1000L;
    /** 下载上限：正常包 ~2.2MB，30MB 已经远超 */
    private static final long MAX_BYTES = 30L * 1024 * 1024;
    private static final String PKG = "com.as.jiajilock";

    /** 返回给通道的文本 */
    public static String check(Context c) {
        // 节流：GitHub 未认证 API 只要 60 次/小时，被反复触发就 403，之后真更新也查不了
        if (tooSoon(c, "upd_check_at", CHECK_GAP)) {
            String last = AppRepo.getUpdLast(c);
            return "ERR：BUSY，60 秒内已查过（不重复请求 GitHub）\n"
                    + (last.isEmpty() ? "last=(无)" : "last=" + last);
        }
        try {
            String list = get(API + "/releases?per_page=20");
            String[] rel = pickRelease(list);
            String tag = rel == null ? null : rel[0];
            String apk = rel == null ? null : rel[1];
            if (tag == null) {
                String latest = get(API + "/releases/latest");
                tag = jstr(latest, "tag_name");
                list = latest;
                if (tag != null) apk = findApk(list);
            }
            if (tag == null) return "ERR：拿不到 release 列表（网络不通？）";
            boolean newer = isNewer(tag, verName(c));
            StringBuilder sb = new StringBuilder("OK");
            sb.append("\ncurrent=").append(verName(c));
            sb.append("\nlatest=").append(tag);
            sb.append("\nnewer=").append(newer ? "1" : "0");
            if (apk != null) sb.append("\napk=").append(apk);
            return sb.toString();
        } catch (Throwable t) {
            return "ERR：" + t;
        }
    }

    /** 同一时刻只允许一个更新任务（连发 10 条不再同时下同一份 APK） */
    private static final java.util.concurrent.atomic.AtomicBoolean RUNNING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 下载 + 校验 + 拉起安装（阻塞，放在后台线程调用） */
    public static String install(Context c) {
        return install(c, true);
    }

    /**
     * doInstall=false：只下载 + 校验（签名 / 包名 / 大小），不拉起安装器，
     * 临时文件用完就删。用来验证下载链路和 v2/v3 签名能不能读到。
     */
    public static String install(Context c, boolean doInstall) {
        if (!RUNNING.compareAndSet(false, true)) return "ERR：BUSY，已有更新任务在跑，请稍后再试";
        // 安装是真下载 ~2MB 并写一次 Download，10 分钟内不重复
        if (tooSoon(c, "upd_install_at", INSTALL_GAP)) {
            RUNNING.set(false);
            return "ERR：BUSY，10 分钟内刚装过（不重复下载）\nlast=" + AppRepo.getUpdLast(c);
        }
        File dir = new File(c.getExternalFilesDir(null), "upd");
        java.io.File f = new File(dir, "update_" + System.currentTimeMillis() + ".apk");
        try {
            // r.update 要能区分“正在下载”和“上次结果”
            AppRepo.setUpdLast(c, "RUNNING\naction=" + (doInstall ? "install" : "download")
                    + "\nstart=" + System.currentTimeMillis());
            if (!dir.exists()) dir.mkdirs();
            String list = get(API + "/releases?per_page=20");
            String[] rel = pickRelease(list);
            String tag = rel == null ? null : rel[0];
            String apk = rel == null ? null : rel[1];
            if (tag == null || apk == null) return "ERR：没有可下载的 APK 附件";
            if (doInstall && !isNewer(tag, verName(c))) {
                return "OK\nnoop=1（已是最新 " + tag + "）";
            }

            // 下载
            HttpURLConnection conn = (HttpURLConnection) new URL(apk).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setRequestProperty("User-Agent", "jiaji-lock");
            InputStream in = conn.getInputStream();
            FileOutputStream fo = new FileOutputStream(f);
            byte[] buf = new byte[8192];
            int n;
            long got = 0;
            while ((n = in.read(buf)) > 0) {
                got += n;
                if (got > MAX_BYTES) {          // 防附件异常把 data 分区写满
                    in.close();
                    fo.close();
                    return "ERR：安装包过大（>" + (MAX_BYTES / 1024 / 1024) + "MB），已中止";
                }
                fo.write(buf, 0, n);
            }
            in.close();
            fo.close();
            if (!f.exists() || f.length() < 100 * 1024) return "ERR：下载不完整";

            // 校验
            PackageManager pm = c.getPackageManager();
            PackageInfo arc = pm.getPackageArchiveInfo(f.getAbsolutePath(),
                    PackageManager.GET_SIGNING_CERTIFICATES);
            if (arc == null) return "ERR：安装包解析失败";
            if (!PKG.equals(arc.packageName)) return "ERR：包名不一致（" + arc.packageName + "）";
            if (doInstall && arc.versionCode <= curCode(c)) {
                return "ERR：版本不更高（" + arc.versionCode + " <= " + curCode(c) + "）";
            }
            String mine = signOf(pm, PKG);
            String theirs = signOfArchive(arc);
            if (mine == null) return "ERR：读不到本机签名";
            if (theirs == null) return "ERR：安装包没有签名";
            if (!mine.equals(theirs)) {
                return "ERR：签名不一致，拒绝安装\nmine=" + mine + "\ntheirs=" + theirs;
            }

            if (!doInstall) {
                return "OK\nmode=download-only\nlatest=" + tag
                        + "\nsigned=" + theirs.substring(0, 12)
                        + "\nbytes=" + f.length()
                        + "\nnote=未安装，临时文件已删除";
            }

            // 复制到 Download 并用 content:// 拉起安装
            Uri uri = pushToDownloads(c, f);
            if (uri == null) return "ERR：无法写入 Download";
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            // 后台线程 startActivity 会被 Android 10+ 的 BAL 拦；被拦也要让用户装得成
            boolean launched = true;
            try {
                c.startActivity(i);
            } catch (Throwable t) {
                launched = false;
            }
            if (launched) {
                return "OK\nprompted=1\nlatest=" + tag
                        + "\nsigned=" + theirs.substring(0, 12);
            }
            notifyInstall(c, i);
            return "OK\ninstalled=pending\nprompted=0\nlatest=" + tag
                    + "\nsigned=" + theirs.substring(0, 12)
                    + "\nnote=后台拉起安装器被系统拦下，已发通知，点一下即可安装";
        } catch (Throwable t) {
            return "ERR：" + t;
        } finally {
            try {
                if (f.exists()) f.delete();
            } catch (Throwable ignored) {
            }
            RUNNING.set(false);
        }
    }

    /** 时间戳节流：返回 true = 距上次太近，本次不执行 */
    private static boolean tooSoon(Context c, String key, long gap) {
        try {
            android.content.SharedPreferences sp =
                    c.getSharedPreferences("jiajilock_apps", 0);
            long last = sp.getLong(key, 0L);
            long now = System.currentTimeMillis();
            if (last > 0 && now - last < gap) return true;
            sp.edit().putLong(key, now).apply();
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 统一解析 release：tag 和 apk 必须来自**同一个 release 段**。
     * 原来 tag 取全列表最大、apk 取列表里第一个，
     * 最新 release 只挂源码不挂 apk 时就会“tag=新版本 + apk=旧包”。
     */
    private static String[] pickRelease(String json) {
        if (json == null) return null;
        java.util.List<int[]> segs = new java.util.ArrayList<int[]>();
        int i = 0;
        while ((i = json.indexOf("\"tag_name\":", i)) >= 0) {
            int q = json.indexOf('"', i + 11);
            if (q < 0) break;
            int e = json.indexOf('"', q + 1);
            if (e < 0) break;
            segs.add(new int[]{q + 1, e});
            i = e;
        }
        if (segs.isEmpty()) return null;
        String bestTag = null;
        int bestFrom = -1, bestTo = -1;
        for (int k = 0; k < segs.size(); k++) {
            int[] g = segs.get(k);
            String t = json.substring(g[0], g[1]);
            int from = g[1];
            int to = (k + 1 < segs.size()) ? segs.get(k + 1)[0] : json.length();
            if (bestTag == null || isNewer(t, bestTag)) {
                bestTag = t;
                bestFrom = from;
                bestTo = to;
            }
        }
        String apk = findApk(json.substring(bestFrom, bestTo));
        return new String[]{bestTag, apk};
    }

    /** BAL 被拦时的兜底：发一条可点通知，点了就走同一个安装 Intent */
    private static void notifyInstall(Context c, Intent i) {
        try {
            int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
            }
            android.app.PendingIntent pi =
                    android.app.PendingIntent.getActivity(c, 7101, i, flags);
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            android.app.Notification.Builder b;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        "jiajiupd", "更新", android.app.NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
                b = new android.app.Notification.Builder(c, "jiajiupd");
            } else {
                b = new android.app.Notification.Builder(c);
            }
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("更新已下载完成")
                    .setContentText("点一下安装")
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(7101, b.build());
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 内部 ----------------

    /**
     * 离线验证：读一个本地 APK 的包名/版本/签名，并与本机签名比对。
     * 用来确认「未安装 APK 的 v2/v3 签名能不能读到」（联网下载不可用时也能验）。
     */
    public static String verifyLocal(Context c, String path) {
        try {
            String p = (path == null) ? "" : path.trim();
            if (!p.startsWith("/storage/") && !p.startsWith("/sdcard/")) {
                return "ERR：只接受外部存储路径";
            }
            java.io.File f = new java.io.File(p);
            if (!f.exists()) return "ERR：文件不存在 " + p;
            if (f.length() > 200L * 1024L * 1024L) {
                return "ERR：包太大（>200MB），不做离线校验";
            }
            PackageManager pm = c.getPackageManager();
            PackageInfo arc = pm.getPackageArchiveInfo(f.getAbsolutePath(),
                    PackageManager.GET_SIGNING_CERTIFICATES);
            if (arc == null) return "ERR：解析失败（不是 APK？）";
            String mine = signOf(pm, PKG);
            String theirs = signOfArchive(arc);
            boolean same = mine != null && mine.equals(theirs);
            return "OK"
                    + "\npath=" + p
                    + "\npkg=" + arc.packageName
                    + "\nversionCode=" + arc.versionCode
                    + "\nversionName=" + arc.versionName
                    + "\nsigned=" + (theirs == null ? "（读不到）"
                    : theirs.substring(0, Math.min(16, theirs.length())))
                    + "\nmine=" + (mine == null ? "（读不到）"
                    : mine.substring(0, Math.min(16, mine.length())))
                    + "\nsameSign=" + same
                    + "\nbytes=" + f.length();
        } catch (Throwable t) {
            return "ERR：" + t;
        }
    }

    /** 自检用：当前有没有更新任务在跑 */
    public static boolean busy() {
        return RUNNING.get();
    }

    /** 自检用：本机签名 SHA-256 前 16 位（和自动更新里的比对逻辑同一份代码） */
    public static String selfSign(Context c) {
        try {
            String s = signOf(c.getPackageManager(), PKG);
            if (s == null) return "（读不到）";
            return s.length() > 16 ? s.substring(0, 16) : s;
        } catch (Throwable t) {
            return "ERR：" + t;
        }
    }

    /** 本机已安装包的签名 SHA-256；v2/v3 签名用签名信息的 apkContentsSigners */
    private static String signOf(PackageManager pm, String pkg) {
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
            android.content.pm.SigningInfo si = pi.signingInfo;
            if (si == null) return null;
            Signature[] ss = si.hasMultipleSigners()
                    ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
            if (ss == null || ss.length == 0) return null;
            return sha256(ss[0].toByteArray());
        } catch (Throwable t) {
            return null;
        }
    }

    /** 未安装 APK 的签名 SHA-256（release 包一般是 v2/v3，GET_SIGNATURES 拿不到） */
    private static String signOfArchive(PackageInfo arc) {
        try {
            android.content.pm.SigningInfo si = arc.signingInfo;
            if (si != null) {
                Signature[] ss = si.hasMultipleSigners()
                        ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
                if (ss != null && ss.length > 0) return sha256(ss[0].toByteArray());
            }
        } catch (Throwable ignored) {
        }
        try {
            Signature[] ss = arc.signatures;
            if (ss != null && ss.length > 0) return sha256(ss[0].toByteArray());
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Uri pushToDownloads(Context c, File f) {
        try {
            // 先删掉上一份同名文件（连更 3 次不再堆 3 个 apk）
            try {
                android.database.Cursor cur = c.getContentResolver().query(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.MediaColumns._ID},
                        MediaStore.MediaColumns.DISPLAY_NAME + "=? AND "
                                + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                        new String[]{"jiaji-lock-update.apk",
                                Environment.DIRECTORY_DOWNLOADS + "/"},
                        null);
                if (cur != null) {
                    while (cur.moveToNext()) {
                        long id = cur.getLong(0);
                        Uri old = android.content.ContentUris.withAppendedId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI, id);
                        try { c.getContentResolver().delete(old, null, null); } catch (Throwable ignored) {}
                    }
                    cur.close();
                }
            } catch (Throwable ignored) {
            }
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, "jiaji-lock-update.apk");
            v.put(MediaStore.MediaColumns.MIME_TYPE,
                    "application/vnd.android.package-archive");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = c.getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return null;
            java.io.OutputStream os = c.getContentResolver().openOutputStream(uri);
            InputStream is = new java.io.FileInputStream(f);
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
            is.close();
            os.close();
            android.content.ContentValues done = new android.content.ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            c.getContentResolver().update(uri, done, null, null);
            return uri;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "jiaji-lock");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return new String(bo.toByteArray(), "UTF-8");
    }

    private static String jstr(String json, String key) {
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

    private static String findApk(String body) {
        if (body == null) return null;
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
        return null;
    }

    private static int[] ver(String s) {
        try {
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
        int[] r = ver(remote), l = ver(local);
        for (int i = 0; i < 4; i++) {
            if (r[i] != l[i]) return r[i] > l[i];
        }
        return false;
    }

    private static String verName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(PKG, 0).versionName;
        } catch (Throwable t) {
            return "0";
        }
    }

    private static int curCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(PKG, 0).versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String sha256(byte[] b) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}