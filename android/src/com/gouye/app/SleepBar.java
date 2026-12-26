package com.gouye.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import java.util.Locale;

final class SleepBar extends View {
    static final int BED = 0xff5369ac, WAKE = 0xff258473;
    private final SleepLog.Summary range;
    private final SleepLog.Night night;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    SleepBar(Context context, SleepLog.Summary range, SleepLog.Night night) {
        super(context);
        this.range = range;
        this.night = night;
        dp = getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private float x(double hour) {
        return (float)(10*dp + (getWidth()-20*dp)*(hour-range.left)/(range.right-range.left));
    }

    @Override protected void onDraw(Canvas canvas) {
        float center = getHeight()/2f;
        pen.setTextSize(11*dp);
        pen.setTextAlign(Paint.Align.CENTER);
        int step = range.right-range.left <= 16 ? (getWidth() >= 200*dp ? 2 : 4) : 6;
        for (int h=range.left; h<=range.right; h+=step) {
            pen.setColor(night==null ? 0xff64776e : 0xffe5ece8);
            if (night==null) canvas.drawText(String.format(Locale.ROOT,"%02d",(h+24)%24),x(h),center+4*dp,pen);
            else canvas.drawLine(x(h),0,x(h),getHeight(),pen);
        }
        if (night==null || night.ambiguous() || night.marks.isEmpty()) return;
        if (night.paired()) {
            float start=x(night.offset(night.bed)/3600.0), end=x(night.offset(night.wake)/3600.0);
            pen.setColor(0xffb6c6ee);
            canvas.drawRoundRect(start,center-6*dp,end,center+6*dp,6*dp,6*dp,pen);
        }
        for (SleepLog.Mark mark : night.marks) {
            pen.setColor(mark.bed ? BED : WAKE);
            canvas.drawCircle(x(night.offset(mark)/3600.0),center,3.6f*dp,pen);
        }
    }
}
