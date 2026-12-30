package com.gouye.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.gouye.app.sync.GouyeSync;
import com.gouye.app.usage.UsageStore;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;

final class CheckinPage {
    private static final int INK=0xff193d33, GREEN=0xff205b49, MUTED=0xff60766a, TINT=0xffe6f1e9;
    private static final DateTimeFormatter DAY=DateTimeFormatter.ofPattern("MM/dd");
    private static final DateTimeFormatter FULL=DateTimeFormatter.ofPattern("yyyy年M月d日");
    private static final DateTimeFormatter WHEN=DateTimeFormatter.ofPattern("M月d日 HH:mm");
    private static final DateTimeFormatter MONTH=DateTimeFormatter.ofPattern("yyyy年M月");
    private final Activity host;
    private final Runnable reload, login;
    private FrameLayout root;
    private CheckinBook book;
    private boolean all, expanded;
    private int period=7;
    private YearMonth month;
    private static final DateTimeFormatter LONG_TIME=DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");
    private YearMonth calendarMonth;
    private String prefKey;
    private LinearLayout body;

    CheckinPage(Activity host, Bundle state, Runnable reload, Runnable login) {
        this.host=host;
        this.reload=reload;
        this.login=login;
        if (state==null) {
            all=host.getPreferences(Activity.MODE_PRIVATE).getBoolean("allChecks",true);
            period=host.getPreferences(Activity.MODE_PRIVATE).getInt("checkPeriod",7);
        } else {
            all=state.getBoolean("allChecks",true);
            period=state.getInt("checkPeriod",7);
            if (state.containsKey("checkMonth")) month=YearMonth.parse(state.getString("checkMonth"));
            if (state.containsKey("calendarMonth")) calendarMonth=YearMonth.parse(state.getString("calendarMonth"));
        }
    }

    void save(Bundle state) {
        state.putBoolean("allChecks",all);
        state.putInt("checkPeriod",period);
        if (month!=null) state.putString("checkMonth",month.toString());
        if (calendarMonth!=null) state.putString("calendarMonth",calendarMonth.toString());
    }

    void openCalendar() {
        all=true;
        expanded=true;
        host.getPreferences(Activity.MODE_PRIVATE).edit().putBoolean("allChecks",true).apply();
        if (book!=null) render();
    }

    void clear() { book=null; body=null; root=null; reminderBox=null; }

    void show(FrameLayout root,GouyeSync sync,ExecutorService worker,BooleanSupplier current) {
        this.root=root;
        if (!sync.isSignedIn()) { book=null; message("登录后查看打卡","登录 GouYe",login); return; }
        String scope=sync.logScope();
        if (!("calendar_hidden_"+scope).equals(prefKey)) book=null;
        if (book==null) message("正在读取打卡记录…",null,null);
        worker.execute(() -> {
            try {
                CheckinBook result=new CheckinBook(sync.readCheckins(),UsageStore.REPORT_ZONE);
                host.runOnUiThread(() -> {
                    if (!current.getAsBoolean()) return;
                    if (!sync.isSignedIn() || !scope.equals(sync.logScope())) { reload.run(); return; }
                    book=result;
                    prefKey="calendar_hidden_"+scope;
                    render();
                });
            } catch (Exception failure) {
                host.runOnUiThread(() -> {
                    if (!current.getAsBoolean()) return;
                    if (!sync.isSignedIn() || !scope.equals(sync.logScope())) { reload.run(); return; }
                    if (book!=null) Toast.makeText(host,"刷新失败，已保留原打卡记录",Toast.LENGTH_SHORT).show();
                    else message("无法读取打卡记录","重试",reload);
                });
            } finally {
                ReminderService.sync(host.getApplicationContext());
                host.runOnUiThread(()->{
                    if (!current.getAsBoolean()) return;
                    if (!sync.isSignedIn() || !scope.equals(sync.logScope())) { reload.run(); return; }
                    if (reminderBox!=null) fillReminders();
                });
            }
        });
    }

    private LinearLayout reminderBox;
    private void begin() {
        reminderBox=null;
        if (body!=null) { body.removeAllViews(); return; }
        root.removeAllViews();
        ScrollView scroll=new ScrollView(host);
        body=column();
        body.setPadding(dp(14),0,dp(14),dp(22));
        scroll.addView(body);
        root.addView(scroll);
    }

    private void message(String title,String label,Runnable task) {
        begin();
        if (all && !ReminderService.items(host).isEmpty()) {
            reminderBox=card();
            fillReminders();
        }
        LinearLayout box=card();
        box.addView(text(title,16,INK,true));
        if (task!=null) box.addView(button(label,task));
    }

