'use strict';
const {chromium}=require('playwright'),assert=require('node:assert/strict');

const shared=require('../../recovery/x8f/clock-layout.json');

// Render the actual shaders with a controlled wall clock in an isolated page.
// Normalise total emitted colour by ink area, not by the bounding box of a digit.
async function coverage(d){
  const c=document.createElement('canvas');c.width=1280;c.height=800;
  const gl=c.getContext('webgl',{alpha:false,depth:false,antialias:false});
  const pixels=new Uint8Array(c.width*c.height*4);
  let next,now=0;
  window.requestAnimationFrame=cb=>{next=cb};
  await createRenderer(c,d);
  function draw(h,m,s,ms){
    Date.now=()=>new Date(2026,0,1,h,m,s,ms).getTime();
    next(now+=100);
    gl.readPixels(0,0,c.width,c.height,gl.RGBA,gl.UNSIGNED_BYTE,pixels);
    if(gl.getError())throw Error('clock coverage readback');
  }
  function total(left,right,bottom=0,top=800){
    let sum=0;
    for(let y=bottom;y<top;y++)for(let x=left;x<right;x++){
      const i=(y*1280+x)*4;
      sum+=.2126*pixels[i]+.7152*pixels[i+1]+.0722*pixels[i+2];
    }
    return sum;
  }
  const area=k=>inkArea(k,masks[k],d.stroke,d.corner);
  const dotArea=Math.PI*(14.2*d.colon/100)**2;
  const digits=[],dots=[];
  for(let k=0;k<10;k++){
    let base=0,hour=0,tens=0,units=0,upper=0,lower=0;
    for(let frame=0;frame<6;frame++){
      draw(k,10+k,2,970);
      base+=total(0,315)/area(0);
      hour+=total(315,590)/area(k);
      upper+=total(600,680,400,800)/dotArea;
      lower+=total(600,680,0,400)/dotArea;
      tens+=total(700,950)/area(1);
      units+=total(955,1280)/area(k);
    }
    digits.push(hour/base,tens/base,units/base);
    dots.push(upper/base,lower/base);
  }
  // 00:11 -> 00:12. No cut at either endpoint, visible particles in flight.
  d.speed=0;
  draw(0,11,59,999);
  const before=pixels.slice();
  draw(0,12,0,0);
  const startMatches=before.every((v,i)=>v===pixels[i]);
  draw(0,12,0,450);
  const midway=pixels.slice();
  draw(0,12,0,999);
  const end=pixels.slice();
  draw(0,12,1,0);
  const endMatches=end.every((v,i)=>v===pixels[i]);
  const changed=midway.some((v,i)=>v!==before[i] && v!==end[i]);
  d.seconds=1;d.colon=0;
  draw(11,11,11,980);
  const hidden=total(405,467)+total(813,875);
  d.colon=118;draw(11,11,11,980);
  const bothDots=Math.min(total(405,467),total(813,875));
  return {digits:[Math.min(...digits),Math.max(...digits)],dots:[Math.min(...dots),Math.max(...dots)],
          startMatches,endMatches,changed,hidden,bothDots};
}

