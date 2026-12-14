package local.pa.lx04;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

/** A 268 x 80 clear touch surface, with a live level display while listening. */
final class ParticleMic extends Drawable {
    private static final float[] PEAKS = {3,6,10,6,14,20,13,8,4,7,11,6,3,5,3,2,1,1};
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RadialGradient glow;
    private final Runnable nextFrame = this::invalidateSelf;
    private boolean pressed, listening;
    private int alpha = 255;
    private float envelope;

    ParticleMic(int color) {
        pen.setColor(color);
        pen.setStrokeCap(Paint.Cap.ROUND);
        glow = new RadialGradient(0,0,40,color,color & 0x00ffffff,Shader.TileMode.CLAMP);
    }

    void setListening(boolean value) {
        if (listening == value) return;
        listening = value;
        if (!value) {
            envelope = 0;
            unscheduleSelf(nextFrame);
        }
        invalidateSelf();
    }

    @Override public boolean isStateful() { return true; }

    @Override protected boolean onStateChange(int[] states) {
        boolean down = false;
        for (int state : states) if (state == android.R.attr.state_pressed) down = true;
        if (down == pressed) return false;
        pressed = down;
        invalidateSelf();
        return true;
    }

    @Override public void draw(Canvas c) {
        if (listening) {
            float level = VoicePulse.current();
            envelope += (level - envelope) * (level > envelope ? .54f : .18f);
            if (isVisible()) scheduleSelf(nextFrame,SystemClock.uptimeMillis()+32);
        }
        c.save();
        c.translate(getBounds().exactCenterX(),getBounds().exactCenterY());
        float scale = Math.min(getBounds().width()/268f,getBounds().height()/80f);
        c.scale(scale,scale);
        drawSignal(c, pressed || listening, envelope, SystemClock.uptimeMillis());
        c.restore();
    }

    private void stroke(float width, float strength) {
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(width);
        pen.setAlpha(Math.round(alpha * strength));
    }

    void drawSignal(Canvas c, boolean active, float level, long millis) {
        pen.setStyle(Paint.Style.FILL);
        pen.setShader(glow);
        pen.setAlpha(Math.round(alpha * (active ? .36f : .12f)));
        c.drawCircle(0,0,40,pen);
        pen.setShader(null);

        // The two open sides line up with the first bars on each channel.
        stroke(1.4f,active ? .95f : .56f);
        c.drawArc(-31,-31,31,31,12,156,false,pen);
        c.drawArc(-31,-31,31,31,192,156,false,pen);
        stroke(2.1f,active ? 1f : .83f);
        float radius = 35 + level*3;
        float sweep = active ? 87 + level*46 : 34;
        for (int angle=90;angle<360;angle+=180)
            c.drawArc(-radius,-radius,radius,radius,angle-sweep/2,sweep,false,pen);

        // Capsule, yoke and stand, with an open grille.
        stroke(2.6f,1);
        c.drawRoundRect(-8,-18,8,6,8,8,pen);
        c.drawArc(-14,-15,14,13,0,180,false,pen);
        c.drawLine(0,13,0,19,pen);
        c.drawLine(-6,19,6,19,pen);
        stroke(1.7f,.93f);
        for (int y=-10;y<=-5;y+=5) {
            c.drawLine(-8,y,-5,y,pen);
            c.drawLine(5,y,8,y,pen);
        }

        float phase = (millis % 1200) * .010472f;
        for (int i=0;i<PEAKS.length;i++) {
            float x = 42 + i*5;
            float peak = PEAKS[i];
            if (active) {
                float wave = .5f + .5f * (float)Math.cos(phase - i*.82f);
                peak = peak*(.85f + .34f*wave) + (3 + 12*level)*wave*(1-i/18f);
            }
            stroke(2.6f,(1-.64f*i/18f)*(active ? 1 : .95f));
            c.drawLine(-x,-peak,-x,peak,pen);
            c.drawLine(x,-peak,x,peak,pen);
        }
    }

    @Override public void setAlpha(int value) { alpha=value; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { pen.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