    private void selectView(boolean calendar,int days) {
        if (calendar==all && period==days) return;
        all=calendar;
        period=days;
        host.getPreferences(Activity.MODE_PRIVATE).edit()
                .putBoolean("allChecks",all).putInt("checkPeriod",period).apply();
        render();
    }

    private void render() {
        begin();
        LinearLayout tabs=row();
        tabs.setBackground(fill(Color.WHITE,15));
        tabs.setPadding(dp(4),dp(4),dp(4),dp(4));
        body.addView(tabs);
        choice(tabs,"打卡日历",all,()->selectView(true,period));
        choice(tabs,"睡眠",!all,()->selectView(false,period));
        LocalDate today=LocalDate.now(UsageStore.REPORT_ZONE);
        if (all) {
            reminderBox=card();
            fillReminders();
            calendar(today);
            return;
        }
        YearMonth now=YearMonth.from(today);
        if (month==null || month.isAfter(now)) month=now;
        LinearLayout ranges=row();
        body.addView(ranges);
        for (int days:new int[]{7,30,0}) {
            choice(ranges,days==0?"按月":"近"+days+"天",period==days,()->selectView(false,days));
        }
        LocalDate end=today;
        if (period==0) {
            LinearLayout line=row();
            body.addView(line);
            line.addView(button("‹ 上月",()->{ month=month.minusMonths(1); render(); }),weight());
            line.addView(button(MONTH.format(month)+" ▾",()->pickMonth(now)),new LinearLayout.LayoutParams(0,-2,1.6f));
            TextView next=button("下月 ›",()->{ month=month.plusMonths(1); render(); });
            if (month.equals(now)) next.setVisibility(View.INVISIBLE);
            line.addView(next,weight());
            if (month.isBefore(now)) end=month.atEndOfMonth();
        }
        LocalDate start=period==0 ? month.atDay(1) : end.minusDays(period-1);
        sleep(start,end);
    }

