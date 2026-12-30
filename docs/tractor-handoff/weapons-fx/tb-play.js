// tb-play.js: the player for "Tow line": play, pause, drag, sound, full screen, and the words and readouts drawn over the picture.
'use strict';
(()=>{
const $=i=>document.getElementById(i),cv=$('tgl'),hc=$('thud'),hx=hc.getContext('2d'),box=$('tstage');
const calm=matchMedia('(prefers-reduced-motion:reduce)').matches;
let T=0,poster=true,on=false,ready=false,last=0,vp=null,AC=null,buf=null,src=null,gain=null,making=false,snd=true,vol=.6,dirty=true;
const FILMS={tow:TBF,...(typeof TBM!=='undefined'?TBM:{})};let F=TBF,END=F.END;const bufs={};const fmt=t=>{const s=Math.max(0,Math.floor(t));return Math.floor(s/60)+':'+String(s%60).padStart(2,'0')};
let ok=false,err='';try{ok=TBG.init(cv)}catch(e){err=String(e&&e.message||e).slice(0,140);console.error(e)}
if(ok&&typeof GRAV!=='undefined'){try{GRAV.on=localStorage.getItem('tow-em')!=='classic'}catch(e){}GRAV.load();
 for(const b of document.querySelectorAll('#tems button'))b.onclick=()=>{GRAV.on=b.dataset.e==='grav';try{localStorage.setItem('tow-em',b.dataset.e)}catch(e){}for(const c of document.querySelectorAll('#tems button'))c.setAttribute('aria-pressed',c===b);dirty=true};
 for(const c of document.querySelectorAll('#tems button'))c.setAttribute('aria-pressed',(c.dataset.e==='grav')===GRAV.on)}
const phone=matchMedia('(max-width:820px)').matches||/Android|iPhone|iPad/.test(navigator.userAgent);let scale=1,ft=[],shown=0,fps=0,fN=0,fT=0;
let Q='high';try{Q=localStorage.getItem('tow-q')||'high'}catch(e){}
const isFs=()=>document.fullscreenElement===box||document.webkitFullscreenElement===box||box.classList.contains('pfs');
// sharpness: High draws up to 1440 pixels tall at the screen's own pixels, Max goes past the screen's pixels, Auto drops when slow
function fit(){const fs=isFs(),bw=box.clientWidth,bh=box.clientHeight,port=fs&&bw<bh,cw=bw,ch=fs&&!port?bh:bw*9/16,dpr=Math.min(window.devicePixelRatio||1,4),pw=cw*dpr,ph=ch*dpr;
  for(const c of[cv,hc]){c.style.height=fs?ch+'px':'';c.style.top=fs?((bh-ch)/2)+'px':''}const hint=$('thint');if(hint)hint.hidden=!port;
  const capH={auto:phone?1080:1440,high:1440,max:2160}[Q]||1440;let k=Math.min(1,capH/ph);if(Q==='max')k=Math.min(capH/ph,1.35);if(Q==='auto')k*=scale;
  const H=Math.max(180,Math.round(ph*k)),W=Math.max(320,Math.round(pw*k));TBG.size(W,H);hc.width=Math.round(Math.min(pw,4096));hc.height=Math.round(Math.min(ph,4096*ph/pw));dirty=true;res()}
function res(){const r=$('tres');if(r)r.textContent=TBG.w?`Drawing ${TBG.w}\u00d7${TBG.h}`+(fps?` \u00b7 ${fps} fps`:'')+(window.devicePixelRatio?` \u00b7 screen ${Math.round(box.clientWidth*devicePixelRatio)}\u00d7${Math.round((isFs()?box.clientHeight:box.clientWidth*9/16)*devicePixelRatio)}`:''):''}
// ---- the words over the picture
const BL=[.42,.66,1],AM=[1,.62,.25],RD=[1,.3,.22];const rgb=(c,a=1)=>`rgba(${c.map(v=>Math.round(v*255)).join(',')},${a})`;
function drawHud(t){const W=hc.width,H=hc.height,s=W/1280;hx.clearRect(0,0,W,H);const h=F.hud(t);hx.save();
  // letterbox, for the wide picture
  const lb=Math.max(0,Math.round((H-W/2.39)/2));hx.fillStyle='#000';hx.fillRect(0,0,W,lb);hx.fillRect(0,H-lb,W,lb);
  const font=(px,wt=500,fam='Inter')=>hx.font=`${wt} ${Math.round(px*s)}px ${fam},system-ui,sans-serif`;
  if(h.title){const k=h.title.k;hx.globalAlpha=k;hx.textAlign='center';hx.fillStyle='#cfe0ff';font(15,600);hx.letterSpacing=`${6*s}px`;const ty=H*.2+lb*.4;hx.fillText('VOIDCRAFT',W/2,ty);hx.letterSpacing='0px';
   hx.fillStyle='#fff';font(64,700,'Sora');hx.fillText(F.TITLE||'Tow line',W/2,ty+70*s);hx.fillStyle='rgba(200,215,240,.8)';font(17,400);hx.fillText(F.SUB||'The tractor beam, the new look',W/2,ty+104*s);hx.globalAlpha=1}
  if(h.end){const k=h.end.k;hx.globalAlpha=k;hx.textAlign='center';hx.fillStyle='#fff';font(52,700,'Sora');hx.fillText(F.TITLE||'Tow line',W/2,H*.46);hx.fillStyle='rgba(200,215,240,.85)';font(17,400);hx.fillText(F.ENDLINE||'A standard tractor emitter on the USS Cosco. Every number on screen follows the game\u2019s rules.',W/2,H*.46+40*s);hx.globalAlpha=1}
  // captions sit on the lower bar
  if(h.cap&&h.cap.k>0){hx.globalAlpha=h.cap.k;hx.textAlign='center';const pp=hc.height/Math.max(1,cv.clientHeight),fsB=isFs()&&lb<70*s?(ov.hidden?28:92)*pp:0;const y=fsB?H-fsB-34*s:H-lb+Math.min(lb*.42,30*s);if(fsB||lb<40*s){const g=hx.createLinearGradient(0,y-60*s,0,y+40*s);g.addColorStop(0,'rgba(0,0,0,0)');g.addColorStop(.5,'rgba(0,0,0,.45)');g.addColorStop(1,'rgba(0,0,0,0)');hx.fillStyle=g;hx.fillRect(0,y-60*s,W,100*s)}hx.fillStyle='#fff';font(21,600);hx.fillText(h.cap.a,W/2,h.cap.b?y-4*s:y+8*s);if(h.cap.b){hx.fillStyle='rgba(205,215,235,.82)';font(17,400);hx.fillText(h.cap.b,W/2,y+22*s)}hx.globalAlpha=1}
  // the tractor readout: force, heat and strain from the game's rules
  const r=h.read;if(r&&r.k>0&&!h.title){hx.globalAlpha=r.k;const x0=W-262*s,y0=lb+18*s,pw=244*s,room=h.room;hx.fillStyle='rgba(8,12,22,.58)';hx.strokeStyle='rgba(120,160,255,.28)';hx.lineWidth=1;rr(x0,y0,pw,(r.two?196:r.cap?166:150)*s,10*s);hx.fill();hx.stroke();
   hx.textAlign='left';hx.fillStyle='#9fb6e8';font(11,600);hx.letterSpacing=`${2*s}px`;hx.fillText('TRACTOR',x0+14*s,y0+21*s);hx.letterSpacing='0px';
   const lost=r.link.startsWith('LINK LOST');hx.textAlign='right';hx.fillStyle=lost?(Math.floor(t*4)%2?rgb(RD):'#fff'):'#e8f0ff';font(11,600);hx.fillText(lost?r.link:(r.mode+(r.len?'  \u00b7  '+r.len.toFixed(0)+' m':'')),x0+pw-14*s,y0+21*s);
   const row=(y,lab,f,h)=>{hx.textAlign='left';hx.fillStyle='#c9d6f2';font(12,600);hx.fillText(lab,x0+14*s,y);hx.textAlign='right';hx.fillStyle='#fff';font(12,500);hx.fillText(f.toFixed(2)+' MN',x0+pw-14*s,y);
    bar(x0+14*s,y+7*s,pw-28*s,5*s,f/1.5,BL,null);hx.textAlign='left';hx.fillStyle=h>=800?rgb(RD):h>=600?rgb(AM):'#9fb0d0';font(11,500);hx.fillText('Heat '+Math.round(h)+(h>=800?'  damage':h>=600?'  warning':''),x0+14*s,y+27*s);
    bar(x0+90*s,y+22*s,pw-104*s,4*s,h/1000,h>=800?RD:h>=600?AM:[.6,.7,.9],[.6,.8,.9])};
   row(y0+46*s,'Emitter 1',r.f1,r.h1);if(r.two)row(y0+92*s,'Emitter 2',r.f2,r.h2);
   const ys=y0+(r.two?140:96)*s;hx.textAlign='left';const over=r.ov>0;hx.fillStyle=over?(Math.floor(t*5)%2?rgb(RD):'#fff'):'#c9d6f2';font(12,600);hx.fillText(over?'OVERSTRAINED':'Strain',x0+14*s,ys);
   bar(x0+14*s,ys+7*s,pw-28*s,5*s,r.st,r.st>.7?RD:r.st>.35?AM:BL,null);hx.textAlign='right';hx.fillStyle='#9fb0d0';font(11,500);hx.fillText('breaks at 20',x0+pw-14*s,ys);
   if(r.two){hx.textAlign='left';hx.fillStyle='#9fb0d0';font(11,500);hx.fillText('Trip at 900',x0+14*s,ys+30*s)}
   else if(r.cap){hx.textAlign='left';hx.fillStyle='#9fb0d0';font(11,500);hx.fillText('Force cap '+r.cap.toFixed(2)+' MN at this length',x0+14*s,ys+30*s)}
   hx.globalAlpha=1}
  // the lock, seen from the bridge
  if(h.lock&&vp){const p=TBG.project(vp,h.lock.p);if(p.w>0){const x=p.x*W,y=p.y*H,k=h.lock.k,sz=(90-50*k)*s,got=h.lock.got;hx.strokeStyle=got?rgb(BL):'rgba(200,220,255,.85)';hx.lineWidth=2*s;hx.globalAlpha=k;
    for(const[a,b]of[[-1,-1],[1,-1],[1,1],[-1,1]]){hx.beginPath();hx.moveTo(x+a*sz,y+b*sz*.6+(-b)*12*s);hx.lineTo(x+a*sz,y+b*sz*.6);hx.lineTo(x+a*sz-a*14*s,y+b*sz*.6);hx.stroke()}
    hx.textAlign='left';hx.fillStyle=got?'#bcd4ff':'#fff';font(12,600);hx.fillText(h.lock.eng>=0?'ENGAGED  \u00b7  STRAKE':got?'LOCKED  \u00b7  STRAKE':'IN CONE  \u00b7  45\u00b0',x+sz+10*s,y-6*s);font(11,500);hx.fillStyle='#9fb6e8';hx.fillText('47 m  \u00b7  full force to 48 m',x+sz+10*s,y+10*s);hx.globalAlpha=1}}
  // the planned charge: a bar with the seconds left, marked as planned for the game
  if(h.charge&&!h.title){const c=h.charge,w=300*s,x=W/2-w/2,y=lb+(h.room?78:22)*s;hx.fillStyle='rgba(8,12,22,.6)';rr(x-12*s,y-22*s,w+24*s,(c.sub?58:44)*s,8*s);hx.fill();hx.textAlign='left';hx.fillStyle='#cfe0ff';font(12,700);hx.letterSpacing=`${2*s}px`;hx.fillText(c.k.toUpperCase(),x,y-6*s);hx.letterSpacing='0px';
   hx.textAlign='right';hx.fillStyle='#fff';font(12,600);hx.fillText(c.left.toFixed(1)+' s',x+w,y-6*s);bar(x,y+2*s,w,5*s,c.p,[.45,.72,1]);hx.textAlign='center';if(c.sub){hx.fillStyle='#9fd0ff';font(10,700);hx.fillText(c.sub,W/2,y+17*s)}hx.fillStyle='rgba(255,200,140,.9)';font(10,600);hx.fillText('PLANNED FOR THE GAME, NOT IN IT YET',W/2,y+(c.sub?31:17)*s)}
  if(performance.now()-vtag<1800){const a=1-Math.max(0,(performance.now()-vtag-1200)/600);hx.globalAlpha=a;hx.textAlign='left';hx.fillStyle='rgba(8,12,22,.6)';rr(16*s,lb+16*s,170*s,30*s,6*s);hx.fill();hx.fillStyle='#fff';font(13,600);hx.fillText('View: '+F.VIEWS[F.view],28*s,lb+36*s);hx.globalAlpha=1;dirty=true}
  if(h.alarm){const a=.25+.2*Math.sin(t*15);const g=hx.createRadialGradient(W/2,H/2,H*.35,W/2,H/2,H*.9);g.addColorStop(0,'rgba(255,40,30,0)');g.addColorStop(1,`rgba(255,40,30,${a})`);hx.fillStyle=g;hx.fillRect(0,lb,W,H-2*lb);
   hx.textAlign='center';hx.fillStyle=Math.floor(t*4)%2?'#ffb0a0':'#fff';font(14,700);hx.letterSpacing=`${3*s}px`;hx.fillText('TRACTOR LINK LOST',W/2,lb+40*s);hx.letterSpacing='0px'}
  hx.restore()}
function rr(x,y,w,h,r){hx.beginPath();hx.moveTo(x+r,y);hx.arcTo(x+w,y,x+w,y+h,r);hx.arcTo(x+w,y+h,x,y+h,r);hx.arcTo(x,y+h,x,y,r);hx.arcTo(x,y,x+w,y,r);hx.closePath()}
function bar(x,y,w,h,v,c){hx.fillStyle='rgba(255,255,255,.1)';hx.fillRect(x,y,w,h);hx.fillStyle=rgb(c);hx.fillRect(x,y,w*Math.max(0,Math.min(1,v)),h)}
// ---- sound: the whole track is made once, then played from where the picture is
async function makeSound(){if(buf||making)return;making=true;$('tsnd').disabled=true;try{buf=await TBS.render(TBF,phone?24000:44100)}catch(e){console.error(e)}making=false;$('tsnd').disabled=false;if(on)startSound()}
function startSound(){stopSound();if(!snd||!buf||!AC)return;src=AC.createBufferSource();src.buffer=buf;gain=AC.createGain();gain.gain.value=vol;src.connect(gain);gain.connect(AC.destination);src.start(0,Math.min(T,END-.01));src.t0=AC.currentTime-T}
function stopSound(){if(src){try{src.stop()}catch{}src.disconnect();src=null}}
function wake(){if(!snd)return;if(!AC){const C=window.AudioContext||window.webkitAudioContext;if(C)AC=new C()}if(AC&&AC.state==='suspended')AC.resume();makeSound()}
// ---- controls
function ui(){$('tplay').textContent=on?'Pause':T>=END-.05?'Play again':'Play';{const p=document.getElementById('tovp');if(p)p.textContent=on?'Pause':'Play';const q=document.getElementById('tovs');if(q)q.value=poster?0:Math.round(T/END*1000)}$('tbig').hidden=on||!poster||!ready;$('tseek').value=poster?0:Math.round(T/END*1000);$('ttime').textContent=fmt(poster?0:T)+' / '+fmt(END);$('tsnd').setAttribute('aria-pressed',snd);$('tsnd').firstChild.textContent=snd?'Sound on':'Sound off'}
function play(){if(!ready)return;if(on){on=false;stopSound()}else{if(poster){poster=false;T=0}if(T>=END-.05)T=0;on=true;wake();startSound()}last=performance.now();ui()}
$('tplay').onclick=play;$('tbig').onclick=play;cv.onclick=()=>{if(isFs()){if(ov.hidden){showOv();return}}play()};
$('tseek').oninput=e=>{poster=false;T=e.target.value/1000*END;dirty=true;if(on)startSound();ui()};
$('tsnd').onclick=()=>{snd=!snd;if(snd){wake();if(on)startSound()}else stopSound();ui()};
$('tvol').oninput=e=>{vol=e.target.value/100;if(gain)gain.gain.value=vol};
const ov=$('tov');let ovT=0;const showOv=()=>{if(!isFs())return;ov.hidden=false;clearTimeout(ovT);ovT=setTimeout(()=>{if(on)ov.hidden=true},3200)};
const pfsOn=()=>{box.classList.add('pfs');document.body.classList.add('pfs-on');fit();showOv()};
const pfsOff=()=>{box.classList.remove('pfs');document.body.classList.remove('pfs-on');ov.hidden=true;fit()};
const enterFs=async()=>{const rq=box.requestFullscreen||box.webkitRequestFullscreen;try{if(!rq)throw 0;await rq.call(box,{navigationUI:'hide'});try{await screen.orientation.lock('landscape')}catch(e){}fit();showOv()}catch(e){pfsOn()}};
const exitFs=()=>{if(box.classList.contains('pfs'))pfsOff();else{try{screen.orientation.unlock()}catch(e){}(document.exitFullscreen||document.webkitExitFullscreen).call(document)}};
$('tfs').onclick=()=>isFs()?exitFs():enterFs();$('tovx').onclick=exitFs;$('tovp').onclick=()=>{play();showOv()};
$('tovv').onclick=()=>{const ks=Object.keys(F.VIEWS);poster=false;setV(ks[(ks.indexOf(F.view)+1)%ks.length]);showOv()};
$('tovs').oninput=e=>{poster=false;T=e.target.value/1000*END;dirty=true;if(on)startSound();ui();showOv()};
$('tq').value=Q;$('tq').onchange=e=>{Q=e.target.value;try{localStorage.setItem('tow-q',Q)}catch(x){}scale=1;fit()};
document.addEventListener('webkitfullscreenchange',fit);document.addEventListener('fullscreenchange',()=>{if(!isFs())ov.hidden=true;fit()});
addEventListener('keydown',e=>{if(e.code==='Escape'&&box.classList.contains('pfs'))pfsOff()});
function buildViews(){vb.innerHTML='';for(const[k,n]of Object.entries(F.VIEWS)){const b=document.createElement('button');b.dataset.v=k;b.textContent=n;b.setAttribute('aria-pressed',k===F.view);b.onclick=()=>{poster=false;setV(k)};vb.appendChild(b)}const tv=document.getElementById('tovv');if(tv)tv.textContent='View: '+F.VIEWS[F.view]}
function pickFilm(id){const G=FILMS[id];if(!G||G===F)return;on=false;stopSound();buf=null;F=G;END=F.END;ready=false;$('tload').hidden=false;$('tload').textContent='Loading the ships';buildViews();
  for(const b of document.querySelectorAll('#tfilms button'))b.setAttribute('aria-pressed',b.dataset.f===id);for(const el of document.querySelectorAll('[data-film]'))el.hidden=el.dataset.film!==id;
  F.load().then(()=>{if(F!==G)return;ready=true;$('tload').hidden=true;poster=true;T=G.POSTER||1;dirty=true;ui();setTimeout(makeSound,200)}).catch(e=>fail('The ships could not be loaded: '+String(e.message||e).slice(0,140)))}
for(const b of document.querySelectorAll('#tfilms button'))b.onclick=()=>pickFilm(b.dataset.f);
const vb=$('tviews');let vtag=0;const setV=v=>{F.setView(v);const tv=document.getElementById('tovv');if(tv)tv.textContent='View: '+F.VIEWS[F.view];for(const b of vb.children)b.setAttribute('aria-pressed',b.dataset.v===F.view);vtag=performance.now();dirty=true};
buildViews();
document.addEventListener('keydown',e=>{if(e.target.tagName==='INPUT')return;if(e.code==='KeyV'){const ks=Object.keys(F.VIEWS);poster=false;setV(ks[(ks.indexOf(F.view)+1)%ks.length]);return}if(e.code==='Space'&&box.getBoundingClientRect().top<innerHeight&&box.getBoundingClientRect().bottom>0){e.preventDefault();play()}});
addEventListener('resize',fit);if(screen.orientation)screen.orientation.addEventListener('change',()=>setTimeout(fit,120));if(window.visualViewport)visualViewport.addEventListener('resize',fit);document.addEventListener('fullscreenchange',fit);
function loop(now){const dt=Math.min(.1,(now-last)/1000);last=now;if(on){T+=dt;if(src&&AC){const at=AC.currentTime-src.t0;if(Math.abs(at-T)>.12)T=at}if(T>=END){T=END;on=false;stopSound()}dirty=true;ui()}
  if(ready&&dirty){const f0=performance.now();const S=F.scene(T);if(calm){S.post.shim=0}vp=TBG.frame(S);if(poster)hx.clearRect(0,0,hc.width,hc.height);else{dirty=false;drawHud(T)}if(on){fN++;if(now-fT>1000){fps=Math.round(fN*1000/(now-fT));fN=0;fT=now;res()}gl_finish_guard();ft.push(performance.now()-f0+(dt*1000>60?dt*1000-16:0));if(ft.length>=20){const a=ft.reduce((x,y)=>x+y,0)/ft.length;ft=[];if(Q==='auto'&&a>40&&scale>.5){scale=Math.max(.5,scale*.85);fit()}}}}requestAnimationFrame(loop)}
function gl_finish_guard(){}
const fail=m=>{$('tload').hidden=false;$('tload').textContent=m};
if(!ok){fail(err?'The film could not start: '+err:'This film needs WebGL 2, which this browser does not offer.');return}
try{fit()}catch(e){fail('The film could not start: '+String(e.message||e).slice(0,140));return}if(TBG.why){fail('The film could not start: '+TBG.why);return}
$('tload').textContent='Loading the ships';F.load().then(()=>{ready=true;$('tload').hidden=true;setTimeout(makeSound,400);T=38.6;dirty=true;ui();requestAnimationFrame(t=>{last=t;loop(t)})}).catch(e=>{console.error(e);fail('The ships could not be loaded: '+String(e.message||e).slice(0,140))});
addEventListener('error',e=>{if(!ready)fail('The film hit an error: '+String(e.message).slice(0,140))});
// for testing
window.__tow={at:t=>{poster=false;T=t;dirty=true}};
})();
