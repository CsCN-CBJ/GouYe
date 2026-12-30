package com.gouye.app;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Date arithmetic uses Beijing calendar days, even while travelling. */
final class ReminderPlan {
    static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    final int id;
    final String title, status;
    final boolean cycle, eligible, paused;
    final int urgency;
    final LocalTime time;
    final LocalDate first;

    private static LocalDate day(String timestamp) {
        return Instant.parse(timestamp).atZone(ZONE).toLocalDate();
    }

    private ReminderPlan(JSONObject rule, JSONArray queue, LocalDate today) throws JSONException {
        id=rule.getInt("id");
        title=rule.getString("title");
        time=LocalTime.parse(rule.getString("remind_time"));
        String type=rule.getString("type");
        cycle=type.equals("cycle");
        paused=type.equals("stock") && rule.optBoolean("ordered");
        if (type.equals("stock")) {
            LocalDate start=LocalDate.parse(rule.getString("start_date"));
            int daily=rule.getInt("daily_consumption"), count=rule.getInt("quantity");
            int threshold=rule.getInt("threshold");
            long left=Math.max(0,count-Math.max(0,ChronoUnit.DAYS.between(start,today))*daily);
            first=start.plusDays(Math.max(0,(count-threshold+daily-1)/daily));
            eligible=!paused && !today.isBefore(first);
            status=paused?"已下单，等待到货":"预计剩 "+left+(title.contains("袜")?" 双":" 件");
            urgency=!eligible?0:left==0?3:left<=daily?2:1;
            return;
        }
        LocalDate due;
        if (cycle) {
            LocalDate base=rule.isNull("start_date")?null:LocalDate.parse(rule.getString("start_date"));
            if (!rule.isNull("last_checkin")) {
                LocalDate last=day(rule.getString("last_checkin"));
                if (base==null || last.isAfter(base)) base=last;
            }
            for (JSONArray pending:new JSONArray[]{rule.optJSONArray("pending"),queue}) {
                if (pending==null) continue;
                for (int i=0;i<pending.length();i++) {
                    JSONObject event=pending.getJSONObject(i);
                    if (event.optInt("reminder_id",id)!=id) continue;
                    LocalDate last=day(event.getString("occurred_at"));
                    if (base==null || last.isAfter(base)) base=last;
                }
            }
            if (base==null) throw new IllegalArgumentException("missing anchor");
            due=base.plusDays(rule.getInt("interval_days"));
        } else {
            due=LocalDate.parse(rule.getString("due_date"));
        }
        first=due.minusDays(rule.getInt("advance_days"));
        long days=ChronoUnit.DAYS.between(today,due);
        eligible=!today.isBefore(first);
        urgency=!eligible?0:days<0?3:days==0?2:1;
        status=days<0?"已逾期 "+(-days)+" 天":days==0?"今天到期":days==1?"明天到期":"还有 "+days+" 天";
    }

    static List<ReminderPlan> read(JSONArray rules,JSONArray queue,LocalDate today) {
        List<ReminderPlan> items=new ArrayList<>();
        for (int i=0;i<rules.length();i++) {
            JSONObject r=rules.optJSONObject(i);
            if (r==null || !r.optBoolean("enabled")) continue;
            try { items.add(new ReminderPlan(r,queue,today)); }
            catch (Exception ignored) { /* One invalid rule cannot hide the rest. */ }
        }
        items.sort(Comparator.comparingInt((ReminderPlan r)->-r.urgency).thenComparing(r->r.first));
        return items;
    }

    // No late catch-up in the morning. System delivery may be delayed within the evening.
    boolean shouldNotify(ZonedDateTime now,String handledDay) {
        return eligible && !now.toLocalDate().toString().equals(handledDay)
                && !now.toLocalTime().isBefore(time);
    }
}
