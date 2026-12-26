package com.gouye.app;

import java.time.LocalDate;
import java.time.LocalDateTime;

public final class SleepLogTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    public static void main(String[] args) {
        SleepLog log = new SleepLog();
        LocalDate day=LocalDate.of(2027,1,1);
        check(log.summary(day,day).average().equals("—"));
        log.add(day.atTime(7,30),false,"自动推断");
        log.add(day.minusDays(1).atTime(23,30),true,"");
        log.add(day.plusDays(1).atTime(0,30),true,"");
        log.add(day.plusDays(1).atTime(8,30),false,"");
        log.add(day.plusDays(2).atTime(9,1),false,"");
        log.add(day.plusDays(3).atTime(1,15),true,"");
        SleepLog.Summary s=log.summary(day,day.plusDays(6));
        check(s.count==2 && s.days.size()==7 && s.average().equals("8时0分"));
        check(s.meanTime(s.beds).equals("00:00") && s.meanTime(s.wakes).equals("08:00"));
        check(s.left==-2 && s.right==12);
        check(log.nights.get(day).wake.note.equals("自动推断"));
        check(s.days.get(4).label().equals("09:01") && s.days.get(3).label().equals("01:15"));
        log.add(day.atTime(7,45),false,"");
        check(log.nights.get(day).ambiguous() && log.summary(day,day).count==0);
        log.add(day.plusDays(2).atTime(10,0),true,"");
        check(log.nights.get(day.plusDays(2)).ambiguous());
        SleepLog actual=new SleepLog();
        actual.add(LocalDateTime.parse("2026-12-26T01:53:58"),true,"自动推断");
        actual.add(LocalDateTime.parse("2026-12-26T10:12:43"),false,"自动推断");
        check(actual.summary(day.minusDays(6),day).average().equals("8时19分"));
        System.out.println("SleepLog passed");
    }
}
