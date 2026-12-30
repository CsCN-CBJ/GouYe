package com.gouye.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.gouye.app.sync.GouyeSync;
import com.gouye.app.usage.UsageStore;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;
import static com.gouye.app.AssetBook.*;

final class AssetPage {
    private static final int INK=0xff173d33, GREEN=0xff20664e, MUTED=0xff60766b,
            WHITE=Color.WHITE, TINT=0xffe5efe8, RULE=0xffe1ebe4;
    private static final int[] MONTHS={1,3,12,0};
    private static final String[] RANGES={"近1月","近3月","近1年","全部"};
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("M月d日");
    private final Activity host;
    private final Runnable reload, login;
    private FrameLayout container;
    private TextView title;
    private Button back, action;
    private LinearLayout body, header, table;
    private AssetBook book;
    private List<Day> days;
    private String currency, category, accountName;
    private Integer account;
    private boolean accounts, lifetime;
    private int range=1;
    private LocalDate selected;
    private String owner;

    AssetPage(Activity host, Bundle saved, Runnable reload, Runnable login) {
        this.host=host;
        this.reload=reload;
        this.login=login;
        if (saved==null) {
            range=host.getPreferences(Activity.MODE_PRIVATE).getInt("assetRange",1);
            lifetime=host.getPreferences(Activity.MODE_PRIVATE).getBoolean("assetLifetime",false);
        } else {
            range=saved.getInt("assetRange",1);
            lifetime=saved.getBoolean("assetLifetime");
            currency=saved.getString("assetCurrency");
            String date=saved.getString("assetDate");
            if (date!=null) selected=LocalDate.parse(date);
        }
    }
    void save(Bundle out) {
        out.putInt("assetRange",range);
        out.putBoolean("assetLifetime",lifetime);
        out.putString("assetCurrency",currency);
        if (selected!=null) out.putString("assetDate",selected.toString());
    }
    private void resetDetail() { account=null; accounts=false; category=null; accountName=null; }
    void clear(boolean keepLocation) {
        book=null; days=null; header=null; table=null; body=null;
        if (!keepLocation) resetDetail();
    }
    void home() { resetDetail(); if (book!=null) render(); else reload.run(); }
    void openAccounts() { if (book!=null && !days.isEmpty()) { accounts=true; render(); } }
    boolean back() {
        if (book==null) return false;
        if (account!=null) {
            account=null;
            if (category!=null && days.stream().noneMatch(d->d.date.equals(selected) && d.groups.containsKey(category)))
                resetDetail();
        }
        else if (accounts || category!=null) resetDetail();
        else return false;
        render();
        return true;
    }

    void show(FrameLayout container, TextView title, Button back, Button action,
              GouyeSync sync, ExecutorService worker, BooleanSupplier current) {
        this.container=container;
        this.title=title;
        this.back=back;
        this.action=action;
        String scope=sync.logScope();
        if (!sync.isSignedIn() || (owner!=null && !scope.equals(owner))) {
            clear(false);
            currency=null;
            selected=null;
        }
        owner=scope;
        if (book==null) {
            title.setTextSize(24);
            title.setText(AppNavigation.Page.ASSETS.label);
            back.setVisibility(View.GONE);
            action.setVisibility(View.GONE);
            if (!sync.isSignedIn()) {
                message("登录后查看资产","使用 GouYe 账号查看已确认的资产记录。","登录 GouYe",login);
                return;
            }
            message("正在读取资产记录…",null,null,null);
        }
        worker.execute(() -> {
            try {
                AssetBook result=new AssetBook(sync.readAssets());
                host.runOnUiThread(() -> {
                    if (!current.getAsBoolean()) return;
                    if (!sync.isSignedIn() || !scope.equals(sync.logScope())) { reload.run(); return; }
                    bind(result);
                });
            } catch (Exception failure) {
                host.runOnUiThread(() -> {
                    if (!current.getAsBoolean()) return;
                    if (!sync.isSignedIn() || !scope.equals(sync.logScope())) { reload.run(); return; }
                    if (book!=null) Toast.makeText(host,"刷新失败，已保留原资产记录",Toast.LENGTH_SHORT).show();
                    else message("暂时无法读取资产","请检查网络连接后重试。","重试",reload);
                });
            }
        });
    }

