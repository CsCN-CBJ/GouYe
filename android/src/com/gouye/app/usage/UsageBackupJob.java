package com.gouye.app.usage;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

import java.util.concurrent.TimeUnit;

/** Periodic local import followed by optional upload; no continuously running service or notification. */
public final class UsageBackupJob extends JobService {
    private static final int JOB = 11221;
    private JobParameters active;

    public static boolean configure(Context context) {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (jobs == null) return false;
        if (!UsageStore.hasAccess(context)) {
            jobs.cancel(JOB);
            return false;
        }
        if (jobs.getPendingJob(JOB) != null) return true;
        JobInfo work = new JobInfo.Builder(JOB, new ComponentName(context, UsageBackupJob.class))
                .setPeriodic(TimeUnit.HOURS.toMillis(2))
                .setPersisted(true)
                .build();
        boolean scheduled = jobs.schedule(work) == JobScheduler.RESULT_SUCCESS;
        RunLog.add(context, "schedule", scheduled ? "已注册后台采集 · 约每两小时" : "后台采集注册失败");
        return scheduled;
    }

    @Override public boolean onStartJob(JobParameters params) {
        RunLog.observe(this);
        RunLog.add(this, "background", "后台采集任务开始");
        if (!UsageStore.hasAccess(this)) {
            RunLog.add(this, "skip", "后台采集跳过 · 使用情况权限已关闭");
            return false;
        }
        active = params;
        new Thread(() -> {
            try {
                new UsageStore(this).importRecentEvents();
                MorningUploadJob.configure(this, "后台采集");
            } catch (RuntimeException error) {
                RunLog.add(this, "error", "后台采集任务未完成");
            } finally {
                com.gouye.app.ReminderService.sync(this);
                new android.os.Handler(getMainLooper()).post(() -> {
                    if (active == params) {
                        active = null;
                        jobFinished(params, false);
                    }
                });
            }
        }, "usage-backfill").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        RunLog.add(this, "stop", "系统中断后台采集");
        active = null;
        return false;
    }
}
