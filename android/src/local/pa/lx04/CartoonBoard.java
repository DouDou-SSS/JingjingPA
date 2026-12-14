package local.pa.lx04;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;

/** Native hit targets, centered on the same pixel grid as the layout editor. */
final class CartoonBoard extends FrameLayout {
    final JSONObject profile;
    final String background;
    private final int width, height;
    private final float density;
    private final ArrayList<TextView> hideOnIdle = new ArrayList<>();
    private final ArrayList<Slot> slots = new ArrayList<>();

    CartoonBoard(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        try (InputStream input = context.getAssets().open("mascot/layout.json")) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            for (int n; (n = input.read(chunk)) != -1;) buffer.write(chunk, 0, n);
            JSONObject layout = new JSONObject(buffer.toString("UTF-8"));
            // LX04 reports 240 dpi. Physical pixels, not dp, identify the layout.
            boolean small = getResources().getDisplayMetrics().widthPixels < 1040;
            profile = layout.getJSONObject("devices").getJSONObject(small ? "lx04" : "x8f");
            width = profile.getInt("width");
            height = profile.getInt("height");
            background = layout.getString("background");
        } catch (IOException | JSONException e) {
            throw new IllegalStateException("Invalid packaged cartoon layout", e);
        }
        setVisibility(GONE);
    }

    BitmapDrawable scene(String code) {
        if (!code.matches("0[1-4]")) return null;
        try (InputStream stream = getContext().getAssets().open("mascot/scenes/" + code + ".png")) {
            Bitmap image = BitmapFactory.decodeStream(stream);
            if (image == null) return null;
            BitmapDrawable result = new BitmapDrawable(getResources(),image);
            result.setGravity(Gravity.FILL);
            result.setFilterBitmap(true);
            return result;
        } catch (IOException e) {
            Log.w("PALX04","Background unavailable",e);
            return null;
        }
    }

    private static final class Slot {
        final TextView view;
        final ViewGroup parent;
        final ViewGroup.LayoutParams params;
        final int index, x, y;
        final float factor;
        final boolean caption;
        Slot(TextView v, JSONObject item, boolean isCaption) {
            view = v;
            parent = (ViewGroup)v.getParent();
            params = v.getLayoutParams();
            index = parent.indexOfChild(v);
            x = item.optInt("x");
            y = item.optInt("y");
            factor = item.optInt("scale",100)/100f;
            caption = isCaption;
        }
    }

    // Reuse the same controls, Switch state, and press/release listeners in both modes.
    void take(String key, TextView view) {
        JSONObject item = profile.optJSONObject("items").optJSONObject(key);
        if (item == null) return; // Battery is present on Pro 8 only.
        Slot slot = new Slot(view,item,"caption".equals(key));
        slots.add(slot);
        if (!"battery".equals(key) && !"connect".equals(key)) hideOnIdle.add(view);
        slot.parent.removeView(view);
        setVisibility(VISIBLE);
        view.setShadowLayer(slot.caption ? 5 : 3,0,2,0xd9000000);
        int h = height == 480 ? 48 : 56;
        if ("talk".equals(key)) {
            int w = height == 480 ? 174 : 288;
            h = height == 480 ? 56 : 92;
            addView(view,new LayoutParams(Math.round(w*density), Math.round(h*density)));
            view.setShadowLayer(0,0,0,0);
            return;
        } else if ("voiceWake".equals(key) || "replay".equals(key) || "stopSpeech".equals(key)) {
            // Saved LX04 centers along the right edge are only 39 px apart.
            if (height == 480) h = 38;
        }
        if (slot.caption) {
            view.setPadding(0,0,0,0);
            view.setAutoSizeTextTypeUniformWithConfiguration(12, height==480?23:38,1,TypedValue.COMPLEX_UNIT_PX);
            // Measure the text box before applying the saved zoom. Otherwise the
            // edge guard below shrinks even a short LX04 caption at 150%.
            int usable = 2*Math.min(slot.x,width-slot.x)-8;
            // Match the editor's 63% avatar hit area for enlarged captions.
            // Keep short lines at full zoom and let TextView fit longer replies.
            if (slot.factor > 1f) {
                JSONObject avatar = profile.optJSONObject("items").optJSONObject("avatar");
                float half = height * avatar.optInt("scale",100) / 100f * .315f;
                int gap = (int)(Math.abs(slot.x - avatar.optInt("x")) - half - 4);
                if (gap > 0) usable = Math.min(usable,2*gap);
            }
            int available = Math.max(1,(int)(usable/Math.max(1f,slot.factor)));
            addView(view,new LayoutParams(Math.min(available, height==480?344:560), height==480?68:110));
        } else {
            addView(view,new LayoutParams(LayoutParams.WRAP_CONTENT,Math.round(h*density)));
        }
    }

    void idle(boolean hidden) {
        for (TextView view : hideOnIdle) view.setVisibility(hidden ? INVISIBLE : VISIBLE);
    }

    void release() {
        idle(false);
        hideOnIdle.clear();
        // Each original index was recorded just before removal. Restore in reverse order.
        for (int i=slots.size()-1;i>=0;--i) {
            Slot slot=slots.get(i);
            TextView v=slot.view;
            removeView(v);
            v.setScaleX(1);
            v.setScaleY(1);
            v.setShadowLayer(0,0,0,0);
            slot.parent.addView(v,slot.index,slot.params);
        }
        slots.clear();
        setVisibility(GONE);
    }

    @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
        float sx=(r-l)/(float)width, sy=(b-t)/(float)height;
        for (Slot slot:slots) {
            TextView v=slot.view;
            if (v.getVisibility()==GONE) continue;
            int w=v.getMeasuredWidth(), h=v.getMeasuredHeight();
            int x=Math.round(slot.x*sx), y=Math.round(slot.y*sy);
            float scale=slot.factor*Math.min(sx,sy)/(slot.caption?1:density);
            // Font metrics and switch thumb widths can vary by firmware.
            if (w>0) scale=Math.min(scale,2f*Math.min(x,r-l-x)/w);
            if (h>0) scale=Math.min(scale,2f*Math.min(y,b-t-y)/h);
            v.setScaleX(scale);
            v.setScaleY(scale);
            int left=x-w/2, top=y-h/2;
            v.layout(left,top,left+w,top+h);
        }
    }
}
