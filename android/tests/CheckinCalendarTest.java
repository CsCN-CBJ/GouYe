package com.gouye.app;

import org.json.JSONArray;
import org.json.JSONObject;
import java.time.*;
import java.util.Collections;

public class CheckinCalendarTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        JSONArray rows=new JSONArray();
        for (String name:new String[]{"睡觉","起床","下班","健身","跑步","健身"})
            rows.put(CheckinBookTest.entry(name,"2026-11-30T17:00:00Z",null));
        rows.put(CheckinBookTest.entry("换床单","2026-08-02T14:00:00Z",null));
        rows.put(CheckinBookTest.entry("健身","2026-12-25T12:56:00Z",null));
        rows.put(CheckinBookTest.entry("健身","2026-12-31T12:56:00Z",null));
        CheckinBook book=new CheckinBook(rows,ZoneId.of("Asia/Shanghai"));
        LocalDateTime now=LocalDateTime.parse("2026-12-27T01:30:00");
        YearMonth month=YearMonth.from(now);
        CheckinCalendar c=new CheckinCalendar(book,month,now,Collections.emptySet());
        check(c.types.size()==3 && c.offset==1 && c.weeks==5);
        check(c.marks(month.atDay(1)).size()==3 && c.entries(month.atDay(1)).size()==3);
        check(Collections.frequency(c.marks(month.atDay(1)),"健身")==2);
        check(c.types.get("健身").count==3 && c.types.get("健身").elapsed(now.toLocalDate()).equals("2 天前"));
        check(c.types.get("换床单").count==0 && c.types.get("换床单").last.getMonthValue()==8);
        c=new CheckinCalendar(book,month,now,Collections.singleton("健身"));
        check(c.marks(month.atDay(1)).size()==1 && c.entries(month.atDay(1)).size()==1);
        check(c.types.get("健身").count==3 && c.marks(month.atDay(25)).isEmpty());
        // Toggle in place, including repeated actions, without changing counts or latest times.
        c.setAll(false);
        c.setAll(false);
        check(c.hidden.size()==3 && c.entries(month.atDay(1)).isEmpty() && c.marks(month.atDay(25)).isEmpty());
        check(c.types.get("健身").count==3 && c.types.get("健身").last.getDayOfMonth()==25);
        c.toggle("健身");
        check(c.entries(month.atDay(1)).size()==2 && c.marks(month.atDay(1)).equals(Collections.nCopies(2,"健身")));
        CheckinCalendar refreshed=new CheckinCalendar(book,month,now,c.hidden);
        check(refreshed.hidden.equals(c.hidden) && refreshed.entries(month.atDay(1)).size()==2);
        refreshed.toggle("健身");
        check(refreshed.entries(month.atDay(1)).isEmpty() && c.entries(month.atDay(1)).size()==2);
        refreshed.setAll(true);
        refreshed.setAll(true);
        check(refreshed.hidden.isEmpty() && refreshed.entries(month.atDay(1)).size()==3);
        check(refreshed.marks(month.atDay(1)).size()==3 && refreshed.types.size()==3);
        c=new CheckinCalendar(book,YearMonth.of(2026,11),now,Collections.emptySet());
        check(c.weeks==6 && c.types.get("健身").count==0 && c.types.get("健身").last.getDayOfMonth()==25);
        check(new CheckinCalendar(book,YearMonth.of(2024,2),now,Collections.emptySet()).weeks==5);
        check(new CheckinCalendar(book,YearMonth.of(2027,2),now,Collections.emptySet()).weeks==4);
        System.out.println("CheckinCalendar passed");
    }
}
