package com.gouye.app;

import android.app.AlarmManager;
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
import android.content.SharedPreferences;
import android.os.Handler;
import android.widget.Toast;
import com.gouye.app.sync.GouyeSync;
import com.gouye.app.usage.RunLog;
import com.gouye.app.usage.UsageStore;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Alarm delivery is local. Only synchronization needs a network or a valid account session. */
public final class ReminderService extends JobService {
    private static final int SEND=11251, FALLBACK=11252;
    private static final String CHANNEL="life_reminders", TAG="gouye.reminder";
    private static final int FLAGS=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
    private static final Object NETWORK=new Object();
    private static SharedPreferences cache(Context c,String scope) {
        return c.getSharedPreferences("reminders_"+scope,Context.MODE_PRIVATE);
    }
    private static JSONArray queue(SharedPreferences p) {
        JSONArray result=new JSONArray();
        for (java.util.Map.Entry<String,?> item:p.getAll().entrySet()) {
            if (!item.getKey().startsWith("send/")) continue;
            try { result.put(new JSONObject((String)item.getValue())); }
            catch (JSONException ignored) { }
        }
        return result;
    }
    static List<ReminderPlan> items(Context c) {
        GouyeSync sync=new GouyeSync(c);
        if (!sync.canUseCachedReminders()) return Collections.emptyList();
        SharedPreferences p=cache(c,sync.logScope());
        try {
            return ReminderPlan.read(new JSONArray(p.getString("rules","[]")),queue(p),
                    LocalDate.now(ReminderPlan.ZONE));
        } catch (JSONException e) { return Collections.emptyList(); }
    }

    // Only remove an offline completion once a fresh snapshot includes the server's decision.
    public static boolean sync(Context c) {
        synchronized (NETWORK) {
            GouyeSync api=new GouyeSync(c);
            String scope=api.logScope();
            if (!api.isSignedIn()) { schedule(c); return false; }
            SharedPreferences p=cache(c,scope);
            boolean retry=false;
            try {
                JSONArray pending=queue(p);
                SharedPreferences.Editor changes=p.edit();
                for (int i=0;i<pending.length();i++) {
                    JSONObject event=pending.getJSONObject(i);
                    try {
                        JSONObject ack=(JSONObject)api.reminders(scope,event);
                        if (event.getString("id").equals(ack.getString("id")))
                            changes.remove("send/"+ack.getString("id"));
                    } catch (Exception error) { retry=true; if (!api.isSignedIn()) break; }
                }
                JSONArray rules=(JSONArray)api.reminders(scope,null);
                if (!api.isSignedIn() || !scope.equals(api.logScope())) return false;
                changes.putString("rules",rules.toString()).commit();
            } catch (Exception e) { retry=true; }
            if (retry) RunLog.add(c,"error","生活提醒同步失败，等待重试");
            schedule(c);
            return retry && api.isSignedIn() && queue(p).length()>0;
        }
    }

