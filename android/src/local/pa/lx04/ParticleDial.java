package local.pa.lx04;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Calendar;
import java.util.Random;

/** Each index is one persistent mote. The ten shapes share the same index set. */
final class ParticleDial {
    // A through G: top, upper right, lower right, bottom, lower left, upper left, centre.
    private static final int[] MASK = {0x3f,0x06,0x5b,0x4f,0x66,0x6d,0x7d,0x07,0x7f,0x6f};
    // Keep the outside edges at +/-598. Redistribute four units of tracking
    // to each side of the glyph so that the counters of 0, 6, 8 and 9 stay open.
    static final int[] CENTRES = {-516,-330,-93,93,330,516,0};
    private static final float HALF_WIDTH=82, HALF_HEIGHT=216;
    static final int PER_DIGIT = 5760, DOTS = 700, COLONS = 10;
    final int[] digits = {0,0,0,0,0,0,COLONS};
    final int[] previous = digits.clone();
    private long lastSecond = Long.MIN_VALUE;

    private boolean twelveHour;
    void read(long epochMillis) { read(epochMillis,false); }

    void read(long epochMillis,boolean twelve) {
        if (twelveHour!=twelve) {
            twelveHour=twelve;
            lastSecond=Long.MIN_VALUE;
        }
        if (lastSecond == epochMillis/1000L) return;
        boolean adjacent = lastSecond + 1 == epochMillis/1000L;
        System.arraycopy(digits,0,previous,0,6);
        lastSecond = epochMillis/1000L;
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(epochMillis);
        int hour=now.get(Calendar.HOUR_OF_DAY);
        pair(0,twelve ? (hour+11)%12+1 : hour);
        pair(2,now.get(Calendar.MINUTE));
        pair(4,now.get(Calendar.SECOND));
        if (!adjacent) System.arraycopy(digits,0,previous,0,6);
    }

    private void pair(int i,int value) {
        digits[i] = value/10;
        digits[i+1] = value%10;
    }

    static final class Shape {
        final float halfStroke, corner;
        Shape(int stroke,int radius) {
            halfStroke=stroke*.5f;
            corner=Math.min(halfStroke,radius);
        }

        // Count connectors and their six shared end squares exactly once.
        // A lone bar rounds two corners, an elbow one, a through bar none.
        double area(int digit) {
            if (digit==COLONS) return Math.PI*14.2*14.2; // per dot, before layout scale
            double s=2*halfStroke, cut=(1-Math.PI/4)*corner*corner;
            if (digit==1) return 2*HALF_HEIGHT*s-4*cut;
            int mask=MASK[digit];
            double result=Integer.bitCount(mask & 0x49)*(2*HALF_WIDTH-2*s)*s
                    +Integer.bitCount(mask & 0x36)*(HALF_HEIGHT-1.5*s)*s;
            for (int joint:JOINTS) {
                int ends=mask & joint;
                if (ends==0) continue;
                int rounded=Integer.bitCount(ends)==1 ? 2 : Integer.bitCount(ends & 0x36)==2 ? 0 : 1;
                result+=s*s-rounded*cut;
            }
            return result;
        }
        private static final int[] JOINTS={0x21,0x03,0x70,0x46,0x18,0x0c};

        // Inset from a rounded rectangle. The maximum inset of the lit bars is a
        // conservative radius for a disc fully contained in their union, even at a joint.
        private float inset(float x,float y,float halfWidth,float halfHeight) {
            float a=Math.abs(x)-halfWidth+corner, b=Math.abs(y)-halfHeight+corner;
            if (a<=0 || b<=0) return corner-Math.max(a,b);
            if (a>=corner || b>=corner) return -1;
            return corner-(float)Math.sqrt(a*a+b*b);
        }

        float clearance(int digit,float x,float y) {
            if (digit==1) return inset(x,y,halfStroke,HALF_HEIGHT);
            float side=HALF_WIDTH-halfStroke, cap=HALF_HEIGHT-halfStroke;
            float middle=cap/2, reach=middle+halfStroke;
            int mask=MASK[digit];
            float room=-1;
            if ((mask&1)!=0) room=Math.max(room,inset(x,y-cap,HALF_WIDTH,halfStroke));
            if ((mask&2)!=0) room=Math.max(room,inset(x-side,y-middle,halfStroke,reach));
            if ((mask&4)!=0) room=Math.max(room,inset(x-side,y+middle,halfStroke,reach));
            if ((mask&8)!=0) room=Math.max(room,inset(x,y+cap,HALF_WIDTH,halfStroke));
            if ((mask&16)!=0) room=Math.max(room,inset(x+side,y+middle,halfStroke,reach));
            if ((mask&32)!=0) room=Math.max(room,inset(x+side,y-middle,halfStroke,reach));
            if ((mask&64)!=0) room=Math.max(room,inset(x,y,HALF_WIDTH,halfStroke));
            return room;
        }

    }

    /** Local x,y, free radius and stable half-integer sampling rank.
     * Rebuilt only at GL setup or on a stroke or corner change. */
    static FloatBuffer targets(Shape shape) {
        FloatBuffer out=ByteBuffer.allocateDirect((COLONS*PER_DIGIT+DOTS)*16)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        Random random=new Random();
        for (int d=0;d<COLONS;d++) {
            for (int i=0;i<PER_DIGIT;i++) {
                // Shared candidates keep some common strokes legible in flight.
                // The rest have independent destinations even for 8 -> 9.
                random.setSeed(181L+i*104729L+(i%5<2 ? 0 : d*1301081L));
                float x,y,room;
                do {
                    x=(random.nextFloat()*2-1)*(d==1 ? shape.halfStroke : HALF_WIDTH);
                    y=(random.nextFloat()*2-1)*HALF_HEIGHT;
                    room=shape.clearance(d,x,y)-1.8f;
                } while (room<0);
                // Coprime stride spreads every nested subset over all seed layers.
                int rank=(i*2201)%PER_DIGIT;
                out.put(x).put(y).put(room).put(rank+.5f);
            }
        }
        for (int i=0;i<DOTS;i++) {
            // Each of the four dots receives an equal, progressive sample of its disc.
            int rank=i/4;
            double angle=2*Math.PI*(rank*.569840291+(i%4)*.25);
            float r=(float)Math.sqrt((.5+rank*.754877666)%1)*14.2f;
            out.put(((i&2)==0 ? -212.5f : 212.5f) + r*(float)Math.cos(angle))
               .put(((i&1)==0 ? 77.2f : -77.2f) + r*(float)Math.sin(angle))
               .put(14.2f-r).put(rank+.5f);
        }
        out.flip();
        return out;
    }
}
