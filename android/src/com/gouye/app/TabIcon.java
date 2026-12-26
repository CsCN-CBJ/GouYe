package com.gouye.app;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

final class TabIcon extends Drawable {
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    static final int CLOCK = 0, TREND = 1, CHECK = 2;
    private final int kind;
    private final int size;
    TabIcon(int kind,int size) {
        this.kind=kind;
        this.size=size;
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(1.8f);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setColor(0xff376452);
    }
    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left,getBounds().top);
        canvas.scale(size/20f,size/20f);
        if (kind == CHECK) {
            canvas.drawRoundRect(2,3,18,18,3,3,pen);
            canvas.drawLines(new float[]{6,1,6,5,14,1,14,5,6,11,9,14,9,14,14,9},pen);
        } else if (kind == TREND) {
            canvas.drawLines(new float[]{2,2,2,18,2,18,18,18,5,13,10,7,10,7,13,10,13,10,18,4},pen);
        } else {
            canvas.drawCircle(10,10,8,pen);
            canvas.drawLines(new float[]{10,5,10,10,10,10,14,12},pen);
        }
        canvas.restore();
    }
    @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { pen.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