    void bind(AssetBook result) {
        if (result.history.isEmpty()) {
            clear(false);
            title.setText(AppNavigation.Page.ASSETS.label);
            back.setVisibility(View.GONE);
            action.setVisibility(View.GONE);
            message("还没有资产记录","通过 QQ 确认首份资产快照后，在这里查看。","刷新",reload);
            return;
        }
        book=result;
        if (!book.history.containsKey(currency))
            currency=book.history.containsKey("CNY")?"CNY":book.history.keySet().iterator().next();
        render();
    }

    private void message(String heading,String hint,String label,Runnable task) {
        begin();
        LinearLayout box=card();
        box.addView(text(heading,18,INK,true));
        if (hint!=null) add(box,text(hint,14,MUTED,false),9);
        if (task!=null) add(box,button(label,task),12);
    }
    private void begin() {
        if (body!=null) { body.removeAllViews(); return; }
        container.removeAllViews();
        ScrollView scroll=new ScrollView(host);
        body=column();
        body.setPadding(dp(15),0,dp(15),dp(18));
        scroll.addView(body);
        container.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
    }

    private void render() {
        begin();
        days=book.range(currency,MONTHS[range],LocalDate.now(UsageStore.REPORT_ZONE));
        // A refreshed snapshot may no longer contain the previously opened category or account.
        if (account!=null && days.stream().noneMatch(d->d.accounts.containsKey(account))) resetDetail();
        if (account==null && category!=null && days.stream().noneMatch(d->d.date.equals(selected) && d.groups.containsKey(category))) resetDetail();
        boolean detail=accounts || category!=null || account!=null;
        title.setText(account!=null ? accountName : category!=null ? category : accounts ? "账户明细" : "资产");
        title.setMaxLines(2);
        title.setTextSize(account!=null ? 19 : 24);
        back.setContentDescription("返回上一页");
        back.setVisibility(detail ? View.VISIBLE : View.GONE);
        action.setText("账户明细 ›");
        action.setVisibility(!detail && !days.isEmpty()?View.VISIBLE:View.GONE);
        if (!detail || account!=null) periods();
        if (days.isEmpty()) {
            LinearLayout empty=card();
            empty.addView(text("这段时间没有核对记录",16,INK,true));
            add(empty,button("查看全部",()->changeRange(3)),8);
            if (book.history.size()>1) add(empty,button("切换币种",this::chooseCurrency),4);
            add(empty,button("刷新",reload),4);
            return;
        }
        int index=days.size()-1;
        for (int i=0;i<days.size();i++) if (days.get(i).date.equals(selected)) index=i;
        selected=days.get(index).date;
        if (account==null && detail) {
            listAccounts(days.get(index));
            return;
        }
        LinearLayout main=card();
        header=column();
        main.addView(header);
        int points=0;
        for (Day d : days) if (d.value(account)!=null) points++;
        if (days.size()>1 && points>0) {
            AssetChart chart=new AssetChart(host,days,book.colors,account,index,this::select);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,dp(175));
            params.topMargin=dp(8);
            main.addView(chart,params);
            if (points<days.size()) add(main,text("缺少完整记录的日期不连线",12,MUTED,false),4);
        } else if (points==1) {
            add(main,text("当前仅有一期记录，下一期可查看趋势",12,MUTED,false),12);
        }
        table=card();
        select(index);
        LinearLayout footer=row();
        if (book.history.size()>1 && account==null) {
            footer.addView(button(currency+"  ⌄",this::chooseCurrency));
        }
        footer.addView(new View(host),weight(1));
        if (account==null) footer.addView(button("刷新数据",reload));
        body.addView(footer);
    }

    private void chooseCurrency() {
        List<String> options=new ArrayList<>(book.history.keySet());
        choose("选择币种",options,i->{
            resetDetail();
            currency=options.get(i);
            selected=null;
            render();
        });
    }

    private void changeRange(int index) {
        if (range==index) return;
        range=index;
        selected=null;
        host.getPreferences(Activity.MODE_PRIVATE).edit().putInt("assetRange",range).apply();
        render();
    }

    private void periods() {
        LinearLayout strip=row();
        strip.setBackground(shape(TINT,16));
        strip.setPadding(dp(3),dp(3),dp(3),dp(3));
        for (int i=0;i<RANGES.length;i++) {
            int k=i;
            TextView b=button(RANGES[i],()->changeRange(k));
            b.setSelected(i==range);
            b.setTextColor(i==range ? GREEN : MUTED);
            if (i==range) b.setBackground(shape(WHITE,13));
            fit(b,14);
            strip.addView(b,weight(1));
        }
        body.addView(strip);
    }

    private void select(int i) {
        Day day=days.get(i);
        selected=day.date;
        header.removeAllViews();
        table.removeAllViews();
        LinearLayout top=row(), totals=column();
        Account a=account==null ? null : day.accounts.get(account);
        String what=account!=null ? "余额" : day.complete ? "总资产" : "已核实小计";
        TextView stamp=text(what+"（"+day.unit()+"） · "+day.date.toString()+(days.size()>1?"  ⌄":""),13,MUTED,true);
        if (days.size()>1) {
            stamp.setMinHeight(dp(32));
            stamp.setOnClickListener(v->{
                List<String> dates=new ArrayList<>();
                for (int j=days.size()-1;j>=0;j--) dates.add(days.get(j).date.toString());
                choose("核对日期",dates,k->{ selected=days.get(days.size()-1-k).date; render(); });
            });
        }
        totals.addView(stamp);
        BigDecimal amount=account==null ? day.amount : day.value(account);
        TextView cash=text(money(amount),32,INK,true);
        fit(cash,32);
        totals.addView(cash,new LinearLayout.LayoutParams(-1,dp(46)));
        if (account!=null) {
            totals.addView(text(amount==null?"当期没有余额记录":"账户余额 · "+RANGES[range],13,MUTED,false));
        } else if (day.change!=null) {
            totals.addView(text("较 "+DATE.format(day.baseline)+"（"+day.interval+" 天前） "+signed(day.change),13,GREEN,true));
        } else {
            totals.addView(text(day.complete ? day.accounts.size()+" 个账户"+(days.size()>1?" · 暂无可比记录":"") : "未更新  "+String.join("、",day.missing),13,MUTED,false));
        }
        top.addView(totals,weight(1));
        if (account==null && amount!=null && amount.signum()>0) {
            AssetChart.Ring ring=new AssetChart.Ring(host,book.colors);
            ring.bind(day);
            int s=dp(host.getResources().getConfiguration().screenWidthDp<360?62:78);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(s,s);
            params.leftMargin=dp(8);
            top.addView(ring,params);
        }
        header.addView(top);
        BigDecimal debt=account==null?day.debt:a==null?null:a.liability;
        if (debt!=null) {
            BigDecimal net=account==null?day.net:amount==null?null:amount.subtract(debt);
            add(header,text("已知负债 "+money(debt)+(net==null?"":"   扣除后 "+money(net)),13,MUTED,false),8);
        }
        if (account==null) composition(day);
        else accountInfo(a,day);
    }

    private void composition(Day day) {
        LinearLayout heading=row();
        heading.addView(text("资产构成",18,INK,true),weight(1));
        LinearLayout options=row();
        options.setBackground(shape(TINT,11));
        options.setPadding(dp(2),dp(2),dp(2),dp(2));
        for (String option : new String[]{"持仓","累计"}) {
            boolean mode="累计".equals(option);
            TextView item=button(option,()->{
                if (lifetime==mode) return;
                lifetime=mode;
                host.getPreferences(Activity.MODE_PRIVATE).edit().putBoolean("assetLifetime",mode).apply();
                table.removeAllViews();
                composition(day);
            });
            item.setTextSize(13);
            item.setMinHeight(dp(34));
            item.setSelected(mode==lifetime);
            item.setTextColor(mode==lifetime?GREEN:MUTED);
            if (mode==lifetime) item.setBackground(shape(WHITE,9));
            options.addView(item,new LinearLayout.LayoutParams(dp(53),-2));
        }
        heading.addView(options);
        table.addView(heading);
        LinearLayout fields=row();
        fields.setMinimumHeight(dp(37));
        fields.addView(text("分类",12,MUTED,false),weight(28));
        numeric(fields,"金额（"+day.unit()+"）",28,12,MUTED);
        numeric(fields,"占比",19,12,MUTED);
        numeric(fields,lifetime?"累计盈亏":"持仓盈亏",25,12,MUTED);
        table.addView(fields);
        divider(table);
        BigDecimal sum=null;
        boolean incomplete=false;
        for (Map.Entry<String,Integer> e:book.colors.entrySet()) {
            String name=e.getKey();
            Category g=day.groups.get(name);
            if (g==null) continue;
            BigDecimal profit=g.profit(lifetime);
            boolean partial=g.partial(lifetime);
            if (profit!=null) sum=sum==null?profit:sum.add(profit);
            incomplete |= partial || profit==null;
            LinearLayout line=amountLine(name,g.amount,day.amount,profit,e.getValue(),partial);
            line.setOnClickListener(v->{ category=name; render(); });
            table.addView(line);
        }
        divider(table);
        table.addView(amountLine(day.complete?"合计":"小计",day.amount,day.amount,sum,null,incomplete));
        if (incomplete || sum==null) {
            add(table,text("* 仅含已知盈亏，— 表示未提供",12,MUTED,false),5);
        }
    }

    private LinearLayout amountLine(String name,BigDecimal amount,BigDecimal total,BigDecimal profit,
                                    Integer color,boolean partial) {
        LinearLayout line=row();
        line.setMinimumHeight(dp(41));
        LinearLayout leading=row();
        if (color!=null) {
            View chip=new View(host);
            chip.setBackground(shape(color,3));
            LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(dp(9),dp(9));
            size.rightMargin=dp(5);
            leading.addView(chip,size);
        }
        TextView title=text(name,14,INK,true);
        title.setPadding(0,dp(5),0,dp(5));
        if (name.length()<=4) fit(title,14);
        else title.setMaxLines(3);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        leading.addView(title,weight(1));
        line.addView(leading,weight(28));
        numeric(line,money(amount),28,14,INK);
        numeric(line,percent(amount,total),19,13,MUTED);
        numeric(line,signed(profit)+(profit!=null && partial?"*":""),25,14,profitColor(profit));
        return line;
    }

    private void listAccounts(Day d) {
        LinearLayout list=card();
        TextView when=text(d.date+"   ·   "+d.unit(),14,MUTED,true);
        when.setPadding(0,0,0,dp(10));
        list.addView(when);
        boolean filtered=category!=null;
        if (filtered) {
            TextView categoryTotal=text("分类金额  "+money(d.groups.get(category).amount),20,INK,true);
            categoryTotal.setPadding(0,0,0,dp(12));
            list.addView(categoryTotal);
        }
        List<Account> rows=new ArrayList<>(d.accounts.values());
        if (filtered) rows.removeIf(a->!a.parts.containsKey(category));
        rows.sort((a,b)->{
            BigDecimal first=filtered?a.parts.get(category).amount:a.amount;
            BigDecimal second=filtered?b.parts.get(category).amount:b.amount;
            if (first==null) return second==null?0:1;
            return second==null?-1:second.compareTo(first);
        });
        for (Account a:rows) {
            divider(list);
            Values v=filtered?a.parts.get(category):a;
            LinearLayout item=column();
            item.setPadding(0,dp(12),0,dp(12));
            item.setMinimumHeight(dp(52));
            item.addView(pair(a.name,money(v.amount)+"  ›",INK,15));
            BigDecimal profit=v.profit(lifetime);
            if (profit!=null) add(item,pair(lifetime?"累计盈亏":"持仓盈亏",signed(profit),profitColor(profit),13),4);
            item.setOnClickListener(view->{account=a.id; accountName=a.name; render();});
            list.addView(item);
        }
        if (!d.missing.isEmpty()) add(list,text("未更新  "+String.join("、",d.missing),13,MUTED,false),10);
        if (!filtered) {
            divider(list);
            add(list,pair(d.complete?"合计":"已核实小计",money(d.amount),INK,16),10);
        }
    }

    private void accountInfo(Account a,Day d) {
        table.addView(text("账户构成 · "+DATE.format(d.date),17,INK,true));
        if (a==null) { add(table,text("本期无记录",14,MUTED,false),10); return; }
        for (String name:book.colors.keySet()) {
            Values v=a.parts.get(name);
            if (v!=null) {
                LinearLayout entry=pair(name,money(v.amount),INK,15);
                entry.setPadding(0,0,0,dp(9));
                add(table,entry,12);
            }
        }
        divider(table);
        add(table,pair("账户持仓盈亏",signed(a.holding),profitColor(a.holding),14),8);
        add(table,pair("账户累计盈亏",signed(a.cumulative),profitColor(a.cumulative),14),8);
        if (!a.note.isEmpty()) add(table,text(a.note,13,MUTED,false),12);
    }

    private int profitColor(BigDecimal n) {
        return n==null || n.signum()==0 ? MUTED : n.signum()>0 ? 0xffb8412b : 0xff107157;
    }
    private LinearLayout pair(String label,String value,int color,int size) {
        LinearLayout row=row();
        row.addView(text(label,size,size>14?INK:MUTED,size>14),weight(52));
        numeric(row,value,48,size,color);
        return row;
    }
    private void choose(String heading,List<String> options,java.util.function.IntConsumer select) {
        new AlertDialog.Builder(host).setTitle(heading).setItems(options.toArray(new String[0]),
                (dialog,index)->select.accept(index)).show();
    }
    private LinearLayout card() {
        LinearLayout card=column();
        card.setBackground(shape(WHITE,20));
        int side=dp(host.getResources().getConfiguration().screenWidthDp<360?10:15);
        card.setPadding(side,dp(16),side,dp(15));
        add(body,card,12);
        return card;
    }
    private void divider(LinearLayout box) {
        View v=new View(host);
        v.setBackgroundColor(RULE);
        box.addView(v,new LinearLayout.LayoutParams(-1,dp(1)));
    }
    private void numeric(LinearLayout line,String value,int width,int size,int color) {
        TextView t=text(value,size,color,size>=14);
        t.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);
        t.setPadding(dp(2),0,0,0);
        fit(t,size);
        line.addView(t,new LinearLayout.LayoutParams(0,dp(size+9),width));
    }
    private void fit(TextView t,int size) {
        t.setMaxLines(1);
        t.setAutoSizeTextTypeUniformWithConfiguration(9,size,1,TypedValue.COMPLEX_UNIT_DIP);
    }
    private LinearLayout column() {
        LinearLayout col=new LinearLayout(host);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }
    private LinearLayout row() {
        LinearLayout line=new LinearLayout(host);
        line.setGravity(Gravity.CENTER_VERTICAL);
        return line;
    }
    private LinearLayout.LayoutParams weight(float n) { return new LinearLayout.LayoutParams(0,-2,n); }
    private TextView text(String value,int size,int color,boolean bold) {
        TextView t=new TextView(host);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) t.setTypeface(null,Typeface.BOLD);
        return t;
    }
    private TextView button(String name,Runnable task) {
        TextView t=text(name,14,GREEN,true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(43));
        t.setPadding(dp(6),0,dp(6),0);
        t.setOnClickListener(v->task.run());
        t.setFocusable(true);
        return t;
    }
    private void add(LinearLayout parent,View view,int gap) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.topMargin=dp(gap);
        parent.addView(view,p);
    }
    private GradientDrawable shape(int color,int r) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(r));
        return bg;
    }
    private int dp(int n) { return Math.round(host.getResources().getDisplayMetrics().density*n); }
}
