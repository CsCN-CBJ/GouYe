package com.gouye.app.usage;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class DeviceReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                RunLog.add(c, "device", Intent.ACTION_BOOT_COMPLETED.equals(action) ? "收到设备启动通知" : "收到应用更新通知");
                RunLog.observe(c);
                UsageBackupJob.configure(c);
                com.gouye.app.ReminderService.configure(c);
                MorningUploadJob.configure(c, false);
                RunLog.snapshot(c, false);
            } catch (Exception ignored) { RunLog.add(c, "error", "启动后检查任务失败"); }
            finally { pending.finish(); }
        }, "gouye-device").start();
    }
}
