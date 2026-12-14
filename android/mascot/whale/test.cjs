'use strict';
const assert = require('node:assert/strict');
const path = require('node:path');
const fs = require('node:fs');
const {pathToFileURL} = require('node:url');
const {chromium} = require('playwright');
const root = path.resolve(__dirname, '../../assets/mascot');
const states = [
  ['REST', 'NEUTRAL', 'rest'], ['GREETING', 'NEUTRAL', 'greeting'],
  ['LISTENING', 'NEUTRAL', 'listening'], ['WAITING', 'NEUTRAL', 'waiting'],
  ['WORKING', 'NEUTRAL', 'working'], ['SPEAKING', 'NEUTRAL', 'speaking'], ['SPEAKING', 'HAPPY', 'happy'],
  ['SPEAKING', 'GENTLE', 'gentle']
];
function webp(slug, duration) {
  const data = fs.readFileSync(path.join(root,'whale',slug+'.webp'));
  assert.equal(data.toString('ascii', 8, 12),'WEBP');
  let frames = 0, ms = 0, loops;
  for (let p=12; p<data.length; p+=8+data.readUInt32LE(p+4)+(data.readUInt32LE(p+4)%2)) {
    const key = data.toString('ascii',p,p+4);
    if (key==='ANIM') loops = data.readUInt16LE(p+12);
    if (key==='ANMF') { frames++; ms+=data.readUIntLE(p+20,3); }
  }
  assert.equal(loops,0);
  if(duration) assert(frames>=5 && ms===duration,slug+' timing');
  else assert(frames>=120 && ms>=5000 && Math.abs(ms-frames*1000/24)<1);
  return ms;
}
(async()=>{
  const browser=await chromium.launch({executablePath:process.env.PA_CHROMIUM||undefined,
    args:['--disable-background-networking']});
  try {
    const page=await browser.newPage({offline:true,viewport:{width:1280,height:476}});
    const errors=[];
    page.on('pageerror',e=>errors.push(e.message));
    page.on('console',m=>{if(m.type()==='error')errors.push(m.text())});
    page.on('request',r=>{
      if(!r.url().startsWith('file:'))errors.push('external request');
      if(/\/rice(-still)?\.webp$/.test(r.url()))errors.push('archived animation requested');
    });
    const url=pathToFileURL(path.join(root,'index.html')).href;
    const command=(m,x,live=true)=>page.evaluate(args=>window.paSetCharacter(...args),[m,x,live]);
    const check=async(slug)=>{
      const size=await page.evaluate(async name=>{
        const img=document.getElementById('character');
        if(!img.src.endsWith('/whale/'+name+'.webp'))throw Error(name+' expected, got '+img.src);
        await img.decode();
        return [img.naturalWidth,img.naturalHeight];
      },slug);
      assert.deepEqual(size,[576,576]);
    };
    await page.goto(url);
    await check('rest-still');
    for(const [motion,expression,slug] of states) {
      webp(slug);
      await command(motion,expression,false); await check(slug+'-still');
      await command(motion,expression); await check(slug);
      const first=await page.screenshot();
      await page.waitForTimeout(425);
      assert(!first.equals(await page.screenshot()),slug+' did not animate');
      console.log('OK',slug);
    }
    await page.setViewportSize({width:800,height:316});
    await page.clock.install();
    await page.clock.pauseAt(new Date(Date.now()+2000));
    await page.goto(url);
    await command('WAITING','NEUTRAL'); await check('waiting');
    await page.clock.fastForward(webp('waiting')-1); await check('waiting');
    await page.clock.fastForward(60000); await check('waiting');
    await command('WORKING','NEUTRAL'); await check('working');
    await command('WAITING','NEUTRAL'); await check('waiting');
    await command('SPEAKING','HAPPY'); await check('happy');
    await command('REST','NEUTRAL'); await check('rest');
    webp('rice'); // Retain the approved source for future style matching.
    await page.clock.fastForward(webp('rest')*5); await check('rest');
    await page.clock.fastForward(3600000); await check('rest');
    await command('REST','NEUTRAL',false); await check('rest-still');
    await command('REST','NEUTRAL'); await check('rest');
    await page.clock.fastForward(webp('rest')*5); await check('rest');
    await command('GREETING','NEUTRAL'); await check('greeting');
    await page.clock.fastForward(6000); await check('greeting');
    await command('WAITING','NEUTRAL'); await check('waiting');
    await command('WAITING','NEUTRAL',false); await check('waiting-still');
    await page.clock.fastForward(60000); await check('waiting-still');
    await command('LISTENING','NEUTRAL'); await check('listening');
    await page.clock.fastForward(60000); await check('listening');
    const profiles = JSON.parse(fs.readFileSync(path.join(root,'layout.json'))).devices;
    for (const [device,profile] of Object.entries(profiles)) {
      const {width,height,items:{avatar},poseScales} = profile;
      await page.setViewportSize({width,height});
      await page.goto(url);
      await page.evaluate(data=>window.paSetLayout(data),profile);
      const ground = avatar.y + height * avatar.scale / 100 * (533/576 - 0.5);
      const checkPose = async slug => {
        await check(slug);
        const [x,foot,side] = await page.evaluate(()=>{
          const rect = document.getElementById('character').getBoundingClientRect();
          return [rect.left+rect.width/2,rect.top+rect.height*533/576,rect.width];
        });
        assert(Math.abs(x-avatar.x)<0.1,device+' '+slug+' horizontal anchor');
        assert(Math.abs(foot-ground)<0.1,device+' '+slug+' foot anchor');
        assert(Math.abs(side-height*avatar.scale*poseScales[slug]/10000)<0.1,device+' '+slug+' scale');
      };
      for (const [motion,expression,slug] of states) {
        await command(motion,expression);
        await checkPose(slug);
      }
      await command('REST','NEUTRAL');
      await checkPose('rest');
      const clock=page.locator('#whale-clock');
      assert(!await clock.isVisible());
      await page.evaluate(()=>window.paClock(true));
      assert(await clock.isVisible());
      const readClock=()=>clock.getAttribute('data-time');
      const start=await readClock();
      await page.clock.fastForward(60000);
      const time=await readClock();
      assert.notEqual(time,start);
      assert.equal(time,await page.evaluate(()=>new Date().toTimeString().slice(0,5)));
      assert(await clock.evaluate(svg=>!!(svg.compareDocumentPosition(document.getElementById('character'))&
        Node.DOCUMENT_POSITION_FOLLOWING)));
      for(const mode of ['vertical','horizontal','vertical']){
        assert.equal(await clock.getAttribute('data-mode'),mode);
        assert.equal(await readClock(),time);
        const digits=await clock.locator('path[data-digit]').evaluateAll(paths=>paths.map(path=>{
          const r=path.getBoundingClientRect();
          return {digit:path.dataset.digit,left:r.left,right:r.right,top:r.top,bottom:r.bottom,y:r.y+r.height/2};
        }));
        assert.equal(digits.map(d=>d.digit).join(''),time.replace(':',''));
        assert(digits.every(d=>d.left>width*.4 && d.right<width && d.top>0 && d.bottom<height));
        assert(digits[0].right<digits[1].left && digits[2].right<digits[3].left);
        assert.equal(await clock.locator('g circle').count(),mode==='vertical'?0:2);
        if(mode==='vertical')assert(digits[0].bottom<digits[2].top);
        else assert(digits.every(d=>Math.abs(d.y-digits[0].y)<height*.02) && digits[1].right<digits[2].left);
        await page.evaluate(vertical=>window.paClock(true,vertical),mode==='horizontal');
      }
      await page.evaluate(()=>window.paClock(false));
      await checkPose('rest');
      // The minute test above already drew a clip. Start from a fresh deck.
      await page.goto(url);
      await page.evaluate(data=>window.paSetLayout(data),profile);
      await command('REST','NEUTRAL'); await checkPose('rest');
      const catalog=await page.evaluate(()=>window.paIdleClips);
      assert.equal(Object.keys(catalog).length,12);
      // Observe a complete shuffle cycle with real image decodes and a virtual clock.
      await page.evaluate(()=>window.paClock(true,true));
      const seen=new Set(); let previous;
      for (let i=0;i<=12;i++){
        await page.clock.fastForward(6050);
        const key=await page.evaluate(()=>document.getElementById('character').src.split('/').pop().split('.')[0]);
        assert(key in catalog,key);
        assert.notEqual(key,previous,'consecutive repeat '+key);
        previous=key;
        if(i===12)break;
        assert(!seen.has(key),key);seen.add(key);
        const duration=webp(key,catalog[key][1]);
        await checkPose(key);
        assert(await clock.isVisible());
        await page.clock.fastForward(duration+40);
        await checkPose('rest');
      }
      assert.equal(seen.size,12);
      await command('GREETING','NEUTRAL');
      await page.clock.fastForward(10000);await checkPose('greeting');
      await command('REST','NEUTRAL');
      await page.clock.fastForward(6100);
      await command('REST','NEUTRAL',false);
      await page.clock.fastForward(12000);await check('rest-still');
      await command('REST','NEUTRAL');
      await page.clock.fastForward(6100);
      await page.evaluate(()=>window.paClock(false));
      await checkPose('rest');
      await page.clock.fastForward(60000);await checkPose('rest');
      console.log('OK',device,'12 idle clips, interrupt, pause, touch and clock');
      assert(!await clock.isVisible());
      console.log('OK',device,'eight pose scales and common foot anchor',ground);
    }
    assert.deepEqual(errors,[]);
    console.log('PASS 8 original animations, 12 idle clips, no rice, clock, interrupt and pause');
  } finally {await browser.close()}
})().catch(e=>{console.error(e); process.exitCode=1});
