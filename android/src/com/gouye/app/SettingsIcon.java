package com.gouye.app;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

final class SettingsIcon extends Drawable {
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path gear=new Path();
    private final int size;

    SettingsIcon(int size) {
        this.size=size;
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(1.85f);
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setColor(0xff376452);
        int[] offsets={-13,-8,8,13};
        for (int tooth=0; tooth<8; tooth++) {
            for (int corner=0; corner<4; corner++) {
                double angle=Math.toRadians(45*tooth+offsets[corner]);
                float r=corner==0 || corner==3?8f:10.5f;
                float x=(float)Math.cos(angle)*r, y=(float)Math.sin(angle)*r;
                if (tooth==0 && corner==0) gear.moveTo(x,y);
                else gear.lineTo(x,y);
            }
        }
        gear.close();
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().exactCenterX(),getBounds().exactCenterY());
        canvas.scale(size/24f,size/24f);
        canvas.drawPath(gear,pen);
        canvas.drawCircle(0,0,3.4f,pen);
        canvas.restore();
    }
    @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { pen.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
