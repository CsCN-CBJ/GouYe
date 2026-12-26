package com.gouye.app;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Times are already in Beijing local time. Keep incomplete and ambiguous days visible. */
final class SleepLog {
    static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    final Map<LocalDate, Night> nights = new TreeMap<>();

    static final class Mark {
        final LocalDateTime at;
        final boolean bed;
        final String note;
        Mark(LocalDateTime at, boolean bed, String note) {
            this.at = at;
            this.bed = bed;
            this.note = note;
        }
    }

    static final class Night {
        final LocalDate day;
        final List<Mark> marks = new ArrayList<>();
        Mark bed, wake;
        Night(LocalDate day) { this.day = day; }

        boolean paired() {
            return marks.size() == 2 && bed != null && wake != null && wake.at.isAfter(bed.at);
        }

        boolean ambiguous() { return marks.size() > 1 && !paired(); }

        String label() {
            if (paired()) return duration(seconds());
            if (ambiguous()) return "待核对";
            if (marks.isEmpty()) return "—";
            return CLOCK.format(marks.get(0).at);
        }

        long seconds() { return Duration.between(bed.at, wake.at).getSeconds(); }
        int offset(Mark mark) { return (int)Duration.between(day.atStartOfDay(), mark.at).getSeconds(); }
    }

    void add(LocalDateTime at, boolean bed, String note) {
        LocalDate day = at.toLocalDate();
        if (bed && at.getHour() >= 12) day = day.plusDays(1);
        Night n = nights.computeIfAbsent(day, Night::new);
        Mark mark = new Mark(at, bed, note);
        n.marks.add(mark);
        if (bed) n.bed = mark;
        else n.wake = mark;
    }

    static final class Summary {
        final List<Night> days = new ArrayList<>();
        int count;
        long seconds, beds, wakes;
        int left = 0, right = 12;
        String average() { return count == 0 ? "—" : duration(Math.round((double) seconds / count)); }
        String meanTime(long sum) {
            if (count == 0) return "—";
            return CLOCK.format(LocalTime.MIDNIGHT.plusMinutes(Math.round(sum / (60.0 * count))));
        }
    }

    Summary summary(LocalDate start, LocalDate end) {
        Summary s = new Summary();
        for (LocalDate day = end; !day.isBefore(start); day = day.minusDays(1)) {
            Night n = nights.getOrDefault(day, new Night(day));
            s.days.add(n);
            if (n.paired()) {
                s.count++;
                s.seconds += n.seconds();
                s.beds += n.offset(n.bed);
                s.wakes += n.offset(n.wake);
            }
            if (!n.ambiguous()) for (Mark mark : n.marks) {
                double hour = n.offset(mark) / 3600.0;
                s.left = Math.min(s.left, 2 * (int)Math.floor(hour / 2));
                s.right = Math.max(s.right, 2 * (int)Math.ceil(hour / 2));
            }
        }
        return s;
    }

    static String duration(long seconds) {
        long minutes = Math.round(seconds / 60.0);
        return minutes / 60 + "时" + minutes % 60 + "分";
    }
}
