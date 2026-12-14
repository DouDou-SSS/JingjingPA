package local.pa.lx04;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** A pearl white whale, smiling to the left. The native Button still owns the label and touch target. */
final class WhaleButton extends Drawable {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path(), smile = new Path(), fin = new Path(), shine = new Path();
    private final Shader pearl = new LinearGradient(0,10,0,80,0xfffbffff,0xff99e3ff,Shader.TileMode.CLAMP);

    WhaleButton() {
        shape.moveTo(5,51);
        shape.cubicTo(5,22,34,12,72,12);
        shape.cubicTo(155,10,182,13,214,33);
        shape.cubicTo(231,43,238,37,244,29);
        shape.cubicTo(228,29,220,19,218,6);
        shape.cubicTo(234,5,245,9,251,19);
        shape.cubicTo(257,8,270,4,282,5);
        shape.cubicTo(281,20,272,31,258,33);
        shape.cubicTo(244,76,184,78,105,78);
        shape.cubicTo(45,78,5,76,5,51);
        shape.close();
        smile.moveTo(6,54); smile.quadTo(17,62,27,54);
        fin.moveTo(55,67); fin.quadTo(59,86,83,86); fin.quadTo(79,73,70,68);
        shine.moveTo(27,30); shine.quadTo(38,23,57,22);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }

    private void line(Canvas c,Path path,int color,float width) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(color); p.setStrokeWidth(width); c.drawPath(path,p);
    }

    @Override public void draw(Canvas c) {
        int save = c.save();
        c.translate(getBounds().left,getBounds().top);
        c.scale(getBounds().width()/288f,getBounds().height()/92f);
        if (android.util.StateSet.stateSetMatches(PRESSED,getState())) {
            c.scale(.96f,.94f,144,46);
        }
        final int navy = 0xff164575;
        line(c,shape,0xffffffff,9); line(c,fin,0xffffffff,8);
        p.setStyle(Paint.Style.FILL);
        p.setShader(pearl); c.drawPath(shape,p); p.setShader(null);
        line(c,shape,navy,4);
        p.setStyle(Paint.Style.FILL); p.setColor(0xff86d4ff); c.drawPath(fin,p);
        line(c,fin,navy,3.3f); line(c,smile,navy,3.3f);
        line(c,shine,0xeeffffff,4);
        p.setStyle(Paint.Style.FILL);
        p.setColor(navy); c.drawCircle(39,42,5.8f,p);
        p.setColor(0xffffffff); c.drawCircle(37.5f,40,1.9f,p);
        p.setColor(0xffff9da9); c.drawOval(42,49,57,55,p);
        c.restoreToCount(save);
    }
    private static final int[] PRESSED = {android.R.attr.state_pressed};
    @Override public boolean isStateful() { return true; }
    @Override protected boolean onStateChange(int[] state) { invalidateSelf(); return true; }
    @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { p.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
