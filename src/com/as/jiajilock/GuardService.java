package com.as.jiajilock;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.util.Log;

/** :guard 进程里的哨兵：和主进程互相绑定，谁被杀了另一个把它拉回来 */
public class GuardService extends Service {

    private static final String TAG = "JiajiGuard";

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
            Log.i(TAG, "tracker connected");
        }

        @Override
        public void onServiceDisconnected(ComponentName n) {
            Log.w(TAG, "tracker died -> revive");
            if (!TrackerService.isEnabled(GuardService.this)) return;
            try {
                Intent i = new Intent(GuardService.this, TrackerService.class);
                i.setAction(TrackerService.ACTION_START);
                startForegroundService(i);
            } catch (Throwable t) {
                Log.e(TAG, "revive failed: " + t);
            }
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (TrackerService.isEnabled(this)) {
            try {
                bindService(new Intent(this, TrackerService.class), conn, Context.BIND_AUTO_CREATE);
            } catch (Throwable t) {
                Log.e(TAG, "bind failed: " + t);
            }
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}