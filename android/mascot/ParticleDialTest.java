package local.pa.lx04;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.TimeZone;

/** JVM regression test for the production seven-segment map and local wall clock. */
public final class ParticleDialTest {
    private static final String[] BARS = {"abcdef","bc","abdeg","abcdg","bcfg",
        "acdfg","acdefg","abc","abcdefg","abcdfg"};

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void verify(ParticleDial dial, long now, int time) {
        dial.read(now);
        for (int k=5;k>=0;k--,time/=10) check(dial.digits[k]==time%10);
        check(dial.digits[6]==ParticleDial.COLONS && dial.previous[6]==ParticleDial.COLONS);
    }

    private static void geometry() {
        // Keep the original 72-unit geometry as an independent regression fixture.
        ParticleDial.Shape reference = new ParticleDial.Shape(72,12);
        int acrossOne=0, acrossEight=0, downEight=0;
        for(int i=-216;i<216;i++){
            float u=i+.5f;
            if(reference.clearance(1,u,90)>0) acrossOne++;
            if(reference.clearance(8,u,90)>0) acrossEight++;
            if(reference.clearance(8,0,u)>0) downEight++;
        }
        check(acrossOne==72 && acrossEight==144 && downEight==216);
        for(int d:new int[]{0,6,8,9}) {
            int y=d==6 ? -90 : 90;
            for(int x=-9;x<=9;x++) check(reference.clearance(d,x,y)<0);
        }
        check(ParticleDial.CENTRES[0]-82==-598 && ParticleDial.CENTRES[5]+82==598);
        System.out.println("PASS 72-unit horizontal and vertical strokes, open counters, original outside bounds");
        FloatBuffer points=ParticleDial.targets(reference);
        int n=ParticleDial.PER_DIGIT;
        check(points.remaining()==4*(n*10+ParticleDial.DOTS));
        int minTravellers=n;
        for(int d=0;d<10;d++) {
            int moved=0;
            int[] bars=new int[7];
            for(int i=0;i<n;i++){
                int p=(d*n+i)*4, q=(((d+1)%10)*n+i)*4;
                float x=points.get(p),y=points.get(p+1),r=points.get(p+2);
                check(r>=0 && r<35);
                check(Math.abs(x)<81 && Math.abs(y)<215);
                check(reference.clearance(d,x,y)>=r+1.799f);
                // Sweep the outside of each point's permitted range. The GLSL
                // ellipse, including its rotation, is entirely within this disc.
                double radius=r*6.8/(r+6.8);
                for(int j=0;j<12;j++) {
                    double angle=j*Math.PI/6;
                    check(reference.clearance(d,(float)(x+radius*Math.cos(angle)),
                        (float)(y+radius*Math.sin(angle)))>1.79);
                }
                // Sample the interiors of the seven strokes, away from joints.
                if(Math.abs(x)<10 && y>150) bars[0]++;
                if(x>15 && y>42 && y<140) bars[1]++;
                if(x>15 && y< -42 && y> -140) bars[2]++;
                if(Math.abs(x)<10 && y< -150) bars[3]++;
                if(x< -15 && y< -42 && y> -140) bars[4]++;
                if(x< -15 && y>42 && y<140) bars[5]++;
                if(Math.abs(x)<10 && Math.abs(y)<31) bars[6]++;
                if(d==1) check(Math.abs(x)<35);
                if(Math.hypot(x-points.get(q),y-points.get(q+1))>50) moved++;
            }
            if(d!=1) for(int j=0;j<7;j++) check((bars[j]>50)==BARS[d].contains(""+(char)('a'+j)));
            check(moved>n*.38);
            minTravellers=Math.min(minTravellers,moved);
        }
        for (int i=0;i<ParticleDial.DOTS;i++) {
            int p=(10*n+i)*4;
            double x=Math.abs(points.get(p))-212.5,y=Math.abs(points.get(p+1))-77.2;
            check(Math.hypot(x,y)+points.get(p+2)<14.21);
        }
        System.out.println("PASS 10 glyphs, all orbit envelopes, colons, min >50-unit flights per tick "+minTravellers+"/"+n);
    }

    private static void editableShapes() {
        for (int[] spec:new int[][]{{16,0},{16,8},{42,18},{64,20},{64,22},{72,12},{75,36},{76,36},{76,0}}) {
            ParticleDial.Shape shape=new ParticleDial.Shape(spec[0],spec[1]);
            FloatBuffer points=ParticleDial.targets(shape);
            for (int digit=0;digit<10;digit++) {
                // Independent subpixel coverage check for the analytical stroke union.
                int occupied=0;
                for(float y=-215.75f;y<216;y+=.5f) for(float x=-81.75f;x<82;x+=.5f)
                    if(shape.clearance(digit,x,y)>0) occupied++;
                check(Math.abs(occupied*.25/shape.area(digit)-1)<.002);
                check(shape.area(digit)<=68400);
                boolean[] seen=new boolean[ParticleDial.PER_DIGIT];
                for (int i=0;i<ParticleDial.PER_DIGIT;i++) {
                    float x=points.get(),y=points.get(),radius=points.get();
                    float rank=points.get();
                    check(rank==((i*2201)%ParticleDial.PER_DIGIT)+.5f && !seen[(int)rank]);
                    seen[(int)rank]=true;
                    check(radius>=0 && shape.clearance(digit,x,y)>=radius+1.799f);
                }
            }
            check(points.remaining()==4*ParticleDial.DOTS);
            for(int j=0;j<ParticleDial.DOTS;j++) {
                points.position(points.position()+3);
                check(points.get()==(j/4)+.5f);
            }
            check(shape.area(ParticleDial.COLONS)*1.6*1.6*ParticleDial.PER_DIGIT/68400 < ParticleDial.DOTS/4);
        }
        System.out.println("PASS stroke areas, stable density ranks and colon capacity at layout limits");
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        ParticleDial dial = new ParticleDial();
        long midnight = new GregorianCalendar(2026,Calendar.DECEMBER,31).getTimeInMillis();
        for (int s=0;s<=86400;s++) {
            int time = (s/3600%24)*10000+(s/60%60)*100+s%60;
            verify(dial,midnight+s*1000L,time);
            verify(dial,midnight+s*1000L+999,time);
        }
        verify(dial,midnight-1,235959);
        check(Arrays.equals(dial.previous,dial.digits));
        int[] beforeMidnight=dial.digits.clone();
        verify(dial,midnight,0);
        verify(dial,midnight+600,0);
        check(Arrays.equals(dial.previous,beforeMidnight));
        for (int hour=0;hour<24;hour++) {
            long t=midnight+hour*3600000L;
            dial.read(t,true);
            check(dial.digits[0]*10+dial.digits[1]==(hour%12==0 ? 12 : hour%12));
            check(Arrays.equals(dial.previous,dial.digits));
            verify(dial,t,hour*10000);
        }
        System.out.println("PASS 12/24-hour switching at each hour without waiting for another tick");
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        verify(dial,midnight+2000,160002);
        check(Arrays.equals(dial.previous,dial.digits));

        System.out.println("PASS 86400 seconds, midnight rollover, wall-clock jump, timezone");
        geometry();
        editableShapes();
    }
}
