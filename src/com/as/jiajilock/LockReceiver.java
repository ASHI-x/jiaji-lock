package com.as.jiajilock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class LockReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Intent svc = new Intent(context, LockService.class);
        // 广播 action 与 Service 的 action 保持一致（com.ds.lock / com.ds.unlock），
        // 修掉旧版“广播解锁却走成锁定”的错配。
        svc.setAction(intent.getAction());
        if (intent.hasExtra("minutes")) {
            svc.putExtra("minutes", intent.getIntExtra("minutes", 10));
        }
        if (intent.hasExtra("message")) {
            svc.putExtra("message", intent.getStringExtra("message"));
        }
        context.startForegroundService(svc);
    }
}