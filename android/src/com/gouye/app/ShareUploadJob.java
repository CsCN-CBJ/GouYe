package com.gouye.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.PersistableBundle;
import android.widget.Toast;

import com.gouye.app.sync.GouyeSync;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

public final class ShareUploadJob extends JobService {
    private static final String CHANNEL = "share_errors";
    private final Set<JobParameters> running = new HashSet<>();

    static void stage(Context context, String scope, Uri uri) throws IOException {
        long id = System.currentTimeMillis();
        File file = ShareCache.file(context.getCacheDir(), id);
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            ShareCache.save(file, in);
        }
        boolean queued = false;
        try {
            queued = enqueue(context, id, scope);
            if (!queued) throw new IOException();
        } finally {
            if (!queued) file.delete();
        }
    }

    private static int jobId(long id) {
        return 0x40000000 | ((int) id & 0x3fffffff);
    }

    private static boolean enqueue(Context context, long id, String scope) {
        PersistableBundle extras = new PersistableBundle();
        extras.putLong("id", id);
        extras.putString("scope", scope);
        JobInfo.Builder job = new JobInfo.Builder(jobId(id), new ComponentName(context, ShareUploadJob.class))
                .setExtras(extras).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (Build.VERSION.SDK_INT >= 31) {
            if (scheduler.schedule(job.setExpedited(true).build()) == JobScheduler.RESULT_SUCCESS) return true;
            job.setExpedited(false);
        }
        return scheduler.schedule(job.build()) == JobScheduler.RESULT_SUCCESS;
    }

    @Override public boolean onStartJob(JobParameters params) {
        long id = params.getExtras().getLong("id");
        String scope = params.getExtras().getString("scope");
        File file = ShareCache.file(getCacheDir(), id);
        running.add(params);
        new Thread(() -> {
            boolean done = false;
            try {
                if (file.isFile() && System.currentTimeMillis() - id < ShareCache.TTL) {
                    new GouyeSync(this).uploadScreenshot(Files.readAllBytes(file.toPath()), id, scope);
                    file.delete();
                    done = true;
                } else {
                    file.delete();
                }
            } catch (IOException | RuntimeException ignored) {
                // Leave the private copy for a manual retry.
            }
            boolean success = done;
            new Handler(getMainLooper()).post(() -> {
                if (!running.remove(params)) return;
                try {
                    if (success) toast(this, "已上传到助手");
                    else if (!file.exists()) toast(this, "图片缓存已失效，请重新分享");
                    else failed(id, scope);
                } finally {
                    jobFinished(params, false);
                }
            });
        }, "share-upload").start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        running.remove(params);
        return true;
    }

    private void failed(long id, String scope) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "图片上传失败",
                NotificationManager.IMPORTANCE_DEFAULT));
        GouyeSync sync = new GouyeSync(this);
        boolean login = !sync.isSignedIn() || !scope.equals(sync.logScope());
        String hint = login ? "请先登录原账号，再点通知重试" : "点击重试上传";
        if (!manager.areNotificationsEnabled()
                || manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE) {
            ShareCache.file(getCacheDir(), id).delete();
            toast(this, login ? "请登录后重新分享" : "上传失败，请重新分享");
            return;
        }
        Intent intent = new Intent(this, Retry.class).putExtra("id", id).putExtra("scope", scope);
        PendingIntent retry = PendingIntent.getBroadcast(this, jobId(id), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        manager.notify(jobId(id), new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("图片上传失败").setContentText(hint)
                .setTimeoutAfter(Math.max(1, id + ShareCache.TTL - System.currentTimeMillis()))
                .setContentIntent(retry).setAutoCancel(true).build());
    }

    private static void toast(Context context, String text) {
        Toast.makeText(context.getApplicationContext(), text, Toast.LENGTH_SHORT).show();
    }

    public static final class Retry extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            long id = intent.getLongExtra("id", 0);
            String scope = intent.getStringExtra("scope");
            if (!ShareCache.file(context.getCacheDir(), id).isFile()) {
                toast(context, "图片缓存已失效，请重新分享");
            } else if (!enqueue(context, id, scope)) {
                toast(context, "无法启动上传，请重新分享");
            }
        }
    }
}
