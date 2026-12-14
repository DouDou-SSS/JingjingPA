'use strict';
// Run against an isolated directory, never the owner's saved layout.
const {chromium}=require('playwright');
const {spawn}=require('node:child_process');
const fs=require('node:fs');
const os=require('node:os');
const path=require('node:path');
const assert=require('node:assert/strict');
const {once}=require('node:events');
const root=path.resolve(process.argv[2]);
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),'pa-layout-'));
for(const name of ['01.png','02.png','03.png','04.png','whale']){
  fs.symlinkSync(path.join(root,name==="whale"?"":"scenes",name),path.join(tmp,name));
}
const destination=path.join(tmp,'卡通布局.json');
const server=spawn('python3',['-Bu',path.join(__dirname,'serve.py'),tmp,'--port','0','--output',destination],{stdio:['ignore','pipe','inherit']});
const capture=process.env.PA_LAYOUT_CAPTURE;
(async()=>{
  const [data]=await Promise.race([once(server.stdout,'data'),once(server,'exit').then(()=>{throw Error('server exit')})]);
  const url=data.toString().trim(), errors=[];
  const browser=await chromium.launch({executablePath:process.env.PA_CHROMIUM||undefined,args:['--disable-background-networking']});
  try{
    const page=await browser.newPage({viewport:{width:1440,height:900}});
    page.setDefaultTimeout(3500);
    page.on('pageerror',e=>errors.push(e.message));
    page.on('request',r=>{
      if(!r.url().startsWith(url))errors.push('external request');
      if(/\/rice(-still)?\.webp$/.test(r.url()))errors.push('archived animation requested');
    });
    await page.goto(url);
    await page.waitForSelector('#target option',{state:'attached'});
    const screenshot=async label=>{
      await page.evaluate(async()=>{await Promise.all(Array.from(document.images,i=>i.decode()));});
      if(capture)await page.screenshot({path:path.join(capture,label+'.png'),fullPage:true});
    };
    const read=()=>page.evaluate(()=>JSON.parse(JSON.stringify(layout)));
    const model=i=>page.locator('#device button').nth(i).click();
    const bg=i=>page.locator('#choices button').nth(i).click();
    const pose=key=>page.selectOption('#pose',key);
    const inspect=()=>page.evaluate(()=>{
      const stage=document.querySelector('#screen').getBoundingClientRect();
      const boxes=Array.from(document.querySelectorAll('.item')).map(el=>[el.id,el.getBoundingClientRect()]).filter(([,b])=>b.width);
      const problems=[];
      if(document.documentElement.scrollWidth>innerWidth)problems.push('horizontal scroll');
      for(const [i,[id,b]] of boxes.entries()){
        if(b.left<stage.left-1||b.right>stage.right+1||b.top<stage.top-1||b.bottom>stage.bottom+1)problems.push('clipping '+id);
        for(const [id2,c] of boxes.slice(i+1)){
          if(b.left<c.right&&b.top<c.bottom&&b.right>c.left&&b.bottom>c.top)problems.push('overlap '+id+' '+id2);
        }
      }
      return problems;
    });
    const initial=await read();
    assert.deepEqual(initial,JSON.parse(fs.readFileSync(path.join(__dirname,'../../../assets/mascot/layout.json'))));
    const {x8f,lx04}=initial.devices;
    assert.deepEqual(lx04.poseScales,x8f.poseScales);
    // The owner tuned four LX04 controls separately from the Pro 8 layout.
    const adjusted={
      caption:{x:593,y:253,scale:150},talk:{x:678,y:100,scale:124},
      replay:{x:678,y:367,scale:100},stopSpeech:{x:692,y:406,scale:100}
    };
    for(const [name,expected] of Object.entries(adjusted))assert.deepEqual(lx04.items[name],expected);
    for(const [name,p] of Object.entries(lx04.items)){
      if(name in adjusted)continue;
      const original=x8f.items[name];
      assert.equal(p.x,Math.round(original.x*lx04.width/x8f.width));
      assert.equal(p.y,Math.round(original.y*lx04.height/x8f.height));
      assert.equal(p.scale,original.scale);
    }
    await screenshot('大肥鱼布局预览');
    assert.deepEqual(await inspect(),[]);
    await model(1);
    assert.equal(await page.locator('#piece-caption').evaluate(el=>getComputedStyle(el).fontSize),'23px');
    assert.deepEqual(await inspect(),[]);
    await page.check('#longText');
    assert.deepEqual(await inspect(),[]);
    await bg(1);await pose('working');
    await page.setViewportSize({width:1210,height:770});
    await screenshot('小屏布局预览');
    assert.equal(await page.locator('#caption').evaluate(el=>Math.round(el.offsetHeight/parseFloat(getComputedStyle(el).lineHeight))),2);
    assert.deepEqual(await inspect(),[]);
    await page.setViewportSize({width:390,height:844});
    await screenshot('窄屏布局预览');
    assert.deepEqual(await inspect(),[]);
    await page.setViewportSize({width:1374,height:838});
    await page.uncheck('#longText');await pose('rest');await bg(0);
    await page.uncheck('#snap');
    for(const [i,device] of ['x8f','lx04'].entries()){
      await model(i);
      const spec=initial.devices[device];
      const view=await page.locator('#screen').boundingBox();
      const ratio=view.width/spec.width;
      for(const [id,start] of Object.entries(spec.items)){
        const row=page.locator('#piece-'+id);
        const point=await row.boundingBox();
        const x=point.x+point.width/2,y=point.y+point.height/2;
        const dx=start.x<spec.width/2?17:-17,dy=start.y>spec.height*.7?-18:23;
        await page.mouse.move(x,y);
        await page.mouse.down();
        await page.mouse.move(x+dx*ratio,y+dy*ratio,{steps:5});
        await page.mouse.up();
        const actual=(await read()).devices[device].items[id];
        assert.equal(await page.inputValue('#target'),id);
        assert(Math.abs(actual.x-start.x-dx)<=1&&Math.abs(actual.y-start.y-dy)<=1,id+' '+JSON.stringify(actual));
        await page.click('#undo');
        assert.deepEqual((await read()).devices[device].items[id],start);
      }
      await page.selectOption('#target','avatar');
      const size=page.locator('#scale'),bar=await size.boundingBox();
      await page.mouse.click(bar.x+bar.width*.7,bar.y+bar.height*.5);
      assert((await read()).devices[device].items.avatar.scale>100);
      await page.fill('#xNumber',i?'250':'391');await page.press('#xNumber','Enter');
      await page.press('#piece-avatar','Shift+ArrowRight');
      assert.equal((await read()).devices[device].items.avatar.x,i?260:401);
      await page.click('#resetDevice');
      assert.deepEqual((await read()).devices[device],spec);
      await page.click('#undo');await page.click('#redo');await page.click('#undo');
      for(let n=0;n<4;n++){
        await bg(n);
        await page.evaluate(()=>document.querySelector('#scene').decode());
      }
      for(const key of await page.locator('#pose option').evaluateAll(ops=>ops.map(o=>o.value))){
        await pose(key);
        await page.evaluate(()=>document.getElementById('avatar').decode());
      }
    }
    const beforePoses=await read();
    const keys=await page.locator('#pose option').evaluateAll(options=>options.map(o=>o.value));
    const idle = await page.evaluate(()=>Object.keys(window.paIdleClips));
    assert.equal(idle.length,12);
    assert.deepEqual(keys,['rest','greeting','listening','waiting','working','speaking','happy','gentle',...idle]);
    const setScale=async n=>{
      await page.fill('#poseScaleNumber',String(n));
      await page.press('#poseScaleNumber','Enter');
    };
    const bounds=async selector=>page.locator(selector).evaluate(el=>{
      const box=el.getBoundingClientRect();
      return {w:box.width,foot:box.top+box.height*533/576};
    });
    for(const [i,key] of ['x8f','lx04'].entries()){
      await model(i);
      await pose('working');
      assert.equal(await page.inputValue('#poseScale'),String(initial.devices[key].poseScales.working));
      await setScale(100);
      const before=await bounds('#avatar');
      await page.focus('#poseScale');await page.keyboard.press('ArrowLeft');
      assert.equal(await page.inputValue('#poseScale'),'99');
      await setScale(82);
      const after=await bounds('#avatar');
      assert(Math.abs(after.w/before.w-.82)<.001);
      assert(Math.abs(after.foot-before.foot)<.1);
      assert.equal((await read()).devices[key].poseScales.rest,100);
      await page.locator('#compare').hover();await page.mouse.down();
      assert(await page.isVisible('#reference'));
      assert(!await page.isVisible('#avatar'));
      assert(Math.abs((await bounds('#reference')).w-before.w)<.1);
      await page.mouse.up();
      assert(await page.isVisible('#avatar'));assert(!await page.isVisible('#reference'));
      await page.click('#resetPose');
      assert.equal(await page.inputValue('#poseScale'),'100');
      await pose('listening');await page.click('#undo');
      assert.equal(await page.inputValue('#pose'),'working');
      assert.equal(await page.inputValue('#poseScale'),'82');
      await page.click('#redo');
      const expected={rice:initial.devices[key].poseScales.rice};
      for(const [n,slug] of keys.entries()){
        await pose(slug);
        const size=80+i*20+n;
        await setScale(size);expected[slug]=size;
        assert.equal(await page.inputValue('#poseScale'),String(size));
      }
      await page.click('#still');
      for(const slug of keys){
        await pose(slug);
        assert.equal(await page.inputValue('#poseScale'),String(expected[slug]));
        assert(Math.abs((await bounds('#avatar')).w/before.w-expected[slug]/100)<.001);
      }
      assert.deepEqual((await read()).devices[key].poseScales,expected);
      assert.deepEqual((await read()).devices[key].items,beforePoses.devices[key].items);
    }
    const changed=await read();
    assert.equal(changed.devices.x8f.items.avatar.x,401);
    assert.equal(changed.devices.lx04.items.avatar.x,260);
    await page.click('#still');await page.evaluate(()=>document.getElementById('avatar').decode());
    for (const i of [0,1]) {
      await model(i);
      assert.equal(await page.textContent('#piece-clockLayout span'),'竖排');
      await page.click('#piece-clockLayout');
      assert.equal(await page.getAttribute('#whale-clock','data-mode'),'horizontal');
      assert(await page.isVisible('#whale-clock'));
      await page.locator('#screen').click({position:{x:12,y:12}});
      assert.equal(await page.textContent('#piece-clockLayout span'),'横排');
      assert(await page.isVisible('#piece-clockLayout'));
      await page.press('#piece-clockLayout','Enter');
      assert.equal(await page.getAttribute('#whale-clock','data-mode'),'vertical');
      assert.deepEqual(await read(),changed);
      assert(await page.isVisible('#whale-clock') && await page.isVisible('#avatar'));
      for (const name of ['talk','replay','stopSpeech','voiceWake','caption','clockLayout','newSession','sessions','style','settings','time']) {
        assert(!await page.isVisible('#piece-'+name),name);
      }
      assert(await page.isVisible('#piece-connect'));
      assert.equal(await page.isVisible('#piece-battery'),i===0);
      await page.locator('#mode button').first().click();
      assert(await page.isVisible('#piece-talk svg') && !await page.isVisible('#whale-clock'));
    }
    await model(0);await page.click('#piece-clockLayout');
    await page.reload();await page.waitForSelector('#piece-clockLayout');
    assert.equal(await page.textContent('#piece-clockLayout span'),'横排');
    await model(1);
    assert.equal(await page.textContent('#piece-clockLayout span'),'竖排');
    await page.locator('#mode button').nth(2).click();
    assert(!await page.isVisible('#avatar'));assert(!await page.isVisible('#piece-talk'));
    await page.locator('#mode button').nth(1).click();
    assert(await page.isVisible('#avatar'));assert(!await page.isVisible('#piece-talk'));
    await page.locator('#mode button').first().click();
    assert(await page.isVisible('#piece-talk'));
    await page.click('#save');
    await page.waitForFunction(()=>document.getElementById('status').textContent==='已保存到 Mac');
    assert.deepEqual(JSON.parse(fs.readFileSync(destination)),changed);
    await page.evaluate(()=>localStorage.clear());await page.reload();
    await page.waitForSelector('#target option',{state:'attached'});
    assert.deepEqual(await read(),changed);
    assert.equal((await page.request.get(url+'制作/编译.log')).status(),404);
    assert.equal((await page.request.post(url+'layout',{data:changed,headers:{Origin:'https://example.com'}})).status(),403);
    assert.equal((await page.request.post(url+'layout',{data:{},headers:{Origin:new URL(url).origin}})).status(),400);
    assert.deepEqual(JSON.parse(fs.readFileSync(destination)),changed);
    const requestSave=data=>page.request.post(url+'layout',{data,headers:{Origin:new URL(url).origin}});
    for(const scale of [0,161,75.5,true,null]){
      const bad=structuredClone(changed);bad.devices.x8f.poseScales.working=scale;
      assert.equal((await requestSave(bad)).status(),400);
    }
    const oldLayout=structuredClone(changed);
    for(const p of Object.values(oldLayout.devices))for(const key of idle) delete p.poseScales[key];
    assert.equal((await requestSave(oldLayout)).status(),400);
    await page.evaluate(()=>localStorage.clear());
    fs.writeFileSync(destination,JSON.stringify(oldLayout));
    await page.reload();await page.waitForSelector('#target option',{state:'attached'});
    const migrated=await read();
    for(const [key,p] of Object.entries(migrated.devices)){
      assert.deepEqual(p.items,changed.devices[key].items);
      for(const slug of idle)assert.equal(p.poseScales[slug],100);
      assert.equal(p.poseScales.working,changed.devices[key].poseScales.working);
    }
    assert.deepEqual(JSON.parse(fs.readFileSync(destination)),oldLayout);
    const legacy=structuredClone(changed);
    for(const profile of Object.values(legacy.devices))delete profile.items.clockLayout;
    assert.equal((await requestSave(legacy)).status(),400);
    await page.evaluate(()=>localStorage.clear());
    fs.writeFileSync(destination,JSON.stringify(legacy));
    await page.reload();await page.waitForSelector('#target option',{state:'attached'});
    assert.deepEqual(await read(),changed);
    assert.deepEqual(JSON.parse(fs.readFileSync(destination)),legacy);
    const previous=structuredClone(legacy);
    legacy.version=1;
    for(const profile of Object.values(legacy.devices))delete profile.poseScales;
    assert.equal((await requestSave(legacy)).status(),400);
    assert.deepEqual(JSON.parse(fs.readFileSync(destination)),previous);
    await page.evaluate(()=>localStorage.clear());
    fs.writeFileSync(destination,JSON.stringify(legacy));
    await page.goto(url+'?pose=working');
    await page.waitForSelector('#target option',{state:'attached'});
    assert.equal(await page.inputValue('#pose'),'working');
    assert.deepEqual(JSON.parse(fs.readFileSync(destination)),legacy);
    const upgraded=await read();
    assert.equal(upgraded.version,2);
    for(const [key,profile] of Object.entries(legacy.devices)){
      assert.deepEqual(upgraded.devices[key].items,changed.devices[key].items);
      assert.deepEqual(Object.values(upgraded.devices[key].poseScales),Array(keys.length+1).fill(100));
    }
    await setScale(86);await page.click('#save');
    await page.waitForFunction(()=>document.getElementById('status').textContent==='已保存到 Mac');
    assert.deepEqual(JSON.parse(fs.readFileSync(destination)),await read());
    assert.deepEqual(errors,[]);
    const custom=await read();
    custom.devices.x8f.poseScales.rice=95;
    custom.devices.lx04.poseScales.rice=89;
    assert.equal((await requestSave(custom)).status(),200);
    await page.goto(url+'?pose=rice');
    await page.waitForSelector('#target option',{state:'attached'});
    assert.equal(await page.inputValue('#pose'),'rest');
    assert.equal(await page.locator('#pose option[value=rice]').count(),0);
    const checkHidden=async()=>{
      const data=await read();
      assert.equal(data.devices.x8f.poseScales.rice,95);
      assert.equal(data.devices.lx04.poseScales.rice,89);
    };
    await checkHidden();
    await page.click('#resetDevice');await checkHidden();
    await page.click('#undo');await pose('working');await setScale(87);
    await page.click('#save');
    await page.waitForFunction(()=>document.getElementById('status').textContent==='已保存到 Mac');
    await checkHidden();
    assert.deepEqual(JSON.parse(fs.readFileSync(destination)),await read());
    assert.deepEqual(errors,[]);
    console.log('PASS both profiles, 27 drag targets, vertical/horizontal clock, v2 migration, 4 scenes, 40 live scales, v1 migration, hidden rice URL fallback, archived settings preserved');
  } finally{
    await browser.close();
  }
})().catch(e=>{console.error(e);process.exitCode=1;}).finally(()=>{server.kill();fs.rmSync(tmp,{recursive:true,force:true});});
