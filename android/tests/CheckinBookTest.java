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
                || !b.entries.get(0).detail.contains("70lb × 10次") || !b.entries.get(0).summary.equals("下拉  ·  1组")
                || !b.sleep.nights.get(day).bed.note.equals("自动推断")) throw new AssertionError();
        JSONObject f=new JSONObject().put("key","duration").put("unit","min").put("label","时长");
        JSONObject schema=new JSONObject().put("fields",new JSONArray().put(f));
        for (double n:new double[]{10.87,20,0.5,0}) {
            CheckinBook.Entry item=new CheckinBook.Entry(day.atStartOfDay(),"跑步",new JSONObject().put("duration",n),schema,"");
            if (!item.detail.equals("时长  "+(n==10.87?"10分52秒":n==20?"20分钟":n==0.5?"30秒":"0秒")))
                throw new AssertionError(item.detail);
        }
        JSONObject simple=new JSONObject().put("name","平板支撑");
        JSONObject reps=new JSONObject().put("reps",12);
        JSONObject series=new JSONObject().put("name","俯卧撑").put("sets",new JSONArray().put(reps));
        JSONObject gym=new JSONObject().put("exercises",new JSONArray().put(simple).put(series));
        String text=new CheckinBook.Entry(day.atStartOfDay(),"健身",gym,null,"").detail;
        if (!text.contains("12次") || text.contains("null") || text.contains("kg") || !text.contains("平板支撑"))
            throw new AssertionError(text);
        System.out.println("CheckinBook passed");
    }
}
