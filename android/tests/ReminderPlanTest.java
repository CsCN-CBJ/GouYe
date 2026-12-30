package com.gouye.app;

import java.time.*;
import java.nio.file.*;
import org.json.*;
import java.util.List;

public final class ReminderPlanTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        JSONArray rules=new JSONArray("[{\"id\":1,\"type\":\"cycle\",\"title\":\"浇花\",\"enabled\":true,\"interval_days\":3,\"advance_days\":1,\"remind_time\":\"23:00\",\"start_date\":\"2026-12-01\"}]");
        LocalDate d=LocalDate.of(2026,12,3);
        JSONArray queue=new JSONArray();
        ReminderPlan plan=ReminderPlan.read(rules,queue,d).get(0);
        check(plan.urgency==1 && plan.status.equals("明天到期"));
        ZonedDateTime when=d.atTime(23,0).atZone(ReminderPlan.ZONE);
        check(!plan.shouldNotify(when.minusMinutes(1),""));
        check(plan.shouldNotify(when,"") && !plan.shouldNotify(when,d.toString()));
        check(ReminderPlan.read(rules,queue,d.plusDays(1)).get(0).urgency==2);
        check(ReminderPlan.read(rules,queue,d.plusDays(2)).get(0).urgency==3);
        queue.put(new JSONObject().put("reminder_id",1).put("occurred_at","2026-12-03T16:01:00Z"));
        check(ReminderPlan.read(rules,queue,d.plusDays(1)).get(0).status.equals("还有 3 天"));
        rules.getJSONObject(0).put("pending",queue);
        check(ReminderPlan.read(rules,new JSONArray(),d.plusDays(1)).get(0).urgency==0);
        rules.getJSONObject(0).put("enabled",false);
        check(ReminderPlan.read(rules,queue,d).isEmpty());
        rules.put(new JSONObject().put("id",2).put("title","滤纸").put("type","stock").put("enabled",true)
            .put("start_date","2026-11-26").put("quantity",10).put("daily_consumption",1).put("threshold",3).put("remind_time","23:00"));
        check(!ReminderPlan.read(rules,queue,d.minusDays(1)).get(0).eligible);
        check(ReminderPlan.read(rules,queue,d).get(0).status.equals("预计剩 3 张"));
        check(ReminderPlan.read(rules,queue,d.plusDays(2)).get(0).urgency==2);
        check(ReminderPlan.read(rules,queue,d.plusDays(6)).get(0).status.equals("预计剩 0 双"));
        rules.getJSONObject(1).put("ordered",true);
        check(!ReminderPlan.read(rules,queue,d.plusDays(7)).get(0).eligible);
        rules.put(new JSONObject().put("id",3).put("title","到期").put("type","date").put("enabled",true)
            .put("due_date",d.toString()).put("remind_time","23:00").put("advance_days",0));
        check(ReminderPlan.read(rules,queue,d).get(0).id==3);
        if (args.length>0) {
            JSONArray live=new JSONArray(new String(Files.readAllBytes(Paths.get(args[0])),"UTF-8"));
            List<ReminderPlan> list=ReminderPlan.read(live,new JSONArray(),LocalDate.of(2026,1,14));
            check(list.size()==2 && list.get(0).status.equals("明天到期") && list.get(1).status.equals("预计剩 17 双"));
        }
        System.out.println("ReminderPlan passed");
    }
}
