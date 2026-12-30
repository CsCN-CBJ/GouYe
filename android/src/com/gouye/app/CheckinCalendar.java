package com.gouye.app;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class CheckinCalendar {
    static final class Type {
        final String name;
        final LocalDateTime last;
        final CheckinBook.Entry latest;
        int count;
        Type(CheckinBook.Entry e) { name=e.name; last=e.at; latest=e; }
        String elapsed(LocalDate today) {
            long days=ChronoUnit.DAYS.between(last.toLocalDate(),today);
            return days==0?"今天":days==1?"昨天":days+" 天前";
        }
    }

    final Map<String,Type> types=new LinkedHashMap<>();
    private final Map<LocalDate,List<CheckinBook.Entry>> days=new LinkedHashMap<>();
    final Set<String> hidden=new HashSet<>();
    final int offset, weeks;

    static boolean visible(String name) {
        return !name.equals("下班") && !name.equals("睡觉") && !name.equals("起床");
    }

    CheckinCalendar(CheckinBook book, YearMonth month, LocalDateTime now, Set<String> hidden) {
        offset=month.atDay(1).getDayOfWeek().getValue()-1;
        weeks=(offset+month.lengthOfMonth()+6)/7;
        // CheckinBook is ordered newest first. Latest is independent of the displayed month.
        for (CheckinBook.Entry e : book.entries) {
            if (e.at.isAfter(now) || !visible(e.name)) continue;
            Type type=types.computeIfAbsent(e.name,k->new Type(e));
            if (!YearMonth.from(e.at).equals(month)) continue;
            type.count++;
            days.computeIfAbsent(e.at.toLocalDate(),d->new ArrayList<>()).add(e);
        }
        this.hidden.addAll(hidden);
        this.hidden.retainAll(types.keySet());
    }

    void toggle(String name) {
        if (!hidden.remove(name)) hidden.add(name);
    }

    void setAll(boolean visible) {
        hidden.clear();
        if (!visible) hidden.addAll(types.keySet());
    }

    List<CheckinBook.Entry> entries(LocalDate day) {
        List<CheckinBook.Entry> rows=days.getOrDefault(day,Collections.emptyList());
        if (hidden.isEmpty() || rows.isEmpty()) return rows;
        List<CheckinBook.Entry> result=new ArrayList<>();
        for (CheckinBook.Entry e:rows) if (!hidden.contains(e.name)) result.add(e);
        return result;
    }

    List<String> marks(LocalDate day) {
        List<String> names=new ArrayList<>();
        for (CheckinBook.Entry e:entries(day)) names.add(e.name);
        return names;
    }
}
