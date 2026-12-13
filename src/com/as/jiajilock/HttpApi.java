package com.as.jiajilock;

import android.content.Context;
import android.content.Intent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;

/**
 * 本地 HTTP API：给"网页端 / 第三方脚本"用的另一种接入方式。
 *
 * 浏览器拿不到 Android 广播，所以这些本来只能靠广播做的事，
 * 现在多一个 HTTP 口：
 *
 *   GET  /api/status   →  r.status
 *   GET  /api/totals   →  r.totals
 *   GET  /api/log      →  r.log
 *   POST /api/setlimit →  c.setlimit {"pkg":"...","min":60}
 *   ...
 *
 * 安全：
 *   - 默认只绑 127.0.0.1（本机），开"允许局域网"才绑 0.0.0.0
 *   - 必须带 token：请求头 X-Token，或 ?token=xxx
 *   - 通道仍受「规则 → 权利许可」+ 仅屏障模式 的限制
 *
 * 实现：为了不重复写两套业务逻辑，HTTP 层只是"替客户端发一条广播"，
 * 然后在 PermReceiver.lastTag/lastBody 里等那条广播的结果（同一进程，毫秒级）。
 */
public class HttpApi {

    public static final int PORT_BASE = 8721;
    private static Thread th;
    private static ServerSocket ss;
    private static volatile boolean running = false;
    /** 当前请求的 Origin（用于回显 CORS，带 Cookie 时不能用 *） */
    private static volatile String reqOrigin = null;
    /** 本次响应要下发的 Set-Cookie（登录时用） */
    private static volatile String setCookie = null;
    /** 通道调用串行化（多线程后 PermReceiver 会并发写结果文件） */
    private static final Object EXEC_LOCK = new Object();
    /** SSE 连接表（/api/events） */
    private static final java.util.List<Sse> sses =
            new java.util.concurrent.CopyOnWriteArrayList<Sse>();

    /** 一条事件流连接 */
    static class Sse {
        Socket s;
        OutputStream os;

        synchronized void send(String txt) throws Exception {
            os.write(txt.getBytes("UTF-8"));
            os.flush();
        }
    }

    /**
     * 推一条事件给所有用 /api/events 连着的客户端。
     * type: passcode / notice / pct / achievement
     */
    public static void pub(String type, String text) {
        try {
            if (sses.isEmpty()) return;
            String t = new java.text.SimpleDateFormat("HH:mm:ss",
                    java.util.Locale.CHINA).format(new java.util.Date());
            String data = "{\"type\":" + js(type) + ",\"text\":" + js(text)
                    + ",\"time\":" + js(t) + "}";
            String frame = "data: " + data + "\n\n";
            for (Sse cl : sses) {
                try {
                    cl.send(frame);
                } catch (Throwable e) {
                    sses.remove(cl);
                }
            }
        } catch (Throwable ignored) {
        }
    }
    public static volatile int actualPort = 0;

    private static final String[] READS = {"status", "rights", "totals", "log", "left", "route"};
    private static final String[] CMDS = {"setlimit", "addlimit", "resetlimit",
            "locklimit", "freeze", "task", "lock", "unlock"};

    // ---------------- 生命周期 ----------------

    public static synchronized void start(final Context ctx) {
        if (running) return;
        final Context c = ctx.getApplicationContext();
        running = true;
        th = new Thread(new Runnable() {
            @Override
            public void run() {
                loop(c);
            }
        }, "jiaji-http");
        th.setDaemon(true);
        th.start();
        AppRepo.addLog(c, "本地 API 启动（端口 " + PORT_BASE + "）");
    }

    public static synchronized void stop() {
        running = false;
        for (Sse cl : sses) {
            try {
                cl.s.close();
            } catch (Throwable ignored) {
            }
        }
        sses.clear();
        try {
            if (ss != null) ss.close();
        } catch (Throwable ignored) {
        }
        ss = null;
        actualPort = 0;
    }

