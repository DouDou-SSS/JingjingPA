precision highp float;
attribute vec4 seed;
attribute vec4 dialPoint;
attribute vec4 oldPoint;
uniform float morph;
uniform float centre;
uniform vec2 inkArea;  // old and new stroke unions, or one unscaled colon dot
uniform float change;
// Width, height, then the centre offset (positive right and down).
uniform vec4 dialLayout;
uniform vec4 glyph;      // spacing ratio, colon scale, show seconds, secondary colour share
uniform vec4 grains;     // density, diameter, size variation, brightness
uniform vec4 movement;   // drift range, path curvature, tail, twinkle
uniform vec3 inkA, inkB, inkC, inkD;
uniform float dialPhase;
uniform vec2 screen;
uniform float phase;
uniform float turn;
uniform float level;
// greeting, listening, waiting, speaking
uniform vec4 motion;
uniform vec2 mood;
uniform int layer;
varying mediump vec3 tint;
varying mediump float core;
varying mediump vec2 trail;

const float PI=3.14159265;
const float TAU=6.28318531;

const vec3 ice=vec3(.105,.785,1.);
const vec3 aqua=vec3(.22,1.,.83);
const vec3 honey=vec3(1.,.475,.082);
const vec3 amber=vec3(1.,.24,.042);
const vec3 light=vec3(1.,.87,.47);
mat2 rot(float a){ float c=cos(a),s=sin(a); return mat2(c,s,-s,c); }
float square(float v){ return v*v; }

// The ellipse lies in the unit disc. Each target's radius was measured
// before stretching to screen space, so every layout preserves containment.
vec2 resting(vec4 target,vec2 orbit) {
    float range=6.8*movement.x;
    float r=target.z*range/max(.0001,target.z+range);
    return target.xy+r*orbit;
}

void clockPoint(float t,float aspect,float scale,vec2 activeEnds,inout vec3 pos,inout vec3 color,
                inout float size,inout float luminance){
    float a=seed.x, b=seed.y, c=seed.z, u=seed.w;
    float id=fract(c*13.19+a*7.47+u*2.69);
    // Low-discrepancy samples keep the size and colour mix balanced even in
    // tiny groups. Rank stays with the same particle through every flight.
    float grain=fract(dialPoint.w*.61803399);
    float spin=t*(.80+.87*c)+TAU*id;
    float wobble=t*(.36+.35*u)+a*23.8+u*11.;
    vec2 orbit=vec2(cos(spin),sin(spin)*(.72+.28*cos(wobble)))*rot(wobble);
    vec2 from=resting(oldPoint,orbit);
    vec2 to=resting(dialPoint,orbit);
    vec2 diff=to-from;
    float arrival=fract(c*23.37+u*17.91+b*2.49);
    float draw=smoothstep(.17*id,.75+.25*arrival,change);
    float travel=4.*draw*(1.-draw);
    vec2 local=mix(from,to,draw);
    bool shortClock=glyph.z<.5;
    vec2 pixels=vec2(shortClock ? 1.54 : 1.,1.80)*dialLayout.xy;
    vec2 velocity=vec2(0.);
    // A curved path from the actual previous location. No teleporting,
    // brightness cross-fade or random excursions on the unchanged digits.
    if(travel>0. && dot(diff,diff)>.01){
        float distanceToGo=length(diff);
        vec2 bend=vec2(-diff.y,diff.x)*(2.*u-1.)*min(.35,36./distanceToGo)*movement.y;
        local+=travel*bend;
        velocity=pixels*(diff+4.*(1.-2.*draw)*bend)*sqrt(travel);
    }
    if(centre==0.){
        vec2 pivot=sign(dialPoint.xy)*vec2(212.5,77.2);
        local=pivot+glyph.y*(local-pivot);
        local.x+=shortClock ? -pivot.x : pivot.x*(glyph.x-1.);
    }else{
        local.x+=(centre+(shortClock ? 211.5 : 0.))*glyph.x;
    }
    vec2 dest=local*pixels+vec2(dialLayout.z,-dialLayout.w);
    vec2 unit=vec2(aspect/640.,1./400.);
    float blend=smoothstep(.22*id,.78+.22*id,morph);
    float flight=4.*blend*(1.-blend);
    vec2 arc=vec2(.27*sin(c*29.+a*8.),.46*cos(u*41.+a*11.));
    pos.xy=mix(pos.xy,dest*unit,blend)+flight*arc;
    float warm=step(1.-glyph.w,fract(dialPoint.w*.41421356));
    vec3 blue=mix(inkA,inkB,u);
    vec3 gold=mix(inkC,inkD,c);
    float glow=.5+.5*movement.w*sin(wobble+spin*.34);
    float diameter=3.50+1.42*grain+.72*smoothstep(.96,1.,grain);
    diameter=mix(4.22,diameter,grains.z)*grains.y*1.37;
    // Only the surplus or newly needed grains fade during a change of area.
    float energy=(.53+.21*glow+.18*grain)*mix(activeEnds.x,activeEnds.y,draw);
    color=mix(color,mix(blue,gold,warm),blend);
    luminance=mix(luminance,energy*grains.w,blend)+flight*.12;
    size=mix(size,diameter*sqrt(dialLayout.x*dialLayout.y),blend);
    core=mix(core,1.72,blend);
    // A short tapered wake, in point diameters. It vanishes at both ends.
    float speed=length(velocity);
    if(speed>.01){
        vec2 direction=velocity/speed;
        float tail=min(11.,speed*.043)*blend*movement.z;
        pos.xy-=direction*(.5*tail)*unit;
        trail=vec2(direction.x,-direction.y)*tail/(size*scale);
    }
}