(async()=>{
 const browser=await chromium.launch({headless:true,executablePath:process.env.PA_CHROMIUM||undefined,args:['--disable-background-networking','--use-angle=swiftshader','--enable-unsafe-swiftshader']});
 // Always use a disposable editor. Only its simulated peer acknowledges writes.
 const server=require('node:child_process').spawn('python3',['-Bu','-c',`
from tempfile import TemporaryDirectory
from pathlib import Path
import clock_editor as ce
import sys, threading
with TemporaryDirectory() as d:
    root = Path(d)
    (root/'clock-layout.json').write_text('{"width":91,"height":52,"x":-30,"y":0}')
    server = ce.start(root, 0)
    def echo():
        received = None
        while not done.wait(.05):
            received = server.editor.offer(received)
    done = threading.Event()
    threading.Thread(target=echo, daemon=True).start()
    print(server.server_port)
    sys.stdin.read()
    done.set()
    server.shutdown()
`],{cwd:require('node:path').join(__dirname,'..'),stdio:['pipe','pipe','inherit']});
 try{
 const [port]=await require('node:events').once(server.stdout,'data',{signal:AbortSignal.timeout(5000)});
 const url='http://127.0.0.1:'+Number(port.toString().trim())+'/';
 const p=await browser.newPage({viewport:{width:1360,height:824}});
 p.setDefaultTimeout(6000);
 const errors=[];
 p.on('console',m=>{if(m.type()==='error')errors.push(m.text())});p.on('pageerror',e=>errors.push(e.message));
 await p.goto(url);await p.waitForSelector('canvas[data-ready="true"]');
 const get=()=>p.evaluate(()=>({...layout}));
 const state=async()=>await (await p.request.get(url+'state')).json();
 const baseline=(await state()).layout;
 assert.equal(baseline.width,91);
 assert.equal(baseline.height,52);
 assert.deepEqual(baseline,{...shared,width:91,height:52,x:-30,y:0});
 await p.locator('#stroke').fill('76');
 await p.click('#tab1');
 assert.equal(await p.locator('#corner').getAttribute('max'),'36');
 await p.locator('#corner').fill('36');
 await p.click('#tab0');
 await p.click('#reset');
 const def=await get();
 assert.equal(Object.keys(def).length,28);
 assert.deepEqual(def,shared);
 await p.locator('#stroke').fill('16');assert.equal((await get()).corner,8);
 await p.click('#undo');assert.deepEqual(await get(),def);
 await p.click('#redo');assert.equal((await get()).stroke,16);
 await p.click('#reset');
 await p.locator('#width').fill('100');assert.equal((await get()).x,0);
 await p.click('#reset');
 const edits=[
 {stroke:44,density:57,height:59,width:84,x:16,y:-40},
 {corner:8,gap:30,colon:135,seconds:0,hour12:1,idle:18},
 {size:82,variation:62,brightness:122,glow:135,twinkle:128},
 {colorA:0x321fab,colorB:0xfbad23,colorC:0x3366cc,colorD:0xcab7f3,background:0x211637,mix:24},
 {speed:68,drift:185,flight:790,bend:50,trail:80}];
 for (let i=0;i<edits.length;i++){
  await p.click('#tab'+i);
  for(const [key,value] of Object.entries(edits[i])){
   const input=p.locator('#'+key);
   if(['seconds','hour12'].includes(key))await input.locator('button').nth(value).click();
   else if(key.startsWith('color')||key==='background')await input.fill('#'+value.toString(16).padStart(6,'0'));
   else await input.fill(String(value));
   assert.equal((await get())[key],value,key);
  }
 }
 const expected=Object.assign({},...edits);
 assert.deepEqual(await get(),expected);
 await p.locator('[data-mode=roll]').click();
 await p.waitForTimeout(1900);
 assert.deepEqual((await state()).layout,baseline,'slider persisted prematurely');
 assert.deepEqual(await get(),expected);
 await p.locator('#compare').hover();await p.mouse.down();
 assert.deepEqual(await p.evaluate(()=>({...view})),baseline);
 await p.mouse.up();await p.waitForTimeout(180);
 assert.deepEqual(await p.evaluate(()=>({...view})),expected);

 await p.click('#apply');
 await p.waitForFunction(()=>document.querySelector('#status').textContent==='家庭屏已确认');
 assert.deepEqual((await state()).layout,expected);
 await p.reload();await p.waitForSelector('canvas[data-ready="true"]');
 assert.deepEqual(await get(),expected);
 await p.click('#reset');await p.click('#restore');assert.deepEqual(await get(),expected);
 await p.click('#reset');await p.click('#apply');await p.waitForFunction(()=>snapshot.applied);
 assert.deepEqual((await state()).layout,def);
 await p.locator('#density').fill('62');await p.click('#restore');
 assert.deepEqual(await get(),def);
 await p.click('#guides');await p.locator('canvas').press('Shift+ArrowDown');
 assert.equal((await get()).y,10);await p.click('#recenter');assert.equal((await get()).x,0);
 assert.equal(await p.evaluate(()=>document.querySelector('canvas').getContext('webgl').getError()),0);
 assert.deepEqual(errors,[]);
 console.log('PASS 28 controls, preview only, compare, save, state, reload, reset, restore, undo/redo, bounds, nudge, WebGL');
 const probe=await browser.newPage();
 await probe.route('**/clock.js',r=>r.fulfill({contentType:'text/javascript',body:''}));
 await probe.goto(url);
 const report=await probe.evaluate(coverage,shared);
 console.log('Clock optical coverage',report);
 assert.ok(report.digits[0]>.95 && report.digits[1]<1.05);
 assert.ok(report.dots[0]>.92 && report.dots[1]<1.08);
 assert.ok(report.startMatches && report.endMatches && report.changed);
 assert.ok(report.hidden===0 && report.bothDots>0);
 console.log('PASS 0-9, both colon dots, seconds visibility and flight continuity');
 }finally{server.stdin.end();await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