    public static boolean isRunning() {
        return running;
    }

    private static void loop(final Context c) {
        boolean lan = AppRepo.flag(c, "api_lan", false);
        String host = lan ? "0.0.0.0" : "127.0.0.1";
        for (int p = PORT_BASE; p <= PORT_BASE + 10 && running; p++) {
            try {
                ServerSocket tmp = new ServerSocket();
                tmp.setReuseAddress(true);
                tmp.bind(new InetSocketAddress(host, p));
                ss = tmp;
                actualPort = p;
                break;
            } catch (Throwable ignored) {
            }
        }
        if (ss == null) {
            running = false;
            AppRepo.addLog(c, "本地 API 启动失败：端口都被占用");
            return;
        }
        AppRepo.addLog(c, "本地 API 监听 " + host + ":" + actualPort
                + (lan ? "（局域网）" : "（仅本机）"));
        while (running) {
            try {
                final Socket s = ss.accept();
                // 每条连接一个线程：否则一条 keep-alive 的 SSE 会卡死后续所有请求
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            handle(c, s);
                        } catch (Throwable ignored) {
                        } finally {
                            try {
                                s.close();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }, "jiaji-http-req").start();
            } catch (Throwable t) {
                if (!running) break;
            }
        }
    }

    // ---------------- 单次请求 ----------------

    private static void handle(Context c, Socket s) {
        try {
            s.setSoTimeout(8000);
            java.io.InputStream in = s.getInputStream();
            // 先按字节读到 \r\n\r\n，再按 Content-Length 精确读 body。
            // 原来用 Reader 按"字符数"读，中文一个字符 3 字节 → 永远读不够 → 卡到 8 秒超时。
            java.io.ByteArrayOutputStream hb = new java.io.ByteArrayOutputStream();
            byte[] tail = new byte[4];
            int b1;
            while ((b1 = in.read()) != -1) {
                hb.write(b1);
                tail[0] = tail[1];
                tail[1] = tail[2];
                tail[2] = tail[3];
                tail[3] = (byte) b1;
                if (tail[0] == 13 && tail[1] == 10 && tail[2] == 13 && tail[3] == 10) break;
            }
            String headStr = new String(hb.toByteArray(), "UTF-8");
            String[] hl = headStr.split("\r\n");
            String reqLine = (hl.length > 0) ? hl[0] : "";
            String[] parts = reqLine.split(" ");
            if (parts.length < 2) {
                write(s, 400, "", "bad request");
                return;
            }
            String method = parts[0].toUpperCase();
            String path = parts[1];
            int q = path.indexOf('?');
            String query = q >= 0 ? path.substring(q + 1) : "";
            if (q >= 0) path = path.substring(0, q);

            Map<String, String> hdr = new HashMap<String, String>();
            int contentLen = 0;
            for (int li = 1; li < hl.length; li++) {
                String l = hl[li];
                int i = l.indexOf(':');
                if (i > 0) {
                    String k = l.substring(0, i).trim().toLowerCase();
                    String v = l.substring(i + 1).trim();
                    hdr.put(k, v);
                    if ("content-length".equals(k)) {
                        try {
                            contentLen = Integer.parseInt(v);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            reqOrigin = hdr.get("origin");
            setCookie = null;
            String bodyText = "";
            if (contentLen > 0) {
                int cap = Math.min(contentLen, 65536);
                byte[] raw = new byte[cap];
                int total = 0;
                while (total < cap) {
                    int n = in.read(raw, total, cap - total);
                    if (n <= 0) break;
                    total += n;
                }
                bodyText = new String(raw, 0, total, "UTF-8");
            }
            StringBuilder body = new StringBuilder(bodyText);
            // 预检
            if ("OPTIONS".equals(method)) {
                write(s, 204, "", "");
                return;
            }

            // 内置网页面板：只是静态页（不含数据），不鉴权；页内请求才要 Token
            if ("/".equals(path) || "/ui".equals(path) || "/index.html".equals(path)) {
                serveUi(c, s);
                return;
            }
            // token：默认免校验；开了「要求 Token」或「允许局域网访问」才强制
            boolean needTok = c.getSharedPreferences(AppRepo.PREFS, 0)
                    .getBoolean("api_need_token", false)
                    || c.getSharedPreferences(AppRepo.PREFS, 0)
                    .getBoolean("api_lan", false);
            if (needTok) {
                String need = AppRepo.apiToken(c);
                if (need == null) need = "";
                need = need.trim();
                if (need.isEmpty()) {
                    write(s, 403, "", "token 未设置：先在 App 里重置一次 Token");
                    return;
                }
                String got = hdr.get("x-token");
                if (got == null) got = qget(query, "token");
                if (got == null) {
                    String ck = cookieVal(hdr, "jiaji_token");
                    if (ck != null) {
                        // Cookie 只认本机来源：挡住浏览器里其它网页拿你的 Cookie 偷调
                        String sfs = hdr.get("sec-fetch-site");
                        if (!trustedOrigin(reqOrigin)
                                || "cross-site".equalsIgnoreCase(sfs)) {
                            write(s, 403, "",
                                    "cookie 仅限 127.0.0.1 / localhost 来源；"
                                            + "其它站点请改用 X-Token 头");
                            return;
                        }
                        got = ck;
                    }
                }
                if (got == null || !got.trim().equals(need)) {
                    write(s, 401, "", "bad token");
                    return;
                }
            }

            String rest = path.startsWith("/api/") ? path.substring(5) : "";
            if (rest.isEmpty()) {
                write(s, 200, json("ok", "true", "port", String.valueOf(actualPort),
                        "endpoints", "status,rights,totals,log,left,route,setlimit,"
                                + "addlimit,resetlimit,locklimit,task,lock,unlock"), null);
                return;
            }
            // 登录：校验一次 Token，下发 Cookie，之后同源请求自动带上
            if ("login".equals(rest)) {
                String t = qget(query, "token");
                if (t == null || t.trim().isEmpty()) t = hdr.get("x-token");
                boolean fromCookie = false;
                if (t == null || t.trim().isEmpty()) {
                    t = cookieVal(hdr, "jiaji_token");
                    fromCookie = (t != null);
                }
                // 用 Cookie 续期时同样只认本机来源
                if (fromCookie && (!trustedOrigin(reqOrigin)
                        || "cross-site".equalsIgnoreCase(hdr.get("sec-fetch-site")))) {
                    write(s, 403, "",
                            "cookie 仅限 127.0.0.1 / localhost 来源；请改用 ?token= 或 X-Token");
                    return;
                }
                boolean loginNeed = c.getSharedPreferences(AppRepo.PREFS, 0)
                        .getBoolean("api_need_token", false)
                        || c.getSharedPreferences(AppRepo.PREFS, 0)
                        .getBoolean("api_lan", false);
                String real = AppRepo.apiToken(c);
                // 只要给了 token 就必须对得上（免 Token 档也一样）——否则「拿错 token
                // 也能换到真 token」= 绕过鉴权
                if (t != null && !t.trim().isEmpty() && real != null
                        && !t.trim().equals(real.trim())) {
                    write(s, 401, "", "bad token");
                    return;
                }
                if (loginNeed) {
                    if (t == null || real == null || !t.trim().equals(real.trim())) {
                        write(s, 401, "", "bad token");
                        return;
                    }
                }
                String use = (real == null || real.trim().isEmpty())
                        ? "none" : real.trim();
                setCookie = "jiaji_token=" + use
                        + "; Path=/; Max-Age=2592000; SameSite=Lax";
                // 浏览器打开时：设完 Cookie 直接跳面板（curl/脚本仍拿 JSON）
                String acc = hdr.get("accept");
                if (acc != null && acc.toLowerCase().contains("text/html")) {
                    redirect(s, "/?token=" + java.net.URLEncoder.encode(use, "UTF-8"));
                    return;
                }
                write(s, 200, json("ok", "true", "text", "已登录"), null);
                return;
            }
            // 自测用：往事件流里推一条（只在可信来源下允许）
            if ("_pub".equals(rest)) {
                if (!"POST".equals(method)) {
                    write(s, 405, "", "POST only");
                    return;
                }
                if (!trustedOrigin(reqOrigin)) {
                    write(s, 403, "", "local only");
                    return;
                }
                String ty = qget(query, "type");
                String tx = qget(query, "text");
                pub((ty == null || ty.isEmpty()) ? "test" : ty,
                        (tx == null || tx.isEmpty()) ? "test" : tx);
                write(s, 200, json("ok", "true", "text",
                        "published, clients=" + sses.size()), null);
                return;
            }
            // 事件流：一次连接，之后设备有动静就推（口令回传 / 超额 / 百分比 / 成就）
            if ("events".equals(rest)) {
                serveEvents(s);
                return;
            }
            if ("ping".equals(rest)) {
                // 版本号以前是写死的（2.7.0+1），升级后还在报旧版本，排查时会被带偏
                String vn = "";
                try {
                    vn = c.getPackageManager()
                            .getPackageInfo(c.getPackageName(), 0).versionName;
                } catch (Throwable ignored) {
                }
                write(s, 200, "{\"ok\":true,\"version\":" + js(vn)
                        + ",\"port\":" + actualPort + "}", null);
                return;
            }

            // 读通道
            for (String r : READS) {
                if (r.equals(rest)) {
                    String bodyOut = call(c, "com.as.jiajilock.r." + r, null, "");
                    if (bodyOut == null) {
                        write(s, 504, "", "请求超时（App 没响应）");
                    } else {
                        write(s, 200, "{\"ok\":" + (bodyOut.startsWith("DENIED") ? "false" : "true")
                                + ",\"text\":" + js(bodyOut) + "}", null);
                    }
                    return;
                }
            }

            // 控制通道
            for (String cmd : CMDS) {
                if (cmd.equals(rest)) {
                    if (!"POST".equals(method)) {
                        write(s, 405, "", "控制通道请用 POST");
                        return;
                    }
                    Map<String, String> ex = new HashMap<String, String>();
                    // 先吃 query 里的参数（?pkg=..&min=..），后面 body 里的会覆盖
                    if (query != null && !query.isEmpty()) {
                        for (String one : query.split("&")) {
                            int eq = one.indexOf('=');
                            if (eq > 0) {
                                try {
                                    String k = one.substring(0, eq);
                                    String v = java.net.URLDecoder.decode(
                                            one.substring(eq + 1), "UTF-8");
                                    ex.put(k, v);
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    }
                    // 公共参数
                    putIf(ex, "pkg", jgets(body.toString(), "pkg"));
                    putIf(ex, "kind", jgets(body.toString(), "kind"));
                    String pv = jgets(body.toString(), "pass");
                    if (pv == null || pv.isEmpty()) pv = jgets(body.toString(), "passcode");
                    putIf(ex, "pass", pv);
                    String mv = jgets(body.toString(), "msg");
                    if (mv == null || mv.isEmpty()) mv = jgets(body.toString(), "message");
                    putIf(ex, "msg", mv);
                    putIf(ex, "min", jgets(body.toString(), "min"));
                    putIf(ex, "delta", jgets(body.toString(), "delta"));
                    putIf(ex, "floor", jgets(body.toString(), "floor"));
                    putIf(ex, "on", jgets(body.toString(), "on"));
                    // locklimit 的两个数值参数：以前 body 里写了也不生效（只会读 query）
                    putIf(ex, "hours", jgets(body.toString(), "hours"));
                    putIf(ex, "until", jgets(body.toString(), "until"));
                    String out = call(c, "com.as.jiajilock.c." + cmd, ex, "");
                    if (out == null) {
                        write(s, 504, "", "请求超时（App 没响应）");
                    } else {
                        write(s, 200, "{\"ok\":" + !(out.startsWith("DENIED")
                                || out.startsWith("ERR")) + ",\"text\":" + js(out) + "}", null);
                    }
                    return;
                }
            }

            write(s, 404, "", "unknown endpoint: " + rest);
        } catch (Throwable t) {
            try {
                write(s, 500, "", "error: " + t);
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------- 转发成广播并等结果 ----------------

    private static String call(Context c, String action, Map<String, String> extras, String unused) {
        try {
            Intent i = new Intent(action);
            i.setPackage(c.getPackageName());
            if (extras != null) {
                for (Map.Entry<String, String> e : extras.entrySet()) {
                    String k = e.getKey();
                    String v = e.getValue();
                    if (v == null) continue;
                    if ("min".equals(k) || "delta".equals(k) || "floor".equals(k)
                            || "hours".equals(k)) {
                        try {
                            i.putExtra(k, Integer.parseInt(v.trim()));
                        } catch (Throwable ignored) {
                        }
                    } else if ("until".equals(k)) {
                        // 以前这里落到 else 分支，按 String 塞进 extra，
                        // 而 PermReceiver 用 getLongExtra 读 —— 读不到，永远走默认值，
                        // 于是 /api/locklimit 传 hours/until 全部无效。
                        try {
                            i.putExtra(k, Long.parseLong(v.trim()));
                        } catch (Throwable ignored) {
                        }
                    } else if ("on".equals(k)) {
                        i.putExtra(k, "true".equals(v.trim()));
                    } else {
                        i.putExtra(k, v);
                    }
                }
            }
            // 直调（不经过广播）：后台时广播投递不稳定，直调毫秒级返回
            String[] r;
            synchronized (EXEC_LOCK) {
                r = PermReceiver.exec(c, i);
            }
            return (r != null && r.length > 2) ? r[2] : "ERR：no result";
        } catch (Throwable t) {
            AppRepo.addLog(c, "HTTP 调用失败：" + t);
            return "ERR：" + t;
        }
    }

    // ---------------- 小工具 ----------------

    private static void write(Socket s, int code, String jsonBody, String plain) throws Exception {
        write(s, code, jsonBody, plain, null);
    }

    private static void write(Socket s, int code, String jsonBody, String plain,
                              String extraHeader) throws Exception {
        String body = (plain != null && !plain.isEmpty()) ? plain : jsonBody;
        byte[] b = body.getBytes("UTF-8");
        String reason = code == 200 ? "OK" : (code == 204 ? "No Content" : (code == 401 ? "Unauthorized"
                : (code == 403 ? "Forbidden" : (code == 404 ? "Not Found"
                : (code == 405 ? "Method Not Allowed" : (code == 504 ? "Gateway Timeout"
                : (code == 400 ? "Bad Request" : "Error")))))));
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        h.append("Content-Type: ").append(code == 204 ? "text/plain" : "application/json; charset=utf-8")
                .append("\r\n");
        // 带 Cookie 的跨源请求不允许用 *，必须回显 Origin + Allow-Credentials
        String o = reqOrigin;
        // 只对本机来源回显 + 允许凭据；其它站点回 *，浏览器不会带/用 Cookie
        boolean echo = (o != null && !o.isEmpty() && trustedOrigin(o));
        h.append("Access-Control-Allow-Origin: ").append(echo ? o : "*").append("\r\n");
        if (echo) {
            h.append("Access-Control-Allow-Credentials: true\r\n");
            h.append("Vary: Origin\r\n");
        }
        h.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n");
        h.append("Access-Control-Allow-Headers: X-Token, Content-Type, Cookie\r\n");
        String sc = setCookie;
        if (sc != null && !sc.isEmpty()) h.append("Set-Cookie: ").append(sc).append("\r\n");
        if (extraHeader != null && !extraHeader.isEmpty())
            h.append(extraHeader).append("\r\n");
        h.append("Cache-Control: no-store\r\n");
        h.append("Connection: close\r\n");
        h.append("Content-Length: ").append(b.length).append("\r\n\r\n");
        OutputStream os = s.getOutputStream();
        os.write(h.toString().getBytes("UTF-8"));
        if (code != 204) os.write(b);
        os.flush();
    }

    private static String json(String... kv) {
        StringBuilder s = new StringBuilder("{");
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (s.length() > 1) s.append(',');
            s.append('"').append(kv[i]).append("\":").append(js(kv[i + 1]));
        }
        return s.append('}').toString();
    }

    /** 字符串 → JSON 字符串字面量 */
    private static String js(String v) {
        if (v == null) return "null";
        StringBuilder s = new StringBuilder("\"");
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"':
                    s.append("\\\"");
                    break;
                case '\\':
                    s.append("\\\\");
                    break;
                case '\n':
                    s.append("\\n");
                    break;
                case '\r':
                    s.append("\\r");
                    break;
                case '\t':
                    s.append("\\t");
                    break;
                default:
                    if (c < 0x20) s.append(String.format("\\u%04x", (int) c));
                    else s.append(c);
            }
        }
        return s.append('"').toString();
    }

    /** 统一的 CORS 头（可信来源才回显 + 允许凭据） */
    private static String corsHead() {
        String o = reqOrigin;
        boolean echo = (o != null && !o.isEmpty() && trustedOrigin(o));
        StringBuilder h = new StringBuilder();
        h.append("Access-Control-Allow-Origin: ").append(echo ? o : "*").append("\r\n");
        if (echo) {
            h.append("Access-Control-Allow-Credentials: true\r\n");
            h.append("Vary: Origin\r\n");
        }
        h.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n");
        h.append("Access-Control-Allow-Headers: X-Token, Content-Type, Cookie\r\n");
        return h.toString();
    }

    /** 302 跳转（顺带把待下发的 Set-Cookie 带上） */
    private static void redirect(Socket s, String loc) throws Exception {
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 302 Found\r\n");
        h.append("Location: ").append(loc).append("\r\n");
        h.append(corsHead());
        String sc = setCookie;
        if (sc != null && !sc.isEmpty()) h.append("Set-Cookie: ").append(sc).append("\r\n");
        h.append("Cache-Control: no-store\r\n");
        h.append("Connection: close\r\n");
        h.append("Content-Length: 0\r\n\r\n");
        OutputStream os = s.getOutputStream();
        os.write(h.toString().getBytes("UTF-8"));
        os.flush();
    }

    /** 内置网页面板（res/raw/webui.html） */
    private static void serveUi(Context c, Socket s) throws Exception {
        byte[] b;
        try {
            java.io.InputStream is = c.getResources().openRawResource(R.raw.webui);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            b = bo.toByteArray();
        } catch (Throwable t) {
            write(s, 500, "", "ui missing");
            return;
        }
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 200 OK\r\n");
        h.append("Content-Type: text/html; charset=utf-8\r\n");
        h.append(corsHead());
        h.append("Cache-Control: no-store\r\n");
        h.append("Connection: close\r\n");
        h.append("Content-Length: ").append(b.length).append("\r\n\r\n");
        OutputStream os = s.getOutputStream();
        os.write(h.toString().getBytes("UTF-8"));
        os.write(b);
        os.flush();
    }

    /** SSE：text/event-stream，一次连上就一直推，20 秒一次心跳 */
    private static void serveEvents(Socket s) throws Exception {
        if (sses.size() >= 8) {
            write(s, 503, "", "too many event streams (max 8)");
            return;
        }
        OutputStream os = s.getOutputStream();
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 200 OK\r\n");
        h.append("Content-Type: text/event-stream; charset=utf-8\r\n");
        h.append("Cache-Control: no-store\r\n");
        h.append("Connection: keep-alive\r\n");
        h.append(corsHead());
        h.append("\r\n");
        os.write(h.toString().getBytes("UTF-8"));
        os.write(": connected\n\n".getBytes("UTF-8"));
        os.flush();
        Sse cl = new Sse();
        cl.s = s;
        cl.os = os;
        sses.add(cl);
        // 靠 read 检测对端断开：FIN 一到立刻释放，不用等下一次心跳
        java.io.InputStream is = null;
        try {
            is = s.getInputStream();
            s.setSoTimeout(20000);
        } catch (Throwable ignored) {
        }
        try {
            while (running) {
                boolean alive = true;
                if (is != null) {
                    try {
                        int r = is.read();
                        if (r < 0) alive = false;      // 对端关闭
                    } catch (java.net.SocketTimeoutException te) {
                        // 20 秒没数据 → 该发心跳了
                    } catch (Throwable t) {
                        alive = false;
                    }
                } else {
                    Thread.sleep(20000);
                }
                if (!alive) break;
                cl.send(": ping\n\n");
            }
        } catch (Throwable ignored) {
        } finally {
            sses.remove(cl);
        }
    }

    /** 是否本机来源（决定要不要允许 Cookie 与凭据） */
    private static boolean trustedOrigin(String o) {
        if (o == null || o.isEmpty()) return true;
        String s = o.toLowerCase();
        return s.startsWith("http://127.0.0.1") || s.startsWith("https://127.0.0.1")
                || s.startsWith("http://localhost") || s.startsWith("https://localhost")
                || s.startsWith("http://[::1]") || s.startsWith("https://[::1]");
    }

    /** 从 Cookie 里取某个键的值 */
    private static String cookieVal(Map<String, String> hdr, String key) {
        try {
            String ck = hdr.get("cookie");
            if (ck == null) return null;
            for (String one : ck.split(";")) {
                String kv = one.trim();
                int i = kv.indexOf('=');
                if (i > 0 && kv.substring(0, i).trim().equals(key)) {
                    return kv.substring(i + 1).trim();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String qget(String query, String key) {
        if (query == null || query.isEmpty()) return null;
        for (String kv : query.split("&")) {
            int i = kv.indexOf('=');
            if (i < 0) continue;
            if (kv.substring(0, i).equals(key)) return kv.substring(i + 1);
        }
        return null;
    }

    private static void putIf(Map<String, String> m, String k, String v) {
        if (v != null && !v.isEmpty()) m.put(k, v);
    }

    /** 极简 JSON 取字符串/数字/布尔值（够用就行） */
    private static String jgets(String json, String key) {
        if (json == null) return null;
        int i = json.indexOf("\"" + key + "\"");
        if (i < 0) return null;
        int c = json.indexOf(':', i + key.length() + 2);
        if (c < 0) return null;
        int p = c + 1;
        while (p < json.length() && Character.isWhitespace(json.charAt(p))) p++;
        if (p >= json.length()) return null;
        char ch = json.charAt(p);
        if (ch == '"') {
            StringBuilder sb = new StringBuilder();
            for (int k = p + 1; k < json.length(); k++) {
                char x = json.charAt(k);
                if (x == '\\' && k + 1 < json.length()) {
                    char n = json.charAt(k + 1);
                    if (n == 'n') sb.append('\n');
                    else if (n == 't') sb.append('\t');
                    else sb.append(n);
                    k++;
                } else if (x == '"') {
                    return sb.toString();
                } else {
                    sb.append(x);
                }
            }
            return sb.toString();
        }
        int e = p;
        while (e < json.length()) {
            char x = json.charAt(e);
            if (x == ',' || x == '}' || Character.isWhitespace(x)) break;
            e++;
        }
        return json.substring(p, e);
    }
}
