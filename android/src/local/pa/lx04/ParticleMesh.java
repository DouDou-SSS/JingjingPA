package local.pa.lx04;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Random;

/** Deterministic geometry shared by the native display and its browser preview. */
final class ParticleMesh {
    static FloatBuffer create(int[] offsets) {
        Random rng = new Random(1717);
        FloatBuffer data=ByteBuffer.allocateDirect(46000*16).order(ByteOrder.nativeOrder()).asFloatBuffer();
        put(data,-1,-1,0,1); put(data,3,-1,0,1); put(data,-1,3,0,1);
        for (int layer=0;layer<8;layer++) {
            offsets[layer]=data.position()/4;
            switch (layer) {
                case 2:
                    for (int band=0;band<8;band++) for (int j=0;j<11;j++) {
                        float lane=(band+(j+.5f)/11f)/8f;
                        float start=rng.nextFloat();
                        for (int i=0;i<245;i++) {
                            put(data,(start+(i+rng.nextFloat()*.24f)/245f)%1f,lane,rng.nextFloat(),rng.nextFloat());
                        }
                    }
                    break;
                case 5:
                    for (int ring=0;ring<5;ring++) for (int i=0;i<930;i++) {
                        float strand=(i%4==0) ? rng.nextFloat() : .50f;
                        put(data,i/930f,(ring+strand)/5f,rng.nextFloat(),rng.nextFloat());
                    }
                    break;
                case 6:
                    for (int side=-1;side<=1;side+=2) for (int i=0;i<=110;i++) {
                        for (int k=0;k<(i%10==5?6:i%5==0?3:1);k++)
                            put(data,i/110f,k*.18f,i%10==5?1:0,side);
                    }
                    break;
                case 7:
                    for (int side=-1;side<=1;side+=2) for(int i=0;i<60;i++)
                        for (int j=-8;j<=8;j++)put(data,i/59f,j/8f,rng.nextFloat(),side);
                    break;
                default:
                    int count = layer==0 ? 900 : layer==1 ? 7200 : layer==3 ? 2800 : 3700;
                    for(int i=0;i<count;i++)
                        put(data,rng.nextFloat(),rng.nextFloat(),rng.nextFloat(),rng.nextFloat());
            }
        }
        offsets[8]=data.position()/4;
        data.flip();
        return data;
    }

    private static void put(FloatBuffer buffer,float a,float b,float c,float d) {
        buffer.put(a).put(b).put(c).put(d);
    }
}
