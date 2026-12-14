'use strict';
// Same rounded-bar union as ParticleDial.Shape.area, without overlap at joints.
const masks=[63,6,91,79,102,109,125,7,127,111];
function inkArea(digit,mask,s,r){
  const cut=(1-Math.PI/4)*r*r;
  if(digit===1)return 432*s-4*cut;
  const bits=n=>{let k=0;while(n){n&=n-1;k++}return k};
  let area=bits(mask&0x49)*(164-2*s)*s+bits(mask&0x36)*(216-1.5*s)*s;
  for(const joint of [0x21,0x03,0x70,0x46,0x18,0x0c]){
    const ends=mask&joint;
    if(ends)area+=s*s-(bits(ends)===1?2:bits(ends&0x36)===2?0:1)*cut;
  }
  return area;
}

// The digit atlas is rebuilt only when the stroke or corner radius changes.
// Java's 48-bit Random, split into exact 24-bit limbs for JS numbers.
function glyphAtlas(stroke,corner,count){
  const out=new Float32Array(count*4*10);
  const half=stroke/2,r=Math.min(half,corner),side=82-half,mid=(216-half)/2;
  const bars=[[0,mid*2,82,half],[side,mid,half,mid+half],[side,-mid,half,mid+half],
    [0,-mid*2,82,half],[-side,-mid,half,mid+half],[-side,mid,half,mid+half],[0,0,82,half]];
  let hi,lo,cursor=0;
  function random(){
    const product=lo*0xece66d+11;
    hi=(hi*0xece66d+lo*0x5de+Math.floor(product/16777216))&0xffffff;
    lo=product&0xffffff;
    return hi/16777216;
  }
  const f=Math.fround;
  for(let d=0;d<10;d++){
    const lit=d===1?[[0,0,half,216]]:bars.filter((_,k)=>masks[d]&(1<<k));
    for(let i=0;i<count;i++){
      const key=181+i*104729+(i%5<2?0:d*1301081);
      hi=(key>>>24)^0x5de;lo=(key&0xffffff)^0xece66d;
      let x,y,room;
      do{
        x=f((random()*2-1)*(d===1?half:82));y=f((random()*2-1)*216);
        room=-1;
        for(const b of lit){
          const u=f(f(Math.abs(f(x-b[0]))-b[2])+r),v=f(f(Math.abs(f(y-b[1]))-b[3])+r);
          if(u>=r||v>=r)continue;
          const inset=f(r-(u<=0||v<=0?Math.max(u,v):f(Math.sqrt(f(f(u*u)+f(v*v))))));
          room=Math.max(room,inset);
        }
        room=f(room-f(1.8));
      }while(room<0);
      out[cursor++]=x;out[cursor++]=y;out[cursor++]=room;out[cursor++]=(i*2201)%count+.5;
    }
  }
  return out;
}

