package local.pa.lx04;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** Small, density-independent line symbols for the PA home screen. */
final class HomeIcon extends Drawable {
    enum Mark { CLOCK, ADD, SESSIONS, SETTINGS, MIC, WAVE, REPLAY, STOP, RETRY, DOT, STYLE }
    private final Mark mark;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    HomeIcon(Mark mark, int color, int size) {
        this.mark = mark;
        pen.setColor(color);
        pen.setStrokeWidth(1.9f);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        setBounds(0, 0, size, size);
    }

    @Override public void draw(Canvas c) {
        c.save();
        c.translate(getBounds().left, getBounds().top);
        c.scale(getBounds().width()/24f, getBounds().height()/24f);
        pen.setStyle(Paint.Style.STROKE);
        path.rewind();
        switch (mark) {
            case CLOCK:
                c.drawCircle(12,12,9,pen);
                path.moveTo(12,6);path.lineTo(12,12);path.lineTo(16,14);
                c.drawPath(path,pen);
                break;
            case ADD:
                path.moveTo(11,4);path.lineTo(6,4);path.quadTo(3,4,3,7);
                path.lineTo(3,18);path.quadTo(3,21,6,21);path.lineTo(17,21);
                path.quadTo(20,21,20,18);path.lineTo(20,13);
                path.moveTo(9,15);path.lineTo(10,11);path.lineTo(18,3);
                path.quadTo(19.5f,1.5f,21,3);path.quadTo(22.5f,4.5f,21,6);
                path.lineTo(13,14);path.close();
                c.drawPath(path,pen);
                break;
            case SESSIONS:
                path.moveTo(7,17);path.lineTo(3,20);path.lineTo(3,7);
                path.quadTo(3,3,7,3);path.lineTo(17,3);path.quadTo(21,3,21,7);
                path.lineTo(21,13);path.quadTo(21,17,17,17);path.close();
                c.drawPath(path,pen);
                c.drawLine(7.5f,8,16.5f,8,pen);c.drawLine(7.5f,12,13,12,pen);
                break;
            case SETTINGS:
                // Eight round-toothed notches, centered on the same 24-unit grid.
                pen.setStrokeWidth(1.7f);
                for(int i=0;i<8;i++) {
                    double a=i*Math.PI/4;
                    point(a-.39,8.4f,i==0);point(a-.24,8.4f,false);
                    point(a-.15,10.2f,false);point(a+.15,10.2f,false);
                    point(a+.24,8.4f,false);
                }
                path.close();
                c.drawPath(path,pen);c.drawCircle(12,12,3.4f,pen);
                break;
            case MIC:
                c.drawRoundRect(8.6f,2,15.4f,14,3.4f,3.4f,pen);
                c.drawArc(5,4,19,18,0,180,false,pen);
                c.drawLine(12,18,12,22,pen);c.drawLine(9,22,15,22,pen);
                break;
            case STYLE:
                c.drawCircle(12,12,7,pen);
                c.rotate(-30,12,12);
                c.drawOval(1,9,23,15,pen);
                pen.setStyle(Paint.Style.FILL);
                c.drawCircle(5,5,1.7f,pen);
                break;
            case WAVE:
                c.drawLine(3,10,3,14,pen);c.drawLine(7.5f,6,7.5f,18,pen);
                c.drawLine(12,2,12,22,pen);c.drawLine(16.5f,7,16.5f,17,pen);
                c.drawLine(21,10,21,14,pen);
                break;
            case STOP:
                c.drawCircle(12,12,9.5f,pen);
                pen.setStyle(Paint.Style.FILL);c.drawRoundRect(8.5f,8.5f,15.5f,15.5f,1,1,pen);
                break;
            case REPLAY:
                c.drawArc(3,4,21,22,-90,294,false,pen);
                c.drawLine(12,4,15.5f,1.5f,pen);c.drawLine(12,4,15.5f,7,pen);
                path.moveTo(10,9.5f);path.lineTo(16,13);path.lineTo(10,16.5f);path.close();
                pen.setStyle(Paint.Style.FILL);c.drawPath(path,pen);
                break;
            case RETRY:
                c.drawArc(3,3,21,21,166,164,false,pen);c.drawArc(3,3,21,21,-14,164,false,pen);
                c.drawLine(20,2,20,8,pen);c.drawLine(14,8,20,8,pen);
                c.drawLine(4,22,4,16,pen);c.drawLine(10,16,4,16,pen);
                break;
            case DOT:
                pen.setStyle(Paint.Style.FILL);c.drawCircle(12,12,10,pen);
                break;
        }
        c.restore();
    }

    private void point(double a, float radius, boolean first) {
        float x=12+radius*(float)Math.cos(a), y=12+radius*(float)Math.sin(a);
        if(first)path.moveTo(x,y);else path.lineTo(x,y);
    }
    @Override public void setAlpha(int alpha) { pen.setAlpha(alpha);invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { pen.setColorFilter(filter);invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
