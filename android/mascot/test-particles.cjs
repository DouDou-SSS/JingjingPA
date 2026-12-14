'use strict';
// Use the Android shaders verbatim with a fixed test cloud. Hold time constant
// when comparing input levels, so orbital motion cannot make a test pass.
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const {chromium} = require('playwright');
const shader = name => fs.readFileSync(path.join(__dirname, '../assets/particles', name), 'utf8');

(async () => {
  const browser = await chromium.launch({
    executablePath: process.env.PA_CHROMIUM || undefined,
    args: ['--disable-background-networking', '--use-angle=swiftshader', '--enable-unsafe-swiftshader']
  });
  try {
    const page = await browser.newPage({offline: true});
    const results = await page.evaluate(([vert, frag, field]) => {
      const canvas = document.createElement('canvas');
      const w = canvas.width = 800, h = canvas.height = 300;
      const gl = canvas.getContext('webgl', {antialias:false});
      if (!gl) throw new Error('WebGL unavailable');
      function program(v, f) {
        const p = gl.createProgram();
        for (const [kind, source] of [[gl.VERTEX_SHADER,v], [gl.FRAGMENT_SHADER,f]]) {
          const s = gl.createShader(kind);
          gl.shaderSource(s,source);
          gl.compileShader(s);
          if (!gl.getShaderParameter(s,gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s));
          gl.attachShader(p,s);
        }
        gl.linkProgram(p);
        if (!gl.getProgramParameter(p,gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p));
        return p;
      }
      const sky = program('attribute vec4 seed;void main(){gl_Position=seed;}', field);
      const clouds = program(vert,frag);
      const data = [-1,-1,0,1, 3,-1,0,1, -1,3,0,1];
      let n = 1717;
      const rand = () => (n = n*16807 % 2147483647) / 2147483647;
      for (let i=0;i<2400;i++) data.push(rand(),rand(),rand(),rand());
      for (const sign of [-1,1]) for (let i=0;i<60;i++) for (let j=-8;j<=8;j++)
        data.push(i/59,j/8,rand(),sign);
      gl.bindBuffer(gl.ARRAY_BUFFER,gl.createBuffer());
      gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(data),gl.STATIC_DRAW);
      gl.blendFunc(gl.ONE,gl.ONE);
      let reference;
      function draw(state,level,phase=1,mood=0) {
        for (const p of [sky,clouds]) {
          gl.useProgram(p);
          const u = key => gl.getUniformLocation(p,key);
          const a = gl.getAttribLocation(p,'seed');
          gl.enableVertexAttribArray(a);
          gl.vertexAttribPointer(a,4,gl.FLOAT,false,0,0);
          gl.uniform2f(u('screen'),w,h);
          gl.uniform2f(u('lighting'),1,0);
          gl.uniform1f(u('phase'),phase);
          gl.uniform1f(u('turn'),.38);
          gl.uniform1f(u('level'),level);
          gl.uniform2f(u('mood'),+(mood===1),+(mood===2));
          gl.uniform4fv(u('motion'),[1,2,3,4].map(i=>+(state===i)));
          if (p===sky) {
            gl.disable(gl.BLEND);
            gl.drawArrays(gl.TRIANGLES,0,3);
          } else {
            gl.enable(gl.BLEND);
            for (let i=0;i<8;i++) {
              gl.uniform1i(u('layer'),i);
              gl.drawArrays(gl.POINTS,i<6?3:2403,i<6?2400:2040);
            }
          }
        }
        const pix = new Uint8Array(w*h*4);
        gl.readPixels(0,0,w,h,gl.RGBA,gl.UNSIGNED_BYTE,pix);
        if (gl.getError()!==gl.NO_ERROR) throw new Error('GL draw failed');
        if (!reference) reference=pix;
        let core=0, bars=0, changed=0;
        for(let i=0;i<w*h;i++) {
          const x=Math.abs(i%w-w/2), y=Math.abs(Math.floor(i/w)-h/2);
          if (x<110 && y<110) {
            core+=pix[4*i]+pix[4*i+1]+pix[4*i+2];
            if (Math.abs(pix[4*i+1]-reference[4*i+1])>16) changed++;
          }
          if (x>200 && y>6 && pix[4*i+1]>72) bars++;
        }
        return {core,bars,changed};
      }
      return {
        rest:draw(0,0), later:draw(0,0,1.8), greet:draw(1,.4),
        listenQuiet:draw(2,0), listenLoud:draw(2,.85), wait:draw(3,0),
        speakQuiet:draw(4,0), speakLoud:draw(4,.85),
        happy:draw(4,.85,1,1), gentle:draw(4,.85,1,2)
      };
    },[shader('particle.vert'),shader('point.frag'),shader('field.frag')]);
    console.table(results);
    // At a silent pause the centre can exactly match rest at the same phase.
    for (const name of ['later','greet','listenQuiet','wait','speakLoud'])
      assert.ok(results[name].changed>500,name+' did not move the cloud');
    assert.ok(results.happy.bars>results.speakLoud.bars && results.gentle.bars<results.speakLoud.bars);
    for (const mode of ['listen','speak']) {
      const quiet=results[mode+'Quiet'], loud=results[mode+'Loud'];
      assert.ok(loud.core>quiet.core*1.1 && loud.bars>quiet.bars+50,mode+' level had no effect');
    }
    console.log('OK: phase, motion, mood and audio level response');
  } finally { await browser.close(); }
})().catch(error=>{console.error(error); process.exitCode=1;});
