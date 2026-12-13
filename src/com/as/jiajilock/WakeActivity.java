package com.as.jiajilock;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * 只用来「把进程叫起来」的空 Activity，外加一条不经广播的命令直通。
 *
 * 背景一：安卓会拦掉静态广播接收器的后台唤醒（自启动受限的 ROM 更严），
 * 这时插件发广播没人接。兜底是 am start 主界面 —— 进程起来了，
 * 但用户屏幕会被猛地切到 App，体感很差。这个 Activity 用透明主题、
 * 不带任何界面，保持 1.5 秒再自己关掉：
 *   - 进程活了，紧接着发的广播就有人接；
 *   - 这 1.5 秒内它是「可见组件」，顺手把安卓 12+ 后台启动前台服务的限制也绕过去；
 *   - 用户看不到任何跳转。
 *
 * 背景二（2026-11-22 加）：部分 ROM（如 ColorOS）不但拦静态广播，
 * 连 shell 身份发的 am broadcast 也投递不到后台应用，而且 /proc 被收紧，
 * pidof / dumpsys 都看不到进程 —— 于是「App 明明在跑」却被判成「没起来」。
 * 这里补一条直通：am start 时带上 --es act <action>，Activity 直接把命令
 * 交给 PermReceiver 执行并写回执，全程不经过广播。
 *
 * 用法（插件侧）：
 *   am start -n com.as.jiajilock/.WakeActivity \
 *       --es act com.as.jiajilock.r.status --es tag xxx [--ei n 5]
 * 不带 act 时行为与旧版完全一致：只把进程叫起来，静默退出。
 */
public class WakeActivity extends Activity {

    private static final String TAG = "WakeActivity";

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable finisher = new Runnable() {
        @Override
        public void run() {
            try {
                finish();
                overridePendingTransition(0, 0);
            } catch (Throwable ignored) {
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 不可触摸、不可聚焦：这 1.5 秒内它盖在屏幕上，
        // 不加这两个 flag 的话用户这一下点击会落到这个空页面上（看着像"点了没反应"）。
        // 可见性判定与 touchable 无关，绕过后台启动限制的效果不受影响。
        try {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        } catch (Throwable ignored) {
        }
        h.postDelayed(finisher, 1500L);
        dispatch(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // singleTask：重复拉起只会回到这个实例，这里重新计时，不再叠新页面
        h.removeCallbacks(finisher);
        h.postDelayed(finisher, 1500L);
        dispatch(intent);
    }

    @Override
    protected void onDestroy() {
        try {
            h.removeCallbacksAndMessages(null);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    /**
     * 把 Intent 里的 act 还原成广播等价的 Intent，交给 PermReceiver 走同一套逻辑。
     * 只接受本包前缀，防止任意应用借这个入口投递别的 action。
     */
    private void dispatch(Intent in) {
        if (in == null) return;
        String act = in.getStringExtra("act");
        if (act == null) return;
        act = act.trim();
        if (act.isEmpty()) return;
        if (!act.startsWith("com.as.jiajilock.")) {
            Log.w(TAG, "reject act=" + act);
            return;
        }
        final Intent cloned = new Intent(act);
        try {
            cloned.putExtras(in);
            cloned.removeExtra("act");
        } catch (Throwable ignored) {
        }
        final Context ctx = this;
        // 别占主线程：log / route 要读文件，量的命令还要等 App 计时器结算。
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    new PermReceiver().onReceive(ctx, cloned);
                } catch (Throwable t) {
                    Log.w(TAG, "dispatch failed: " + cloned.getAction(), t);
                }
            }
        }, "wake-dispatch").start();
    }
}