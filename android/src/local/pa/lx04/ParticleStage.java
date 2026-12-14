package local.pa.lx04;

import android.animation.ValueAnimator;
import android.content.Context;
import android.opengl.GLSurfaceView;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

import static android.opengl.GLES20.*;
import static local.pa.lx04.AssistantMascot.Motion;
import static local.pa.lx04.AssistantMascot.Expression;

/** GPU stage for PA. Static cloud and clock targets. The main thread schedules
 * active frames; the GL thread reads the current motion and audio level. */
final class ParticleStage extends GLSurfaceView implements Choreographer.FrameCallback {
    private final Engine engine;
    private boolean foreground, scheduled;
    private long lastRequest;
    private Motion previous;
    private long staticSecond = -1;

    ParticleStage(Context context, Runnable fallback) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8,8,8,0,0,0);
        setPreserveEGLContextOnPause(true);
        engine = new Engine(context.getApplicationContext(), () -> post(fallback));
        setRenderer(engine);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    void setForeground(boolean active) {
        if (foreground == active) return;
        foreground = active;
        if (active) onResume();
        update();
        if (!active) onPause();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (engine != null) update();
    }

    void setDial(boolean enabled) {
        engine.dialWanted = enabled;
        staticSecond = -1;
        requestRender();
    }

    void setAssistantBounds(int top, int bottom) {
        if (bottom <= top) return;
        engine.assistantTop = top;
        engine.assistantBottom = bottom;
        if (foreground) requestRender();
    }

    void update() {
        boolean visible = foreground && isShown() && getWindowVisibility() == VISIBLE;
        boolean animate = visible && ValueAnimator.areAnimatorsEnabled();
        engine.animate = animate;
        if (animate && !scheduled) {
            scheduled = true;
            lastRequest = 0;
            Choreographer.getInstance().postFrameCallback(this);
        } else if (!animate && scheduled) {
            Choreographer.getInstance().removeFrameCallback(this);
            scheduled = false;
        }
        if (visible && !animate) {
            long second = engine.dialWanted ? System.currentTimeMillis()/1000L : -1;
            if (previous != ProbeService.motion || second != staticSecond) requestRender();
            staticSecond = second;
        }
        previous = visible ? ProbeService.motion : null;
    }

    @Override public void doFrame(long nanos) {
        if (!scheduled) return;
        // Target 30 Hz even on a 60 Hz panel, without busy-waiting.
        if (nanos - lastRequest >= 31_000_000L) {
            requestRender();
            lastRequest = nanos;
        }
        long elapsed = System.currentTimeMillis()%1000;
        if (engine.dialWanted && engine.settled && elapsed>=DialLayout.current.flight) {
            // Keep the full animation cadence during flight, ease off once at rest.
            long remaining = 1000 - elapsed;
            Choreographer.getInstance().postFrameCallbackDelayed(this,Math.min(39,remaining));
        } else {
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (scheduled) Choreographer.getInstance().removeFrameCallback(this);
        scheduled = false;
        super.onDetachedFromWindow();
    }

    private static final class Program {
        final int id, seed, screen, phase, turn, level, motion, mood, layer;
        final int target, origin, morph, centre, viewportBottom, change, dialLayout, inkArea;
        final int glyph, grains, movement, inkA, inkB, inkC, inkD, dialPhase, lighting, backdrop;
        Program(String vertexSource,String fragmentSource) {
            int vertex = shader(GL_VERTEX_SHADER,vertexSource);
            int fragment = shader(GL_FRAGMENT_SHADER,fragmentSource);
            id = glCreateProgram();
            glAttachShader(id,vertex);
            glAttachShader(id,fragment);
            glLinkProgram(id);
            glDeleteShader(vertex);
            glDeleteShader(fragment);
            int[] result = new int[1];
            glGetProgramiv(id,GL_LINK_STATUS,result,0);
            if (result[0] == 0) throw new IllegalStateException(glGetProgramInfoLog(id));
            seed = glGetAttribLocation(id,"seed");
            target = glGetAttribLocation(id,"dialPoint");
            morph = uniform("morph");
            origin = glGetAttribLocation(id,"oldPoint");
            centre = uniform("centre");
            inkArea = uniform("inkArea");
            change = uniform("change");
            dialLayout = uniform("dialLayout");
            glyph=uniform("glyph");
            grains=uniform("grains");
            movement=uniform("movement");
            inkA=uniform("inkA"); inkB=uniform("inkB");
            inkC=uniform("inkC"); inkD=uniform("inkD");
            dialPhase=uniform("dialPhase");
            lighting=uniform("lighting");
            backdrop=uniform("backdrop");
            screen = uniform("screen");
            viewportBottom = uniform("viewportBottom");
            phase = uniform("phase");
            turn = uniform("turn");
            level = uniform("level");
            motion = uniform("motion");
            mood = uniform("mood");
            layer = uniform("layer");
        }

        private int uniform(String name) { return glGetUniformLocation(id, name); }

        private static int shader(int kind,String text) {
            int shader = glCreateShader(kind);
            glShaderSource(shader,text);
            glCompileShader(shader);
            int[] result = new int[1];
            glGetShaderiv(shader,GL_COMPILE_STATUS,result,0);
            if (result[0] == 0) throw new IllegalStateException(glGetShaderInfoLog(shader));
            return shader;
        }
    }

    private static final class Engine implements Renderer {
        private final Context context;
        private final Runnable fallback;
        private final int[] offsets = new int[9];
        private final int[] buffer = new int[2];
        private final ParticleDial dial = new ParticleDial();
        private final float[] areas = new float[ParticleDial.COLONS+1];
        private float morph, change, dialPhase;
        private DialLayout layout;
        private int stroke,corner;
        volatile boolean dialWanted, settled;
        private Program field, points;
        private int width, height, viewportHeight;
        volatile int assistantTop, assistantBottom;
        private long last, started;
        private float phase, turn, level, greeting, listening, waiting, speaking, happy, gentle;
        private int frames;
        private boolean reported;
        volatile boolean animate;
        Engine(Context context, Runnable fallback) { this.context=context; this.fallback=fallback; }

        private String source(String name) throws IOException {
            try (InputStream in=context.getAssets().open("particles/"+name)) {
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                byte[] bytes=new byte[4096];
                int count;
                while ((count=in.read(bytes))!=-1) out.write(bytes,0,count);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        }

        @Override public void onSurfaceCreated(GL10 ignored, EGLConfig config) {
            try {
                glDisable(GL_DEPTH_TEST);
                glDisable(GL_DITHER);
                glClearColor(3f/255,9f/255,16f/255,1);
                glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
                field=new Program("attribute vec4 seed; void main(){ gl_Position=seed; }",source("field.frag"));
                points=new Program(source("particle.vert"),source("point.frag"));
                createSeeds();
                if (glGetError()!=GL_NO_ERROR) throw new IllegalStateException("OpenGL buffer");
                Log.i("PALX04","particles_ready points="+(offsets[8]-3)+" gpu="+glGetString(GL_RENDERER));
            } catch (IOException | RuntimeException error) {
                points=null;
                Log.w("PALX04","Particle stage unavailable",error);
                fallback.run();
            }
        }

        private void createSeeds() {
            FloatBuffer data=ParticleMesh.create(offsets);
            glGenBuffers(2,buffer,0);
            glBindBuffer(GL_ARRAY_BUFFER,buffer[0]);
            glBufferData(GL_ARRAY_BUFFER,data.remaining()*4,data,GL_STATIC_DRAW);
            if (offsets[5]-offsets[1]!=6*ParticleDial.PER_DIGIT+ParticleDial.DOTS)
                throw new IllegalStateException("Particle count mismatch");
            uploadShape(DialLayout.current);
        }

        private void uploadShape(DialLayout next) {
            stroke=next.stroke;
            corner=next.corner;
            ParticleDial.Shape shape=new ParticleDial.Shape(stroke,corner);
            for (int i=0;i<areas.length;i++) areas[i]=(float)shape.area(i);
            FloatBuffer data=ParticleDial.targets(shape);
            glBindBuffer(GL_ARRAY_BUFFER,buffer[1]);
            glBufferData(GL_ARRAY_BUFFER,data.remaining()*4,data,GL_STATIC_DRAW);
        }

        @Override public void onSurfaceChanged(GL10 ignored,int width,int height) {
            this.width=width; this.height=height;
            glViewport(0,0,width,height);
            last=0;
        }

        private static float red(int rgb) { return (rgb>>16)/255f; }
        private static float green(int rgb) { return ((rgb>>8)&255)/255f; }
        private static float blue(int rgb) { return (rgb&255)/255f; }
        private static void color(int uniform,int rgb) {
            glUniform3f(uniform,red(rgb),green(rgb),blue(rgb));
        }

        private void use(Program p) {
            glUseProgram(p.id);
            glEnableVertexAttribArray(p.seed);
            glVertexAttribPointer(p.seed,4,GL_FLOAT,false,0,0);
            glUniform2f(p.screen,width,viewportHeight);
            glUniform1f(p.phase,phase);
            glUniform1f(p.turn,turn);
            glUniform1f(p.level,level);
            glUniform4f(p.motion,greeting,listening,waiting,speaking);
            glUniform2f(p.mood,happy,gentle);
            glUniform1f(p.morph,morph);
            if (p.target>=0) {
                glDisableVertexAttribArray(p.target);
                glDisableVertexAttribArray(p.origin);
                glUniform1f(p.change,change);
                glUniform1f(p.dialPhase,dialPhase);
                glUniform4f(p.glyph,(164+layout.gap)/186f,layout.colon*.01f,layout.seconds,layout.mix*.01f);
                glUniform4f(p.grains,layout.density*.01f,layout.size*.01f,layout.variation*.01f,layout.brightness*.01f);
                glUniform4f(p.movement,layout.drift*.01f,layout.bend*.01f,layout.trail*.01f,layout.twinkle*.01f);
                color(p.inkA,layout.colorA); color(p.inkB,layout.colorB);
                color(p.inkC,layout.colorC); color(p.inkD,layout.colorD);
                int bg=layout.background;
                float paper=Math.min(1,Math.max(0,2*(.21f*red(bg)+.72f*green(bg)+.07f*blue(bg))-.1f));
                glUniform2f(p.lighting,1+morph*(layout.glow*.01f-1),paper*morph);
                glUniform4f(p.dialLayout,layout.width*.01f,layout.height*.01f,layout.x,layout.y);
            }
        }

        // Slice the same cloud grains by digit. During the initial morph each slice
        // still uses its own cloud layer. Once settled only seven draws are needed.
        private void drawClock() {
            glEnableVertexAttribArray(points.target);
            glEnableVertexAttribArray(points.origin);
            int start=offsets[1], layer=1;
            for (int i=0;i<dial.digits.length;i++) {
                int end=start+(i==6 ? ParticleDial.DOTS : ParticleDial.PER_DIGIT);
                glUniform1f(points.centre,ParticleDial.CENTRES[i]);
                glUniform2f(points.inkArea,areas[dial.previous[i]],areas[dial.digits[i]]);
                int local=0;
                while (start<end) {
                    if (!settled && start==offsets[layer+1]) layer++;
                    int stop=settled ? end : Math.min(end,offsets[layer+1]);
                    glUniform1i(points.layer,layer);
                    glBindBuffer(GL_ARRAY_BUFFER,buffer[0]);
                    glVertexAttribPointer(points.seed,4,GL_FLOAT,false,0,start*16);
                    glBindBuffer(GL_ARRAY_BUFFER,buffer[1]);
                    glVertexAttribPointer(points.target,4,GL_FLOAT,false,0,
                            (dial.digits[i]*ParticleDial.PER_DIGIT+local)*16);
                    glVertexAttribPointer(points.origin,4,GL_FLOAT,false,0,
                            (dial.previous[i]*ParticleDial.PER_DIGIT+local)*16);
                    glDrawArrays(GL_POINTS,0,stop-start);
                    local+=stop-start;
                    start=stop;
                }
            }
        }

        @Override public void onDrawFrame(GL10 ignored) {
            if(points==null || width<1 || height<1)return;
            // Read the immutable settings once so each frame uses a single revision.
            layout=DialLayout.current;
            if (layout.stroke!=stroke || layout.corner!=corner) uploadShape(layout);
            long now=SystemClock.uptimeMillis();
            if(last==0 || now-last>500) { started=now; frames=0; }
            float dt=last==0 ? .033f : Math.min(.12f,(now-last)/1000f);
            last=now;
            Motion state=ProbeService.motion;
            boolean showTime=dialWanted && state==Motion.REST;
            if (!animate) morph=showTime ? 1 : 0;
            else if (showTime) morph=Math.min(1,morph+dt/1.85f);
            else morph=Math.max(0,morph-dt/.68f);
            if (morph>0) {
                long wall=System.currentTimeMillis();
                dial.read(wall,layout.hour12!=0);
                change=animate && layout.flight>0 ? Math.min(1,(wall%1000)/(float)layout.flight) : 1;
            }
            settled=morph==1;
            float expand=morph*morph*(3-2*morph);
            int top=Math.round(assistantTop*(1-expand));
            int bottom=Math.round(Math.max(0,height-assistantBottom)*(1-expand));
            if (assistantBottom<=assistantTop || top+bottom>=height) top=bottom=0;
            viewportHeight=height-top-bottom;
            int bg=layout.background;
            glClearColor(red(bg),green(bg),blue(bg),1);
            glClear(GL_COLOR_BUFFER_BIT);
            Expression face=ProbeService.expression;
            float mix=animate ? 1-(float)Math.exp(-dt*8) : 1;
            greeting+=mix*((state==Motion.GREETING?1:0)-greeting);
            listening+=mix*((state==Motion.LISTENING?1:0)-listening);
            waiting+=mix*((state==Motion.WAITING?1:0)-waiting);
            speaking+=mix*((state==Motion.SPEAKING?1:0)-speaking);
            happy+=mix*((face==Expression.HAPPY?speaking:0)-happy);
            gentle+=mix*((face==Expression.GENTLE?speaking:0)-gentle);
            float target=animate && state!=Motion.REST && state!=Motion.WAITING ? VoicePulse.current() : 0;
            level+=(target-level)*(1-(float)Math.exp(-dt*(target>level?32:8)));
            if(animate) {
                dialPhase+=dt*.008f*layout.speed;
                phase+=dt*(.80f+.23f*level+.58f*waiting+.44f*greeting-.14f*gentle);
                turn+=dt*(.32f+1.36f*waiting+.31f*speaking+.34f*level+.37f*happy);
            }
            glBindBuffer(GL_ARRAY_BUFFER,buffer[0]);
            if (!settled) {
                // Only the background extends halfway behind the footer. Keep
                // the original origin and scale for the cloud and its glow.
                int extension=bottom/2;
                glViewport(0,bottom-extension,width,viewportHeight+extension);
                glDisable(GL_BLEND);
                use(field);
                color(field.backdrop,bg);
                glUniform1f(field.viewportBottom,bottom);
                glDrawArrays(GL_TRIANGLES,0,3);
            }
            glViewport(0,bottom,width,viewportHeight);
            glEnable(GL_BLEND);
            use(points);
            if (!settled) {
                for (int layer=0;layer<8;layer++) {
                    if (morph>0 && layer>=1 && layer<=4) continue;
                    glUniform1i(points.layer,layer);
                    glDrawArrays(GL_POINTS,offsets[layer],offsets[layer+1]-offsets[layer]);
                }
            }
            if (morph>0) drawClock();
            if(!reported && ++frames>=90) {
                Log.i("PALX04","particles_render size="+width+"x"+viewportHeight+" fps="
                    + Math.round((frames-1)*10000f/Math.max(1,now-started))*.1f+" glError="+glGetError());
                reported=true;
            }
        }
    }
}