    private static PendingIntent event(Context c,int id,String scope,String action,String date) {
        Intent intent=new Intent(c,Receiver.class).setAction(action)
                .putExtra("id",id).putExtra("scope",scope).putExtra("day",date);
        return PendingIntent.getBroadcast(c,id,intent,FLAGS);
    }
    public static void configure(Context c) {
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        if (jobs!=null) {
            if (UsageStore.hasAccess(c) || !new GouyeSync(c).isSignedIn()) jobs.cancel(FALLBACK);
            else if (jobs.getPendingJob(FALLBACK)==null)
                jobs.schedule(new JobInfo.Builder(FALLBACK,new ComponentName(c,ReminderService.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                    .setPeriodic(TimeUnit.HOURS.toMillis(2)).build());
        }
        schedule(c);
    }
    private static void uploadLater(Context c) {
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        if (jobs!=null) jobs.schedule(new JobInfo.Builder(SEND,new ComponentName(c,ReminderService.class))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
    }
    private static synchronized void schedule(Context c) {
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        AlarmManager alarms=c.getSystemService(AlarmManager.class);
        if (alarms==null || manager==null) return;
        PendingIntent alarm=event(c,0,"","tick","");
        GouyeSync api=new GouyeSync(c);
        String scope=api.logScope();
        SharedPreferences p=cache(c,scope);
        List<ReminderPlan> entries=items(c);
        ZonedDateTime now=ZonedDateTime.now(ReminderPlan.ZONE);
        LocalDate today=now.toLocalDate();
        long next=Long.MAX_VALUE;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"生活提醒",NotificationManager.IMPORTANCE_HIGH));
        boolean enabled=manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL).getImportance()!=NotificationManager.IMPORTANCE_NONE;
        for (android.service.notification.StatusBarNotification n:manager.getActiveNotifications()) {
            if (!TAG.equals(n.getTag())) continue;
            boolean current=scope.equals(n.getNotification().extras.getString("owner"))
                    && today.toString().equals(n.getNotification().extras.getString("day"))
                    && entries.stream().anyMatch(e->e.id==n.getId() && e.eligible);
            if (!current) manager.cancel(TAG,n.getId());
        }
        int alerted=0;
        for (ReminderPlan r:entries) {
            if (!r.eligible) continue;
            String key="sent/"+r.id;
            String sent=p.getString(key,"");
            if (enabled && r.shouldNotify(now,sent)) {
                try {
                    notify(c,manager,r,scope,today.toString(),alerted++>0);
                    p.edit().putString(key,today.toString()).apply();
                    sent=today.toString();
                } catch (SecurityException ignored) { RunLog.add(c,"error","生活提醒通知权限未开启"); }
            }
            ZonedDateTime at=today.atTime(r.time).atZone(ReminderPlan.ZONE);
            if (sent.equals(today.toString()) || !at.isAfter(now)) at=at.plusDays(1);
            next=Math.min(next,at.toInstant().toEpochMilli());
        }
        for (ReminderPlan r:entries) {
            if (!r.eligible && r.first.isAfter(today) && !r.paused)
                next=Math.min(next,r.first.atTime(r.time).atZone(ReminderPlan.ZONE).toInstant().toEpochMilli());
        }
        if (next==Long.MAX_VALUE) alarms.cancel(alarm);
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,alarm);
    }

    private static void notify(Context c,NotificationManager manager,ReminderPlan r,String scope,String day,boolean quiet) {
        Notification.Builder b=new Notification.Builder(c,CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(r.title).setContentText(r.status)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true)
            .setGroup(TAG).setGroupAlertBehavior(quiet?Notification.GROUP_ALERT_SUMMARY:Notification.GROUP_ALERT_CHILDREN)
            .setContentIntent(PendingIntent.getActivity(c,0,new Intent(c,MainActivity.class)
                    .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .setAction("com.gouye.app.REMINDERS"),FLAGS))
            .setAutoCancel(true);
        b.getExtras().putString("owner",scope);
        b.getExtras().putString("day",day);
        if (r.cycle) b.addAction(new Notification.Action.Builder(null,"已完成",event(c,r.id,scope,"done",day)).build());
        b.addAction(new Notification.Action.Builder(null,"明天提醒",event(c,r.id,scope,"later",day)).build());
        manager.notify(TAG,r.id,b.build());
    }

    public static final class Receiver extends BroadcastReceiver {
        @Override public void onReceive(Context c,Intent intent) {
            if ("tick".equals(intent.getAction())) { schedule(c); return; }
            GouyeSync api=new GouyeSync(c);
            String scope=api.logScope();
            int id=intent.getIntExtra("id",0);
            if (!api.canUseCachedReminders() || !scope.equals(intent.getStringExtra("scope"))) return;
            SharedPreferences p=cache(c,scope);
            String day=intent.getStringExtra("day");
            if (day==null || !day.equals(p.getString("sent/"+id,""))) return;
            if ("done".equals(intent.getAction())) {
                if (items(c).stream().noneMatch(r->r.id==id && r.cycle && r.eligible)) return;
                String uuid=UUID.randomUUID().toString();
                try {
                    JSONObject event=new JSONObject().put("id",uuid).put("reminder_id",id)
                        .put("action","completed").put("occurred_at",Instant.ofEpochMilli(System.currentTimeMillis()).toString());
                    if (!p.edit().putString("send/"+uuid,event.toString()).commit()) {
                        Toast.makeText(c,"保存失败，请重试",Toast.LENGTH_SHORT).show();
                        return;
                    }
                    uploadLater(c);
                    Toast.makeText(c,api.isSignedIn()?"已记录完成，等待同步":"已保存，请重新登录后同步",Toast.LENGTH_SHORT).show();
                } catch (JSONException e) { return; }
            }
            c.getSystemService(NotificationManager.class).cancel(TAG,id);
            schedule(c);
        }
    }

    private final java.util.Set<JobParameters> active=new java.util.HashSet<>();
    @Override public boolean onStartJob(JobParameters params) {
        active.add(params);
        new Thread(()->{
            boolean retry=sync(this);
            new Handler(getMainLooper()).post(()->{
                if (active.remove(params)) {
                    jobFinished(params,retry && params.getJobId()==SEND);
                }
            });
        },"reminder-sync").start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters p) {
        active.remove(p);
        return p.getJobId()==SEND;
    }
}