    private void fillReminders() {
        List<ReminderPlan> plans=ReminderService.items(host);
        reminderBox.removeAllViews();
        reminderBox.setVisibility(plans.isEmpty()?View.GONE:View.VISIBLE);
        if (plans.isEmpty()) return;
        int count=0;
        for (ReminderPlan r:plans) if (r.eligible) count++;
        LinearLayout heading=row();
        heading.addView(text("生活提醒",15,INK,true),weight());
        heading.addView(text(expanded?"收起  ⌃":count==0?"查看全部  ⌄":count+" 项临近或到期  ⌄",13,MUTED,false));
        heading.setOnClickListener(v->{ expanded=!expanded; fillReminders(); });
        heading.setMinimumHeight(dp(32));
        reminderBox.addView(heading);
        for (ReminderPlan r:plans) {
            if (!expanded && !r.eligible) continue;
            int color=new int[]{GREEN,0xff966606,0xffb94a12,0xffae363a}[r.urgency];
            LinearLayout line=row();
            line.setMinimumHeight(dp(33));
            line.addView(text("●  "+r.title,14,color,true),weight());
            line.addView(text(r.status,13,color,false));
            reminderBox.addView(line);
        }
        android.app.NotificationManager manager=host.getSystemService(android.app.NotificationManager.class);
        android.app.NotificationChannel channel=manager.getNotificationChannel("life_reminders");
        if (!manager.areNotificationsEnabled() || (channel!=null && channel.getImportance()==0)) {
            reminderBox.addView(button("开启生活提醒通知",()->host.startActivity(
                new android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,host.getPackageName()))));
        }
    }

    private void pickMonth(YearMonth now) {
        List<YearMonth> months=new ArrayList<>();
        months.add(now);
        for (CheckinBook.Entry e:book.entries) {
            if (all && !CheckinCalendar.visible(e.name)) continue;
            YearMonth m=YearMonth.from(e.at);
            if (!m.isAfter(now) && !months.contains(m)) months.add(m);
        }
        String[] names=new String[months.size()];
        for (int i=0;i<names.length;i++) names[i]=MONTH.format(months.get(i));
        new AlertDialog.Builder(host).setTitle("有记录的月份").setItems(names,(d,i)->{
            if (all) calendarMonth=months.get(i); else month=months.get(i);
            render();
        }).show();
    }

    private void sleep(LocalDate start,LocalDate end) {
        SleepLog.Summary s=book.sleep.summary(start,end);
        LinearLayout box=card();
        LinearLayout heading=row();
        heading.addView(text("平均睡眠",15,INK,true),weight());
        heading.addView(text("完整记录 "+s.count+" / "+s.days.size()+" 晚",13,MUTED,false));
        box.addView(heading);
        box.addView(text(s.count==0?"暂无完整睡眠记录":s.average(),s.count==0?18:29,INK,true));
        LinearLayout stats=row();
        stats.setPadding(0,dp(8),0,dp(4));
        stats.addView(text("● 入睡  "+s.meanTime(s.beds),14,SleepBar.BED,true),weight());
        stats.addView(text("● 起床  "+s.meanTime(s.wakes),14,SleepBar.WAKE,true),weight());
        box.addView(stats);
        box.addView(text(DAY.format(start)+" – "+DAY.format(end)+"  ·  按起床日统计",12,MUTED,false));
        LinearLayout plot=card();
        plot.addView(text("睡眠时段",16,INK,true));
        plot.addView(chartRow(s,null));
        for (SleepLog.Night n:s.days) plot.addView(chartRow(s,n));
        TextView note=text("单点表示仅有一条打卡。点日期查看原始记录。",12,MUTED,false);
        note.setPadding(0,dp(10),0,0);
        plot.addView(note);
    }

    private View chartRow(SleepLog.Summary s,SleepLog.Night n) {
        LinearLayout line=row();
        int color=n==null || n.marks.isEmpty()?MUTED:INK;
        line.addView(text(n==null?"日期":DAY.format(n.day),12,color,false),new LinearLayout.LayoutParams(dp(43),-2));
        line.addView(new SleepBar(host,s,n),new LinearLayout.LayoutParams(0,dp(n==null?30:44),1));
        if (n!=null && n.marks.size()==1) color=n.bed==null?SleepBar.WAKE:SleepBar.BED;
        String valueText=n==null?"时长":n.label();
        if (n!=null && n.marks.size()==1) valueText=(n.bed==null?"起 ":"睡 ")+valueText;
        TextView value=text(valueText,12,color,n!=null && n.paired());
        value.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        line.addView(value,new LinearLayout.LayoutParams(dp(66),-2));
        if (n!=null && !n.marks.isEmpty()) {
            StringBuilder detail=new StringBuilder();
            if (n.paired()) detail.append("睡眠  ").append(n.label()).append("\n\n");
            if (n.ambiguous()) detail.append("打卡重复或顺序异常，未计入平均值。\n\n");
            for (int i=n.marks.size()-1;i>=0;i--) {
                SleepLog.Mark mark=n.marks.get(i);
                detail.append(mark.bed?"入睡  ":"起床  ").append(WHEN.format(mark.at));
                if (!mark.note.isEmpty()) detail.append("  ·  ").append(mark.note);
                detail.append("\n");
            }
            if (n.marks.size()==1) detail.append(n.bed==null?"缺少入睡记录":"暂无起床记录");
            String title=FULL.format(n.day);
            line.setContentDescription(title+" "+detail);
            line.setFocusable(true);
            line.setOnClickListener(v->details(title,detail.toString().trim()));
        }
        return line;
    }

    private static int color(String name) {
        switch(name) {
            case "健身": return 0xffcb5a22;
            case "跑步": return 0xff138264;
            case "修心": return 0xff5758bd;
            case "换床单": return 0xffaf4278;
            case "剪脚指甲": return 0xff2275a8;
            default: return new int[]{0xff9b7111,0xff426a74,0xffa84147,0xff765394}[name.hashCode()&3];
        }
    }

    private void calendar(LocalDate today) {
        YearMonth now=YearMonth.from(today);
        if (calendarMonth==null || calendarMonth.isAfter(now)) calendarMonth=now;
        Set<String> hidden=host.getPreferences(Activity.MODE_PRIVATE).getStringSet(prefKey,Collections.emptySet());
        CheckinCalendar data=new CheckinCalendar(book,calendarMonth,LocalDateTime.now(UsageStore.REPORT_ZONE),hidden);
        // Filtering changes only dots and row states. Keep the scroll view and row heights intact.
        List<Runnable> updates=new ArrayList<>();
        Runnable apply=()->{
            host.getPreferences(Activity.MODE_PRIVATE).edit().putStringSet(prefKey,new HashSet<>(data.hidden)).apply();
            for (Runnable update:updates) update.run();
        };
        LinearLayout header=row();
        body.addView(header);
        header.addView(button("‹",()->changeMonth(-1)),new LinearLayout.LayoutParams(dp(40),-2));
        header.getChildAt(0).setContentDescription("上个月");
        header.addView(button(MONTH.format(calendarMonth)+" ▾",()->pickMonth(now)),weight());
        TextView next=button("›",()->changeMonth(1));
        next.setContentDescription("下个月");
        if (calendarMonth.equals(now)) next.setVisibility(View.INVISIBLE);
        header.addView(next,new LinearLayout.LayoutParams(dp(40),-2));
        header.addView(button("今天",()->{ calendarMonth=now; render(); }),new LinearLayout.LayoutParams(dp(48),-2));

        LinearLayout grid=new MonthGrid();
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setBackground(fill(Color.WHITE,18));
        grid.setPadding(dp(5),dp(8),dp(5),dp(8));
        body.addView(grid);
        LinearLayout titles=row();
        grid.addView(titles);
        for (String name:new String[]{"一","二","三","四","五","六","日"}) {
            TextView title=text(name,12,MUTED,false);
            title.setGravity(Gravity.CENTER);
            titles.addView(title,new LinearLayout.LayoutParams(0,dp(28),1));
        }
        for (int w=0;w<data.weeks;w++) {
            LinearLayout week=row();
            grid.addView(week);
            for (int i=0;i<7;i++) {
                int day=w*7+i-data.offset+1;
                View cell=day<1 || day>calendarMonth.lengthOfMonth() ? new View(host)
                        : dayCell(calendarMonth.atDay(day),today,data,updates);
                week.addView(cell,new LinearLayout.LayoutParams(0,dp(49),1));
            }
        }
        LinearLayout stats=card();
        if (!data.types.isEmpty()) {
            LinearLayout options=row();
            stats.addView(options);
            TextView count=text("",13,MUTED,false);
            options.addView(count,weight());
            options.addView(button("全选",()->{ data.setAll(true); apply.run(); }),new LinearLayout.LayoutParams(dp(56),-2));
            options.addView(button("全不选",()->{ data.setAll(false); apply.run(); }),new LinearLayout.LayoutParams(dp(64),-2));
            updates.add(()->count.setText("已选 "+(data.types.size()-data.hidden.size())+" / "+data.types.size()));
        }
        LinearLayout columns=row();
        stats.addView(columns);
        columns.addView(text("打卡类型",13,MUTED,false),weight());
        columns.addView(centered("当月",12,MUTED),new LinearLayout.LayoutParams(dp(43),-2));
        TextView recent=text("最近一次",13,MUTED,false);
        recent.setGravity(Gravity.END);
        columns.addView(recent,new LinearLayout.LayoutParams(dp(122),-2));
        if (data.types.isEmpty()) stats.addView(text("暂无打卡记录",14,MUTED,false));
        for (CheckinCalendar.Type type:data.types.values()) {
            LinearLayout line=row();
            line.setMinimumHeight(dp(55));
            stats.addView(line);
            TextView name=text("",14,MUTED,true);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            line.addView(name,weight());
            line.addView(centered(type.count+"次",13,INK),new LinearLayout.LayoutParams(dp(43),-2));
            LinearLayout last=column();
            last.setGravity(Gravity.END);
            last.addView(text((type.last.getYear()==today.getYear()?WHEN:LONG_TIME).format(type.last),13,INK,false));
            last.addView(text(type.elapsed(today),12,MUTED,false));
            line.addView(last,new LinearLayout.LayoutParams(dp(122),-2));
            line.setFocusable(true);
            updates.add(()->{
                boolean active=!data.hidden.contains(type.name);
                line.setSelected(active);
                name.setText((active?"●  ":"○  ")+type.name);
                name.setTextColor(active?color(type.name):MUTED);
            });
            line.setOnClickListener(v->{ data.toggle(type.name); apply.run(); });
            last.setFocusable(true);
            last.setContentDescription("查看"+type.name+"最近一次记录，"+FULL.format(type.last)+" "+SleepLog.CLOCK.format(type.last));
            last.setOnClickListener(v->showEntry(type.latest));
        }
        if (!data.types.isEmpty()) stats.addView(text("点类型切换显示，点时间看详情",12,MUTED,false));
        for (Runnable update:updates) update.run();
    }

    private TextView centered(String label,int size,int color) {
        TextView t=text(label,size,color,false);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private View dayCell(LocalDate date,LocalDate today,CheckinCalendar data,List<Runnable> updates) {
        LinearLayout cell=column();
        cell.setGravity(Gravity.CENTER);
        boolean current=date.equals(today);
        TextView number=centered(String.valueOf(date.getDayOfMonth()),14,
                current?Color.WHITE:date.isAfter(today)?0xffb7c3bc:INK);
        if (current) number.setBackground(fill(GREEN,15));
        cell.addView(number,new LinearLayout.LayoutParams(dp(27),dp(27)));
        LinearLayout marks=row();
        marks.setGravity(Gravity.CENTER);
        cell.addView(marks,new LinearLayout.LayoutParams(-1,dp(14)));
        updates.add(()->{
            List<String> names=data.marks(date);
            drawMarks(marks,names);
            cell.setContentDescription(FULL.format(date)+" "+String.join("、",names));
            cell.setFocusable(!names.isEmpty());
            cell.setClickable(!names.isEmpty());
        });
        cell.setOnClickListener(v->showDay(date,data.entries(date)));
        return cell;
    }

    private void drawMarks(LinearLayout marks,List<String> names) {
        marks.removeAllViews();
        for (String name:names) {
            if (marks.getChildCount()==3 && names.size()>4) {
                marks.addView(centered("+",11,MUTED));
                break;
            }
            View dot=new View(host);
            dot.setBackground(fill(color(name),4));
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(6),dp(6));
            p.setMargins(dp(1),0,dp(1),0);
            marks.addView(dot,p);
        }
    }

    private void showDay(LocalDate date,List<CheckinBook.Entry> entries) {
        if (entries.isEmpty()) return;
        if (entries.size()==1) { showEntry(entries.get(0)); return; }
        String[] labels=new String[entries.size()];
        for (int i=0;i<labels.length;i++) {
            CheckinBook.Entry e=entries.get(i);
            labels[i]=SleepLog.CLOCK.format(e.at)+"    "+e.name;
        }
        new AlertDialog.Builder(host).setTitle(FULL.format(date)).setItems(labels,(d,i)->showEntry(entries.get(i))).show();
    }

    private void showEntry(CheckinBook.Entry e) {
        String when=LONG_TIME.format(e.at);
        details(e.name,when+(e.detail.isEmpty()?"":"\n\n"+e.detail));
    }

    private void changeMonth(int delta) {
        YearMonth target=calendarMonth.plusMonths(delta);
        if (!target.isAfter(YearMonth.now(UsageStore.REPORT_ZONE))) {
            calendarMonth=target;
            render();
        }
    }

    private final class MonthGrid extends LinearLayout {
        private float startX,startY;
        MonthGrid() { super(host); }
        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (e.getActionMasked()==MotionEvent.ACTION_DOWN) {
                startX=e.getX();
                startY=e.getY();
            }
            return e.getActionMasked()==MotionEvent.ACTION_MOVE && horizontal(e,16);
        }
        private boolean horizontal(MotionEvent e,int distance) {
            float x=Math.abs(e.getX()-startX);
            return x>dp(distance) && x>1.5f*Math.abs(e.getY()-startY);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked()==MotionEvent.ACTION_UP && horizontal(e,48)) {
                int delta=e.getX()>startX?-1:1;
                post(()->{ if (book!=null && all && isAttachedToWindow()) changeMonth(delta); });
            }
            return true;
        }
    }

    private void details(String title,String detail) {
        new AlertDialog.Builder(host).setTitle(title).setMessage(detail).setPositiveButton("关闭",null).show();
    }

    private void choice(LinearLayout line,String name,boolean selected,Runnable action) {
        TextView t=button(name,action);
        t.setSelected(selected);
        if (!selected) { t.setTypeface(null,Typeface.NORMAL); t.setTextColor(MUTED); }
        if (selected) t.setBackground(fill(TINT,12));
        line.addView(t,weight());
    }

    private LinearLayout card() {
        LinearLayout box=column();
        box.setPadding(dp(14),dp(14),dp(14),dp(14));
        box.setBackground(fill(Color.WHITE,18));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.topMargin=dp(9);
        body.addView(box,p);
        return box;
    }
    private LinearLayout row() {
        LinearLayout line=new LinearLayout(host);
        line.setGravity(Gravity.CENTER_VERTICAL);
        return line;
    }
    private LinearLayout column() {
        LinearLayout col=new LinearLayout(host);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0,-2,1); }
    private TextView text(String title,int size,int color,boolean bold) {
        TextView t=new TextView(host);
        t.setText(title);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(null,Typeface.BOLD);
        return t;
    }
    private TextView button(String title,Runnable task) {
        TextView t=text(title,14,GREEN,true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(44));
        t.setFocusable(true);
        t.setOnClickListener(v->task.run());
        return t;
    }
    private GradientDrawable fill(int color,int radius) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    private int dp(int n) { return Math.round(n*host.getResources().getDisplayMetrics().density); }
}
