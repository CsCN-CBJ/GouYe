package com.gouye.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.gouye.app.sync.GouyeSync;
import com.gouye.app.usage.UsageStore;
import java.time.LocalDate;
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
    private boolean all;
    private int period=7;
    private YearMonth month;
    private String filter;
    private LinearLayout body;

    CheckinPage(Activity host, Bundle state, Runnable reload, Runnable login) {
        this.host=host;
        this.reload=reload;
        this.login=login;
        if (state!=null) {
            all=state.getBoolean("allChecks");
            period=state.getInt("checkPeriod",7);
            if (state.containsKey("checkMonth")) month=YearMonth.parse(state.getString("checkMonth"));
            filter=state.getString("checkFilter");
        }
    }

    void save(Bundle state) {
        state.putBoolean("allChecks",all);
        state.putInt("checkPeriod",period);
        if (month!=null) state.putString("checkMonth",month.toString());
        state.putString("checkFilter",filter);
    }

    void clear() { book=null; body=null; root=null; filter=null; }

    void show(FrameLayout root,GouyeSync sync,ExecutorService worker,BooleanSupplier current) {
        this.root=root;
        book=null;
        if (!sync.isSignedIn()) { message("登录后查看打卡","登录 GouYe",login); return; }
        String scope=sync.logScope();
        message("正在读取打卡记录…",null,null);
        worker.execute(() -> {
            try {
                CheckinBook result=new CheckinBook(sync.readCheckins(),UsageStore.REPORT_ZONE);
                host.runOnUiThread(() -> {
                    if (!current.getAsBoolean()) return;
                    if (!sync.isSignedIn() || !scope.equals(sync.logScope())) { reload.run(); return; }
                    book=result;
                    if (filter!=null && !book.types.contains(filter)) filter=null;
                    render();
                });
            } catch (Exception failure) {
                host.runOnUiThread(() -> {
                    if (!current.getAsBoolean()) return;
                    if (sync.isSignedIn()) message("无法读取打卡记录","重试",reload);
                    else message("请重新登录","登录 GouYe",login);
                });
            }
        });
    }

    private void begin() {
        root.removeAllViews();
        ScrollView scroll=new ScrollView(host);
        body=column();
        body.setPadding(dp(14),0,dp(14),dp(22));
        scroll.addView(body);
        root.addView(scroll);
    }

    private void message(String title,String label,Runnable task) {
        begin();
        LinearLayout box=card();
        box.addView(text(title,16,INK,true));
        if (task!=null) box.addView(button(label,task));
    }

    private void render() {
        begin();
        LinearLayout tabs=row();
        tabs.setBackground(fill(Color.WHITE,15));
        tabs.setPadding(dp(4),dp(4),dp(4),dp(4));
        body.addView(tabs);
        choice(tabs,"睡眠",!all,()->{ all=false; render(); });
        choice(tabs,"全部打卡",all,()->{ all=true; render(); });
        LocalDate today=LocalDate.now(UsageStore.REPORT_ZONE);
        YearMonth now=YearMonth.from(today);
        if (month==null || month.isAfter(now)) month=now;
        LinearLayout ranges=row();
        body.addView(ranges);
        for (int days:new int[]{7,30,0}) {
            choice(ranges,days==0?"按月":"近"+days+"天",period==days,()->{ period=days; render(); });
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
        if (all) list(start,end);
        else sleep(start,end);
    }

    private void pickMonth(YearMonth now) {
        List<YearMonth> months=new ArrayList<>();
        months.add(now);
        for (CheckinBook.Entry e:book.entries) {
            YearMonth m=YearMonth.from(e.at);
            if (!m.isAfter(now) && !months.contains(m)) months.add(m);
        }
        String[] names=new String[months.size()];
        for (int i=0;i<names.length;i++) names[i]=MONTH.format(months.get(i));
        new AlertDialog.Builder(host).setTitle("有记录的月份").setItems(names,(d,i)->{
            month=months.get(i); render();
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

    private void list(LocalDate start,LocalDate end) {
        LinearLayout heading=row();
        heading.addView(text(DAY.format(start)+" – "+DAY.format(end),14,MUTED,false),weight());
        heading.addView(button((filter==null?"全部类型":filter)+" ▾",this::pickType));
        body.addView(heading);
        LocalDate previous=null;
        LinearLayout group=null;
        for (CheckinBook.Entry e:book.entries) {
            LocalDate day=e.at.toLocalDate();
            if (day.isBefore(start) || day.isAfter(end) || (filter!=null && !filter.equals(e.name))) continue;
            if (!day.equals(previous)) {
                group=card();
                group.addView(text(FULL.format(day),14,INK,true));
                previous=day;
            }
            LinearLayout line=row();
            line.setMinimumHeight(dp(46));
            line.addView(text(SleepLog.CLOCK.format(e.at),13,MUTED,false),new LinearLayout.LayoutParams(dp(48),-2));
            TextView tag=text("● "+e.name,14,color(e.name),true);
            tag.setPadding(0,0,dp(10),0);
            tag.setMaxWidth(dp(118));
            line.addView(tag);
            TextView summary=text(e.summary,13,MUTED,false);
            summary.setSingleLine();
            summary.setEllipsize(TextUtils.TruncateAt.END);
            line.addView(summary,weight());
            if (!e.detail.isEmpty()) {
                line.addView(text(" ›",17,MUTED,false));
                line.setFocusable(true);
                line.setOnClickListener(v->details(e.name+"  "+WHEN.format(e.at),e.detail));
            }
            group.addView(line);
        }
        if (previous==null) card().addView(text("这段时间没有相关打卡",14,MUTED,false));
    }

    private int color(String name) {
        switch(name) {
            case "睡觉": return SleepBar.BED;
            case "起床": return SleepBar.WAKE;
            case "健身": return 0xffac5228;
            case "跑步": return 0xff346697;
            case "下班": return 0xff805399;
            default: return new int[]{0xff856615,0xff40695d,0xffa04161,0xff506675}[name.hashCode()&3];
        }
    }

    private void pickType() {
        List<String> items=new ArrayList<>(book.types);
        items.add(0,"全部类型");
        new AlertDialog.Builder(host).setTitle("打卡类型").setItems(items.toArray(new String[0]),(d,i)->{
            filter=i==0?null:items.get(i); render();
        }).show();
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
