package com.gouye.app.usage;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

import com.gouye.app.sync.GouyeSync;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;

public final class MorningUploadJob extends JobService {
    private static final int MORNING = 11231;
    private static final int NOON = 11232;
    private static final int OPENED = 11233;
    private static final LocalTime MORNING_START = LocalTime.of(9, 30);
    private static final LocalTime NOON_START = LocalTime.of(12, 40);
    private final java.util.Set<JobParameters> active = new java.util.HashSet<>();

    public static void configure(Context context, boolean foreground) {
        configure(context, foreground ? "打开应用" : null);
    }

    public static void configure(Context context, String source) {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        if (jobs == null) return;
        if (!new GouyeSync(context).autoSyncEnabled() || !UsageStore.hasAccess(context)) {
            jobs.cancel(MORNING); jobs.cancel(NOON); jobs.cancel(OPENED);
            return;
        }
        ZonedDateTime now = ZonedDateTime.now(UsageStore.REPORT_ZONE);
        enqueueDaily(context, jobs, MORNING, now);
        enqueueDaily(context, jobs, NOON, now);
        if (source != null && jobs.getPendingJob(OPENED) == null) {
            enqueue(context, jobs, OPENED, 0, source);
        }
    }

    private static void enqueueDaily(Context context, JobScheduler jobs, int id, ZonedDateTime now) {
        JobInfo existing = jobs.getPendingJob(id);
        if (existing != null) return;
        LocalTime time = id == MORNING ? MORNING_START : NOON_START;
        LocalDate date = now.toLocalDate();
        if (!now.toLocalTime().isBefore(time)) date = date.plusDays(1);
        long delay = Duration.between(now, date.atTime(time).atZone(UsageStore.REPORT_ZONE)).toMillis();
        enqueue(context, jobs, id, delay, id == MORNING ? "晨间" : "午间");
    }

    private static void enqueue(Context context, JobScheduler jobs, int id, long delay, String source) {
        long target = System.currentTimeMillis() + Math.max(0, delay);
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putString("source", source);
        extras.putLong("target", target);
        boolean ok = jobs.schedule(new JobInfo.Builder(id, new ComponentName(context, MorningUploadJob.class))
                .setExtras(extras).setMinimumLatency(Math.max(0, delay))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
                == JobScheduler.RESULT_SUCCESS;
        if (id != OPENED || !ok) RunLog.add(context, "schedule", source + (ok ? "同步已注册 · 最早 " + RunLog.time(target) : "同步注册失败"));
    }

    public static String nextTask(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        if (jobs == null) return "无法查询";
        long first = Long.MAX_VALUE;
        for (int id : new int[]{MORNING, NOON}) {
            JobInfo job = jobs.getPendingJob(id);
            if (job == null) continue;
            long target = job.getExtras().getLong("target", 0);
            if (target == 0) return "已注册，时间未知";
            first = Math.min(first, target);
        }
        if (first == Long.MAX_VALUE) return "未注册";
        return first <= System.currentTimeMillis() ? "已到时间，等待系统调度" : RunLog.time(first);
    }

    private static String source(JobParameters p) {
        if (p.getJobId() == MORNING) return "晨间";
        if (p.getJobId() == NOON) return "午间";
        return p.getExtras().getString("source", "即时");
    }

    @Override public boolean onStartJob(JobParameters params) {
        GouyeSync sync = new GouyeSync(this);
        RunLog.observe(this);
        String source = source(params);
        if (!sync.autoSyncEnabled() || !UsageStore.hasAccess(this)) {
            RunLog.add(this, "skip", source + "同步跳过 · " + (!sync.autoSyncEnabled() ? "开关关闭" : "未授权"));
            return false;
        }
        active.add(params);
        new Thread(() -> {
            boolean retry = false;
            try {
                sync.autoSync(new UsageStore(this), source);
            } catch (IOException | RuntimeException error) {
                sync.setUsageSyncStatus(error instanceof IOException && error.getMessage() != null
                        ? error.getMessage() : "时间记录同步失败，等待重试");
                retry = sync.canRetryUsageSync();
            }
            boolean reschedule = retry;
            new android.os.Handler(getMainLooper()).post(() -> {
                if (!active.remove(params)) return;
                if (reschedule) RunLog.add(this, "schedule", source + "同步等待系统重试");
                jobFinished(params, reschedule);
                if (!reschedule && params.getJobId() != OPENED && sync.autoSyncEnabled()) {
                    JobScheduler jobs = getSystemService(JobScheduler.class);
                    int id = params.getJobId();
                    // Replace the completed slot immediately, including after a delayed run.
                    ZonedDateTime now = ZonedDateTime.now(UsageStore.REPORT_ZONE);
                    LocalTime time = id == MORNING ? MORNING_START : NOON_START;
                    ZonedDateTime target = now.toLocalDate().plusDays(1).atTime(time).atZone(UsageStore.REPORT_ZONE);
                    enqueue(this, jobs, id, Duration.between(now, target).toMillis(), source);
                }
            });
        }, "morning-upload").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        RunLog.add(this, "stop", "系统中断" + source(params) + "同步");
        active.remove(params);
        return new GouyeSync(this).autoSyncEnabled() && UsageStore.hasAccess(this);
    }
}
