'use strict';
const $=id=>document.getElementById(id);
const scene=$('scene'),canvas=document.querySelector('canvas');
let schema,defaults,snapshot,selectMode,saving=false,loading=false,offline=false,revision=0;
let comparing=false,drag,ready=false;
const layout={},view={},controls={},historyBack=[],historyForward=[],groups=[];
const hex=n=>'#'+n.toString(16).padStart(6,'0');
const signed=n=>(n>0?'+':'')+n;
const equal=(a,b)=>Object.keys(schema).every(k=>a[k]===b[k]);
const clamp=(n,min,max)=>Math.max(min,Math.min(max,Math.round(n)))||0;
const palette=[
  ['蓝金',0x0e75ff,0x30e8ff,0xff910a,0xffe638],
  ['冰川',0x467aff,0x2adfff,0x57e7ec,0xddfcff],
  ['极光',0x8064ff,0xcb8fff,0x12d6bf,0x82ffcc],
  ['琥珀',0xff6939,0xffb850,0xffca51,0xffefb4]
];
const sets=[
 ['常用',['笔画与粒子'],['stroke','笔画粗细','px'],['density','粒子疏密度','%'],
  ['尺寸与位置'],['height','高度','%'],['width','宽度','%'],['y','上下位置','px'],['x','左右位置','px']],
 ['字形',['数字样式'],['corner','笔画圆角','px'],['gap','数字间距','px'],['colon','冒号大小','%'],
  ['时间显示'],['hour12','时间制式',['24 小时','12 小时']],['seconds','显示秒数',['时分','时分秒']],['idle','空闲多久后进入时钟','秒']],
 ['粒子',['颗粒外观'],['size','粒子大小','%'],['variation','大小差异','%'],
  ['明暗层次'],['brightness','粒子亮度','%'],['glow','光晕强度','%'],['twinkle','闪烁幅度','%']],
 ['配色',['双色预设'],['colors'],['mix','第二组颜色占比','%']],
 ['动效',['笔画内移动'],['speed','漂移速度','%'],['drift','漂移范围','%'],
  ['换字飞行'],['flight','飞行时长','ms'],['bend','弧线幅度','%'],['trail','拖尾长度','%']]
];
const hints=['','圆角最大为笔画粗细的一半。冒号大小调至 0 可隐藏冒号。',
 '亮度只影响粒子，不改变家庭屏的屏幕亮度。','每组内的两种颜色随机混合。点击色块可单独调色。',
 '选择「进位回放」反复查看换字。飞行时长为 0 时直接切换数字。'];
