precision mediump float;
uniform vec2 screen;
uniform float viewportBottom;
uniform vec4 motion;
uniform float level;
uniform float phase;
uniform float morph;
uniform vec3 backdrop;

void main(){
    // Pixels are measured in units of half the stage height.
    vec2 localPixel=gl_FragCoord.xy-vec2(0.,viewportBottom);
    vec2 q = (localPixel * 2.0 - screen)/screen.y;
    // Lengthen only the lower gradient. The top fade and centre stay fixed.
    float extension = floor(viewportBottom*.5);
    float edge = q.y < 0.0 ? 1.0+2.0*extension/screen.y : 1.0;
    float fade = 1.0-smoothstep(0.73,edge,abs(q.y));
    float r2=dot(q,q)/1.96;
    vec3 blue=vec3(0.016,0.19,0.26);
    vec3 gold=vec3(0.34,0.115,0.02);
    float emphasis = 1.0+level*.75;
    float radial=1.0/(1.0+r2*6.0);
    vec3 aura=blue*(radial*.72 + .23*exp(-r2*1.6));
    vec3 glow=mix(gold,blue*1.7,motion.y);
    aura+=glow*(.31*exp(-r2*2.2)+.65*exp(-r2*17.0));
    aura+=glow*pow(max(0.0,1.0-abs(q.y)*55.0),4.0)*radial*.38;
    float across=exp(-q.y*q.y*14.0) * exp(-abs(q.x)*.75);
    aura+=blue*(across*.28 + .085*exp(-r2*.36));
    vec2 pitch = fract(abs(q)*6.0+.5)-.5;
    float lattice = (1.0-smoothstep(.003,.015,min(abs(pitch.x),abs(pitch.y))));
    float guide = smoothstep(.9,1.5,abs(q.x))*(1.0-smoothstep(.1,.84,abs(q.y)));
    aura+=vec3(.007,.027,.036)*lattice*guide;
    if(morph>0.){
        aura*=1.-smoothstep(.02,.93,morph);
    }
    vec3 sky=vec3(.01176,.03529,.06275);
    float footer = smoothstep(.75,1.,-localPixel.y/max(1.,extension));
    gl_FragColor=vec4(mix(sky,backdrop,max(morph,footer))+fade*aura*emphasis,1.0);
}
