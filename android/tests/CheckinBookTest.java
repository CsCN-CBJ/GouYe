package com.gouye.app;

import java.time.ZoneId;
import java.time.LocalDate;
import org.json.JSONArray;
import org.json.JSONObject;

public final class CheckinBookTest {
    static JSONObject entry(String name,String at,JSONObject data) throws Exception {
        return new JSONObject().put("template",new JSONObject().put("name",name))
                .put("occurred_at",at).put("payload",data);
    }
    public static void main(String[] args) throws Exception {
        JSONArray rows=new JSONArray();
        rows.put(entry("睡觉","2026-12-25T17:53:58.000Z",new JSONObject().put("comment","自动推断")));
        rows.put(entry("起床","2026-12-26T02:12:43.000Z",null));
        JSONObject set=new JSONObject().put("weight",70).put("weight_unit","lb").put("reps",10);
        JSONObject move=new JSONObject().put("name","下拉").put("sets",new JSONArray().put(set));
        rows.put(entry("健身","2026-12-26T12:00:00Z",new JSONObject().put("exercises",new JSONArray().put(move))));
        rows.put(entry("其他","2026-12-20T10:12:43.000Z",null));
        CheckinBook b=new CheckinBook(rows,ZoneId.of("Asia/Shanghai"));
        LocalDate day=LocalDate.of(2026,12,26);
        if (!b.sleep.summary(day,day).average().equals("8时19分") || b.types.size()!=4
                || !b.entries.get(0).detail.contains("70lb × 10次") || !b.entries.get(0).summary.equals("下拉")
                || !b.sleep.nights.get(day).bed.note.equals("自动推断")) throw new AssertionError();
        System.out.println("CheckinBook passed");
    }
}
