package com.as.jiajilock;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 定时自检：如果监视"该开着"却没开，就把它拉起来。
 * 用「一次性 + 跑完再排下一次」而不是 setPeriodic —— 否则重复 schedule 会立刻再触发，形成死循环。
 */
public class ReviveJobService extends JobService {

    private static final String TAG = "JiajiRevive";
    public static final int JOB_ID = 1001;

    public static JobInfo buildJob(Context c) {
        return new JobInfo.Builder(JOB_ID, new ComponentName(c, ReviveJobService.class))
                .setMinimumLatency(15 * 60 * 1000L)
                .setPersisted(true)
                .build();
    }

    /** 确保只排一条；已经排过就不动 */
    public static void ensureScheduled(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(JobScheduler.class);
            if (js == null) return;
            if (js.getPendingJob(JOB_ID) != null) return;
            js.schedule(buildJob(c));
        } catch (Throwable t) {
            Log.e(TAG, "schedule failed: " + t);
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        Log.i(TAG, "job fired");
        if (TrackerService.isEnabled(this)) {
            try {
                Intent i = new Intent(this, TrackerService.class);
                i.setAction(TrackerService.ACTION_START);
                startForegroundService(i);
            } catch (Throwable t) {
                Log.e(TAG, "revive failed: " + t);
            }
        }
        ensureScheduled(this);   // 排下一次
        jobFinished(params, false);
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}