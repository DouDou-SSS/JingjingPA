package local.pa.lx04;

import android.content.Context;

/** Immutable snapshot. Values are sent in the same order as clock_editor.SPECS. */
final class DialLayout {
    private static final int[][] SPEC = DialSpec.SPEC;
    static volatile DialLayout current = new DialLayout(defaults());
    final int width, height, x, y, stroke, density, gap, corner, colon, seconds, hour12, idle;
    final int size, variation, brightness, glow, twinkle, colorA, colorB, colorC, colorD, mix;
    final int background, speed, drift, flight, bend, trail;
    final String wire;

    private static int[] defaults() {
        int[] values = new int[SPEC.length];
        for (int i=0; i<values.length; i++) values[i]=SPEC[i][2];
        return values;
    }

    private DialLayout(int[] a) {
        width=a[0];
        height=a[1];
        x=a[2];
        y=a[3];
        stroke=a[4];
        density=a[5];
        gap=a[6];
        corner=a[7];
        colon=a[8];
        seconds=a[9];
        hour12=a[10];
        idle=a[11];
        size=a[12];
        variation=a[13];
        brightness=a[14];
        glow=a[15];
        twinkle=a[16];
        colorA=a[17];
        colorB=a[18];
        colorC=a[19];
        colorD=a[20];
        mix=a[21];
        background=a[22];
        speed=a[23];
        drift=a[24];
        flight=a[25];
        bend=a[26];
        trail=a[27];
        StringBuilder b=new StringBuilder("2");
        for (int v:a) b.append(',').append(v);
        wire=b.toString();
    }

    static DialLayout parse(String value) {
        if (value==null || value.length()>256) return null;
        String[] fields=value.split(",",-1);
        boolean legacy=fields.length==4;
        if (!legacy && (fields.length!=SPEC.length+1 || !"2".equals(fields[0]))) return null;
        int[] values=defaults();
        try {
            for (int i=0;i<(legacy ? 4 : SPEC.length);i++) {
                String text=fields[legacy ? i : i+1];
                int v=Integer.parseInt(text);
                if (v<SPEC[i][0] || v>SPEC[i][1] || !Integer.toString(v).equals(text)) return null;
                values[i]=v;
            }
        } catch (NumberFormatException invalid) { return null; }
        DialLayout d=new DialLayout(values);
        if (d.corner*2>d.stroke || Math.abs(d.x)>(100-d.width)*640/100 || Math.abs(d.y)>(100-d.height)*4) return null;
        return d;
    }

    static void restore(Context context) {
        DialLayout saved=parse(context.getSharedPreferences("appearance",0).getString("clock",null));
        if (saved!=null) current=saved;
    }

    static void receive(Context context,String value) {
        if (value==null || value.equals(current.wire)) return;
        DialLayout next=parse(value);
        if (next!=null && !next.wire.equals(current.wire) &&
                context.getSharedPreferences("appearance",0).edit().putString("clock",next.wire).commit())
            current=next;
    }
}
