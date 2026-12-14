package local.pa.lx04;

import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Export the production mesh and identify its baked shape in the header. */
public final class ExportPreview {
    public static void main(String[] args) throws Exception {
        int[] offsets=new int[9];
        DialLayout d=DialLayout.current;
        FloatBuffer data=ParticleMesh.create(offsets);
        FloatBuffer targets=ParticleDial.targets(new ParticleDial.Shape(d.stroke,d.corner));
        int start=offsets[1],end=offsets[5];
        if(end-start!=6*ParticleDial.PER_DIGIT+ParticleDial.DOTS) throw new AssertionError();
        ByteBuffer out=ByteBuffer.allocate(40+16*(end-start)+4*targets.remaining()).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(ParticleDial.PER_DIGIT).putInt(ParticleDial.DOTS).putInt((d.stroke<<8)|d.corner);
        for (int x:ParticleDial.CENTRES) out.putInt(x);
        data.position(4*start);
        data.limit(4*end);
        out.asFloatBuffer().put(data).put(targets);
        try(FileOutputStream file=new FileOutputStream(args[0])){file.write(out.array());}
    }
}
