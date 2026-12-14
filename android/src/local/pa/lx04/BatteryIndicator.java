package local.pa.lx04;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.view.Gravity;
import android.widget.TextView;

/** Battery beside the home clock. The system sends the current state on registration. */
final class BatteryIndicator extends TextView {
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bolt = new Path();
    private final float scale;
    private int percent = -1;
    private boolean charging;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent state) {
            update(state);
        }
    };

    BatteryIndicator(Context context, boolean compact, Typeface face) {
        super(context);
        scale = getResources().getDisplayMetrics().density * (compact ? .75f : 1f);
        setVisibility(GONE);
        setIncludeFontPadding(false);
        setSingleLine();
        setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        setTypeface(face);
        setTextSize(compact ? 14 : 20);
        setMinHeight(Math.round(22*scale));
        setPaddingRelative(Math.round(40*scale),0,0,0);
        // Reserve three digits so the Mac connection button stays put at 99 -> 100.
        setMinWidth(getPaddingStart() + (int)Math.ceil(getPaint().measureText("100%")));
        pen.setStrokeJoin(Paint.Join.ROUND);
        bolt.moveTo(16.7f,3.4f);
        bolt.lineTo(10.2f,11.1f);
        bolt.lineTo(14.1f,11.1f);
        bolt.lineTo(12.2f,16.6f);
        bolt.lineTo(19.3f,8.4f);
        bolt.lineTo(15.2f,8.4f);
        bolt.close();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getContext().registerReceiver(receiver,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    @Override protected void onDetachedFromWindow() {
        getContext().unregisterReceiver(receiver);
        super.onDetachedFromWindow();
    }

    private void update(Intent state) {
        int level = state.getIntExtra(BatteryManager.EXTRA_LEVEL,-1);
        int total = state.getIntExtra(BatteryManager.EXTRA_SCALE,0);
        boolean present = state.getBooleanExtra(BatteryManager.EXTRA_PRESENT,false);
        if (!present || total <= 0 || level < 0 || level > total) {
            percent = -1;
            setVisibility(GONE);
            return;
        }
        int next = Math.round(100f*level/total);
        boolean plugged = state.getIntExtra(BatteryManager.EXTRA_STATUS,0)
                == BatteryManager.BATTERY_STATUS_CHARGING;
        if (next == percent && plugged == charging) return;
        percent = next;
        charging = plugged;
        setText(percent + "%");
        setContentDescription("电量 " + percent + "%" + (charging ? "，正在充电" : ""));
        setVisibility(VISIBLE);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        c.save();
        c.translate(getLayoutDirection()==LAYOUT_DIRECTION_RTL ? getWidth()-32*scale : 0,
                getHeight()*.5f-10*scale);
        c.scale(scale,scale);
        pen.setColor(getCurrentTextColor());
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(1.8f);
        c.drawRoundRect(1,1.5f,28,18.5f,4,4,pen);
        pen.setStyle(Paint.Style.FILL);
        c.drawRoundRect(30,6.5f,32,13.5f,1,1,pen);
        if (percent > 0) {
            float fill = Math.max(1,21*percent*.01f);
            c.drawRoundRect(4,4.5f,4+fill,15.5f,1.6f,1.6f,pen);
        }
        if (charging) {
            // Keep the bolt legible across both filled and empty parts of the cell.
            pen.setColor(0xff07101a);
            pen.setStyle(Paint.Style.FILL_AND_STROKE);
            pen.setStrokeWidth(2.6f);
            c.drawPath(bolt,pen);
            pen.setColor(getCurrentTextColor());
            pen.setStyle(Paint.Style.FILL);
            c.drawPath(bolt,pen);
        }
        c.restore();
    }
}
