precision mediump float;
varying vec3 tint;
varying float core;
varying vec2 trail;
uniform vec2 lighting; // halo strength, background compensation

void main() {
    vec2 d = gl_PointCoord * 2.0 - 1.0;
    float along=1.;
    float len2=dot(trail,trail);
    if (len2>.0001) {
        d*=1.+sqrt(len2);
        float projection=clamp(dot(d,trail)/len2,-1.,1.);
        along=.5+.5*projection;
        d-=projection*trail;
        d*=2.-along;
    }
    float r2 = dot(d,d);
    float halo = max(0.0,1.0-r2);
    float star = max(0.0,1.0-r2*core);
    float power = along*along * (0.16*lighting.x*halo*halo + 0.9*star*star);
    gl_FragColor = vec4(tint*power, lighting.y*min(1.,power));
}