void cloudPoint(float t,float aspect,inout vec3 pos,inout vec3 color,
                inout float size,inout float luminance){
    float hello=motion.x;
    float hear=motion.y;
    float think=motion.z;
    float say=motion.w;
    float drive=level*(1.+.26*mood.x-.20*mood.y);
    float a=seed.x, b=seed.y, c=seed.z, u=seed.w;
    float breadth=1.0+.032*sin(t*1.46)+.041*hello-.12*hear-.16*think+.117*drive;
    float noise=sin(u*227.+phase*1.3);
    float glint=.74+.26*noise;
    if(layer==0){
        // Fine stellar dust: sparse, with parallax and no hard edges at the rails.
        pos=vec3((2.*a-1.)*aspect,(b*2.-1.)*.985,c);
        pos.x+=.026*sin(t*.25+u*22.);
        pos.y+=.021*cos(t*.34+a*13.);
        size=1.65+4.5*pow(c,9.);
        luminance=(.08+.36*c)*glint*(1.-smoothstep(.72,1.,abs(pos.y)));
        color=mix(ice,honey,step(.80,u));
    }else if(layer==1){
        // Scintillation in a rotating volume. Density increases near the shell.
        float z=2.*a-1.,az=b*TAU+turn*.61;
        float ring=sqrt(max(0.,1.-z*z));
        pos=vec3(cos(az)*ring,z,sin(az)*ring);
        float ripple=sin(pos.x*4.+t*1.35+pos.z*2.)*cos(pos.y*6.-t*.85);
        float rad=.67*pow(c,.16)+(.063+.07*drive)*ripple+.022*sin(11.*pos.y+3.*az-t);
        pos*=rad;
        pos.xy*=rot(-.38+turn*.19);
        color=mix(amber,light,.21+.57*c);
        if(u>.79)color=ice;
        size=2.+2.9*u*u;
        luminance=(.08+.21*c)*glint;
    }else if(layer==2 || layer==3){
        // A rotating family of twisted spherical stream surfaces. Adjacent
        // particles stay on the same strand, with a wave traveling along it.
        float band=floor(b*8.);
        float lane=fract(b*8.)-.5;
        float theta=a*TAU+turn*(.27+.042*band)+band*2.19;
        float swirl=sin(theta*3.+band*2.74+t*.66+.55*lane);
        float warp=cos(theta*2.-band*1.17+t*.49);
        float lat=.13+.45*sin(2.*theta+band+t*.37)+
            (.45+.16*drive)*lane + .15*swirl + .07*warp;
        float radius=.56+.052*sin(band*3.73)+.098*warp+.035*swirl+
            .08*lane + (c-.5)*.015 + .065*drive*sin(5.*theta-5.5*t+band);
        float polar=radius*cos(lat);
        pos=vec3(cos(theta)*polar,sin(lat)*radius,sin(theta)*polar);
        pos.yz*=rot(.89*band+.48*turn+.34*cos(t*.56+band));
        pos.xy*=rot(.61*band+.21*turn+.26*sin(band+t*.37));
        pos.xz*=rot(.32*turn);
        if(layer==3){
            pos*=1.05+.36*square(c);
            pos.y+=(u-.5)*.084;
        }
        float shine=.5+.5*cos(3.*theta+band+lane-1.08*t);
        color=mix(amber,light,.14+.73*shine);
        if(band==2. || band==6.)color=mix(vec3(.033,.22,.85),ice,shine);
        size=layer==3 ? 3.1+6.0*pow(u,4.) : 1.75+1.85*c;
        luminance=(.22+.76*shine)*(.55+.45*u)*glint;
        if(layer==3)luminance*=.45+.92*pow(u,5.);
    }else if(layer==4){
        // The inner particles form a luminous nucleus rather than a solid disk.
        float theta=a*TAU+turn*1.52;
        float lat=(b-.5)*PI;
        float r=(.04+.27*sqrt(c))*(.93+.26*sin(theta*3.+t*1.4+lat));
        pos=r*vec3(cos(theta)*cos(lat),sin(lat),sin(theta)*cos(lat));
        pos.yz*=rot(.72*turn);
        pos.xy*=rot(.41+.29*turn);
        size=2.+3.*u*u;
        luminance=(.13+.48*u)*glint;
        color=mix(honey,light,1.-c);
    }else if(layer==5){
        // Narrow orbital filaments, at distinct inclinations and depths.
        float band=floor(b*5.);
        float lane=fract(b*5.)-.5;
        float theta=a*TAU+turn*.64+band*1.7;
        float r=.84+.11*band+.036*sin(3.*theta+band+t*.32)+.025*lane;
        pos=vec3(r*cos(theta),sin(2.*theta+t*.93+band)*.051+lane*.066,r*sin(theta));
        pos.yz*=rot(.14+.061*band+.13*sin(.53*t+band));
        pos.xy*=rot(-.29+.118*band+.16*sin(.4*t+band));
        pos.y*=1.0+.4*think;
        float streak=pow(.5+.5*cos(theta*2.-1.6*t+band),4.);
        size=1.65+1.5*c+3.7*pow(u,14.);
        luminance=(.078+.49*streak)*(.44+.56*glint);
        color=band==1.||band==4. ? honey : ice;
        pos.z*=.52;
    }else if(layer==6){
        // Segmented calibration arcs. Only the short side quadrants are lit.
        float theta=(a-.5)*1.43;
        float r=1.23+.035*b;
        float mark=step(.965,c);
        pos.xy=vec2(cos(theta)*u,sin(theta))*r;
        color=mix(ice,light,mark);
        size=2.05+1.5*mark;
        luminance=(.22+.38*mark)*(.68+.28*cos(theta*7.+turn*1.8));
    }else{
        // Two banks of signal traces, reaching toward the particle cloud.
        float x=mix(min(1.58,aspect*.69),aspect-.15,a);
        float amp=(.018+.011*hear+.014*say+.016*think)*(.76+.24*sin(t*2.+a*13.))+
            (.19+.055*sin(t*4.+a*10.))*drive;
        float s=sin(PI*a);
        float y=amp*s*(.27+.73*square(cos(8.*a-t*.7)))*b;
        pos.xy=vec2(u*x,y);
        color=mix(ice,aqua,drive);
        size=2.95;
        luminance=(.46+.34*c)*(.54+.46*smoothstep(.04,.65,s));
    }
    if(layer>=1 && layer<=5){
        // Smoothly change the field, preserving continuity across voice states.
        float r=length(pos);
        float pulse=sin(17.*r-t*6.);
        float perspective=1.+pos.z*.13;
        pos.xy*=perspective*breadth;
        pos.xy*=1.+drive*.051*pulse;
        if(layer<=4){
            pos.x*=1.+.24*think;
            pos.y*=1.-.20*think;
            pos.xy*=rot(think*.7*sin(t*1.8)+.04*hello);
            pos.xy+=.052*hear*vec2(sin(t*2.2+pos.y*4.),cos(t*2.2+pos.x*4.));
            // Magnify the body and soften only the outermost excursions.
            // A radial roll-off keeps loud syllables from clipping the poles.
            pos.xy*=1.46;
            float edge=max(0.,length(pos.xy)-.72);
            pos.xy/=1.+.94*edge*edge;
            pos.x*=1.085;
            size*=1.20;
        } else {
            pos.xy*=vec2(min(1.37,aspect*.62),1.16);
            size*=1.12;
        }
        float front=smoothstep(-.74,.82,pos.z);
        size*=.81+.47*front+.11*drive;
        luminance*=.43+.83*front+.57*drive;
        color=mix(color,mix(ice,aqua,.35+.5*front),.88*hear);
        color=mix(color,vec3(.35,.44,1.),.64*think);
        color=mix(color,vec3(1.,.43,.35),.49*mood.y);
        color=mix(color,light,.25*hello+.22*mood.x+.14*drive);
        float mote=step(.993,u);
        size+=mote*5.;
        luminance+=mote*.63*glint;
        luminance*=1.-smoothstep(.91,.994,abs(pos.y));
    }
}

