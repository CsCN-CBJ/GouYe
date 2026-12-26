package com.gouye.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import static com.gouye.app.AssetBook.*;

final class AssetChart extends View {
    private static final int INK = 0xff183e34;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M/d");
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Day> days;
    private final Map<String,Integer> colors;
    private final Integer account;
    private final IntConsumer onSelect;
    private int index;
    private float left, right, bottom, scale;
    private final float density;

    AssetChart(Context context, List<Day> days, Map<String,Integer> colors,
               Integer account, int index, IntConsumer onSelect) {
        super(context);
        this.days = days;
        this.colors = colors;
        this.account = account;
        this.index = index;
        this.onSelect = onSelect;
        density = getResources().getDisplayMetrics().density;
        setClickable(true);
        setContentDescription("资产趋势，横向滑动选择核对日期");
    }

    private float dp(float n) { return density*n; }
    private float x(int i) {
        long start = days.get(0).date.toEpochDay();
        long span = days.get(days.size()-1).date.toEpochDay()-start;
        return left + (right-left)*(days.get(i).date.toEpochDay()-start)/Math.max(1,span);
    }
    private float y(int i) { return bottom - scale*days.get(i).value(account).floatValue(); }
    private String tick(double n) {
        if (n==0) return "0";
        boolean wan = n>=10000;
        return BigDecimal.valueOf(wan ? n/10000 : n).setScale(2,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()+(wan?"万":"");
    }

    @Override protected void onDraw(Canvas c) {
        double max = 1;
        for (Day day : days) {
            BigDecimal n = day.value(account);
            if (n != null) max = Math.max(max,n.doubleValue());
        }
        double step = Math.pow(10,Math.floor(Math.log10(max/3)));
        double limit = 3*Math.ceil(max/(step*3))*step;
        pen.setTextSize(dp(11));
        pen.setStyle(Paint.Style.FILL);
        pen.setStrokeWidth(dp(0.8f));
        left = dp(10);
        for (int j=0; j<=3; j++) left = Math.max(left,pen.measureText(tick(limit*j/3))+dp(8));
        right = getWidth()-dp(5);
        bottom = getHeight()-dp(25);
        scale = (float)((bottom-dp(12))/limit);
        for (int j=0; j<=3; j++) {
            float y = bottom - (bottom-dp(12))*j/3;
            pen.setColor(0xffdee8e1);
            c.drawLine(left,y,right,y,pen);
            pen.setColor(0xff60766a);
            pen.setTextAlign(Paint.Align.RIGHT);
            c.drawText(tick(limit*j/3),left-dp(7),y+dp(4),pen);
        }
        float end = -1;
        for (int j=0; j<days.size(); j++) {
            String date = DATE.format(days.get(j).date);
            float w = pen.measureText(date);
            float start = Math.max(left,Math.min(x(j)-w/2,right-w));
            boolean last = j==days.size()-1;
            if (!last && (start<end || start+w>right-dp(43))) continue;
            pen.setTextAlign(Paint.Align.LEFT);
            pen.setColor(0xff60766a);
            c.drawText(date,start,getHeight()-dp(5),pen);
            end = start+w+dp(15);
        }
        // Break the outline at unverified totals instead of drawing a drop to the subtotal.
        for (int i=0; i<days.size();) {
            if (days.get(i).value(account)==null) { i++; continue; }
            int first=i++;
            while (i<days.size() && days.get(i).value(account)!=null) i++;
            segment(c,first,i-1);
        }
        pen.setColor(0x7735594b);
        pen.setStrokeWidth(dp(1));
        c.drawLine(x(index),dp(9),x(index),bottom,pen);
        if (days.get(index).value(account)!=null) {
            pen.setColor(0xffffffff);
            c.drawCircle(x(index),y(index),dp(5),pen);
            pen.setColor(INK);
            c.drawCircle(x(index),y(index),dp(3.5f),pen);
        }
    }

    private void segment(Canvas c,int start,int last) {
        pen.setStyle(Paint.Style.FILL);
        if (start==last) {
            pen.setColor(INK);
            c.drawCircle(x(start),y(start),dp(3),pen);
            return;
        }
        float[] levels = new float[last-start+1];
        java.util.Arrays.fill(levels,bottom);
        if (account == null) {
            for (Map.Entry<String,Integer> cat : colors.entrySet()) {
                Path path = new Path();
                path.moveTo(x(last),levels[last-start]);
                for (int i=last;i>=start;i--) path.lineTo(x(i),levels[i-start]);
                for (int i=start;i<=last;i++) {
                    Category group = days.get(i).groups.get(cat.getKey());
                    if (group != null) levels[i-start] -= scale*group.amount.floatValue();
                    path.lineTo(x(i),levels[i-start]);
                }
                path.close();
                pen.setColor(cat.getValue());
                c.drawPath(path,pen);
            }
        }
        Path outline = new Path();
        outline.moveTo(x(start),y(start));
        for (int i=start+1; i<=last; i++) outline.lineTo(x(i),y(i));
        if (account != null) {
            Path area = new Path(outline);
            area.lineTo(x(last),bottom);
            area.lineTo(x(start),bottom);
            area.close();
            pen.setColor(0xffceebe0);
            c.drawPath(area,pen);
        }
        pen.setColor(INK);
        pen.setStrokeWidth(dp(2));
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setStyle(Paint.Style.STROKE);
        c.drawPath(outline,pen);
        pen.setStyle(Paint.Style.FILL);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
            getParent().requestDisallowInterceptTouchEvent(false);
        if (action == MotionEvent.ACTION_CANCEL) return true;
        int closest=0;
        for (int i=1; i<days.size(); i++)
            if (Math.abs(x(i)-e.getX()) < Math.abs(x(closest)-e.getX())) closest=i;
        if (index!=closest) {
            index=closest;
            onSelect.accept(index);
            invalidate();
        }
        if (action == MotionEvent.ACTION_UP) performClick();
        return true;
    }
    @Override public boolean performClick() { super.performClick(); return true; }

    static final class Ring extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Day day;
        private final Map<String,Integer> colors;
        Ring(Context c,Map<String,Integer> colors) {
            super(c);
            this.colors=colors;
            paint.setStyle(Paint.Style.STROKE);
        }
        void bind(Day day) { this.day=day; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float size=Math.min(getWidth(),getHeight()), inset=size*.09f;
            paint.setStrokeWidth(inset*1.94f);
            paint.setColor(0xffe8f1ea);
            c.drawCircle(size/2,size/2,size/2-inset,paint);
            if (day==null || day.amount==null || day.amount.signum()==0) return;
            float start=-90;
            for (Map.Entry<String,Integer> cat : colors.entrySet()) {
                Category g=day.groups.get(cat.getKey());
                if (g==null) continue;
                float arc=360*g.amount.floatValue()/day.amount.floatValue();
                float gap=arc>=359.999f ? 0 : Math.min(1.8f,arc/5);
                paint.setColor(cat.getValue());
                c.drawArc(inset,inset,size-inset,size-inset,start+gap/2,arc-gap,false,paint);
                start+=arc;
            }
        }
    }
}
