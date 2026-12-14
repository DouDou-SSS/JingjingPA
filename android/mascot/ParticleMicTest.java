package local.pa.lx04;

import android.graphics.Bitmap;
import android.graphics.Canvas;

import java.io.FileOutputStream;

/** Android Canvas test with synthetic levels. Does not open or record audio. */
public final class ParticleMicTest {
    private static final int W=268, H=80;
    private static final int GOLD=AssistantPanel.PARTICLE_GOLD;

    private static int bars(Bitmap image,int row) {
        int bright=0;
        for (int x=0;x<W/2-40;x++) for (int y=row*H;y<(row+1)*H;y++)
            if (((image.getPixel(x,y)>>16)&255)>80) bright++;
        return bright;
    }

    public static void main(String[] args) throws Exception {
        ParticleMic mic=new ParticleMic(GOLD);
        mic.setBounds(0,0,W,H);
        Bitmap frames=Bitmap.createBitmap(W,H*5,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(frames);
        c.drawColor(0xff030910);
        mic.draw(c);
        c.translate(0,H);
        if (!mic.setState(new int[]{android.R.attr.state_pressed})) throw new AssertionError("press");
        mic.draw(c);
        if (!mic.setState(new int[0])) throw new AssertionError("release");
        c.save();
        c.translate(W/2,H+H/2);
        mic.drawSignal(c,true,0,360);
        c.translate(0,H);
        mic.drawSignal(c,true,1,360);
        c.restore();
        c.translate(0,3*H);
        mic.draw(c);
        Bitmap idle=Bitmap.createBitmap(frames,0,0,W,H);
        if (idle.sameAs(Bitmap.createBitmap(frames,0,H,W,H))) throw new AssertionError("no feedback");
        if (!idle.sameAs(Bitmap.createBitmap(frames,0,H*4,W,H))) throw new AssertionError("stale press");
        int quiet=bars(frames,2), loud=bars(frames,3);
        if (quiet<100 || loud<quiet*1.25) throw new AssertionError("signal response");
        try (FileOutputStream output=new FileOutputStream(args[0])) {
            frames.compress(Bitmap.CompressFormat.PNG,100,output);
        }
        System.out.println("PASS press, release, quiet bars="+quiet+", loud bars="+loud);
    }
}