void main(){
    float aspect=screen.x/screen.y;
    float scale=clamp(screen.y/480.,.50,1.42);
    trail=vec2(0.);
    float size=2.0;
    core=2.75;
    vec3 pos=vec3(0.);
    vec3 color=ice;
    float luminance=1.;
    if(morph<1.) cloudPoint(phase,aspect,pos,color,size,luminance);
    if(morph>0.){
        // Same particle count per unit area everywhere. At 40% preserve the
        // original 0 (~59,760 units); at 100% fit the largest 8 (68,400).
        float density=5760.*grains.x/(54000.+14400.*grains.x);
        vec2 counts=inkArea*density;
        if(centre==0.) counts=glyph.y>0. ? max(vec2(1.),counts*glyph.y*glyph.y) : vec2(0.);
        vec2 activeEnds=step(vec2(oldPoint.w,dialPoint.w),counts);
        bool retained=activeEnds.x+activeEnds.y>0.;
        if(glyph.z<.5 && (centre>100. || (centre==0. && dialPoint.x>0.))) retained=false;
        if(layer>=1 && layer<=4 && retained){
            clockPoint(dialPhase,aspect,scale,activeEnds,pos,color,size,luminance);
        }else{
            luminance*=1.-smoothstep(0.,.65,morph);
            if(morph>=.65) pos.xy=vec2(2.*aspect,2.);
        }
    }
    gl_Position=vec4(pos.x/aspect,pos.y,0.,1.);
    gl_PointSize=max(1.3,size*scale)*(1.+length(trail));
    tint=color*luminance*min(1.,scale*1.16);
}