async function createRenderer(canvas,layout){
  const [vs,fs,mesh]=await Promise.all(['/particle.vert','/point.frag','/mesh.bin'].map(async path=>{
    const res=await fetch(path);
    if(!res.ok)throw Error(path);
    return path.endsWith('.bin')?res.arrayBuffer():res.text();
  }));
  const gl=canvas.getContext('webgl',{alpha:false,depth:false,antialias:false,powerPreference:'low-power'});
  if(!gl)throw Error('WebGL unavailable');
  const program=gl.createProgram();
  for(const [kind,source] of [[gl.VERTEX_SHADER,vs],[gl.FRAGMENT_SHADER,fs]]){
    const s=gl.createShader(kind);gl.shaderSource(s,source);gl.compileShader(s);
    if(!gl.getShaderParameter(s,gl.COMPILE_STATUS))throw Error(gl.getShaderInfoLog(s));
    gl.attachShader(program,s);
  }
  gl.linkProgram(program);
  if(!gl.getProgramParameter(program,gl.LINK_STATUS))throw Error(gl.getProgramInfoLog(program));
  gl.useProgram(program);
  const [perDigit,dots,bakedShape,...centres]=new Int32Array(mesh,0,10);
  const n=6*perDigit+dots,targets=10*perDigit+dots,stride=16;
  if(mesh.byteLength!==40+stride*(n+targets)||n!==35260)throw Error('Particle buffer mismatch');
  gl.bindBuffer(gl.ARRAY_BUFFER,gl.createBuffer());
  gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(mesh,40),gl.DYNAMIC_DRAW);
  const [seed,origin,target]=['seed','oldPoint','dialPoint'].map(name=>{
    const a=gl.getAttribLocation(program,name);gl.enableVertexAttribArray(a);return a;
  });
  const u={};
  for(const key of ['dialPhase','screen','morph','centre','change','dialLayout','layer',
    'glyph','grains','movement','inkA','inkB','inkC','inkD','lighting','inkArea']) u[key]=gl.getUniformLocation(program,key);
  gl.uniform2f(u.screen,1280,800);gl.uniform1f(u.morph,1);gl.uniform1i(u.layer,1);
  gl.viewport(0,0,1280,800);gl.enable(gl.BLEND);gl.blendFunc(gl.ONE,gl.ONE_MINUS_SRC_ALPHA);
  const rgb=v=>[(v>>16)/255,((v>>8)&255)/255,(v&255)/255];
  function digits(stamp){
    const t=new Date(stamp),hr=t.getHours(),h=layout.hour12?(hr%12||12):hr,m=t.getMinutes(),s=t.getSeconds();
    return [Math.floor(h/10),h%10,Math.floor(m/10),m%10,Math.floor(s/10),s%10,10];
  }
  let shape='',areas,last=-100,phase=0,mode='live',demoStart=0;
  const sample=new Date(2026,0,1,8,8,8,980).getTime(),roll=new Date(2026,0,1,19,59,59,0).getTime();
  function frame(now){
    requestAnimationFrame(frame);
    if(now-last<30||document.hidden)return;
    const d=layout;
    phase+=Math.min(120,now-last)*.000008*d.speed;
    last=now;
    const requested=(d.stroke<<8)|d.corner;
    if(requested!==shape){
      areas=masks.map((mask,i)=>inkArea(i,mask,d.stroke,d.corner));
      areas.push(Math.PI*14.2*14.2);
      const data=requested===bakedShape?new Float32Array(mesh,40+n*stride,perDigit*40):glyphAtlas(d.stroke,d.corner,perDigit);
      gl.bufferSubData(gl.ARRAY_BUFFER,n*stride,data);
      shape=requested;
    }
    const wall=mode==='sample'?sample:mode==='roll'?roll+(now-demoStart+470)%2000:Date.now();
    const current=digits(wall),prior=mode==='roll' && wall<roll+1000?current:digits(wall-1000);
    gl.uniform1f(u.change,d.flight?Math.min(1,(wall%1000)/d.flight):1);
    gl.uniform1f(u.dialPhase,phase);
    gl.uniform4f(u.dialLayout,d.width/100,d.height/100,d.x,d.y);
    gl.uniform4f(u.glyph,(164+d.gap)/186,d.colon/100,d.seconds,d.mix/100);
    gl.uniform4f(u.grains,d.density/100,d.size/100,d.variation/100,d.brightness/100);
    gl.uniform4f(u.movement,d.drift/100,d.bend/100,d.trail/100,d.twinkle/100);
    gl.uniform3f(u.inkA,...rgb(d.colorA));gl.uniform3f(u.inkB,...rgb(d.colorB));
    gl.uniform3f(u.inkC,...rgb(d.colorC));gl.uniform3f(u.inkD,...rgb(d.colorD));
    const [r,g,b]=rgb(d.background);
    gl.uniform2f(u.lighting,d.glow/100,Math.min(1,Math.max(0,2*(.21*r+.72*g+.07*b)-.1)));
    gl.clearColor(r,g,b,1);gl.clear(gl.COLOR_BUFFER_BIT);
    for(let i=0;i<centres.length;i++){
      gl.uniform1f(u.centre,centres[i]);
      gl.uniform2f(u.inkArea,areas[prior[i]],areas[current[i]]);
      gl.vertexAttribPointer(seed,4,gl.FLOAT,false,0,i*perDigit*stride);
      gl.vertexAttribPointer(origin,4,gl.FLOAT,false,0,(n+prior[i]*perDigit)*stride);
      gl.vertexAttribPointer(target,4,gl.FLOAT,false,0,(n+current[i]*perDigit)*stride);
      gl.drawArrays(gl.POINTS,0,i===6?dots:perDigit);
    }
    canvas.dataset.ready='true';
  }
  requestAnimationFrame(frame);
  return value=>{mode=value;demoStart=performance.now()};
}