function el(parent,tag,className,text){
  const item=document.createElement(tag);
  if(className)item.className=className;
  if(text)item.textContent=text;
  parent.append(item);return item;
}
function remember(old){
  if(equal(old,layout))return;
  historyBack.push(old);if(historyBack.length>80)historyBack.shift();
  historyForward.length=0;
}
function edit(patch){
  const old={...layout};Object.assign(layout,patch);normalize();remember(old);refresh();
}
function step(from,to){
  if(!from.length||comparing)return;
  to.push({...layout});Object.assign(layout,from.pop());refresh();
}
function inputEvents(input,key,parse){
  let before;
  input.oninput=()=>{
    if(!before)before={...layout};
    layout[key]=parse(input.value);refresh();
  };
  input.onchange=()=>{if(before){remember(before);before=null;refresh()}};
}
function slider(parent,key,label,unit){
  const row=el(parent,'div','control'),line=el(row,'div','label');
  el(line,'label','',label).htmlFor=key;
  const box=el(line,'div','num'),num=el(box,'input');
  num.type='number';num.step=1;num.setAttribute('aria-label',label+'数值');
  el(box,'span','',unit);
  const range=el(row,'input');range.type='range';range.id=key;range.step=1;
  inputEvents(range,key,Number);
  num.onchange=()=>{if(num.value!=='')edit({[key]:+num.value});num.value=layout[key]};
  num.onkeydown=e=>{if(e.key==='Enter')num.blur();if(e.key==='Escape'){num.value=layout[key];num.blur()}};
  controls[key]={range,num};
}
function options(parent,key,label,labels){
  const row=el(parent,'div','options');el(row,'span','',label);
  const box=el(row,'div','switch');box.id=key;
  box.setAttribute('role','group');box.setAttribute('aria-label',label);
  const buttons=labels.map((name,i)=>{
    const b=el(box,'button','',name);b.onclick=()=>edit({[key]:i});return b;
  });
  controls[key]={buttons};
}
function colors(parent){
  const list=el(parent,'div','palette');
  for(const [name,colorA,colorB,colorC,colorD] of palette){
    const button=el(list,'button');
    for(const color of [colorB,colorC])el(button,'i').style.background=hex(color);
    el(button,'span','',name);
    button.onclick=()=>edit({colorA,colorB,colorC,colorD});
  }
  const headings=el(parent,'div','color-headings');
  el(headings,'h3','','第一组');el(headings,'h3','','第二组');
  const swatches=el(parent,'div','swatches');
  for(const [key,label] of [['colorA','第一组起始色'],['colorC','第二组起始色'],['colorB','第一组结束色'],['colorD','第二组结束色'],['background','背景色']]){
    const box=el(swatches,'label','swatch');box.title=label;
    const input=el(box,'input');input.id=key;input.type='color';input.setAttribute('aria-label',label);
    const text=el(box,'span');inputEvents(input,key,v=>parseInt(v.slice(1),16));controls[key]={input,text};
  }
}
function activate(index){
  groups.forEach(({tab,panel},i)=>{
    panel.hidden=i!==index;tab.tabIndex=i===index?0:-1;
    tab.setAttribute('aria-selected',String(i===index));
  });
}
function build(){
  sets.forEach(([name,...rows],i)=>{
    const tab=el($('tabs'),'button','',name),panel=el($('panels'),'section');
    tab.id='tab'+i;panel.id='panel'+i;
    tab.setAttribute('role','tab');tab.setAttribute('aria-controls',panel.id);
    panel.setAttribute('role','tabpanel');panel.setAttribute('aria-labelledby',tab.id);
    tab.onclick=()=>activate(i);
    tab.onkeydown=e=>{
      if(!['ArrowLeft','ArrowRight'].includes(e.key))return;
      e.preventDefault();
      const next=(i+(e.key==='ArrowLeft'?-1:1)+sets.length)%sets.length;
      activate(next);groups[next].tab.focus();
    };
    const keys=[];
    for(const [key,label,kind] of rows){
      if(key==='colors'){
        colors(panel);keys.push('colorA','colorB','colorC','colorD','background');
      }else if(!label){
        const line=el(panel,'div','section');el(line,'h3','',key);
        if(key==='尺寸与位置'){
          const center=el(line,'button');center.id='recenter';
          center.innerHTML='<svg><use href="#center"/></svg>居中';
          center.onclick=()=>edit({x:0,y:0});
        }
      }else{
        keys.push(key);
        if(Array.isArray(kind))options(panel,key,label,kind);else slider(panel,key,label,kind);
      }
    }
    if(hints[i])el(panel,'p','note',hints[i]);
    groups.push({tab,panel,keys});
  });
  if(Object.keys(schema).some(k=>!controls[k]))throw Error('未知参数');
  activate(0);
}
function bounds(k){
  if(k==='x'||k==='y'){
    const limit=k==='x'?Math.floor((100-layout.width)*640/100):(100-layout.height)*4;
    return [-limit,limit];
  }
  if(k==='corner')return [0,Math.min(schema.corner[1],Math.floor(layout.stroke/2))];
  return schema[k];
}
function normalize(){
  for(const key of Object.keys(schema)){
    const [lo,hi]=bounds(key);
    layout[key]=clamp(layout[key],lo,hi);
  }
}
function notice(message,kind=''){
  const node=$('status');if(node.textContent!==message)node.textContent=message;
  node.className=kind;
}
function status(){
  const online=!offline&&snapshot?.online,dirty=snapshot&&!equal(layout,snapshot.layout);
  $('led').classList.toggle('on',!!online);
  $('link').textContent=offline?'网关离线':online?'已连接':'等待连接';
  $('apply').disabled=saving||!ready||offline||comparing;
  $('undo').disabled=!historyBack.length||comparing;
  $('redo').disabled=!historyForward.length||comparing;
  $('restore').disabled=!dirty||comparing;
  $('compare').disabled=!dirty;
  if(comparing)return notice('正在显示上次保存的效果');
  if(saving)return notice('正在保存…');
  if(!ready)return notice('正在加载预览…');
  if(offline)return notice('网关离线，修改仍在预览中','warn');
  if(dirty)return notice('预览中，尚未保存','warn');
  if(!online)return notice('家庭屏上线后自动同步','warn');
  if(snapshot.applied)return notice('家庭屏已确认','ok');
  notice('已保存，等待家庭屏确认…');
}
function refresh(){
  normalize();
  Object.assign(view,comparing?snapshot.layout:layout);
  for(const [key,c] of Object.entries(controls)){
    const v=layout[key];
    if(c.input){
      c.input.value=hex(v);c.text.textContent=hex(v).toUpperCase();
    }else if(c.buttons){
      c.buttons.forEach((b,i)=>b.setAttribute('aria-pressed',String(v===i)));
    }else{
      const [min,max]=bounds(key);
      for(const node of [c.range,c.num]){
        node.min=min;node.max=max;node.disabled=min===max;
        if(node!==document.activeElement||node===c.range)node.value=v;
      }
      c.range.style.setProperty('--v',(max===min?50:(v-min)*100/(max-min))+'%');
    }
  }
  document.querySelectorAll('.palette button').forEach((b,i)=>{
    b.setAttribute('aria-pressed',String(['colorA','colorB','colorC','colorD'].every((k,j)=>layout[k]===palette[i][j+1])));
  });
  for(const {tab,keys} of groups)tab.classList.toggle('dirty',keys.some(k=>layout[k]!==snapshot.layout[k]));
  const {width:w,height:h,x,y}=view;
  Object.assign($('bounds').style,{width:w+'%',height:h+'%',left:((100-w)/2+x/12.8)+'%',top:((100-h)/2+y/8)+'%'});
  $('offset').textContent='X '+signed(x)+'   Y '+signed(y)+' px';
  status();
}
function bind(){
  $('reset').onclick=()=>edit(defaults);
  $('restore').onclick=()=>edit(snapshot.layout);
  $('undo').onclick=()=>step(historyBack,historyForward);
  $('redo').onclick=()=>step(historyForward,historyBack);
  window.addEventListener('keydown',e=>{
    if((e.metaKey||e.ctrlKey)&&e.key.toLowerCase()==='z'&&e.target.tagName!=='INPUT'){
      e.preventDefault();$(e.shiftKey?'redo':'undo').click();
    }
  });
  const compare=$('compare');
  function hold(active){
    comparing=active;compare.classList.toggle('active',active);
    compare.lastElementChild.textContent=active?'已保存效果':'按住对比';refresh();
  }
  compare.onpointerdown=e=>{compare.setPointerCapture(e.pointerId);hold(true)};
  compare.onlostpointercapture=()=>hold(false);
  compare.onkeydown=e=>{if(e.key===' '||e.key==='Enter'){e.preventDefault();hold(true)}};
  compare.onkeyup=compare.onblur=()=>{if(comparing)hold(false)};
  window.addEventListener('blur',()=>{if(comparing)hold(false)});
  for(const b of document.querySelectorAll('[data-mode]'))b.onclick=()=>{
    if(!selectMode)return;
    for(const other of document.querySelectorAll('[data-mode]'))other.setAttribute('aria-pressed',String(b===other));
    selectMode(b.dataset.mode);
  };
  $('guides').onclick=()=>{$('lines').hidden=!$('lines').hidden;$('guides').setAttribute('aria-pressed',String(!$('lines').hidden))};
  $('fullscreen').onclick=async()=>{try{await scene.requestFullscreen()}catch{notice('当前浏览器不支持全屏','warn')}};
  $('exit').onclick=()=>document.exitFullscreen();
  canvas.onpointerdown=e=>{
    if(e.button!==0||drag||comparing)return;
    canvas.setPointerCapture(e.pointerId);
    drag={id:e.pointerId,left:e.clientX,top:e.clientY,old:{...layout}};
  };
  canvas.onpointermove=e=>{
    if(!drag||drag.id!==e.pointerId)return;
    const box=canvas.getBoundingClientRect();
    layout.x=drag.old.x+(e.clientX-drag.left)*1280/box.width;
    layout.y=drag.old.y+(e.clientY-drag.top)*800/box.height;refresh();
  };
  canvas.onlostpointercapture=()=>{if(drag){remember(drag.old);drag=null;refresh()}};
  canvas.onkeydown=e=>{
    const delta={ArrowUp:[0,-1],ArrowDown:[0,1],ArrowLeft:[-1,0],ArrowRight:[1,0]}[e.key];
    if(delta){
      e.preventDefault();const factor=e.shiftKey?10:1;
      edit({x:layout.x+delta[0]*factor,y:layout.y+delta[1]*factor});
    }
  };
}
async function request(path,options){
  const response=await fetch(path,{...options,signal:AbortSignal.timeout(5000)});
  if(!response.ok)throw Error(path+' '+response.status);
  return response.json();
}
async function update(){
  if(saving||loading)return;
  const startRevision=revision;
  loading=true;
  try{
    const state=await request('/state');
    if(saving||revision!==startRevision)return;
    if(!state.schema)throw Error('请更新网关');
    offline=false;
    if(!snapshot){
      schema=state.schema;
      defaults=Object.fromEntries(Object.entries(schema).map(([k,v])=>[k,v[2]]));
      snapshot=state;Object.assign(layout,state.layout);
      build();bind();refresh();
      selectMode=await createRenderer(canvas,view);
      ready=true;
    }else{
      if(equal(layout,snapshot.layout)&&!drag&&!comparing)Object.assign(layout,state.layout);
      snapshot=state;
    }
    refresh();
  }catch(error){
    if(revision!==startRevision)return;
    if(snapshot&&!ready){
      console.error(error);$('fallback').hidden=false;
      $('fallback').textContent='无法启动粒子预览，请启用 WebGL 后刷新';
    }else if(snapshot){offline=true;status()}
    else notice('等待本机网关连接…','warn');
  }finally{loading=false}
}
$('apply').onclick=async()=>{
  if(!ready||saving||comparing)return;
  revision++;saving=true;status();
  try{
    snapshot=await request('/save',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(layout)});
    saving=false;refresh();
  }catch{saving=false;status();notice('保存失败，请重试','warn')}
};
update();setInterval(update,1800);
