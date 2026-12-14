'use strict';
const $ = id => document.getElementById(id);
const copy = obj => JSON.parse(JSON.stringify(obj));
const same = (a,b) => JSON.stringify(a) === JSON.stringify(b);
const clamp = (n,min,max) => Math.min(max,Math.max(min,Math.round(n)));
const names = ['星鲸潮汐','深海书房','晚霞车站','珊瑚浅湾'];
const poses = {
  rest:['安静待命','早上好，我是鲸鲸'], greeting:['挥手回应','我在'], listening:['侧耳聆听','我在听，请说'],
  waiting:['托腮思考','正在思考'], working:['电脑前工作','正在工作'], speaking:['普通回答','今天想聊点什么呢？'],
  happy:['开心回答','太好了！'], gentle:['温柔回答','别着急，我们慢慢来。']
};
// Coordinates are centers in device pixels. Avatar scale uses screen height as
// the square WebP's side. Other scales are relative to each device's controls.
const idleNames=Object.keys(window.paIdleClips);
for(const key of idleNames)poses[key]=['待机 · '+window.paIdleClips[key][0],''];
const labels = {
  avatar:'大肥鱼 · 角色', caption:'对话字幕', talk:'按住说话', voiceWake:'语音唤醒',
  replay:'重播', stopSpeech:'停止播报', time:'时间', battery:'电量', connect:'Mac 连接',
  clockLayout:'时钟排版', newSession:'新建会话', sessions:'会话列表', style:'切换形象', settings:'系统设置'
};
// Keep hidden artwork settings in the v2 file without exposing them in the picker or URL.
const archivedPoses=['rice'];
const storedPoses=[...Object.keys(poses),...archivedPoses];
const defaultScales=()=>Object.fromEntries(storedPoses.map(key=>[key,100]));
// Upgrade files and unsaved drafts in memory only. Never rewrite on page load.
function upgrade(data){
  if(![1,2].includes(data?.version))return data;
  const next=copy(data);
  for(const key of modelKeys){
    const profile=next.devices?.[key];
    if(!profile||typeof profile!=='object')return null;
    if(data.version===1)profile.poseScales=defaultScales();
    // Older saved layouts have all the original controls but no idle scales.
    if(profile.poseScales)for(const slug of idleNames){
      if(!Object.hasOwn(profile.poseScales,slug))profile.poseScales[slug]=100;
    }
    if(profile.items && !profile.items.clockLayout){
      const items=profile.items;
      profile.items={};
      for(const [id,pos] of Object.entries(items)){
        if(id==='newSession')profile.items.clockLayout=copy(defaults.devices[key].items.clockLayout);
        profile.items[id]=pos;
      }
    }
  }
  next.version=2;
  return next;
}
// Standalone file copy of assets/mascot/layout.json, checked in test.cjs.
const defaults = {
  "version": 2,
  "background": "03",
  "devices": {
    "x8f": {
      "width": 1280,
      "height": 800,
      "items": {
        "avatar": {"x":439,"y":422,"scale":100},
        "time": {"x":83,"y":49,"scale":100},
        "battery": {"x":188,"y":49,"scale":100},
        "connect": {"x":376,"y":49,"scale":100},
        "clockLayout": {"x":550,"y":49,"scale":100},
        "newSession": {"x":710,"y":49,"scale":100},
        "sessions": {"x":882,"y":49,"scale":100},
        "style": {"x":1054,"y":49,"scale":100},
        "settings": {"x":1214,"y":49,"scale":100},
        "caption": {"x":970,"y":422,"scale":100},
        "talk": {"x":1114,"y":146,"scale":100},
        "voiceWake": {"x":1144,"y":742,"scale":100},
        "replay": {"x":1092,"y":612,"scale":100},
        "stopSpeech": {"x":1111,"y":677,"scale":100}
      },
      "poseScales": {
        "rest": 100,
        "greeting": 100,
        "listening": 96,
        "waiting": 100,
        "working": 87,
        "speaking": 100,
        "happy": 100,
        "gentle": 100,
        "rice": 95
      }
    },
    "lx04": {
      "width": 800,
      "height": 480,
      "items": {
        "avatar": {"x":274,"y":253,"scale":100},
        "time": {"x":52,"y":29,"scale":100},
        "connect": {"x":235,"y":29,"scale":100},
        "clockLayout": {"x":344,"y":29,"scale":100},
        "newSession": {"x":444,"y":29,"scale":100},
        "sessions": {"x":551,"y":29,"scale":100},
        "style": {"x":659,"y":29,"scale":100},
        "settings": {"x":759,"y":29,"scale":100},
        "caption": {"x":593,"y":253,"scale":150},
        "talk": {"x":678,"y":100,"scale":124},
        "voiceWake": {"x":715,"y":445,"scale":100},
        "replay": {"x":678,"y":367,"scale":100},
        "stopSpeech": {"x":692,"y":406,"scale":100}
      },
      "poseScales": {
        "rest": 100,
        "greeting": 100,
        "listening": 96,
        "waiting": 100,
        "working": 87,
        "speaking": 100,
        "happy": 100,
        "gentle": 100,
        "rice": 95
      }
    }
  }
};
for(const model of Object.values(defaults.devices)){
  for(const slug of idleNames)model.poseScales[slug]=100;
}
const localFile = location.protocol==='file:';
const storageKey = 'PA.whale.layout.v2';
const modelKeys = Object.keys(defaults.devices);
const dims = {scale:'大小',x:'水平位置',y:'垂直位置'};
let layout=copy(defaults), saved=null, device='x8f', target='avatar', mode=0;
let paused=matchMedia('(prefers-reduced-motion: reduce)').matches;
let drag=null, sliderBefore=null, noticeTimer, busy=false;
const undo=[], redo=[];
const current=()=>layout.devices[device];
const piece=id=>$('piece-'+id);
const value=()=>current().items[target];
const snapshot=()=>({layout:copy(layout),device,target,pose:$('pose').value});
function notify(message){
  clearTimeout(noticeTimer);
  $('notice').textContent=message;
  $('notice').hidden=false;
  noticeTimer=setTimeout(()=>$('notice').hidden=true,3200);
}
function pressed(group,index){
  [...$(group).children].forEach((b,i)=>b.setAttribute('aria-pressed',String(i===index)));
}
function remember(){
  try{localStorage.setItem(storageKey,JSON.stringify({layout,device,saved}));}catch{}
}
function updateStatus(){
  $('undo').disabled=!undo.length;
  $('redo').disabled=!redo.length;
  $('status').textContent=busy?'正在保存…':same(layout,saved)?(localFile?'已导出':'已保存到 Mac'):
    !saved&&same(layout,defaults)?'初始布局':'尚未保存';
}
function record(before){
  if(!before || same(layout,before.layout))return;
  undo.push(before);
  if(undo.length>100)undo.shift();
  redo.length=0;
  remember();
  updateStatus();
}
function historyStep(from,to){
  if(!from.length || drag)return;
  to.push(snapshot());
  const entry=from.pop();
  ({layout,device,target}=entry);
  $('pose').value=entry.pose;
  preview();
  setMode(0);
  render();
  remember();
}
function fit(){
  $('screen').style.transform='scale('+($('view').getBoundingClientRect().width/current().width)+')';
}
// This preview preference is local to the browser. Each PA device remembers its own choice.
const clockKey=key=>'PA.whale.clock.'+key;
const stacked={};
for(const key of modelKeys){
  stacked[key]=true;
  try{stacked[key]=localStorage.getItem(clockKey(key))!=='horizontal';}catch{}
}
function whaleTick(){
  window.drawWhaleClock(current(),stacked[device]);
}
function clockLabel(){
  const button=piece('clockLayout'), label=stacked[device]?'竖排':'横排';
  button.querySelector('span').textContent=label;
  button.title='点按切换并预览，拖动调整位置';
  button.setAttribute('aria-label','时钟当前'+label+'，回车切换，方向键移动');
  if(mode===3)whaleTick();
}
function toggleClockLayout(){
  stacked[device]=!stacked[device];
  try{localStorage.setItem(clockKey(device),stacked[device]?'vertical':'horizontal');}catch{}
  clockLabel();
  setMode(3);
}
let clockTimer;
function setMode(index){
  clearInterval(clockTimer);
  document.body.classList.toggle('whale-idle', index===3);
  if(index===3){whaleTick();clockTimer=setInterval(whaleTick,1000);}
  mode=index;
  compare(false);
  $('compare').disabled=index===2||$('pose').value==='rest';
  pressed('mode',index);
  document.body.classList.toggle('clean',index>0);
  document.body.classList.toggle('empty',index===2);
  if(index>0){target='avatar';$('target').value=target;clearOutline();renderSliders();}
}
function sceneUrl(code){
  return code+'.png'+(code==='04'?'?v=ba1e7a83':'');
}
function showScene(){
  const bg=layout.background;
  $('scene').src=sceneUrl(bg);
  $('original').href=sceneUrl(bg);
  pressed('choices',Number(bg)-1);
}
function changeScene(n){
  const before=snapshot();
  layout.background='0'+(1+(n+names.length)%names.length);
  showScene();
  record(before);
}
// The loop stills share a floor near source row 533 of 576. Scale around
// that point, leaving the saved neutral center and other controls untouched.
function sizePose(element,key){
  const {items,poseScales,height}=current();
  const base=height*items.avatar.scale/100;
  const side=base*poseScales[key]/100;
  element.style.setProperty('--sidePx',side+'px');
  element.style.left=items.avatar.x+'px';
  element.style.top=(items.avatar.y+(base-side)*(533/576-.5))+'px';
}
function renderPose(){
  const key=$('pose').value;
  const scales=current().poseScales;
  const slider=$('poseScale');
  slider.value=$('poseScaleNumber').value=scales[key];
  slider.style.setProperty('--fill',(100*(scales[key]-slider.min)/(slider.max-slider.min))+'%');
  $('resetPose').disabled=scales[key]===100;
  $('compare').disabled=mode===2||key==='rest';
  for(const option of $('pose').options){
    const n=scales[option.value];
    const text=poses[option.value][0]+(n===100?'':' · '+n+'%');
    if(option.text!==text)option.text=text;
  }
  draw('avatar');
}
function compare(active){
  const show=active&&!$('compare').disabled;
  $('reference').hidden=!show;
  $('compare').setAttribute('aria-pressed',String(show));
  document.body.classList.toggle('comparing',show);
}
function editPose(n){
  if(mode===2)setMode(0);
  current().poseScales[$('pose').value]=clamp(n,40,160);
  renderPose();
}
function bindPose(){
  const slider=$('poseScale'), input=$('poseScaleNumber'), button=$('compare');
  let before=null;
  slider.oninput=()=>{
    before??=snapshot();
    editPose(slider.valueAsNumber);
  };
  slider.onchange=()=>{record(before);before=null;};
  function commit(n){
    const original=snapshot();
    if(Number.isFinite(n))editPose(n);
    else renderPose();
    record(original);
  }
  input.onchange=()=>commit(input.valueAsNumber);
  input.onkeydown=e=>{
    if(e.key==='Escape'){renderPose();input.blur();}
    if(e.key==='Enter')input.blur();
  };
  $('resetPose').onclick=()=>commit(100);
  button.onpointerdown=e=>{
    if(!e.isPrimary||e.button!==0)return;
    button.setPointerCapture(e.pointerId);
    compare(true);
  };
  button.onkeydown=e=>{
    if(e.key===' '||e.key==='Enter'){e.preventDefault();compare(true);}
  };
  button.onkeyup=button.onblur=button.onpointerup=button.onpointercancel=
    button.onlostpointercapture=()=>compare(false);
  window.addEventListener('blur',()=>compare(false));
}
function preview(){
  compare(false);
  const key=$('pose').value;
  $('avatar').src='whale/'+key+(paused?'-still':'')+'.webp';
  $('still').textContent=paused?'播放动画':'暂停动画';
  $('still').setAttribute('aria-pressed',String(paused));
  $('caption').textContent=$('longText').checked?'今天的工作已经完成，\n还有什么想和我聊的吗？':poses[key][1];
  draw('caption');
}
function limits(id,axis){
  if(axis==='scale')return id==='avatar'?[25,155]:[55,180];
  const horizontal=axis==='x';
  const total=horizontal?current().width:current().height;
  if(id==='avatar')return [0,total];
  // Reserve two lines for speech so changing pose never moves the caption anchor.
  const el=piece(id), size=axis==='x'?el.offsetWidth:el.offsetHeight;
  const base=id==='caption'?(horizontal?current().width*.18:current().height*.14):size;
  const pad=Math.ceil(base*current().items[id].scale/200)+3;
  return [pad,total-pad];
}
function draw(id){
  const item=current().items[id], el=piece(id);
  el.style.left=item.x+'px';
  el.style.top=item.y+'px';
  if(id==='avatar'){
    sizePose(el,$('pose').value);
    sizePose($('reference'),'rest');
    draw('caption');
  }else{
    el.style.setProperty('--zoom',item.scale/100);
    if(id==='caption'){
      // Match CartoonBoard's available width before zoom, including the avatar hit area.
      const {width,height,items:{avatar}}=current();
      let usable=2*(Math.min(item.x,width-item.x)-4);
      const gap=Math.floor(Math.abs(item.x-avatar.x)-height*avatar.scale/100*.315-4);
      if(item.scale>100&&gap>0)usable=Math.min(usable,2*gap);
      const available=Math.max(1,Math.floor(usable/Math.max(1,item.scale/100)));
      const chars=Math.max(1,...$('caption').textContent.split('\n').map(line=>line.length));
      const font=Math.min(device==='x8f'?38:23,available/chars);
      el.style.fontSize=font+'px';
    }
  }
}
function renderSliders(){
  for(const axis of Object.keys(dims)){
    const control=$(axis), field=$(axis+'Number'), [min,max]=limits(target,axis);
    const n=value()[axis];
    for(const input of [control,field]){
      input.min=min;input.max=max;input.value=n;
    }
    control.style.setProperty('--fill',((n-min)/(max-min)*100)+'%');
  }
  $('scaleLabel').textContent=target==='avatar'?'全部动作大小':'缩放比例';
}
function clearOutline(){
  document.querySelectorAll('.selected').forEach(el=>el.classList.remove('selected'));
}
function choose(id,highlight=true){
  target=id;
  if(mode===2 || (mode!==0&&id!=='avatar'))setMode(0);
  $('target').value=id;
  clearOutline();
  if(highlight)piece(id).classList.add('selected');
  renderSliders();
}
function render(){
  const {width,height,items}=current();
  document.body.classList.toggle('compact',device==='lx04');
  $('resolution').textContent=width+' × '+height;
  pressed('device',modelKeys.indexOf(device));
  $('screen').style.width=width+'px';
  $('screen').style.height=height+'px';
  $('target').replaceChildren();
  for(const id in labels){
    if(!items[id])continue;
    $('target').add(new Option(labels[id],id));
    draw(id);
  }
  if(!items[target])target='avatar';
  showScene();
  clockLabel();
  renderPose();
  fit();
  if(mode===2){target='avatar';$('target').value=target;renderSliders();}
  else choose(target,false);
  updateStatus();
}
function move(changes){
  if(mode===2)setMode(0);
  const item=value();
  if('scale' in changes)item.scale=clamp(changes.scale,...limits(target,'scale'));
  for(const axis of ['x','y'])item[axis]=clamp(changes[axis]??item[axis],...limits(target,axis));
  draw(target);
  renderSliders();
}
function align(axis,n,event){
  const {width,height,items}=current();
  const guide=axis==='x'?$('guideX'):$('guideY');
  guide.hidden=true;
  if(!$('snap').checked || event.altKey)return n;
  const options=[(axis==='x'?width:height)/2];
  if(mode===0)for(const [id,p] of Object.entries(items))if(id!==target)options.push(p[axis]);
  const nearest=options.reduce((a,b)=>Math.abs(b-n)<Math.abs(a-n)?b:a);
  if(Math.abs(nearest-n)>5/drag.ratio||nearest!==clamp(nearest,...limits(target,axis)))return n;
  guide.hidden=false;
  guide.style[axis==='x'?'left':'top']=nearest+'px';
  return nearest;
}
function startDrag(id,e){
  if(drag||!e.isPrimary||e.button!==0)return;
  if(document.activeElement instanceof HTMLInputElement)document.activeElement.blur();
  e.preventDefault();
  choose(id);
  const el=piece(id);
  el.focus({preventScroll:true});
  el.setPointerCapture(e.pointerId);
  el.classList.add('dragging');
  drag={pointer:e.pointerId,startX:e.clientX,startY:e.clientY,original:{...value()},before:snapshot(),
        ratio:$('screen').getBoundingClientRect().width/current().width};
}
function onDrag(e){
  if(!drag||e.pointerId!==drag.pointer)return;
  const {original,startX,startY,ratio}=drag;
  if(target==='clockLayout'&&!drag.moved&&Math.hypot(e.clientX-startX,e.clientY-startY)<4)return;
  drag.moved=true;
  const x=original.x+(e.clientX-startX)/ratio;
  const y=original.y+(e.clientY-startY)/ratio;
  move({x:align('x',x,e),y:align('y',y,e)});
}
function finishDrag(e,cancel=false){
  if(!drag || (e&&drag.pointer!==e.pointerId))return;
  const {before,pointer,original}=drag;
  const toggle=target==='clockLayout' && e?.type==='pointerup' && !cancel && !drag.moved;
  drag=null;
  piece(target).classList.remove('dragging');
  if(piece(target).hasPointerCapture(pointer))piece(target).releasePointerCapture(pointer);
  $('guideX').hidden=$('guideY').hidden=true;
  if(cancel)move(original);
  else record(before);
  if(toggle)toggleClockLayout();
}
function bindSliders(){
  for(const [axis,title] of Object.entries(dims)){
    const wrapper=document.createElement('div');
    wrapper.innerHTML='<div class="rangeLine"><label id="'+axis+'Label" for="'+axis+'">'+title+
      '</label><label class="field"><input type="number" step="1" id="'+axis+'Number" aria-label="'+title+'数值">'+
      (axis==='scale'?'%':'px')+'</label></div><input type="range" id="'+axis+'" step="1">';
    $('sliders').append(wrapper);
    const slider=$(axis), input=$(axis+'Number');
    slider.oninput=()=>{
      if(!sliderBefore)sliderBefore=snapshot();
      move({[axis]:slider.valueAsNumber});
    };
    slider.onchange=()=>{record(sliderBefore);sliderBefore=null;};
    input.onchange=()=>{
      const before=snapshot();
      if(Number.isFinite(input.valueAsNumber))move({[axis]:input.valueAsNumber});
      else renderSliders();
      record(before);
    };
    input.onkeydown=e=>{
      if(e.key==='Escape'){renderSliders();input.blur();}
      if(e.key==='Enter')input.blur();
    };
  }
}
function shortcuts(e){
  const typing=e.target.matches('input[type=number]');
  if(e.defaultPrevented || typing)return;
  if(e.key==='Escape'){finishDrag(null,true);clearOutline();document.activeElement.blur();return;}
  if(drag)return;
  if(e.target===piece('clockLayout') && (e.key==='Enter'||e.key===' ')){
    e.preventDefault();toggleClockLayout();return;
  }
  if(e.metaKey||e.ctrlKey){
    if(e.key.toLowerCase()==='z'){e.preventDefault();$(e.shiftKey?'redo':'undo').click();}
    if(e.key.toLowerCase()==='s'){e.preventDefault();$('save').click();}
    return;
  }
  if(e.target.matches('select,input'))return;
  if(/^[1-4]$/.test(e.key))changeScene(+e.key-1);
  const shifts={ArrowUp:[0,-1],ArrowDown:[0,1],ArrowLeft:[-1,0],ArrowRight:[1,0]};
  if(shifts[e.key]&&mode!==2){
    e.preventDefault();
    const before=snapshot(), [dx,dy]=shifts[e.key], step=e.shiftKey?10:1;
    move({x:value().x+step*dx,y:value().y+step*dy});
    record(before);
  }
}
function downloadable(data){
  const file=new Blob([JSON.stringify(data,null,2)+'\n'],{type:'application/json'});
  const a=document.createElement('a');
  a.download='小帕-卡通布局.json';
  a.href=URL.createObjectURL(file);
  a.click();
  setTimeout(()=>URL.revokeObjectURL(a.href),2000);
}
async function save(){
  if(busy||drag)return;
  const data=copy(layout);
  busy=true;$('save').disabled=true;updateStatus();
  try{
    if(localFile)downloadable(data);
    else{
      const response=await fetch('/layout',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)});
      if(!response.ok||!same(data,await response.json()))throw Error('write failed');
    }
    saved=data;
    remember();
    notify(localFile?'已请求下载布局文件':'两款机型的布局已保存到 Mac');
  }catch{
    notify('保存失败，请点“导出布局”保留调整。');
  }finally{
    busy=false;$('save').disabled=false;updateStatus();
  }
}
function valid(candidate){
  if(candidate?.version!==2||!['01','02','03','04'].includes(candidate.background))return false;
  return modelKeys.every(key=>{
    const def=defaults.devices[key], p=candidate.devices?.[key];
    if(p?.width!==def.width||p.height!==def.height||
       !storedPoses.every(k=>Number.isInteger(p.poseScales?.[k])&&p.poseScales[k]>=40&&p.poseScales[k]<=160))return false;
    return Object.keys(def.items).every(id=>{
      const fields=p.items?.[id];
      return fields&&Object.keys(dims).every(axis=>Number.isInteger(fields[axis]))&&
        fields.x>=0&&fields.x<=p.width&&fields.y>=0&&fields.y<=p.height&&fields.scale>0&&fields.scale<=180;
    });
  });
}
async function init(){
  let draft;
  try{
    draft=JSON.parse(localStorage.getItem(storageKey)??localStorage.getItem('PA.whale.layout.v1'));
    if(draft){draft.layout=upgrade(draft.layout);draft.saved=upgrade(draft.saved);}
  }catch{draft=null;}
  let readable=true;
  if(!localFile){
    try{
      const response=await fetch('/layout',{cache:'no-store'});
      if(!response.ok)throw Error();
      saved=upgrade(await response.json());
      if(saved!==null&&!valid(saved))throw Error();
    }catch{
      saved=null;readable=false;
      notify('未能读取保存文件，请先导出当前布局。');
    }
  }else if(valid(draft?.saved))saved=draft.saved;
  if(saved)layout=copy(saved);
  if(valid(draft?.layout)&&(same(draft.saved,saved)||!readable))layout=draft.layout;
  if(modelKeys.includes(draft?.device))device=draft.device;
  const initialDevice=new URLSearchParams(location.search).get('device');
  if(modelKeys.includes(initialDevice))device=initialDevice;
  names.forEach((name,i)=>{
    const b=document.createElement('button'), code='0'+(i+1);
    b.innerHTML='<img alt="" draggable="false" src="'+sceneUrl(code)+'"><strong><b>'+code+'</b>'+name+
      '<svg viewBox="0 0 24 24"><path d="m5 12 5 5 9-10"/></svg></strong>';
    b.onclick=()=>changeScene(i);
    $('choices').append(b);
  });
  for(const [key,info] of Object.entries(poses))$('pose').add(new Option(info[0],key));
  const initialPose=new URLSearchParams(location.search).get('pose');
  if(Object.hasOwn(poses,initialPose))$('pose').value=initialPose;
  $('pose').onchange=()=>{
    if(mode===2)setMode(0);
    clearOutline();
    preview();renderPose();
  };
  bindPose();
  $('still').onclick=()=>{paused=!paused;preview();};
  $('longText').onchange=preview;
  $('target').onchange=()=>{choose($('target').value);piece(target).focus({preventScroll:true});};
  [...$('device').children].forEach((b,i)=>b.onclick=()=>{
    device=modelKeys[i];render();remember();
  });
  [...$('mode').children].forEach((b,i)=>b.onclick=()=>setMode(i));
  for(const [id,name] of Object.entries(labels)){
    const el=piece(id);
    el.tabIndex=0;
    el.setAttribute('aria-label',name+'，用方向键移动');
    el.onfocus=()=>choose(id);
    el.onpointerdown=e=>startDrag(id,e);
    el.onpointermove=onDrag;
    el.onpointerup=e=>finishDrag(e);
    el.onpointercancel=e=>finishDrag(e,true);
    el.onlostpointercapture=e=>finishDrag(e);
  }
  $('screen').onpointerdown=e=>{
    if(!e.target.closest('.item')&&!drag){
      clearOutline();
      if(mode===3)setMode(0);
    }
  };
  $('resetItem').onclick=()=>{
    const before=snapshot();
    current().items[target]=copy(defaults.devices[device].items[target]);
    draw(target);renderSliders();record(before);
  };
  $('resetDevice').onclick=()=>{
    const before=snapshot();
    const reset=copy(defaults.devices[device]);
    for(const key of archivedPoses)reset.poseScales[key]=current().poseScales[key];
    layout.devices[device]=reset;
    render();record(before);
  };
  $('undo').onclick=()=>historyStep(undo,redo);
  $('redo').onclick=()=>historyStep(redo,undo);
  $('export').onclick=()=>downloadable(layout);
  $('save').onclick=save;
  $('save').disabled=!readable;
  window.addEventListener('keydown',shortcuts);
  new ResizeObserver(fit).observe($('view'));
  bindSliders();
  preview();render();
}
init().catch(()=>notify('预览加载失败，请刷新后重试。'));
