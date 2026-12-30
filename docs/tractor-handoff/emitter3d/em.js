// em.js: the standard tractor emitter as a 3D model you can turn, zoom and play, at the size it would be in the game.
// Today's game: the emitter is one block. It latches at once, the force ramps in over 1 s, it holds 1.5 MN out to 48 m and 40% at 96 m,
// strain breaks the link at 20, heat warns at 600, damages at 800 and trips at 900, and under 25% power for 20 ticks drops the link.
// Planned (not in the game): the armour that opens round it, the charge-up, the quick charge, the warm re-latch and the auto re-latch.
'use strict';
(()=>{
const V=(a,b,k=1)=>[a[0]+b[0]*k,a[1]+b[1]*k,a[2]+b[2]*k],sub=(a,b)=>[a[0]-b[0],a[1]-b[1],a[2]-b[2]],mul=(a,k)=>[a[0]*k,a[1]*k,a[2]*k],
  crs=(a,b)=>[a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]],len=a=>Math.hypot(a[0],a[1],a[2]),nor=a=>mul(a,1/(len(a)||1)),
  mix=(a,b,k)=>[a[0]+(b[0]-a[0])*k,a[1]+(b[1]-a[1])*k,a[2]+(b[2]-a[2])*k],cl=(v,a=0,b=1)=>v<a?a:v>b?b:v,ez=(a,b,v)=>{const t=cl((v-a)/(b-a));return t*t*(3-2*t)},
  lerp=(a,b,k)=>a+(b-a)*k,hs=n=>{const s=Math.sin(n*127.1+311.7)*43758.5453;return s-Math.floor(s)},
  qa=(ax,an)=>{const s=Math.sin(an/2),n=nor(ax);return[n[0]*s,n[1]*s,n[2]*s,Math.cos(an/2)]},qm=(a,b)=>[a[3]*b[0]+a[0]*b[3]+a[1]*b[2]-a[2]*b[1],a[3]*b[1]-a[0]*b[2]+a[1]*b[3]+a[2]*b[0],a[3]*b[2]+a[0]*b[1]-a[1]*b[0]+a[2]*b[3],a[3]*b[3]-a[0]*b[0]-a[1]*b[1]-a[2]*b[2]];
const $=i=>document.getElementById(i),calm=matchMedia('(prefers-reduced-motion:reduce)').matches,phone=matchMedia('(max-width:820px)').matches||/Android|iPhone|iPad/.test(navigator.userAgent);
const UP=[0,1,0],BLUE=[.32,.58,1],AMBER=[1,.55,.2],RED=[1,.25,.15],SUN=nor([.62,.55,-.4]),PD=nor([.25,-.6,-.75]);
const TD=nor([.18,1,.3]); // which way the beam goes from the emitter to what it holds
let S=1; // 1: the size it would be in the game; 4: the size the films draw it

// ---- the animations: each turns a time into the emitter's state ----
const st0=()=>({open:0,c:0,charging:0,quick:0,beam:0,age:-1,head:1,ret:0,strain:0,heat:0,trip:0,flick:1,warm:0,dir:.35,D:24,snap:-1,pushq:-1,status:'',mode:'',planned:0,auto:0,close:0,relq:-1,tripq:-1,kick:0,shake:0,flash:0,fcol:null,engq:-1,nopow:0});
// Every animation is the whole thing, the way the films play it: closed, the armour opens, the charge, it fires and lands,
// what that animation is about, then the release and the armour closing back over the lens. ENG is when the crew engages.
const ENG=.6,RISE=.42;
// the front: closed, armour out, the charge (3 s cold, 1 s quick), fire, the beam lands. Returns the time it fires.
function front(s,u,CH,quick){const F=ENG+CH;s.open=ez(ENG,ENG+.5,u);s.charging=u>=ENG&&u<F;s.c=cl((u-ENG)/CH);s.quick=quick;s.age=u-F;s.beam=u>=F;s.engq=u-ENG;
  s.planned=u<F+.25;if(u<ENG){s.status='Closed and ready.';s.mode='READY'}else if(u<F){s.status=quick?'Quick charge: 1 s. Another emitter already holds this ship.':'Engaged. The armour opens and it charges: 3 s for a standard emitter.';s.mode=quick?'QUICK CHARGE':'CHARGING'}
  else if(u<F+RISE){s.status='Fired.';s.mode='FIRING'}else{s.status='Latched. The force ramps in over 1 s.';s.mode='HOLD'}
  s.heat=u<ENG?0:u<F?(u-ENG)*25:CH*25+Math.min(140,(u-F)*35);s.shake=(s.charging?s.c*s.c*.6:0)+(u>F+RISE?1.2*Math.exp(-(u-F-RISE)*4):0);s.flash=u>F+RISE?.1*Math.exp(-(u-F-RISE)*10):0;return F}
// the back: the crew lets go. The beam draws back to the emitter, a flash and a ripple, then the armour folds shut.
function back(s,u,REL,txt){if(u<REL)return;const q=u-REL;s.head=Math.min(s.head,1-ez(REL,REL+.72,u));s.beam=s.head>0?s.beam:0;s.relq=q;s.open=Math.min(s.open,1-ez(REL+.8,REL+2,u));s.planned=q>.7;s.strain*=1-ez(REL,REL+.6,u);
  s.status=q<.8?(txt||'Release: RELEASED_BY_CREW.'):q<2?'The armour folds back over the lens.':'Closed. The heat bleeds off.';s.mode=q<.8?'RELEASE':'CLOSED';s.heat=Math.max(0,s.heat-q*40)}
const backCues=(REL,txt)=>[[REL,'release',{}],[REL+.8,'plates',{close:1}],[REL+1.95,'clamp',{}]];
const frontCues=(CH,quick,until)=>{const F=ENG+CH;return[[ENG,'engage',{}],[ENG,'plates',{}],[ENG,'charge',{to:F,fast:quick?1:0}],[F,'fire',{}],[F+RISE,'latch',{}],[F+RISE,'hum',{until,k:1}]]};
const A={
 idle:{n:'Idle',dur:4,loop:1,f:u=>({...st0(),status:'Idle. Closed and ready.',mode:'READY'}),cues:[]},
 cold:(()=>{const CH=3,F=ENG+CH,REL=F+3.6;return{cams:[[0,'close'],[F+.3,'beam'],[REL+.4,'close']],n:'Cold charge-up',dur:REL+2.8,planned:1,f:u=>{const s=st0();front(s,u,CH,0);back(s,u,REL);return s},cues:[...frontCues(CH,0,REL),...backCues(REL)]}})(),
 quick:(()=>{const CH=1,F=ENG+CH,REL=F+3.2;return{cams:[[0,'close'],[F+.3,'beam'],[REL+.4,'close']],n:'Quick charge',dur:REL+2.8,planned:1,f:u=>{const s=st0();front(s,u,CH,1);back(s,u,REL);return s},cues:[...frontCues(CH,1,REL),...backCues(REL)]}})(),
 warm:(()=>{const CH=3,F=ENG+CH,G0=F+1.4,SN=F+3.4,RE=SN+1.15,REL=RE+3.2;return{cams:[[0,'close'],[F+.3,'beam'],[REL+.4,'close']],n:'Warm re-latch',dur:REL+2.8,planned:1,f:u=>{const s=st0();front(s,u,CH,0);
   if(u>=G0&&u<SN){s.strain=ez(G0,SN,u);s.status='Her engine pulls harder than one beam gives. Strain climbs.';s.mode='HOLD';s.shake+=s.strain*.5}
   else if(u>=SN&&u<RE){s.strain=1;s.snap=u-SN;s.beam=0;s.warm=u>SN+.15;s.status=u<SN+.55?'Strain 20: OVERSTRAINED. Only this link breaks.':'Warm for 5 s. The same ship is still in the cone.';s.mode=u<SN+.55?'LINK LOST':'WARM';s.planned=u>SN+.15;s.shake+=1.6*Math.exp(-(u-SN)*3);s.flash=.12*Math.exp(-(u-SN)*9);s.fcol=AMBER}
   else if(u>=RE){s.beam=1;s.age=u-RE;s.auto=1;s.planned=u<RE+1.2;s.status=u<RE+RISE?'Auto re-latch: it grabs her again, warm, with no charge.':'Holding again.';s.mode='HOLD';s.shake+=u>RE+RISE?1.2*Math.exp(-(u-RE-RISE)*4):0;s.rel=1}
   back(s,u,REL);return s},
   cues:[...frontCues(CH,0,SN).filter(c=>c[1]!=='hum'),[F+RISE,'hum',{until:SN,k:1}],[G0-.3,'cough',{}],[G0,'groan',{until:SN}],[SN,'snap',{}],[SN+.12,'alarm',{until:RE}],[RE,'fire',{}],[RE+RISE,'latch',{}],[RE+RISE,'hum',{until:REL,k:1}],...backCues(REL)]}})(),
 fire:(()=>{const CH=3,F=ENG+CH,REL=F+5;return{cams:[[0,'close'],[F+.3,'beam'],[REL+.4,'close']],n:'Fire and hold',dur:REL+2.8,f:u=>{const s=st0();front(s,u,CH,0);if(u>F+1.6){s.status='Holding at the beam\'s length. Up to 1.5 MN inside 48 m.'}back(s,u,REL);return s},cues:[...frontCues(CH,0,REL),...backCues(REL)]}})(),
 strain:(()=>{const CH=3,F=ENG+CH,TR=F+6.4,hAt=h=>F+(h-60)/840*6.4;return{cams:[[0,'close'],[F+.3,'beam'],[hAt(780),'close']],n:'Strain and overheat',dur:TR+4.4,f:u=>{const s=st0();front(s,u,CH,0);
   if(u>=F+.8){s.strain=.85*ez(F+.8,TR-.5,u);s.dir=.35}if(u>=F){s.heat=Math.min(900,60+840*(u-F)/6.4)}
   if(u>=F+RISE&&u<TR){s.status=s.heat>=800?'Past 800: the emitter is taking damage.':s.heat>=600?'Past 600: heat warning.':'Holding against her pull. Strain and heat climb.';s.mode='HOLD';s.shake+=s.strain*.5}
   if(u>=TR){const q=u-TR;s.trip=1;s.tripq=q;s.heat=Math.max(300,900-q*120);s.strain=.85*(1-ez(TR,TR+.4,u));s.head=1-ez(TR,TR+.38,u);s.beam=s.head>0?1:0;s.flick=q<.4?(Math.floor(q*40)%2?.3:1):1;
    s.open=q<2.4?1+.3*Math.exp(-q*5)*Math.sin(Math.min(q*9,3.14)):1-ez(TR+2.4,TR+3.6,u);s.kick=Math.exp(-q*6);s.shake+=2*Math.exp(-q*3);s.flash=.14*Math.exp(-q*8);s.fcol=AMBER;
    s.status=q<.9?'900: tripped. EMITTER_OVERHEATED ends the link and it vents.':q<2.4?'Venting heat.':'The armour folds back over the lens to cool.';s.mode=q<2.4?'TRIPPED':'CLOSED';s.planned=q>2.3}
   return s},
   cues:[...frontCues(CH,0,TR),[F+.8,'groan',{until:TR,soft:1}],[hAt(600),'warn',{}],[hAt(800),'warn',{hot:1}],[TR,'snap',{}],[TR+.02,'vent',{len:2.6}],[TR+.08,'sputter',{}],[TR+.15,'alarm',{until:TR+1.8}],[TR+2.4,'plates',{close:1}],[TR+3.55,'clamp',{}]]}})(),
 snap:(()=>{const CH=3,F=ENG+CH,G0=F+.9,SN=F+3.3;return{cams:[[0,'close'],[F+.3,'beam'],[SN+1.4,'close']],n:'Snap',dur:SN+4,f:u=>{const s=st0();front(s,u,CH,0);
   if(u>=G0&&u<SN){s.strain=ez(G0,SN,u);s.status='She pulls past the cap. Strain nears 20.';s.mode='HOLD';s.shake+=s.strain*.5}
   if(u>=SN){const q=u-SN;s.strain=1;s.snap=q;s.beam=0;s.kick=Math.exp(-q*6);s.shake+=1.6*Math.exp(-q*3);s.flash=.12*Math.exp(-q*9);s.fcol=AMBER;s.heat=Math.max(0,s.heat-q*30);
    s.open=q<1.8?1+.2*Math.exp(-q*5)*Math.sin(Math.min(q*9,3.14)):1-ez(SN+1.8,SN+3,u);s.planned=q>1.7;
    s.status=q<.55?'Strain 20: OVERSTRAINED. Only this link ends.':q<1.8?'The link is gone. No lockout: the crew can engage again.':'The armour folds back over the lens.';s.mode=q<1.8?'LINK LOST':'CLOSED'}return s},
   cues:[...frontCues(CH,0,SN),[G0,'groan',{until:SN}],[SN,'snap',{}],[SN+.12,'alarm',{until:SN+1.9}],[SN+1.8,'plates',{close:1}],[SN+2.95,'clamp',{}]]}})(),
 power:(()=>{const CH=3,F=ENG+CH,PL=F+2,PO=PL+1;return{cams:[[0,'close'],[F+.3,'beam'],[PO+.7,'close']],n:'Power lost',dur:PO+3.4,f:u=>{const s=st0();front(s,u,CH,0);
   if(u>=PL&&u<PO){s.flick=Math.floor(u*17)%3?.35:.95;s.status='Under 25% power: 20 ticks to go.';s.mode='LOW POWER'}
   if(u>=PO){const q=u-PO;s.flick=q<.6?(Math.floor(q*25)%2?.15:.5):.06;s.head=1-ez(PO,PO+.5,u);s.beam=s.head>0?1:0;s.nopow=1;s.open=1-ez(PO+.9,PO+2.8,u);s.planned=q>.8;
    s.status=q<.9?'POWER_LOST: the link ends.':'With no power the armour sinks shut.';s.mode='NO POWER'}return s},
   cues:[...frontCues(CH,0,PO),[PL,'sputter',{}],[PL+.5,'sputter',{}],[PO,'release',{}],[PO+.9,'plates',{close:1}],[PO+2.75,'clamp',{}]]}})(),
 push:(()=>{const CH=3,F=ENG+CH,P0=F+1.4,PR=P0+4;return{cams:[[0,'close'],[F+.3,'beam'],[PR+1,'close']],n:'Push',dur:PR+3,f:u=>{const s=st0();s.D=12;front(s,u,CH,0);
   if(u>=F+RISE&&u<P0){s.status='Holding her at the 12 m standoff.';s.mode='HOLD'}
   if(u>=P0){s.D=u<PR?12+(86.4-12)*ez(P0,PR,u):86.4+(u-PR)*3;s.dir=1.8;if(u<PR){s.status='PUSH: reels out at 2 m/s to 86 m (shown fast).';s.mode='PUSH'}}
   if(u>=PR){const q=u-PR;s.pushq=q;s.ret=ez(PR,PR+.7,u);s.beam=s.ret<1?1:0;s.relq=q;s.open=1-ez(PR+.8,PR+2,u);s.planned=q>.7;s.status=q<1.4?'86 m: PUSHED_CLEAR. Not a fault, so no alarm.':'The armour folds back over the lens.';s.mode=q<1.4?'PUSHED CLEAR':'CLOSED'}return s},
   cues:[...frontCues(CH,0,PR),[P0-.4,'beep',{n:2}],[P0,'reel',{until:PR}],[P0,'push',{until:PR}],[PR,'release',{}],[PR+.8,'plates',{close:1}],[PR+1.95,'clamp',{}]]}})(),
 pull:(()=>{const CH=3,F=ENG+CH,P0=F+.8,P1=F+5.3,REL=F+7;return{cams:[[0,'close'],[F+.3,'beam'],[REL+.4,'close']],n:'Pull and tow',dur:REL+2.8,f:u=>{const s=st0();s.D=40;front(s,u,CH,0);
   if(u>=P0){s.D=lerp(40,12,ez(P0,P1,u));s.dir=-1.3;s.status=u<P1?'PULL: reels her in at 2 m/s to the 12 m standoff (shown fast).':'At the standoff. TOW keeps her on a tether here.';s.mode=u<P1?'PULL':'TOW'}
   back(s,u,REL);return s},cues:[...frontCues(CH,0,REL),[P0,'reel',{until:P1}],[P1,'tow',{until:REL}],...backCues(REL)]}})(),
 hold:(()=>{const CH=3,F=ENG+CH;return{n:'Everything on',hidden:1,dur:30,cams:[[0,'close'],[F+.3,'beam']],f:u=>{const s=st0();front(s,u,CH,0);if(u>F+1.6){s.status='Holding.'}return s},cues:frontCues(CH,0,30)}})(),
 close:{n:'Close up',dur:3.8,cams:[[0,'close']],f:u=>{const s=st0();s.open=1;s.beam=1;s.age=6;s.heat=140;back(s,u,.9);if(u<.9){s.status='Holding.';s.mode='HOLD'}return s},cues:backCues(.9)}};
let cur='idle',t0=0,simT=0,speed=1;
// the emitters on the hull: up to 8, in set places round the first. Each plays its own animation on its own clock.
const SLOTS=[[0,0],[1,0],[-1,0],[0,1],[0,-1],[1,1],[-1,-1],[1,-1]],SP=()=>S===1?4:18;
const EMS=[{slot:0,cur:'idle',t0:0,d:'D'}];const posOf=e=>[SLOTS[e.slot][0]*SP(),0,SLOTS[e.slot][1]*SP()];
let sel=0,all=true,ripple=true,shared=false,orbit=false,glow=false,labels=true,slow=false;
const centre=()=>{if(!all||EMS.length<2)return posOf(EMS[sel]);const c=[0,0,0];for(const e of EMS){const p=posOf(e);c[0]+=p[0]/EMS.length;c[2]+=p[2]/EMS.length}return c};
const spread=()=>{let m=0;for(const e of EMS){const p=posOf(e);m=Math.max(m,Math.abs(p[0]),Math.abs(p[2]))}return m};

// ---- the model ----
const NMAX=6500,CB=new Float32Array(14*NMAX);let nC=0;const CC=(p,s,q,c,e=0)=>C(p,s,q,c,e),C=(p,s,q,c,e=0)=>{if(nC>=NMAX)return;const cc=typeof c==='string'?[parseInt(c.slice(1,3),16)/255,parseInt(c.slice(3,5),16)/255,parseInt(c.slice(5,7),16)/255]:c;CB.set([p[0],p[1],p[2],s[0],s[1],s[2],q[0],q[1],q[2],q[3],cc[0],cc[1],cc[2],e],nC*14);nC++};
const Q0=[0,0,0,1];
function hull(){const ts=S===1?1:3,rr=S===1?1.5:4.5,ext=spread(),HR=Math.ceil((ext+(S===1?6:21))/ts),pp=EMS.map(posOf);
  for(let x=-HR;x<=HR;x++)for(let z=-HR;z<=HR;z++){const X=x*ts,Z=z*ts;if(pp.some(p=>Math.abs(X-p[0])<rr+ts/2-.01&&Math.abs(Z-p[2])<rr+ts/2-.01))continue;const k=hs(x*13.1+z*7.7);C([X,-ts/2,Z],[ts,ts,ts],Q0,k<.5?'#7f8791':k<.8?'#737b85':'#8a929c')}
  // the recess each emitter sits in, panel seams, and light strips across the deck
  const w=S===1?3:9;for(const p of pp){C([p[0],-.46*S-.1,p[2]],[w,.8,w],Q0,'#4b525b');C([p[0],-.05,p[2]],[w,.02,w*.02],Q0,'#3a4048');C([p[0],-.05,p[2]],[w*.02,.02,w],Q0,'#3a4048')}
  const L=HR*ts;for(let z=-L+ts*2;z<=L;z+=ts*7)C([0,.005,z+.5],[L*2,.01,.05*Math.max(1,ts/1.5)],Q0,[.35,.6,1],.25);for(let x=-L+ts*3;x<=L;x+=ts*9)C([x+.5,.004,0],[.05*Math.max(1,ts/1.5),.01,L*2],Q0,[.35,.6,1],.15)}
function player(){const P=S===1?[2.7,0,1.6]:[8.2,0,3.2],s=1/16,yaw=-2.3,q=qa(UP,yaw),R=v=>{const c=Math.cos(yaw),n=Math.sin(yaw);return[v[0]*c+v[2]*n,v[1],-v[0]*n+v[2]*c]},B=(o,sz,c,e=0)=>C(V(P,R(o)),sz,q,c,e);
  // a crew member in a work suit, 1.8 m tall like a Minecraft player: legs, body, arms, head, visor
  B([-2*s,6*s,0],[4*s,12*s,4*s],'#39414d');B([2*s,6*s,0],[4*s,12*s,4*s],'#39414d');B([0,18*s,0],[8*s,12*s,4*s],'#4a5464');B([0,22*s,2.05*s],[8*s,1*s,.1*s],'#ff9a3c',.8);
  B([-6*s,18*s,0],[4*s,12*s,4*s],'#4a5464');B([6*s,18*s,0],[4*s,12*s,4*s],'#4a5464');B([0,28*s,0],[8*s,8*s,8*s],'#d8b48c');B([0,28.5*s,4.05*s],[6*s,2.4*s,.1*s],[.5,.8,1],1.2)}
function target(D){const G=V([0,.15*S,0],TD,D);const R=nor(crs(TD,[1,0,0])),q=qa(crs(UP,TD),Math.acos(TD[1]));for(let x=-2;x<=2;x++)for(let y=0;y<3;y++)for(let z=-1;z<=1;z++){const k=hs(x*3+y*5+z*7);C(V(V(G,TD,y+.5),qr(q,[x,0,z])),[1,1,1],q,k<.6?'#8b8f96':'#6f747c',k>.93?.6:0)}return G}
// the shared target: one ship over the whole group that every beam grips, each at its own spot on her near face
function ship(D){const c=centre(),ce=[0,0,0];for(const e of EMS){const p=posOf(e);ce[0]+=p[0]/EMS.length;ce[2]+=p[2]/EMS.length}const H=V(V(ce,[0,.15*S,0]),TD,D),q=qa(crs(UP,TD),Math.acos(TD[1])),bs=S===1?1:3,half=Math.ceil((spread()*.6+(S===1?3:9))/bs);
  for(let x=-half;x<=half;x++)for(let z=-half;z<=half;z++){const r=Math.hypot(x,z)/half;if(r>1.05)continue;const lay=r<.55?3:r<.85?2:1;for(let y=0;y<lay;y++){const kk=hs(x*3+y*5+z*7);C(V(V(H,TD,(y+.5)*bs),qr(q,[x*bs,0,z*bs])),[bs,bs,bs],q,kk<.6?'#8b8f96':kk<.9?'#6f747c':'#5d6168',kk>.94?.7:0)}}
  return{H,ce,q}}
function qr(q,v){const u=[q[0],q[1],q[2]],c1=crs(u,v),c2=crs(u,V(c1,v,q[3]));return V(v,c2,2)}
// the emitter itself, centred at the origin, firing straight up. Everything is in blocks and scaled by S (1 block in the game).
// Layers, from the bottom: the housing sunk in the hull with a stepped rim, bolts and heat vents; a ring of 16 lens segments; 12 copper
// coils; an iris of 8 blades over the lens; a spinning core crystal; three projector prongs that unfold; two focus rings that rise and
// spin; corner fin stacks; a chasing status ring; a feed pipe. The armour (planned) is eight layered plates on pistons.
function emitter(s,t,sc){const k=S,dy=-s.kick*.07,
  B=(p,z,q,c,e=0)=>CC([p[0]*k,(p[1]+dy)*k,p[2]*k],[z[0]*k,z[1]*k,z[2]*k],q,c,e);
  const lens=s.flick*(s.trip?0:(.25+(s.charging?s.c*s.c*2.4:0)+(s.beam?1:0)+(s.warm?.5+.2*Math.sin(t*9):0)));const hot=cl((s.heat-500)/400),tc=s.trip?1:0,o=s.open,oc=Math.min(o,1);
  const LC=s.trip?RED:mix([.35,.62,1],[1,.55,.25],s.strain*.6),spin=(s.charging?t*(2+s.c*14):s.beam?t*1.2:t*.3)*(calm?0:1);
  const dirQ=d=>{const z=[0,0,1],ax=crs(z,d),l=len(ax);return l<1e-5?(d[2]>0?Q0:qa([1,0,0],Math.PI)):qa(ax,Math.acos(cl(d[2],-1,1)))};
  // the housing: a dark block in the hull, a stepped rim with chamfered corners, bolts, and vent slots that glow as it heats
  B([0,-.5,0],[1,1,1],Q0,'#262b33');B([0,.012,0],[.82,.024,.82],Q0,'#10151c');
  for(const sg of[-1,1]){B([sg*.455,.045,0],[.09,.09,.82],Q0,'#3a424c');B([0,.045,sg*.455],[.82,.09,.09],Q0,'#3a424c');B([sg*.455,.093,0],[.06,.006,.74],Q0,'#4e5763');B([0,.093,sg*.455],[.74,.006,.06],Q0,'#4e5763');
   for(let j=-1;j<=1;j++){B([sg*.455,.097,j*.22],[.022,.01,.022],Q0,'#8a939e');B([j*.22,.097,sg*.455],[.022,.01,.022],Q0,'#8a939e');
    B([sg*.455,.094,j*.22+.11],[.03,.004,.07],Q0,[1,.42,.14],hot*2.6+tc*.8);B([j*.22+.11,.094,sg*.455],[.07,.004,.03],Q0,[1,.42,.14],hot*2.6+tc*.8)}}
  for(const[x,z]of[[1,1],[1,-1],[-1,1],[-1,-1]])B([x*.44,.06,z*.44],[.13,.12,.13],qa(UP,.785),'#454e59'),B([x*.44,.123,z*.44],[.07,.008,.07],qa(UP,.785),'#6a7480');
  // the status ring: 12 small lights round the rim that chase while it works. Green ready, amber charging or hot, red tripped or no power.
  const sl=s.trip||s.nopow||s.flick<.2?RED:s.charging||s.heat>=600?AMBER:[.3,1,.45],busy=s.charging||s.beam;
  for(let i=0;i<12;i++){const a=i/12*6.2832,ch=busy?.35+.65*Math.pow(.5+.5*Math.cos(a-t*(s.charging?6+s.c*10:3)),6):.7,bl=s.flick<.2?(Math.floor(t*3)%2):1;B([Math.cos(a)*.395,.03,Math.sin(a)*.395],[.025,.012,.025],Q0,sl,1.8*ch*bl*Math.max(s.flick,.3))}
  // the lens: a glowing disc under a ring of 16 segments, each with a lit groove
  B([0,.04,0],[.34,.012,.34],Q0,LC,lens*1.5+(s.trip?1.2+.6*Math.sin(t*20):0));
  for(let i=0;i<16;i++){const a=i/16*6.2832,q=qa(UP,-a);B([Math.cos(a)*.215,.055,Math.sin(a)*.215],[.05,.04,.085],q,i%2?'#4f5864':'#5d6773');B([Math.cos(a)*.215,.077,Math.sin(a)*.215],[.012,.006,.06],q,LC,lens*.9)}
  // the coils: 12 copper-banded coils that spin up with the charge
  for(let i=0;i<12;i++){const a=spin+i/12*6.2832,q=qa(UP,-a),r=.31;B([Math.cos(a)*r,.07,Math.sin(a)*r],[.055,.07,.1],q,'#3b424c');B([Math.cos(a)*r,.07,Math.sin(a)*r],[.065,.025,.11],q,'#b8743a',hot*.6);B([Math.cos(a)*r,.108,Math.sin(a)*r],[.04,.008,.07],q,LC,lens*.8)}
  // the iris: 8 blades that close over the lens at rest and slide open to charge and fire
  for(let i=0;i<8;i++){const a=i/8*6.2832+spin*.15,r=.07+.1*oc,q=qm(qa(UP,-a-.5*oc),qa([1,0,0],.22));B([Math.cos(a)*r,.068+.01*oc,Math.sin(a)*r],[.15,.012,.07],q,'#363d47');B([Math.cos(a)*(r+.06),.076+.01*oc,Math.sin(a)*(r+.06)],[.02,.004,.05],q,LC,lens*.5*oc)}
  // the core: a crystal that rises out of the iris and turns, brightest when it fires
  {const y=.1+.07*oc,cq=qm(qa(UP,t*(s.charging?2+s.c*6:.8)),qa([1,0,1],.955));B([0,y,0],[.075,.075,.075],cq,[.62,.86,1],lens*2.4+.2);B([0,y,0],[.05,.05,.05],qm(cq,qa([0,1,0],.785)),[.9,.97,1],lens*3)}
  // the projector: three prongs hinged on the rim that fold flat at rest and stand up, leaning in over the lens, to fire
  for(let i=0;i<3;i++){const a=i/3*6.2832+.52,rh=[Math.cos(a),0,Math.sin(a)],h=[rh[0]*.2,.09,rh[2]*.2],th=.12+1.82*ez(0,1,oc),d=V(mul(rh,Math.cos(th)),UP,Math.sin(th)),q=dirQ(d);
   B(h,[.08,.06,.08],qa(UP,-a),'#4a535e');B(V(h,d,.13),[.035,.035,.24],q,'#5a6470');B(V(h,d,.13),[.045,.012,.2],q,'#2a3038');B(V(h,d,.27),[.05,.05,.05],q,LC,lens*2.2*oc+.1)}
  // the focus rings: two rings of 16 segments that lift off the lens when it opens and spin opposite ways
  if(oc>.02)for(let r=0;r<2;r++){const y=.16+(.16+r*.14)*oc,R=(.2-r*.05)*(.6+.4*oc),sp=t*(r?-1:1)*(s.charging?1.5+s.c*8:s.beam?2:.4);for(let i=0;i<16;i++){const a=sp+i/16*6.2832;if(i%4===3)continue;B([Math.cos(a)*R,y,Math.sin(a)*R],[.012,.012,.07*(R/.2)],qa(UP,-a),LC,(lens*1.1+.15)*oc)}}
  // the fins: three per corner that rise when it opens and glow from the root as it heats
  for(const[x,z]of[[1,1],[1,-1],[-1,1],[-1,-1]]){const q=qa(UP,x*z>0?-.785:.785),h=.04+.26*o,pd=nor([-z,0,x]);for(let j=-1;j<=1;j++){const P=V([x*.36,h/2+.06,z*.36],pd,j*.05);B(P,[.008,h,.14],q,'#4a535d',hot*2.2*(1-j*.2)+tc*1.4);B(V(P,UP,h/2),[.014,.008,.15],q,'#8a939e');B(V(P,UP,-h/2+.02),[.01,.03,.15],q,[1,.4,.12],.25+hot*2.5+tc)}}
  // the feed pipe from the hull's conduit, with a light band that pulses toward the emitter
  for(let j=0;j<4;j++){const x=.55+j*.25;B([x,.02,0],[.24,.07,.09],Q0,'#3c434c');B([x,.057,0],[.2,.01,.03],Q0,[.35,.62,1],(.4+(busy?.9*Math.pow(.5+.5*Math.cos((x*3+t*6)),4):0))*s.flick)}
  // the armour (planned): eight layered plates on pistons that lie closed round the lens and open out
  for(let i=0;i<8;i++){const a=i/8*6.2832+.39,d=[Math.cos(a),0,Math.sin(a)],r=.93+.8*o,q=qm(qa(UP,-a),qa([0,0,1],-o*.6)),P=V(mul(d,r),UP,.06+.28*o),L=v=>V(P,qr(q,v));
   B(P,[.62,.1,.5],q,'#30363f');B(L([0,.065,0]),[.48,.035,.38],q,'#454d58');B(L([.05,.09,0]),[.3,.02,.24],q,'#3a414b');
   B(L([.2,.095,.12]),[.1,.04,.08],q,'#59626e');B(L([.2,.095,-.12]),[.06,.03,.1],q,'#2c323a');B(L([-.32,0,0]),[.07,.07,.46],q,'#59626e');
   B(L([-.3,.06,0]),[.04,.04,.42],q,[.35,.62,1],o*(.6+(s.charging?s.c*1.8:0)+(s.beam?.6:0))*s.flick);B(L([.3,.06,0]),[.04,.04,.28],q,[1,.6,.25],o*.8*s.flick);
   for(const zz of[-.1,.1])B(L([.12,.087,zz]),[.07,.006,.025],qm(q,qa(UP,zz>0?.6:-.6)),[1,.6,.25],o*.5*s.flick);
   if(o>.03)for(const zz of[-.15,.15]){const base=V(V(mul(d,1.02),[-d[2],0,d[0]],zz),UP,.0),top=L([-.12,-.05,zz]),pv=sub(top,base),pl=len(pv),dq=dirQ(nor(pv));B(mix(base,top,.62),[.022,.022,pl*.7],dq,'#a9b2bc');B(mix(base,top,.25),[.042,.042,pl*.5],dq,'#3d444c');B(base,[.07,.04,.07],qa(UP,-a),'#2f353d')}}
  // its light on the hull
  sc.lamps.push({p:[0,.6*k,0],r:3*k,c:s.trip?RED:[.35,.6,1],i:lens*1.6*k});if(hot>0)sc.lamps.push({p:[0,.3*k,0],r:2*k,c:[1,.35,.1],i:hot*2});
  // heat: sparks and smoke when it's damaging
  if(s.heat>=800&&!calm)for(let i=0;i<6;i++){const sd=Math.floor(t*14)+i*31;if(hs(sd)>.4)continue;const a=hs(sd*1.7)*6.2832,p=[Math.cos(a)*.45*k,.15*k,Math.sin(a)*.45*k],v=nor([Math.cos(a),1.5,Math.sin(a)]);sc.sprites.push({k:'streak',a:p,p:V(p,v,.4*k),w:.02*k,c:[1,.7,.3,2.5]})}
  if(s.heat>=800||s.trip)for(let i=0;i<5;i++){const u=((t*.6)+i/5)%1;sc.sprites.push({k:'smoke',p:[(hs(i)-.5)*.6*k,(.3+u*2.4)*k,(hs(i*3)-.5)*.6*k],s:(.3+u*.9)*k,c:[.25,.25,.28,(1-u)*.5*(s.trip?1:.5)]})}}
// ---- two more designs, each with its own body, its own boot-up and its own moving parts. All three play every animation. ----
const m2q=(x,y,z)=>{const t=x[0]+y[1]+z[2];let w,a,b,c;if(t>0){const s=Math.sqrt(t+1)*2;w=s/4;a=(y[2]-z[1])/s;b=(z[0]-x[2])/s;c=(x[1]-y[0])/s}else if(x[0]>y[1]&&x[0]>z[2]){const s=Math.sqrt(1+x[0]-y[1]-z[2])*2;w=(y[2]-z[1])/s;a=s/4;b=(y[0]+x[1])/s;c=(z[0]+x[2])/s}else if(y[1]>z[2]){const s=Math.sqrt(1+y[1]-x[0]-z[2])*2;w=(z[0]-x[2])/s;a=(y[0]+x[1])/s;b=s/4;c=(z[1]+y[2])/s}else{const s=Math.sqrt(1+z[2]-x[0]-y[1])*2;w=(x[1]-y[0])/s;a=(z[0]+x[2])/s;b=(z[1]+y[2])/s;c=s/4}return[a,b,c,w]};
const dq=d=>{const z=[0,0,1],ax=crs(z,d),l=len(ax);return l<1e-5?(d[2]>0?Q0:qa([1,0,0],Math.PI)):qa(ax,Math.acos(cl(d[2],-1,1)))};
const wrapA=x=>{x=x%6.2832;if(x>3.1416)x-=6.2832;if(x<-3.1416)x+=6.2832;return x};
function lensOf(s,t){return s.flick*(s.trip?0:(.25+(s.charging?s.c*s.c*2.4:0)+(s.beam?1:0)+(s.warm?.5+.2*Math.sin(t*9):0)))}
function feedPipe(B,s,t,busy){for(let j=0;j<4;j++){const x=.55+j*.25;B([x,.02,0],[.24,.07,.09],Q0,'#3c434c');B([x,.057,0],[.2,.01,.03],Q0,[.35,.62,1],(.4+(busy?.9*Math.pow(.5+.5*Math.cos((x*3+t*6)),4):0))*s.flick)}}
function heatTail(sc,s,t,lens,hot,P){const k=S;sc.lamps.push({p:mul(V(P,[0,.3,0]),k),r:3*k,c:s.trip?RED:[.35,.6,1],i:lens*1.6*k});if(hot>0)sc.lamps.push({p:[0,.3*k,0],r:2*k,c:[1,.35,.1],i:hot*2});
  if(s.heat>=800&&!calm)for(let i=0;i<6;i++){const sd=Math.floor(t*14)+i*31;if(hs(sd)>.4)continue;const a=hs(sd*1.7)*6.2832,p=[Math.cos(a)*.45*k,.15*k,Math.sin(a)*.45*k],v=nor([Math.cos(a),1.5,Math.sin(a)]);sc.sprites.push({k:'streak',a:p,p:V(p,v,.4*k),w:.02*k,c:[1,.7,.3,2.5]})}
  if(s.heat>=800||s.trip)for(let i=0;i<5;i++){const u=((t*.6)+i/5)%1;sc.sprites.push({k:'smoke',p:[(hs(i)-.5)*.6*k,(.3+u*2.4)*k,(hs(i*3)-.5)*.6*k],s:(.3+u*.9)*k,c:[.25,.25,.28,(1-u)*.5*(s.trip?1:.5)]})}}

// ===== B: ORB. A floating orb in an open ceramic cage that stands on the hull. Its edges trace with light, a sphere of white and
// gold panels lifts out of its cradle, the shell breaks open into a floating shell round a white-hot core, gold shards start to orbit,
// and when it fires the panels facing the target slide apart to let the beam out. Nothing in it is a ring of plates on the deck. =====
const OB={};
function emitterB(s,t,sc){const k=S,B=(p,z,q,c,e=0)=>CC([p[0]*k,p[1]*k,p[2]*k],[z[0]*k,z[1]*k,z[2]*k],q,c,e);
  const lens=lensOf(s,t),hot=cl((s.heat-500)/400),tc=s.trip?1:0,o=s.open,oc=Math.min(o,1),busy=s.charging||s.beam;
  const DUR=s.quick?.8:1.6,dep=s.engq>=0&&s.engq<DUR&&o>0?cl(s.engq/DUR):oc,trace=ez(0,.35,dep),lift=ez(.3,.6,dep)*(s.nopow?1-ez(0,.6,1-oc):1),ex=ez(.55,.85,dep),shard=ez(.8,1,dep);
  const GOLD='#c9a24a',CER='#dfe3e8',EC=s.trip?RED:mix([1,.86,.6],[1,.5,.2],hot),CC2=mix([.55,.8,1],[1,.6,.3],s.strain*.5);
  // the cage: twelve white ceramic edges with gold corner caps, and a light line inside each edge that traces round on boot
  const ED=[];for(const a of[-1,1])for(const b of[-1,1]){ED.push([[a*.46,.5,b*.46],[.07,.92,.07]]);ED.push([[a*.46,.04,0],[.07,.07,.86]]);ED.push([[0,.04,a*.46],[.86,.07,.07]]);ED.push([[a*.46,.96,0],[.07,.07,.86]]);ED.push([[0,.96,a*.46],[.86,.07,.07]])}
  const EDG=[...new Map(ED.map(e=>[e[0].join(),e])).values()];
  EDG.forEach(([p,z],i)=>{B(p,z,Q0,CER);const on=cl(trace*EDG.length-i)*s.flick*(s.nopow&&oc<.5?0:1);const zz=z.map(v=>v>.5?v*.9:.012);B(p.map((v,j)=>v-Math.sign(v)*.036),zz,Q0,EC,on*(.4+lens*.18))});
  for(const x of[-1,1])for(const y of[0,1])for(const z of[-1,1]){B([x*.46,.04+y*.92,z*.46],[.13,.13,.13],Q0,GOLD);if(y)B([x*.46,1.03,z*.46],[.05,.02,.05],Q0,s.trip||s.nopow?RED:s.charging?AMBER:[.4,1,.5],1.6*Math.max(s.flick,.3))}
  // the mount: a hull block under the cage with a gold-trimmed pad
  B([0,-.5,0],[1,1,1],Q0,'#5d646d');B([0,-.005,0],[1.04,.01,1.04],Q0,'#2a2f36');
  // the cradle: a dark glass floor and a gold cradle ring the orb rests in
  B([0,.03,0],[.86,.03,.86],Q0,'#131820');for(let i=0;i<10;i++){const a=i/10*6.2832;B([Math.cos(a)*.17,.075,Math.sin(a)*.2],[.05,.05,.1],qa(UP,-a),GOLD);B([Math.cos(a)*.17,.1,Math.sin(a)*.17],[.03,.006,.06],qa(UP,-a),EC,(.2+lens*.5)*s.flick)}
  // the orb: 52 panels on a sphere that lifts, breaks open, turns, shivers under strain and parts toward the target to fire
  const cy=.25+.25*lift,R0=.235,spin=(t*(.25+(s.charging?s.c*2.5:0)+(s.beam?.6:0)))*(calm?0:1),apK=s.beam?ez(0,.3,Math.max(0,s.age)):s.charging?ez(.85,1,s.c):s.warm?.5:0;
  const blow=s.trip?.15*Math.exp(-s.tripq*1.2):s.snap>=0?.06*Math.exp(-s.snap*4):0,breathe=s.charging?.015*Math.sin(t*(6+s.c*20))*s.c:0,C0=[0,cy,0];OB.cy=cy;
  const panel=(n,w,h,i)=>{const jit=(s.strain>.3||s.trip)?(hs(i+Math.floor(t*30))-.5)*.02*(s.strain+tc):0,ap=Math.max(0,n[0]*TD[0]+n[1]*TD[1]+n[2]*TD[2]-.55)*2.2*apK*.12,r=R0+ex*.07+breathe+ap+blow+jit;
   const tg=nor(crs(Math.abs(n[1])>.95?[1,0,0]:UP,n)),bt=crs(tg,n),q=m2q(tg,n,bt),P=V(C0,n,r);B(P,[w,.034,h],q,i%3===0?GOLD:CER,hot*1.4+tc*.6);B(V(P,n,.019),[w*.18,.006,h*.8],q,i%3===0?CER:GOLD);B(V(P,n,-.022),[w*.7,.01,h*.7],q,mix([.6,.85,1],[1,.6,.25],hot),(lens*.9+.15)*ex*s.flick)};
  let pi=0;for(let la=0;la<4;la++){const lat=-1.05+la*.7,ny=Math.sin(lat),cr=Math.cos(lat),N=la===0||la===3?8:12;for(let lo=0;lo<N;lo++){const lon=lo/N*6.2832+spin+(la%2)*.3,n=[Math.cos(lon)*cr,ny,Math.sin(lon)*cr];panel(n,R0*cr*6.2832/N*.97,R0*.7,pi++)}}
  for(const sg of[-1,1])panel([0,sg,0],.2,.2,pi++);
  // the core, white-hot, and its light
  {const cq=qm(qa(UP,t*(s.charging?3+s.c*8:1)),qa([1,0,1],.955)),cl1=mix([1,.95,.85],CC2,.4);B(C0,[.12,.12,.12],cq,cl1,lens*1.8*Math.max(ex,.2)+.15);B(C0,[.09,.09,.09],qm(cq,qa(UP,.785)),[1,1,1],lens*1.8*Math.max(ex,.2))}
  // gold shards on tilted orbits
  for(let i=0;i<6;i++){if(shard<=0)break;const a=t*(.8+(s.charging?s.c*4:0)+(s.beam?1.2:0))*(i%2?1:-1)+i,tl=i*1.05,ax=[Math.cos(tl),0,Math.sin(tl)],R=(.37+.03*Math.sin(t*2+i))*(1+blow*3),P=V(C0,qr(qa(ax,.9),[Math.cos(a)*R,0,Math.sin(a)*R]));B(P,[.045*shard,.07*shard,.045*shard],qm(qa(UP,a*2),qa([1,0,0],.6)),GOLD,.3+lens*.4)}
  OB.ep=V(C0,TD,.12);OB.vents=[0,1,2,3,4,5].map(i=>{const a=i*1.047+spin,n=nor([Math.cos(a),.4,Math.sin(a)]);return[V(C0,n,.2),n]});
  sc.lamps.push({p:mul(C0,k),r:2.6*k,c:mix([1,.9,.75],[.55,.8,1],.5),i:lens*.9*k*Math.max(ex,.3)});if(hot>0)sc.lamps.push({p:mul(C0,k),r:2*k,c:[1,.4,.12],i:hot*2});
  if(s.heat>=800&&!calm)for(let i=0;i<6;i++){const sd=Math.floor(t*14)+i*31;if(hs(sd)>.4)continue;const n=nor([hs(sd)-.5,hs(sd*3)-.3,hs(sd*7)-.5]),p=mul(V(C0,n,.22),k);sc.sprites.push({k:'streak',a:p,p:V(p,n,.35*k),w:.02*k,c:[1,.75,.4,2.5]})}}
function chargeB(sc,t,s){if(!s.charging)return;const k=S,p=s.c,c=p*p,C0=mul([0,OB.cy||.5,0],k);
  // light falling in from every side onto the orb
  const n=20+Math.floor(40*p);for(let i=0;i<n;i++){const life=1-p*.5,u=((t-t0r)/life+hs(i*7.1))%1,id=Math.floor((t-t0r)/life+hs(i*7.1)),d=nor([hs(id*3.3+i)-.5,hs(id*5.7+i)-.35,hs(id*9.1+i)-.5]),r0=(.9+hs(id+i)*.6)*k,P=w=>V(C0,d,r0*(1-w)*(1-w)+.2*k*w);sc.sprites.push({k:'streak',a:P(Math.max(0,u-.07)),p:P(u),w:(.01+u*.012)*k,c:[1,.9,.7,(.4+u*1.3)*ez(0,.08,p)]})}
  // shafts of light leaking out between the panels
  for(let i=0;i<10;i++){const sd=Math.floor(t*(8+16*p))+i*13;if(hs(sd)>.3+.6*p)continue;const d=nor([hs(sd)-.5,hs(sd*3)-.3,hs(sd*5)-.5]);sc.sprites.push({k:'streak',a:V(C0,d,.12*k),p:V(C0,d,(.35+p*.4)*k),w:.025*k,c:[1,.95,.85,1.4*p]})}
  sc.sprites.push({k:'glow',p:C0,s:(.25+c*.9)*k,c:[1,.92,.8,(.4+c*2)*.25]},{k:'flare',p:C0,s:(.1+c*.35)*k,ar:12,c:[1,.9,.75,(.3+c*1.8)*.45]});
  if(p>.9)sc.sprites.push({k:'ring',p:V(C0,TD,.25*k),s:(.15+(p-.9)*4)*k,n:TD,c:[1,.92,.8,1.4]});
  sc.lamps.push({p:C0,r:(1.4+c)*k,c:[1,.9,.75],i:(.6+c*2.4)})}

// ===== C: REACH. An industrial robot arm in safety yellow that lives folded inside the block. Two hatch doors slide apart, a warning
// beacon spins, the shoulder rises, the arm unfolds joint by joint on hydraulic rams, the head swings onto the target and its dish
// spins up while three needles focus. It recoils when it fires, strains and shakes under load, and sags limp when the power goes. =====
const RC={};
function emitterC(s,t,sc){const k=S,B=(p,z,q,c,e=0)=>CC([p[0]*k,p[1]*k,p[2]*k],[z[0]*k,z[1]*k,z[2]*k],q,c,e);
  const lens=lensOf(s,t),hot=cl((s.heat-500)/400),tc=s.trip?1:0,o=s.open,oc=Math.min(o,1),busy=s.charging||s.beam;
  const DUR=s.quick?.8:1.6,dep=s.engq>=0&&s.engq<DUR&&o>0?cl(s.engq/DUR):oc,dd=ez(0,.22,dep),rise=ez(.18,.42,dep),u1=ez(.38,.68,dep),u2=ez(.55,.85,dep),aimK=ez(.75,1,dep);
  const YEL='#d9a521',BLK='#1d2024',GUN='#4a5058',STL='#a9b0b8',LC=s.trip?RED:mix([.4,.75,1],[1,.55,.25],s.strain*.6);
  const yaw=Math.atan2(TD[0],TD[2])*aimK,fw=[Math.sin(yaw),0,Math.cos(yaw)],sd2=[fw[2],0,-fw[0]];
  // poses: folded flat inside the block, then up and reaching; push leans in, pull draws back; strain shakes; power lost lets it sag
  const shake=(s.strain>.2?s.strain*.06*Math.sin(t*37):0)+(s.trip&&s.tripq<1.5?.1*Math.sin(t*45)*Math.exp(-s.tripq*2):0),jerk=s.snap>=0?.35*Math.exp(-s.snap*5):0,rcl=s.beam&&s.age>=0&&s.age<.7&&!s.auto?.18*Math.exp(-s.age*7):0;
  const lean=s.beam?(s.dir>1.5?-.12:s.dir<-1?.12:0):0,sag=s.nopow?.9*(1-oc):0;
  const th1=lerp(3.1416,1.75,u1)+lean+shake+sag*.4,th2=lerp(0,.95,u2)-lean*.6+rcl+jerk-shake*1.4-sag,d=th=>V(mul(fw,Math.cos(th)),UP,Math.sin(th));
  const S0=[0,-.2+.32*rise,0],L1=.44,L2=.38,E1=V(S0,d(th1),L1),W=V(E1,d(th2),L2),hd=nor(mix(d(th2),TD,aimK*(1-sag)));
  // the block: a dark housing with a yellow and black hazard rim, and a warning beacon in one corner that spins while it works
  B([0,-.5,0],[1,1,1],Q0,'#25292e');for(let i=0;i<16;i++){const side=i>>2,j=(i&3)-1.5,a=side*1.5708,n=[Math.cos(a),0,Math.sin(a)],tg=[-n[2],0,n[0]];B(V(V(mul(n,.46),tg,j*.23),UP,.025),[.08,.05,.23],qa(UP,-a),i%2?YEL:BLK)}
  {const P=[.42,.1,-.42],on=busy||s.trip||s.nopow?1:0,ba=t*7;B(V(P,UP,-.04),[.1,.08,.1],Q0,GUN);B(P,[.07,.07,.07],Q0,s.trip||s.nopow?[1,.2,.1]:[1,.6,.1],on?1.2+.6*Math.max(0,Math.cos(ba*2)):.15);if(on&&!calm)sc.sprites.push({k:'streak',a:mul(P,k),p:mul(V(P,[Math.cos(ba),0,Math.sin(ba)],.6),k),w:.06*k,c:s.trip||s.nopow?[1,.2,.1,.5]:[1,.6,.15,.5]})}
  // the hatch: two layered doors that unbolt and slide apart on rails
  for(const sg of[-1,1]){const x=sg*(.225+.5*dd),P=[x,.035+.06*Math.sin(Math.min(dd*3.1416,3.1416))*.5,0];B(P,[.44,.05,.86],Q0,'#33383f');B(V(P,UP,.03),[.36,.012,.74],Q0,'#454b53');for(let j=0;j<4;j++)B(V(P,[-sg*.18,.03,-.3+j*.2]),[.05,.014,.12],qa(UP,.6*sg),j%2?YEL:BLK);
   B(V(P,[-sg*.215,.03,0]),[.012,.02,.82],Q0,LC,(1-dd)*.4*lens+.1);if(dd>.02)B([sg*(.46+.25*dd),.01,0],[.5*dd,.02,.05],Q0,STL)}
  // the shoulder: a turntable and a yoke that turn to face the target
  const qY=qa(UP,yaw);B(V(S0,UP,-.05),[.32,.08,.32],qY,GUN);B(V(S0,UP,-.05),[.32,.08,.32],qm(qY,qa(UP,.785)),GUN);for(const sg of[-1,1])B(V(S0,sd2,sg*.11),[.05,.16,.16],qY,YEL);
  // a limb: a yellow box beam with a black stripe, joint hubs, and a hydraulic ram along its side
  const limb=(A,Bp,wd,ramSide)=>{const v=sub(Bp,A),l=len(v),dn=nor(v),q=dq(dn),sideV=nor(crs(dn,UP));B(mix(A,Bp,.5),[wd,wd,l],q,YEL);B(mix(A,Bp,.5),[wd*1.02,wd*.25,l*.55],q,BLK);B(V(mix(A,Bp,.5),UP,wd*.52),[wd*.6,.01,l*.7],q,'#e9be3e');
   const r0=V(V(A,dn,l*.12),sideV,ramSide*wd*.75),r1=V(V(A,dn,l*.82),sideV,ramSide*wd*.75),rv=sub(r1,r0),rq=dq(nor(rv));B(mix(r0,r1,.3),[.04,.04,len(rv)*.6],rq,GUN);B(mix(r0,r1,.72),[.022,.022,len(rv)*.5],rq,STL)};
  const hub=(P,r)=>{const qh=qm(qY,qa([0,0,1],1.5708));B(P,[r,r*1.4,r],qh,BLK);B(P,[r*.7,r*1.5,r*.7],qm(qh,qa(UP,.785)),GUN);B(V(P,sd2,r*.72),[r*.4,.012,r*.4],qm(qY,qa([0,0,1],1.5708)),LC,(.3+lens*.6)*s.flick)};
  if(rise>.02){hub(S0,.19);limb(S0,E1,.15,1);hub(E1,.16);limb(E1,W,.125,-1);hub(W,.12)}
  // a cable from the shoulder to the head in loose loops
  if(rise>.02)for(let i=0;i<9;i++){const u=i/8,P=u<.5?mix(S0,E1,u*2):mix(E1,W,(u-.5)*2),off=V(mul(sd2,-.09),UP,-.03*Math.sin(u*3.1416*2));B(V(P,off),[.03,.03,.03],Q0,'#111418')}
  // the head: a housing, a dish of ten segments that spins up, and three needles that focus the beam
  const qH=dq(hd),dish=t*(s.charging?2+s.c*16:s.beam?3:.4)*(calm?0:1),Hc=V(W,hd,.07);
  if(rise>.02){B(Hc,[.21,.18,.15],qH,YEL);B(V(Hc,hd,-.06),[.15,.13,.07],qH,BLK);B(V(Hc,UP,.1),[.05,.03,.1],qH,'#e9be3e');const x1=nor(crs(hd,UP)),y1=crs(x1,hd);
   for(let i=0;i<10;i++){const a=dish+i/10*6.2832,P=V(V(V(Hc,hd,.1),x1,Math.cos(a)*.12),y1,Math.sin(a)*.12);B(P,[.05,.05,.025],qm(qH,qa([0,0,1],a)),i%2?STL:GUN);if(i%2===0)B(V(P,hd,.012),[.02,.02,.006],qm(qH,qa([0,0,1],a)),LC,lens*1.2*s.flick)}
   for(let i=0;i<3;i++){const a=i/3*6.2832+.5,base=V(V(V(Hc,hd,.1),x1,Math.cos(a)*.085),y1,Math.sin(a)*.085),tip=V(Hc,hd,.2+.04*(s.charging?s.c:1)),v=sub(tip,base);B(mix(base,tip,.5),[.014,.014,len(v)],dq(nor(v)),STL);B(tip,[.02,.02,.02],Q0,LC,lens*2.2*s.flick)}}
  // hydraulic steam from the shoulder when it moves, and heat smoke off the joints
  if(!calm&&rise>.02&&rise<.98||(!calm&&(u1>.02&&u1<.98)))for(let i=0;i<3;i++){const u=((t*2)+i/3)%1;sc.sprites.push({k:'smoke',p:mul(V(V(S0,sd2,.18),UP,u*.3),k),s:(.05+u*.18)*k,c:[.8,.8,.82,(1-u)*.4]})}
  RC.ep=V(Hc,hd,.22);RC.ax=hd;RC.W=W;RC.E1=E1;RC.S0=S0;RC.vents=[[V(S0,sd2,.18),nor(V(sd2,UP,.6))],[V(S0,sd2,-.18),nor(V(mul(sd2,-1),UP,.6))],[E1,nor(V(sd2,UP,.4))],[W,nor(V(mul(sd2,-1),UP,.4))]];
  sc.lamps.push({p:mul(RC.ep,k),r:2.4*k,c:[.4,.7,1],i:lens*1.4*k});if(hot>0)sc.lamps.push({p:mul(E1,k),r:2*k,c:[1,.4,.12],i:hot*2});
  if(s.heat>=800&&!calm)for(const J of[S0,E1,W]){const sd=Math.floor(t*12)+J[1]*99;if(hs(sd)>.5)continue;const n=nor([hs(sd)-.5,.8,hs(sd*3)-.5]),p=mul(J,k);sc.sprites.push({k:'streak',a:p,p:V(p,n,.3*k),w:.02*k,c:[1,.7,.3,2.5]},{k:'smoke',p:V(p,UP,.15*k),s:.2*k,c:[.25,.25,.28,.4]})}}
function chargeC(sc,t,s){if(!s.charging||!RC.W)return;const k=S,p=s.c,c=p*p,path=[RC.S0,RC.E1,RC.W,RC.ep].map(v=>mul(v,k));
  // pulses of energy running up the arm from the shoulder to the head
  const n=1+Math.floor(p*4);for(let i=0;i<n;i++){const u=((t-t0r)*(.8+3*p)+i/n)%1,seg=Math.min(2,Math.floor(u*3)),f=u*3-seg,P=mix(path[seg],path[seg+1],f);sc.sprites.push({k:'glow',p:P,s:(.08+c*.06)*k,c:[.5,.8,1,1+c]})}
  // sparks off the joints
  for(const J of path.slice(0,3)){const sd=Math.floor(t*(10+20*p))+J[1]*31;if(hs(sd)>.25+.5*p)continue;const d=nor([hs(sd)-.5,hs(sd*3),hs(sd*5)-.5]);sc.sprites.push({k:'streak',a:J,p:V(J,d,.12*k),w:.012*k,c:[.7,.9,1,2]})}
  // arcs from the three needle tips into the focus
  const F=path[3];for(let i=0;i<3;i++){const sd=Math.floor(t*(14+20*p))+i*7;if(hs(sd)>.4+.5*p)continue;const a=i/3*6.2832+.5+t*3,x1=nor(crs(RC.ax,UP)),y1=crs(x1,RC.ax),P0=V(V(V(F,RC.ax,-.06*k),x1,Math.cos(a)*.06*k),y1,Math.sin(a)*.06*k);sc.sprites.push({k:'streak',a:P0,p:F,w:.01*k,c:[.7,.9,1,2]})}
  sc.sprites.push({k:'glow',p:F,s:(.08+c*.45)*k,c:[.5,.8,1,(.5+c*2.2)*.4]},{k:'flare',p:F,s:(.05+c*.25)*k,ar:14,c:[.5,.8,1,(.4+c*2)*.45]});
  sc.lamps.push({p:F,r:(1.2+c)*k,c:[.4,.7,1],i:(.5+c*2.2)})}
// ===== the second set: three new designs built with real materials (polished metal, painted panels, bevelled edges) =====
const MET=-1.95,SAT=-1.55,PNT=g=>-2-g; // material codes: mirror metal, satin metal, painted with a gloss from 0 to 1
const fr3=ax=>{const x=nor(crs(Math.abs(ax[1])>.95?[1,0,0]:UP,ax)),y=crs(ax,x);return[x,y]};

// ===== D: AEGIS. Hard light. Six black chrome blades lie in a star on a stepped plinth. On boot the seams light, the blades lift
// and turn in the air into a floating crown round the beam line, a white crystal seed rises inside it, and a lattice of hard light
// blooms across the crown. The beam comes out of the lattice. =====
const AG={};
function emitterD(s,t,sc){const k=S,B=(p,z,q,c,e=0)=>CC([p[0]*k,p[1]*k,p[2]*k],[z[0]*k,z[1]*k,z[2]*k],q,c,e);
  const lens=lensOf(s,t),hot=cl((s.heat-500)/400),tc=s.trip?1:0,o=s.open,oc=Math.min(o,1),busy=s.charging||s.beam;
  const DUR=s.quick?.9:1.8,dep=s.engq>=0&&s.engq<DUR&&o>0?cl(s.engq/DUR):oc,seam=ez(0,.2,dep),lift=ez(.12,.5,dep),form=ez(.4,.85,dep),seed=ez(.55,.9,dep),lat=ez(.8,1,dep);
  const HL=s.trip?RED:mix([.55,.85,1],[1,.6,.3],s.strain*.6),sp=(s.charging?t*(.6+s.c*3):t*.35)*(calm?0:1);
  const AX=nor(mix(UP,TD,form)),[x1,y1]=fr3(AX),C0=[0,.2,0];
  // the plinth: three stepped tiers, graphite, satin steel and gloss black, with light in the seams between them
  const GL=HAS('D_body');if(GL)MQ('D_body',[0,0,0],Q0,seam*(.35+lens*.5)*s.flick+.04,HL);else{B([0,-.5,0],[1,1,1],Q0,'#1b1e23',PNT(.4));
  for(const r of[0,.785]){const q=qa(UP,r);B([0,.03,0],[.94,.06,.94],q,'#2a2e35',PNT(.55));B([0,.09,0],[.72,.06,.72],q,'#6a717b',SAT);B([0,.142,0],[.46,.045,.46],q,'#121418',PNT(.95));
   B([0,.0615,0],[.9,.006,.9],q,HL,seam*(.5+lens*.4)*s.flick);B([0,.1215,0],[.68,.006,.68],q,HL,seam*(.6+lens*.5)*s.flick)}
  for(let i=0;i<8;i++){const a=i/8*6.2832+.39,n=[Math.cos(a),0,Math.sin(a)];for(let j=0;j<3;j++)B(V(V(mul(n,.455),[-n[2],0,n[0]],(j-1)*.05),UP,.03),[.012,.03,.035],qa(UP,-a),'#0c0d10',PNT(.2))}}
  // the seed: a white crystal that rises into the crown and turns, lit from inside
  const Cs=V(C0,AX,.02+.3*seed),cq=qm(qa(AX,t*(s.charging?2+s.c*7:.7)),qm(qa([1,0,0],.785),qa([0,0,1],.615)));
  if(GL)MAx('D_seed',Cs,...(()=>{const q2=qm(qa(AX,t*(s.charging?2+s.c*7:.7)),qa(UP,0));return[qr(q2,x1),qr(q2,AX),qr(q2,crs(x1,AX))]})(),(lens*.8+.12)*Math.max(seed,.1)*s.flick,HL);
  else{B(Cs,[.11,.11,.11],cq,'#e9edf3',MET);B(Cs,[.075,.075,.075],qm(cq,qa(UP,.785)),[.85,.95,1],(lens*1.5+.2)*seed);B(V(Cs,AX,.09),[.03,.05,.03],qa(UP,sp),'#e9edf3',MET);B(V(Cs,AX,-.09),[.03,.05,.03],qa(UP,sp),'#e9edf3',MET)}
  // the blades: tapered black chrome with a lit edge; lying in a star at rest, a floating crown when formed
  const tips=[],trem=(s.strain>.2?s.strain*.03:0)+(s.trip&&s.tripq<1.5?.05*Math.exp(-s.tripq*2):0),fly=s.trip?.35*(1-Math.exp(-s.tripq*3)):s.snap>=0?.05*Math.exp(-s.snap*5):0,sag=s.nopow?1-oc:0;
  for(let i=0;i<6;i++){const a=i/6*6.2832+(form>0?sp*form:0),ra=mul(V(mul(x1,Math.cos(a)),y1,Math.sin(a)),1),rr=[Math.cos(i/6*6.2832),0,Math.sin(i/6*6.2832)];
   const b0=V(mul(rr,.1),UP,.07),d0=rr,b1=V(V(C0,AX,.06),ra,.2+fly),d1=nor(V(mul(AX,1),ra,.42+fly*2)),b=V(mix(b0,b1,lift),UP,Math.sin(lift*3.1416)*.12-sag*.1),d=nor(mix(d0,d1,form)),jit=trem*Math.sin(t*41+i*2);
   const tg0=nor(crs(form>.5?AX:UP,d)),dd=nor(V(d,tg0,jit)),tg=nor(crs(form>.5?AX:UP,dd)),yb=crs(dd,tg),q=qm(m2q(tg,yb,dd),qa([0,0,1],(1-form)*lift*3.1416));
   if(GL){const X=qr(q,[1,0,0]);MAx('D_blade_'+i,b,X,dd,crs(X,dd),(.2+lens*.8)*seam*s.flick,HL)}else{
   const seg=(o2,len2,w)=>B(V(b,dd,o2),[w,.032,len2],q,'#16181d',MET);seg(.07,.15,.09);seg(.2,.13,.068);seg(.32,.12,.046);
   B(V(V(b,dd,.2),qr(q,[1,0,0]),.037),[.008,.012,.36],q,HL,(.25+lens*.9)*seam*s.flick);B(V(b,dd,.395),[.022,.022,.03],q,HL,(.3+lens*1.6)*s.flick*seam);B(V(b,dd,.0),[.05,.045,.03],q,'#7c838d',SAT)}
   tips.push(mul(V(b,dd,.395),k))}
  // hard light between the blade tips, and the lattice across the crown
  if(form>.6&&!s.nopow)for(let i=0;i<6;i++){const a=tips[i],c=tips[(i+1)%6];sc.sprites.push({k:'streak',a,p:c,w:.012*k,c:[...HL,(form-.6)*2.2*(.4+lens*.5)*s.flick]})}
  const Cn=V(V(C0,AX,.06),AX,.38);if(lat>0&&!s.trip){const qn=s.charging?.04+.3*(((t-t0r)*(1+s.c*3))%1):.06+.03*Math.sin(t*1.3);(sc.nets=sc.nets||[]).push({at:mul(Cn,k),f:[x1,y1,AX],sc:.36*k*lat,q:qn,md:1,push:s.strain*.25,ga:lat*(.35+lens*.45)*s.flick,ca:HL,cb:[1,.9,.75]})}
  AG.ep=Cn;AG.ax=AX;AG.cs=Cs;AG.tips=tips;AG.vents=[0,2,4,6].map(i=>{const a=i/8*6.2832+.39,n=[Math.cos(a),0,Math.sin(a)];return[V(mul(n,.46),UP,.04),nor(V(n,UP,.6))]});
  sc.lamps.push({p:mul(Cs,k),r:2.4*k,c:HL,i:lens*1.2*k*Math.max(seed,.2)});if(hot>0)sc.lamps.push({p:mul(C0,k),r:2*k,c:[1,.4,.12],i:hot*2});
  if(s.heat>=800&&!calm)for(let i=0;i<5;i++){const sd=Math.floor(t*14)+i*31;if(hs(sd)>.4)continue;const p=tips[i%6]||mul(Cs,k),n=nor([hs(sd)-.5,.6,hs(sd*3)-.5]);sc.sprites.push({k:'streak',a:p,p:V(p,n,.3*k),w:.02*k,c:[1,.7,.3,2.5]})}}
function chargeD(sc,t,s){if(!s.charging||!AG.cs)return;const k=S,p=s.c,c=p*p,Cs=mul(AG.cs,k),ax=AG.ax,[x1,y1]=fr3(ax);
  // motes spiralling up the crown into the seed
  for(let i=0;i<24+Math.floor(36*p);i++){const life=1.1-p*.5,u=((t-t0r)/life+hs(i*7.1))%1,a=hs(i*3.3)*6.2832+u*5*(i%2?1:-1),R=(.5*(1-u))*k,P=V(V(V(Cs,x1,Math.cos(a)*R),y1,Math.sin(a)*R),ax,-.25*k*(1-u));sc.sprites.push({k:'glow',p:P,s:(.02+.02*u)*k,c:[.7,.9,1,(.5+u*1.4)*ez(0,.08,p)]})}
  // arcs from the blade tips into the seed
  for(let i=0;i<6;i++){const sd=Math.floor(t*(10+18*p))+i*7;if(hs(sd)>.25+.6*p||!AG.tips[i])continue;let P=AG.tips[i];for(let j=1;j<=5;j++){const Q=j<5?V(mix(P,Cs,1/(6-j)),[(hs(sd+j*3)-.5)*.06*k,(hs(sd+j*5)-.5)*.06*k,(hs(sd+j*7)-.5)*.06*k]):Cs;sc.sprites.push({k:'streak',a:P,p:Q,w:.009*k,c:[.75,.92,1,2]});P=Q}}
  sc.sprites.push({k:'glow',p:Cs,s:(.15+c*.6)*k,c:[.6,.85,1,(.4+c*2)*.3]},{k:'flare',p:Cs,s:(.06+c*.25)*k,ar:12,c:[.6,.85,1,(.3+c*1.8)*.4]});
  sc.lamps.push({p:Cs,r:(1.2+c)*k,c:[.5,.8,1],i:(.5+c*2.2)})}

// ===== E: GRAVITON. A containment field like the Warp bubble. Four heavy clamp arms lie folded over a black mass at rest. On boot
// they unlock and swing up round it, the field flickers on and swells into a bubble, an accretion ring spins up round the mass and
// lightning crawls from the clamp tips onto the field. Strain warps the bubble amber; a trip pops it; losing power collapses it. =====
const GV={};
function emitterE(s,t,sc){const k=S,B=(p,z,q,c,e=0)=>CC([p[0]*k,p[1]*k,p[2]*k],[z[0]*k,z[1]*k,z[2]*k],q,c,e);
  const lens=lensOf(s,t),hot=cl((s.heat-500)/400),tc=s.trip?1:0,o=s.open,oc=Math.min(o,1),busy=s.charging||s.beam;
  const DUR=s.quick?.9:1.8,dep=s.engq>=0&&s.engq<DUR&&o>0?cl(s.engq/DUR):oc,unl=ez(0,.25,dep),arm=ez(.15,.55,dep),bub=ez(.4,.8,dep)*(s.nopow?oc:1),disk=ez(.55,.9,dep),core=ez(.6,1,dep);
  const FC=s.trip?RED:mix([.42,.72,1],[1,.55,.2],cl(s.strain*.9+hot*.5)),Cg=[0,.34+.1*core,0];
  // the foundation: a heavy plate, four corner pedestals with warning chevrons, and a cradle ring under the mass
  const GL=HAS('E_body');if(GL)MQ('E_body',[0,0,0],Q0,(.25+.6*unl)*s.flick,FC);else{B([0,-.5,0],[1,1,1],Q0,'#20262e',PNT(.4));B([0,.035,0],[.96,.07,.96],Q0,'#2b3440',PNT(.5));B([0,.075,0],[.62,.012,.62],qa(UP,.785),'#3a4450',PNT(.6))}
  if(!GL)for(let i=0;i<12;i++){const a=i/12*6.2832;B([Math.cos(a)*.16,.09,Math.sin(a)*.16],[.05,.04,.08],qa(UP,-a),'#8d949d',SAT);B([Math.cos(a)*.16,.112,Math.sin(a)*.16],[.03,.005,.05],qa(UP,-a),FC,(.2+lens*.6)*s.flick)}
  const tips=[];
  for(const[x,z]of[[1,1],[1,-1],[-1,1],[-1,-1]]){const P0=[x*.39,0,z*.39];if(!GL){B(V(P0,UP,.12),[.17,.16,.17],Q0,'#2b3440',PNT(.5));B(V(P0,UP,.205),[.13,.012,.13],Q0,'#6d757f',SAT)}
   if(!GL)for(const j of[-1,1])B(V(V(P0,UP,.12),[x*.086,0,0],1),[.004,.12,.025],qa([0,1,0],0),[1,.6,.15],(.25+.6*unl)*s.flick*(j>0?1:.6));
   // the clamp arm: hinge, upper arm, elbow with a coil band, forearm, and a field projector at the tip aimed at the mass
   const H=V(P0,UP,.22),out=nor([x,0,z]),T0=[x*.07,.34,z*.07],T1=V(Cg,nor([x,.45,z]),.4+(s.trip?.1*Math.exp(-s.tripq*2):0)),sag=s.nopow?.12*(1-oc):0,T=V(mix(T0,T1,arm),UP,-sag),E=V(V(mix(H,T,.5),UP,.1+.06*arm),out,.04);
   const seg=(A,Bp,w,col,m)=>{const v=sub(Bp,A),q=dq(nor(v));B(mix(A,Bp,.5),[w,w,len(v)],q,col,m);return q};
   const dT=nor(sub(Cg,T));if(GL){MLen('E_upper',H,E,.21,.5,FC);MLen('E_fore',E,T,.2,(.3+lens*.7)*s.flick*unl,FC);MLen('E_tip',T,V(T,dT,.07),.07,(.4+lens*1.4)*s.flick*arm,FC)}else{
   B(H,[.08,.08,.08],qa(UP,.785),'#9aa2ac',MET);const q1=seg(H,E,.07,'#2f3945',PNT(.6));seg(V(H,UP,.04),V(E,UP,.03),.025,'#c9ced4',MET);B(E,[.085,.085,.085],q1,'#151a20',PNT(.8));B(E,[.095,.03,.095],q1,FC,(.3+lens*.7)*s.flick*unl);
   const q2=seg(E,T,.058,'#2f3945',PNT(.6));const qT=dq(dT);B(T,[.075,.075,.06],qT,'#151a20',PNT(.9));B(V(T,dT,.035),[.045,.045,.012],qT,FC,(.4+lens*1.4)*s.flick*arm)}
   tips.push(mul(V(T,dT,.04),k))}
  // the mass: a black, mirror-polished core, and an accretion ring round it that spins up with the field
  const cq=qm(qa(UP,t*.6),qa([1,0,1],.955));if(GL)MQ('E_core',Cg,cq,0);else{B(Cg,[.12,.12,.12],cq,'#07080a',MET);B(Cg,[.1,.1,.1],qm(cq,qa(UP,.785)),'#07080a',MET)}
  if(disk>0){const tl=qa([1,0,.3],.35+(s.strain*.3*Math.sin(t*9))),R=.17+.03*bub,spd=(s.charging?3+s.c*14:busy?5:1.2)*(calm?0:1);if(GL){const sR=R/.17;MQ('E_disk',Cg,qm(tl,qa(UP,-t*spd)),(.5+lens*1.4)*disk*s.flick*.6,null,[sR,disk,sR])}else for(let i=0;i<22;i++){const a=t*spd+i/22*6.2832;if(i%3===2)continue;B(V(Cg,qr(tl,[Math.cos(a)*R,0,Math.sin(a)*R])),[.012,.008,.045*disk],qm(tl,qa(UP,-a)),mix(FC,[1,.85,.6],.3),(.5+lens*1.4)*disk*s.flick)}
   for(let i=0;i<14;i++){const a=-t*spd*1.3+i/14*6.2832;B(V(Cg,qr(tl,[Math.cos(a)*R*.72,0,Math.sin(a)*R*.72])),[.008,.006,.03*disk],qm(tl,qa(UP,-a)),[1,.62,.3],(.3+lens)*disk*s.flick)}}
  // the field: the Warp bubble's shader, flickering on, swelling, warping under strain, popping on a trip
  const pop=s.trip?Math.exp(-s.tripq*9):0,wob=s.strain*.18,Rb=(.1+.2*bub)*(1+(s.charging?.04*Math.sin(t*(8+s.c*20))*s.c:0));
  const fl=dep<.82&&dep>.38&&s.engq>=0?(.4+.6*(hs(Math.floor(t*30))>.35?1:0)):1,al=s.trip?pop*2.5:bub*fl*(.55+.45*lens)*s.flick;
  if(al>.01)(sc.walls=sc.walls||[]).push({at:mul(Cg,k),rad:mul([Rb*(1+wob*Math.sin(t*17)),Rb*(1-wob*.6*Math.sin(t*17+1)),Rb*(1+wob*Math.cos(t*13))],k*(1+pop*.6)),col:FC,al});
  GV.ep=V(Cg,TD,Rb+.02);GV.cg=Cg;GV.rb=Rb;GV.tips=tips;GV.vents=[[1,1],[1,-1],[-1,1],[-1,-1]].map(([x,z])=>[[x*.39,.22,z*.39],nor([x,1,z])]);
  sc.lamps.push({p:mul(Cg,k),r:2.4*k,c:FC,i:(lens*1.1+.2)*k*bub});if(hot>0)sc.lamps.push({p:mul(Cg,k),r:2*k,c:[1,.4,.12],i:hot*2});
  if(!calm&&busy&&bub>.5)for(let i=0;i<tips.length;i++){const sd=Math.floor(t*(8+(s.charging?s.c*20:4)))+i*13;if(hs(sd)>(s.charging?.25+.6*s.c:.18))continue;const C=mul(Cg,k),A0=tips[i],end=V(C,nor(sub(A0,C)),Rb*k);let P=A0;for(let j=1;j<=4;j++){const Q=j<4?V(mix(P,end,1/(5-j)),[(hs(sd+j*3)-.5)*.05*k,(hs(sd+j*5)-.5)*.05*k,(hs(sd+j*7)-.5)*.05*k]):end;sc.sprites.push({k:'streak',a:P,p:Q,w:.008*k,c:[...mix(FC,[1,1,1],.4),2]});P=Q}}
  if(s.trip&&s.tripq<.6)sc.sprites.push({k:'wave',p:mul(Cg,k),s:(Rb+s.tripq*2.5)*k,n:nor(sub(eyeOf(),mul(Cg,k))),c:[1,.7,.4,1.5*Math.exp(-s.tripq*5)]});
  if(s.heat>=800&&!calm)for(let i=0;i<4;i++){const sd=Math.floor(t*12)+i*31;if(hs(sd)>.4||!tips[i])continue;const p=tips[i],n=nor([hs(sd)-.5,.8,hs(sd*3)-.5]);sc.sprites.push({k:'streak',a:p,p:V(p,n,.25*k),w:.02*k,c:[1,.7,.3,2.5]})}}
function chargeE(sc,t,s){if(!s.charging||!GV.cg)return;const k=S,p=s.c,c=p*p,C=mul(GV.cg,k);
  // gravitons falling in on spiral paths
  for(let i=0;i<20+Math.floor(36*p);i++){const life=1-p*.45,u=((t-t0r)/life+hs(i*7.1))%1,id=Math.floor((t-t0r)/life+hs(i*7.1)),d=nor([hs(id*3.3+i)-.5,hs(id*5.7+i)-.3,hs(id*9.1+i)-.5]),side=nor(crs(d,UP)),r=(.7*(1-u)*(1-u)+GV.rb)*k,P=V(V(C,d,r),side,Math.sin(u*9)*.06*k*(1-u));sc.sprites.push({k:'glow',p:P,s:(.018+.02*u)*k,c:[.6,.82,1,(.4+u*1.3)*ez(0,.08,p)]})}
  sc.sprites.push({k:'glow',p:C,s:(GV.rb*1.4+c*.3)*k,c:[.45,.7,1,(.3+c*1.6)*.25]});
  // each beat sends a ripple across the field
  const ph=((t-t0r)*(1.5+4*p))%1;sc.sprites.push({k:'ring',p:C,s:(GV.rb*(1+ph*.6))*k,n:nor(sub(eyeOf(),C)),c:[.6,.85,1,(1-ph)*(.4+c)]});
  sc.lamps.push({p:C,r:(1.4+c)*k,c:[.45,.7,1],i:(.6+c*2.4)})}

// ===== F: ARRAY. A phased-array emitter: a honeycomb dish of hex cells on a turret. At rest the dish lies face down on its mount.
// On boot the locks release, the turret rises, the dish flips face up, its wings unfold out from behind it, the cells test-light ring
// by ring, and it aims at the target. Waves sweep across the cells as it charges and every cell throws a thin ray to one focal point,
// where the beam forms. =====
// the Blender models: once the GLB files have loaded, the new three draw their real 3D parts instead of blocks.
// Each part is placed by the same motion the block version used: its own position and axes, in emitter units.
let MS=[];const HAS=id=>TBG.meshes&&TBG.meshes.includes(id);
const MAx=(id,p,X,Y,Z,g=1,tc=null,sc3=[1,1,1])=>{const k=S;MS.push({id,g,tc,m:new Float32Array([X[0]*sc3[0]*k,X[1]*sc3[0]*k,X[2]*sc3[0]*k,0,Y[0]*sc3[1]*k,Y[1]*sc3[1]*k,Y[2]*sc3[1]*k,0,Z[0]*sc3[2]*k,Z[1]*sc3[2]*k,Z[2]*sc3[2]*k,0,p[0]*k,p[1]*k,p[2]*k,1])})};
const MQ=(id,p,q,g=1,tc=null,sc3)=>MAx(id,p,qr(q,[1,0,0]),qr(q,[0,1,0]),qr(q,[0,0,1]),g,tc,sc3);
// a part built along its length (Blender's up): from A towards B, side axis kept level
const MLen=(id,A,Bp,L0,g=1,tc=null)=>{const v=sub(Bp,A),l=len(v),d=mul(v,1/(l||1));let X=crs(UP,d);X=len(X)<1e-4?[1,0,0]:nor(X);MAx(id,A,X,d,crs(X,d),g,tc,[1,l/L0,1])};
const AR={};const HEX=(()=>{const c=[];for(let q=-3;q<=3;q++)for(let r=-3;r<=3;r++){const s2=-q-r,ring=Math.max(Math.abs(q),Math.abs(r),Math.abs(s2));const u=.088*(q+r*.5),v=.088*r*.866;const wing=Math.abs(u)>.21&&ring<=3&&Math.abs(v)<.2;if(ring<=2||wing)c.push({u,v,ring:Math.round(Math.hypot(u,v)/.088),wing:ring>2?Math.sign(u):0})}return c})();
function emitterF(s,t,sc){const k=S,B=(p,z,q,c,e=0)=>CC([p[0]*k,p[1]*k,p[2]*k],[z[0]*k,z[1]*k,z[2]*k],q,c,e);
  const lens=lensOf(s,t),hot=cl((s.heat-500)/400),tc=s.trip?1:0,o=s.open,oc=Math.min(o,1),busy=s.charging||s.beam;
  const DUR=s.quick?.9:1.8,dep=s.engq>=0&&s.engq<DUR&&o>0?cl(s.engq/DUR):oc,rel=ez(0,.15,dep),rise=ez(.1,.35,dep),flip=ez(.3,.7,dep),wing=ez(.55,.8,dep),test=ez(.7,1,dep),aim=ez(.75,1,dep);
  const sag=s.nopow?.6*(1-oc):0,rc=s.beam&&s.age>=0&&s.age<.6&&!s.auto?.025*Math.exp(-s.age*8):0,shake=(s.strain>.2?s.strain*.03*Math.sin(t*39):0)+(s.trip&&s.tripq<1.2?.06*Math.sin(t*47)*Math.exp(-s.tripq*2.5):0);
  const yaw=Math.atan2(TD[0],TD[2])*aim,fwd=[Math.sin(yaw),0,Math.cos(yaw)],sd=[fwd[2],0,-fwd[0]],qY=qa(UP,yaw);
  const tilt=Math.acos(cl(TD[1],-1,1))*aim,ph=Math.PI*(1-flip)+tilt+sag+shake,nd=V(mul(UP,Math.cos(ph)),fwd,Math.sin(ph)),du=sd,dv=nor(crs(du,nd));
  const P=[0,.17+.13*rise,0],Dc=V(P,nd,.05-rc);
  // the mount: a white turret on a dark ring, two yoke arms and the trunnion
  const GL=HAS('F_body');if(GL){MQ('F_body',[0,0,0],Q0,(.2+test*.8)*s.flick,[.5,.82,1]);MQ('F_turret',[0,P[1]-.28,0],qY,(.3+rel*.5)*s.flick);for(const g of[-1,1])MQ('F_lock',[g*.4,.05-rel*.045,0],Q0,0)}else{B([0,-.5,0],[1,1,1],Q0,'#22262c',PNT(.4));B([0,.025,0],[.9,.05,.9],Q0,'#2c3138',PNT(.5));
  for(let i=0;i<16;i++){const a=i/16*6.2832+yaw;B([Math.cos(a)*.3,.06,Math.sin(a)*.3],[.06,.03,.11],qa(UP,-a),'#8b929b',SAT)}
  B([0,.06+.06*rise,0],[.34,.1+.12*rise,.26],qY,'#cfd4db',PNT(.75));B([0,.1+.12*rise,0],[.26,.012,.18],qY,'#30353c',PNT(.5));
  for(const g of[-1,1]){const Y=V(P,sd,g*.2);B(V(Y,UP,-.06),[.04,.16,.1],qY,'#cfd4db',PNT(.75));B(Y,[.06,.06,.06],qm(qY,qa([0,0,1],1.5708)),'#9aa2ac',MET);B(V(Y,sd,g*.022),[.012,.035,.035],qY,[1,.6,.2],(.3+rel*.5)*s.flick)}
  for(const g of[-1,1])B([g*.4,.07,0],[.06,.04,.1],Q0,rel>.5?'#3a4048':'#e0a400',rel>.5?PNT(.4):PNT(.6))}
  // the dish: a back frame and hex cells, the wings folding out from behind; each cell lit by the sweep
  const qD=m2q(du,nd,mul(dv,1)),hexQ=a=>qm(qD,qa([0,1,0],a));
  if(GL)MQ('F_dish',V(P,nd,.02-rc),qD,(.2+test*.8)*s.flick,s.trip?[1,.3,.15]:null);else{B(V(Dc,nd,-.03),[.46,.02,.36],qD,'#262b32',PNT(.6));B(V(Dc,nd,-.05),[.06,.04,.3],qD,'#8b929b',SAT);B(V(Dc,nd,-.05),[.3,.04,.06],qD,'#8b929b',SAT)}
  const ringT=test*4,wave=s.charging?(t-t0r)*(4+s.c*10):t*3,dirW=s.dir>1.5?-1:1,cells=[];
  for(const c of HEX){let u=c.u,w=0,qa2=0;if(c.wing){const uh=c.wing*.21,th=(1-wing)*2.95;u=uh+(c.u-uh)*Math.cos(th);w=-Math.abs(c.u-uh)*Math.sin(th);qa2=c.wing*th}
   const pos=V(V(V(Dc,du,u),dv,c.v),nd,w-(u*u+c.v*c.v)*.35),qq=qm(qa(dv,-qa2),qD);
   const lit=c.ring<=ringT?1:0,pw=s.nopow?(c.ring<=3*oc?1:0):1,bri=lit*pw*(busy?.35+.65*Math.pow(.5+.5*Math.cos(c.ring*1.7*dirW-wave),4):.18)*(s.trip?(hs(c.u*99+Math.floor(t*20))>.5?1:.1):1);
   const col=s.strain>.4&&hs(c.v*77+Math.floor(t*12))>1.15-s.strain?[1,.55,.2]:s.trip?[1,.3,.15]:[.5,.82,1];
   if(GL)MQ('F_cell',pos,qq,(.12+bri*(1.2+lens*.7))*s.flick*.7,col);else for(const a of[0,1.047,2.094])B(pos,[.088,.03,.051],qm(qq,qa([0,1,0],a)),'#2a2f36',SAT);if(!GL)for(const a of[0,1.047])B(V(pos,qr(qq,[0,1,0]),.016),[.07,.004,.04],qm(qq,qa([0,1,0],a)),col,(.15+bri*(1.4+lens*.8))*s.flick);
   cells.push(pos)}
  // the rim of the dish
  if(!GL)for(let i=0;i<6;i++){const a=i/6*6.2832+.5236,p=V(V(Dc,du,Math.cos(a)*.215),dv,Math.sin(a)*.215);B(V(p,nd,-.075),[.03,.05,.13],qm(qD,qa([0,1,0],-a-1.5708)),'#cfd4db',PNT(.75))}
  const F=V(Dc,nd,.36);AR.ep=F;AR.ax=nd;AR.cells=cells;AR.vents=[[V(P,sd,.22),nor(V(sd,UP,.6))],[V(P,sd,-.22),nor(V(mul(sd,-1),UP,.6))]];
  // when it holds, each cell keeps a faint ray to the focal point
  if(s.beam&&!calm)for(let i=0;i<cells.length;i+=2)sc.sprites.push({k:'streak',a:mul(cells[i],k),p:mul(F,k),w:.004*k,c:[.5,.82,1,.25*s.flick]});
  sc.lamps.push({p:mul(V(Dc,nd,.1),k),r:2.4*k,c:[.45,.75,1],i:lens*1.2*k*Math.max(test,.2)});if(hot>0)sc.lamps.push({p:mul(Dc,k),r:2*k,c:[1,.4,.12],i:hot*2});
  if(s.heat>=800&&!calm)for(let i=0;i<5;i++){const sd2=Math.floor(t*14)+i*31;if(hs(sd2)>.4)continue;const p=mul(cells[Math.floor(hs(sd2*3)*cells.length)]||Dc,k),n=nor(V(nd,[hs(sd2)-.5,hs(sd2*5)-.5,hs(sd2*7)-.5],.8));sc.sprites.push({k:'streak',a:p,p:V(p,n,.25*k),w:.018*k,c:[1,.7,.3,2.5]})}}
function chargeF(sc,t,s){if(!s.charging||!AR.cells)return;const k=S,p=s.c,c=p*p,F=mul(AR.ep,k);
  // every cell throws a thin ray to the focal point, brighter as the charge builds
  for(let i=0;i<AR.cells.length;i++){const a=mul(AR.cells[i],k),f=.3+.7*Math.pow(.5+.5*Math.cos(i*.7-(t-t0r)*(4+p*10)),3);sc.sprites.push({k:'streak',a,p:F,w:.005*k,c:[.5,.82,1,(.15+c*.9)*f]})}
  sc.sprites.push({k:'glow',p:F,s:(.06+c*.4)*k,c:[.5,.82,1,(.4+c*2.2)*.4]},{k:'flare',p:F,s:(.04+c*.22)*k,ar:16,c:[.5,.82,1,(.3+c*2)*.45]});
  sc.lamps.push({p:F,r:(1.2+c)*k,c:[.45,.75,1],i:(.5+c*2.2)})}
// the new three's own sounds, each on its own boot timeline (1.8 s, 0.9 s on a quick charge)
function cuesNew(d,cues){const out=[];const ch=cues.find(x=>x[1]==='charge'),DUR=ch&&ch[2].fast?.9:1.8;for(const c of cues){const[t,k,o]=c;
  if(k==='plates'&&!o.close){if(d==='D')out.push([t,'cap',{n:0}],[t+DUR*.12,'servo',{low:1}],[t+DUR*.4,'servo',{}],[t+DUR*.6,'cap',{n:2}],[t+DUR*.84,'lock',{}],[t+DUR*.92,'field',{soft:1}]);
   else if(d==='E')out.push([t,'clunk',{n:2}],[t+DUR*.15,'servo',{low:1}],[t+DUR*.38,'clunk',{}],[t+DUR*.4,'field',{}],[t+DUR*.6,'cap',{n:1}]);
   else out.push([t,'clunk',{n:1}],[t+DUR*.1,'servo',{low:1}],[t+DUR*.3,'servo',{}],[t+DUR*.55,'servo',{low:1}],[t+DUR*.7,'clunk',{}],[t+DUR*.72,'cap',{n:0}],[t+DUR*.8,'cap',{n:1}],[t+DUR*.88,'cap',{n:2}],[t+DUR*.96,'cap',{n:3}]);continue}
  if(k==='plates'&&o.close){if(d==='D')out.push([t,'servo',{}],[t+.7,'cap',{n:0}]);else if(d==='E')out.push([t,'field',{down:1}],[t+.4,'servo',{low:1}],[t+1,'clunk',{n:2}]);else out.push([t,'servo',{}],[t+.45,'servo',{low:1}],[t+.95,'clunk',{n:1}]);continue}
  out.push(c);if(k==='fire'&&d==='F')out.push([t,'recoil',{}])}return out.sort((a,b)=>a[0]-b[0])}
// each design: how it draws, its boot-up, where its beam starts, which way it points, and where it vents when it trips
const DESIGNS={A:{n:'Iris',draw:(s,t,sc)=>emitter(s,t,sc),charge:(sc,t,s)=>charge(sc,t,s),ep:()=>[0,.3*S,0],ax:()=>UP,vents:()=>null},
  B:{n:'Orb',draw:emitterB,charge:chargeB,ep:()=>mul(OB.ep||[0,.5,0],S),ax:()=>TD,vents:()=>OB.vents||null},
  C:{n:'Reach',draw:emitterC,charge:chargeC,ep:()=>mul(RC.ep||[0,.8,0],S),ax:()=>RC.ax||TD,vents:()=>RC.vents||null},
  D:{n:'Aegis',draw:emitterD,charge:chargeD,ep:()=>mul(AG.ep||[0,.6,0],S),ax:()=>AG.ax||TD,vents:()=>AG.vents||null},
  E:{n:'Graviton',draw:emitterE,charge:chargeE,ep:()=>mul(GV.ep||[0,.6,0],S),ax:()=>TD,vents:()=>GV.vents||null},
  F:{n:'Array',draw:emitterF,charge:chargeF,ep:()=>mul(AR.ep||[0,.6,0],S),ax:()=>AR.ax||TD,vents:()=>AR.vents||null}};
// each design's own sounds: the Orb's light-trace ticks, lift and chime; the Reach's hatch bolts, joint servos, hydraulics and recoil
function cuesFor(d,cues){if(d==='A')return cues;if('DEF'.includes(d))return cuesNew(d,cues);const out=[];const ch=cues.find(x=>x[1]==='charge'),DUR=ch&&ch[2].fast?.8:1.6;for(const c of cues){const[t,k,o]=c;
  if(k==='plates'&&!o.close){if(d==='B'){for(let i=0;i<4;i++)out.push([t+i*DUR*.09,'cap',{n:i}]);out.push([t+DUR*.3,'servo',{low:1}],[t+DUR*.6,'lock',{}])}
   else out.push([t,'clunk',{n:2}],[t+.05,'servo',{}],[t+DUR*.18,'servo',{low:1}],[t+DUR*.38,'vent',{len:.5}],[t+DUR*.4,'servo',{}],[t+DUR*.6,'servo',{low:1}],[t+DUR*.86,'clunk',{n:1}]);continue}
  if(k==='plates'&&o.close){if(d==='B')out.push([t,'servo',{low:1}],[t+.8,'clunk',{}]);else out.push([t,'servo',{}],[t+.3,'vent',{len:.4}],[t+.4,'servo',{low:1}],[t+.85,'clunk',{n:1}]);continue}
  out.push(c);if(k==='fire'&&d==='C')out.push([t,'recoil',{}])}return out.sort((a,b)=>a[0]-b[0])}
function charge(sc,t,s){if(!s.charging)return;const k=S,p=s.c,c=p*p,ph=(t-t0r)*(2+7*p*.5)*(1+p),beat=Math.pow(.5+.5*Math.cos(ph*6.2832),6),pull=ez(.9,1,p);const E=[0,.3*k,0];
  sc.sprites.push({k:'glow',p:E,s:(.25+c*.8+beat*.2)*k,c:[.45,.7,1,(.5+c*2.4)*.6*(1+beat*.6)*(1-pull*.6)]},{k:'flare',p:E,s:(.1+c*.3)*k,ar:14,c:[.45,.7,1,(.5+c*2)*.5]});
  for(let r=0;r<3;r++){const on=ez(.12+r*.18,.22+r*.18,p);if(on<=0)continue;const y=(.5+r*.45)*(1-pull*.8)*k,R=(.85-r*.13)*(1-pull*.7)*k,sp=(t-t0r)*(1.5+r*.9+c*9)*(r%2?-1:1);
   sc.sprites.push({k:'ring',p:[0,y,0],s:R,n:UP,c:[.38,.65,1,on*(.9+c*1.4+beat*.6)]});for(let j=0;j<10;j++){const a=sp+j/10*6.2832;sc.sprites.push({k:'glow',p:[Math.cos(a)*R*.82,y,Math.sin(a)*R*.82],s:(.07+c*.06)*k,c:[.7,.88,1,on*(1.2+c)]})}}
  const nS=Math.floor(12+44*p);for(let i=0;i<nS;i++){const life=.9-p*.45,s0=hs(i*7.1),u=((t-t0r)/life+s0)%1,id=Math.floor((t-t0r)/life+s0),a0=hs(id*3.3+i)*6.2832,r0=(2.2+hs(id*5.7+i)*3.5)*k,at=w=>{const rr=r0*(1-w)*(1-w),a=a0+w*3.2*(i%2?1:-1);return[Math.cos(a)*rr,(-.4*(1-w)+.1)*k+.3*k,Math.sin(a)*rr]};sc.sprites.push({k:'streak',a:at(Math.max(0,u-.06)),p:at(u),w:(.015+u*.012)*k,c:[.55,.8,1,(.6+u*1.6)*ez(0,.1,p)]})}
  for(let i=0;i<4;i++){const sd=Math.floor(t*(10+18*p))+i*13;if(hs(sd)>.25+.6*p)continue;const a=hs(sd*1.7)*6.2832;let P=[Math.cos(a)*1.3*k,.35*k,Math.sin(a)*1.3*k];for(let j=0;j<6;j++){const Qp=V(mix(P,E,.3),[(hs(sd+j*3)-.5)*.25*k,hs(sd+j*7)*.1*k,(hs(sd+j*5)-.5)*.25*k]);sc.sprites.push({k:'streak',a:P,p:Qp,w:.018*k,c:[.7,.85,1,1.8]});P=Qp}}
  sc.sprites.push({k:'wave',p:[0,.1*k,0],s:(.5+(ph%1)*3.5)*k,n:UP,c:[.55,.8,1,(1-ph%1)*.6*c]},{k:'glow',p:E,s:(2+c*2)*k,c:[.18,.38,1,c*.08]});sc.lamps.push({p:[0,.7*k,0],r:(1.4+c)*k,c:[.35,.6,1],i:(.6+c*2.4)*(1+beat*.4)*(1-pull*.5)})}
// the release, the trip's vent burst and the push letting go: what the films show at the emitter and at her hull
function fx(sc,t,s){const k=S,E=EPV();
  if(s.relq>=0&&s.relq<1.4&&!s.trip){const q=s.relq;sc.sprites.push({k:'glow',p:E,s:(.6+q*2.2)*k,c:[.6,.8,1,1.6*Math.exp(-q*3)]},{k:'wave',p:V(E,UP,.05*k),s:(.4+q*7)*k,n:UP,c:[.6,.8,1,Math.exp(-q*2)]})}
  if(s.pushq>=0&&s.pushq<1.6){const q=s.pushq,G=gOf(s);sc.sprites.push({k:'wave',p:G,s:(1+q*10)*k,n:TD,c:[.6,.85,1,1.2*Math.exp(-q*2.5)]},{k:'glow',p:G,s:(.6+q*3)*k,c:[.6,.85,1,1.2*Math.exp(-q*4)]})}
  if(s.tripq>=0&&s.tripq<3){const q=s.tripq;
   if(q<1.2){sc.sprites.push({k:'glow',p:E,s:(.8+q*5)*k,c:[1,.7,.4,1.8*Math.exp(-q*6)]},{k:'flare',p:E,s:.7*Math.exp(-q*3)*k,ar:14,c:[1,.65,.35,2*Math.exp(-q*4)]},{k:'wave',p:[0,.08*k,0],s:(.5+q*9)*k,n:UP,c:[1,.75,.5,1.3*Math.exp(-q*3)]});sc.lamps.push({p:[0,.8*k,0],r:5*k,c:[1,.5,.2],i:6*Math.exp(-q*4)});
    for(let i=0;i<40;i++){const a=hs(i*3.1)*6.2832,d=nor([Math.cos(a),.4+hs(i*7.7)*1.4,Math.sin(a)]),r=q*(1.2+hs(i*9)*3.5)*k,p=V(V(E,d,r),UP,-q*q*1.5*k);sc.sprites.push({k:'streak',a:V(p,d,-.25*k-r*.12),p,w:.022*k,c:[1,.72,.35,2.6*Math.exp(-q*2.2)]})}}
   // steam jets out of the four corner vents by the fins
   if(q<2.4)for(const[o0,d]of(VENTS||[[1,1],[1,-1],[-1,1],[-1,-1]].map(([x,z])=>[[x*.44,.2,z*.44],nor([x,.55,z])]))){const o=mul(o0,k),f=Math.exp(-q*.9);
    if(q<.9)sc.sprites.push({k:'streak',a:o,p:V(o,d,(.5+q*1.4)*k),w:.07*k,c:[1,.9,.8,1.6*Math.exp(-q*3)]});
    for(let j=0;j<8;j++){const u=((q*2.2)+j/8)%1;sc.sprites.push({k:'smoke',p:V(V(o,d,u*1.8*k),UP,u*u*.6*k),s:(.12+u*.55)*k,c:[.75,.75,.78,(1-u)*.55*f]})}}}}
let t0r=0,GREL=null,EPV=()=>[0,.3*S,0],AXV=UP,VENTS=null;const gOf=s=>GREL||V([0,.15*S,0],TD,s.D);
function beam(sc,t,s){if(!s.beam&&s.snap<0)return null;if(s.snap>=.6)return null;const k=S,E=EPV(),G=gOf(s),col=mix(BLUE,AMBER,s.strain),age=s.age;
  if(s.snap>=0){const q=ez(0,.55,s.snap),L=len(sub(G,E)),bend=mul(nor(crs(TD,[1,0,0])),L*.12*(1-q)),base={A:E,B:G,r0:.35*k,r1:1.3*k,I:1.6*(1-q*.6),strain:1,dir:2,seed:0,cap:3,motes:.6*(1-q),nm:600,light:3*(1-q),lr:6*k,lc:AMBER,bend};
   sc.beams.push({on:1,...base,head:.5*(1-q),ret:0},{on:1,...base,head:1,ret:.5+.5*q,seed:1,light:0});const m=mix(E,G,.5),qq=s.snap;sc.lamps.push({p:m,r:10*k,c:[1,.6,.3],i:6*Math.exp(-qq*4)});sc.sprites.push({k:'wave',p:m,s:(.8+qq*18)*k,n:nor(sub(eyeOf(),m)),c:[1,.8,.6,1.3*Math.exp(-qq*3)]},{k:'glow',p:m,s:(2+qq*10)*k,c:[1,.75,.4,1.8*Math.exp(-qq*6)]},{k:'flare',p:m,s:1.2*Math.exp(-qq*3)*k,ar:14,c:[1,.7,.4,2*Math.exp(-qq*4)]});
   for(let i=0;i<40;i++){const d=nor([hs(i*3.1)-.5,hs(i*7.7)-.5,hs(i*1.3)-.5]),r=qq*(6+hs(i*9)*18)*k,p=V(m,d,r);sc.sprites.push({k:'streak',a:V(p,d,-.9*k-r*.12),p,w:.05*k,c:[1,.75,.4,2.6*Math.exp(-qq*2.2)]})}return G}
  if(age<0)return null;let head=Math.min(ez(0,.42,age)**1.3,s.head);const I=ez(0,.25,age)*(1+1.6*Math.exp(-Math.max(0,age-.42)*3.2))*s.flick;
  sc.beams.push({on:1,A:E,B:G,head,ret:s.ret,r0:.35*k,r1:1.3*k,I,strain:s.strain,dir:s.dir,seed:0,cap:age<.5?1:.04,bend:mul(nor(crs(TD,[1,0,0])),s.strain*s.strain*len(sub(G,E))*.04),motes:ez(.3,1.2,age)*(1-s.ret),nm:700,light:1.2*I,lr:5*k,lc:col});
  const la=age-.42,n=mul(TD,-1);if(la>0&&la<2.2){sc.sprites.push({k:'glow',p:V(G,n,.2*k),s:(.8+la*2.5)*k,c:[...mix(col,[1,1,1],.5),1.6*Math.exp(-la*3.5)]},{k:'wave',p:V(G,n,.12*k),s:(.4+la*9)*k,n,c:[.6,.8,1,Math.exp(-la*1.7)]},{k:'ring',p:V(G,n,.1*k),s:(.3+la*6)*k,n,c:[...col,1.4*Math.exp(-la*2.2)]});
   for(let i=0;i<18;i++){const d=nor(V(n,[hs(i*3)-.5,hs(i*7)-.5,hs(i*11)-.5],1.6)),q=la*(3+hs(i)*6)*k,p=V(G,d,q);sc.sprites.push({k:'streak',a:V(p,d,-.45*k-q*.15),p,w:.025*k,c:[1,.85,.6,2.2*Math.exp(-la*1.6)]})}}
  {const ip=1+1.5*Math.exp(-Math.max(0,age)*2.5),hd=head*s.flick;sc.sprites.push({k:'glow',p:V(E,TD,.08*k),s:.7*ip*hd*k,c:[...mix(col,[1,1,1],.35),.9*hd]},{k:'flare',p:V(E,TD,.08*k),s:.18*ip*hd*k,ar:10,c:[...col,.7*hd]});sc.lamps.push({p:V(E,TD,.5*k),r:2*k,c:col,i:2.5*hd})}
  if(age>.5&&s.ret<=0&&head>=1){sc.sprites.push({k:'glow',p:V(G,n,.25*k),s:.8*k,c:[...col,.16+.06*Math.sin(t*9)]});sc.lamps.push({p:V(G,n,.8*k),r:3*k,c:col,i:1.5})}
  if(age>=0&&age<1.2){const q=age;sc.sprites.push({k:'glow',p:E,s:(1+q*4)*k,c:[.6,.82,1,1.3*Math.exp(-q*7)]},{k:'ring',p:V(E,AXV,.1*k),s:(.5+q*9)*k,n:AXV,c:[.5,.75,1,1.6*Math.exp(-q*3)]},{k:'wave',p:V(E,AXV,.1*k),s:(.7+q*12)*k,n:AXV,c:[.6,.8,1,1.2*Math.exp(-q*2.5)]});if(!s.auto)sc.sprites.push({k:'flare',p:E,s:.5*Math.exp(-q*3)*k,ar:18,c:[.5,.75,1,1.4*Math.exp(-q*4)]});sc.lamps.push({p:V(E,UP,.7*k),r:4*k,c:[.45,.7,1],i:4*Math.exp(-q*6)})}
  if(s.pushq<0&&s.dir>1.5)for(let i=0;i<2;i++){const u=((t*.7)+i/2)%1,p=V(E,TD,len(sub(G,E))*u);sc.sprites.push({k:'ring',p,s:(.5+u*1.2)*k,n:TD,c:[.5,.78,1,.9*Math.sin(u*3.14)]})}
  if(s.pushq>=0){const q=s.pushq;sc.sprites.push({k:'wave',p:G,s:(1+q*10)*k,n:TD,c:[.6,.85,1,1.2*Math.exp(-q*2.5)]})}
  return G}
function warm(sc,t,s){if(!s.warm)return;const k=S,b=.5+.5*Math.sin(t*9),E=EPV(),c2=V(E,AXV,.2*k),r1=nor(crs(AXV,[0,0,1])),r2=crs(AXV,r1);sc.sprites.push({k:'glow',p:E,s:(.5+b*.12)*k,c:[.45,.7,1,.5+.2*b]},{k:'ring',p:c2,s:.75*k,n:AXV,c:[.38,.65,1,.45]});for(let j=0;j<6;j++){const a=t*1.4+j/6*6.2832;sc.sprites.push({k:'glow',p:V(V(c2,r1,Math.cos(a)*.62*k),r2,Math.sin(a)*.62*k),s:.07*k,c:[.7,.88,1,.9]})}}

// ---- the camera: drag to turn, pinch or wheel to zoom, two fingers or right drag to slide ----
const cam={yaw:.75,pitch:.42,dist:4.2,at:[0,.35,0],fov:42};const VIEW={close:{yaw:.75,pitch:.42,dist:3.4,at:[0,.3,0]},player:{yaw:.35,pitch:.32,dist:8,at:[1.2,.9,.6]},beam:{yaw:1.1,pitch:.18,dist:34,at:[2,10,4]}};
let want=null,autoCam=true;const setView=v=>{want={...VIEW[v]};const sc=v==='beam'?1:S;want.dist*=v==='close'?S:1;if(v==='close')want.at=[0,.3*S,0];if(v==='player'&&S>1){want.dist=22;want.at=[4,2,2]}if(v==='beam'){const G=V([0,0,0],TD,26);want.at=mix([0,0,0],G,.5);want.dist=46+10*(S-1);want.pitch=.12}};
{const cv=$('cv');let ps=new Map(),last=null,pinch=0;let down=null;cv.addEventListener('pointerdown',e=>{cv.setPointerCapture(e.pointerId);ps.set(e.pointerId,[e.clientX,e.clientY]);down=[e.clientX,e.clientY,ps.size]});
 cv.addEventListener('pointermove',e=>{if(!ps.has(e.pointerId))return;const p=ps.get(e.pointerId),dx=e.clientX-p[0],dy=e.clientY-p[1];if(down&&Math.hypot(e.clientX-down[0],e.clientY-down[1])<6&&ps.size===1)return;want=null;camOff();down=null;ps.set(e.pointerId,[e.clientX,e.clientY]);
  if(ps.size===1&&!(e.buttons&2)){cam.yaw-=dx*.008;cam.pitch=cl(cam.pitch+dy*.006,-.15,1.45)}else if(ps.size===1){pan(dx,dy)}else if(ps.size===2){const [a,b]=[...ps.values()],d=Math.hypot(a[0]-b[0],a[1]-b[1]);if(pinch)cam.dist=cl(cam.dist*pinch/d,.6,120);pinch=d;pan(dx/2,dy/2)}});
 const up=e=>{if(down&&down[2]===1&&e.type==='pointerup'){const r=cv.getBoundingClientRect();pick(e.clientX-r.left,e.clientY-r.top,r.width,r.height)}down=null;ps.delete(e.pointerId);if(ps.size<2)pinch=0};cv.addEventListener('pointerup',up);cv.addEventListener('pointercancel',up);cv.addEventListener('contextmenu',e=>e.preventDefault());
 cv.addEventListener('wheel',e=>{e.preventDefault();want=null;camOff();cam.dist=cl(cam.dist*Math.exp(e.deltaY*.0012),.6,120)},{passive:false})}
// where a point lands on the screen, for picking an emitter and placing its label
function proj(p,W,H){const e=eyeOf(),f=nor(sub(cam.at,e)),r=nor(crs(f,UP)),u=crs(r,f),d=sub(p,e),z=d[0]*f[0]+d[1]*f[1]+d[2]*f[2];if(z<.05)return null;const th=Math.tan(cam.fov*Math.PI/360);
  return[(1+(d[0]*r[0]+d[1]*r[1]+d[2]*r[2])/(z*th*W/H))*W/2,(1-(d[0]*u[0]+d[1]*u[1]+d[2]*u[2])/(z*th))*H/2]}
function pick(x,y,W,H){let best=-1,bd=48;EMS.forEach((e,i)=>{const s=proj(V(posOf(e),[0,.2*S,0]),W,H);if(!s)return;const d=Math.hypot(s[0]-x,s[1]-y);if(d<bd){bd=d;best=i}});if(best>=0)select(best,true)}
function camOff(){if(!autoCam)return;autoCam=false;const b=document.querySelector('#views button[data-v=auto]');if(b)b.setAttribute('aria-pressed','false')}
function pan(dx,dy){const f=nor(sub(cam.at,eyeOf())),r=nor(crs(f,UP)),u=crs(r,f),k=cam.dist*.0016;cam.at=V(V(cam.at,r,-dx*k),u,dy*k)}
const eyeOf=()=>V(cam.at,[Math.cos(cam.pitch)*Math.sin(cam.yaw),Math.sin(cam.pitch),Math.cos(cam.pitch)*Math.cos(cam.yaw)],cam.dist);

// ---- sound: each animation's sounds, made once, from the same recipes as the films ----
let AC=null,snd=true;const bufs={},pend={},voices=new Map();
function getBuf(id,d='A'){const key=d+':'+id;if(bufs[key])return Promise.resolve(bufs[key]);if(pend[key])return pend[key];const a=A[id];if(!a.cues.length)return Promise.resolve(null);
  pend[key]=TBS.render({END:a.dur+.8,cues:()=>cuesFor(d,a.cues),strainAt:u=>a.f(Math.min(u,a.dur)).strain||0,thrust:()=>0},phone?24000:44100).then(b=>{bufs[key]=b;return b}).catch(e=>{console.error(e);return null});return pend[id]}
function sound(){if(!snd||calm)return;try{if(!AC)AC=new (window.AudioContext||window.webkitAudioContext)();if(AC.state==='suspended')AC.resume()}catch(e){}}
function kill(e){const v=voices.get(e);if(v){try{v.src.stop()}catch(x){}voices.delete(e)}}
const stop=()=>{for(const e of[...voices.keys()])kill(e)};
// every frame (ahead by the speaker's own delay, so what you hear lands on what you see): each emitter that is playing has its own voice, started at its own place on the animation clock, panned to where it
// sits on screen, following slow motion, and restarted at the right place if it ever drifts more than a few frames
function syncSound(W,H){if(!snd||calm||!AC||AC.state!=='running'){if(voices.size)stop();return}
  const act=EMS.filter(e=>A[e.cur].cues.length&&simT-e.t0<A[e.cur].dur+.8),g=.75/Math.sqrt(Math.max(1,act.length));
  for(const e of[...voices.keys()]){const v=voices.get(e);if(!act.includes(e)||v.id!==e.cur||v.t0!==e.t0||v.d!==e.d)kill(e)}
  const lat=Math.min(.3,(AC.outputLatency||0)+(AC.baseLatency||0));
  for(const e of act){const b=bufs[(e.d||'A')+':'+e.cur];if(!b){getBuf(e.cur,e.d||'A');continue}const want=simT-e.t0+lat*speed;let v=voices.get(e);
   if(v){const now=AC.currentTime,pos=v.off+Math.max(0,now-v.ac)*v.rate;if(v.rate!==speed){v.off=pos;v.ac=Math.max(now,v.ac);v.rate=speed;v.src.playbackRate.setValueAtTime(speed,now)}
    if(want>0&&now>=v.ac&&Math.abs(pos-want)>.08){v.bad=(v.bad||0)+1;if(v.bad>2){kill(e);v=null}}else if(v)v.bad=0}
   if(!v){let off=want,when=AC.currentTime;if(off<0){when-=off/speed;off=0}if(off>=b.duration-.05)continue;const src=AC.createBufferSource();src.buffer=b;src.playbackRate.value=speed;
    const gn=AC.createGain(),pn=AC.createStereoPanner?AC.createStereoPanner():null;src.connect(gn);if(pn){gn.connect(pn);pn.connect(AC.destination)}else gn.connect(AC.destination);
    src.start(when,off);v={id:e.cur,d:e.d,t0:e.t0,src,gn,pn,off,ac:when,rate:speed};voices.set(e,v)}
   v.gn.gain.value=g;if(v.pn){const p=proj(V(posOf(e),[0,.3*S,0]),W,H);v.pn.pan.value=p?cl((p[0]/W-.5)*1.2,-.8,.8):0}}}
// make every animation's sound ahead of time, one after another, so a press plays at once
setTimeout(async()=>{for(const d of['A','B','C'])for(const id of['cold','fire','strain','snap','warm','quick','power','push','pull','close','hold'])await getBuf(id,d)},1500);

// ---- the page ----
const box=$('stage');let ok=false;try{ok=TBG.init($('cv'))}catch(e){$('load').textContent='The model could not start: '+String(e.message||e).slice(0,120)}
// the Blender models load in the background; until they arrive the new three show their block versions
if(ok)for(const f of['aegis','graviton','array'])fetch('models/'+f+'.glb').then(r=>{if(!r.ok)throw new Error(r.status);return r.arrayBuffer()}).then(b=>{TBG.glb(f,b)}).catch(e=>console.warn('model '+f+' did not load',e));
if(!ok){if(!$('load').textContent.startsWith('The model'))$('load').textContent='This needs WebGL 2, which this browser does not offer.';return}
let Q='high';function fit(){const r=$('cv').getBoundingClientRect(),dpr=Math.min(devicePixelRatio||1,4),ph=r.height*dpr,cap=Q==='high'?1440:900,k=Math.min(1,cap/ph);TBG.size(Math.max(320,Math.round(r.width*dpr*k)),Math.max(180,Math.round(ph*k)))}
addEventListener('resize',fit);if(screen.orientation)screen.orientation.addEventListener('change',()=>setTimeout(fit,120));fit();
// play an animation on the picked emitter, or on all of them (one after another when Ripple is on)
function play(id){const list=all?EMS:[EMS[sel]];list.forEach((e,i)=>{e.cur=id;e.t0=simT+(all&&ripple&&id!=='idle'?i*.35:0)});cur=id;t0=simT;t0r=t0;sound();syncButtons()}
function syncButtons(){const c=EMS[sel].cur;for(const b of document.querySelectorAll('#anims button'))b.setAttribute('aria-pressed',b.dataset.a===c)}
function select(i,fromTap){sel=i;if(fromTap&&all&&EMS.length>1){all=false;syncToggles()}cur=EMS[sel].cur;t0=EMS[sel].t0;syncButtons();info();syncDesign()}
function info(){const n=EMS.length;$('who').textContent=n<2?'One emitter':all?`All ${n} emitters together`:`Emitter ${sel+1} of ${n}`;$('ecount').textContent=`${n} of 8`;$('add').disabled=n>=8;$('rem').disabled=n<2}
function addEm(){if(EMS.length>=8)return;const used=new Set(EMS.map(e=>e.slot));let sl=0;while(used.has(sl))sl++;const src=EMS[sel];EMS.push({slot:sl,d:src.d,cur:all?src.cur:'idle',t0:all?src.t0+(ripple?EMS.length*.35:0):simT});sel=all?sel:EMS.length-1;info();syncLabels()}
function remEm(){if(EMS.length<2)return;const i=all?EMS.length-1:sel;if(i===0&&EMS.length>1){EMS.splice(1,1)}else EMS.splice(i,1);sel=Math.min(sel,EMS.length-1);info();syncLabels()}
const ab=$('anims');for(const[k,a]of Object.entries(A)){if(a.hidden)continue;const b=document.createElement('button');b.dataset.a=k;b.innerHTML=a.n+(a.planned?' <em>planned</em>':'');b.setAttribute('aria-pressed',k==='idle');b.onclick=()=>play(k);ab.appendChild(b)}
for(const b of document.querySelectorAll('#views button'))b.onclick=()=>{if(b.dataset.v==='auto'){autoCam=!autoCam;b.setAttribute('aria-pressed',autoCam)}else{camOff();setView(b.dataset.v)}};
for(const b of document.querySelectorAll('#scale button'))b.onclick=()=>{S=+b.dataset.s;for(const c of document.querySelectorAll('#scale button'))c.setAttribute('aria-pressed',c===b);if(!autoCam)setView('close')};
$('add').onclick=addEm;$('rem').onclick=remEm;
function setDesign(d){for(const e of(all?EMS:[EMS[sel]]))e.d=d;syncDesign();syncLabels()}
function syncDesign(){const d=EMS[sel].d;for(const b of document.querySelectorAll('#designs button[data-d]'))b.setAttribute('aria-pressed',all?EMS.every(e=>e.d===b.dataset.d):b.dataset.d===d);const n=DESIGNS[d].n;$('dname').textContent=all&&!EMS.every(e=>e.d===d)?'Mixed designs':'Design '+d+': '+n}
for(const b of document.querySelectorAll('#designs button[data-d]'))b.onclick=()=>setDesign(b.dataset.d);
// side by side: three emitters in a row, one of each design, played together
const trio=set=>{while(EMS.length>3)EMS.pop();while(EMS.length<3)addEm();EMS.forEach((e,i)=>{e.slot=[2,0,1][i];e.d=set[i]});all=true;sel=0;syncToggles();info();syncDesign();syncLabels();play('cold')};$('trio').onclick=()=>trio('DEF');$('trio0').onclick=()=>trio('ABC');
// the cinematic toggles
const TG={all:[()=>all,v=>{all=v;info();syncDesign()}],ripple:[()=>ripple,v=>ripple=v],shared:[()=>shared,v=>shared=v],slow:[()=>slow,v=>{slow=v;speed=v?.3:1}],orbit:[()=>orbit,v=>orbit=v],glow:[()=>glow,v=>glow=v],labels:[()=>labels,v=>{labels=v;syncLabels()}]};
function syncToggles(){for(const b of document.querySelectorAll('[data-t]'))b.setAttribute('aria-pressed',TG[b.dataset.t][0]())}
for(const b of document.querySelectorAll('[data-t]'))b.onclick=()=>{const t=TG[b.dataset.t];t[1](!t[0]());syncToggles()};
$('allon').onclick=()=>{const was=all;all=true;play(EMS.every(e=>e.cur==='hold')?'close':'hold');all=was;info()};
syncToggles();info();syncDesign();
$('snd').onclick=()=>{snd=!snd;$('snd').textContent=snd?'Sound on':'Sound off';$('snd').setAttribute('aria-pressed',snd);if(!snd)stop()};
$('fs').onclick=async()=>{try{if(document.fullscreenElement)await document.exitFullscreen();else{await box.requestFullscreen();try{await screen.orientation.lock('landscape')}catch(e){}}}catch(e){box.classList.toggle('pfs');document.body.classList.toggle('pfs-on')}setTimeout(fit,100)};
document.addEventListener('fullscreenchange',()=>setTimeout(fit,60));
$('q').onchange=e=>{Q=e.target.value;fit()};
// labels over each emitter: tap one to control just that emitter
const LB=$('labels');function syncLabels(){LB.innerHTML='';if(!labels||EMS.length<2)return;EMS.forEach((e,i)=>{const d=document.createElement('button');d.className='elab';d.textContent='E'+(i+1)+' \u00b7 '+DESIGNS[e.d||'A'].n;d.onclick=()=>select(i,true);LB.appendChild(d)})}
const bar=(id,v,c)=>{const e=$(id);e.style.width=(cl(v)*100).toFixed(1)+'%';e.style.background=c};
let fps=0,fn=0,ft=performance.now(),last=performance.now();
function loop(now){const dt=Math.min(.1,(now-last)/1000);last=now;simT+=dt*speed;const tt=simT;
  if(orbit&&!calm){cam.yaw+=dt*.14}
  // each emitter's state on its own clock; a finished one goes back to idle, one holding stays on
  for(const e of EMS){const a=A[e.cur];let u=Math.max(0,tt-e.t0);if(u>a.dur){if(a.loop){e.t0=tt;u=0}else if(e.cur!=='hold'&&u>a.dur+1.5){e.cur='idle';e.t0=tt;u=0;if(EMS[sel]===e)syncButtons()}}e.u=Math.min(u,A[e.cur].dur);e.s=A[e.cur].f(e.u)}
  const me=EMS[sel],s=me.s,a=A[me.cur],u=me.u,C0=centre(),sp=spread();
  if(autoCam){let v='close';for(const c of(a.cams||[[0,'close']]))if(u>=c[0])v=c[1];const oy=cam.yaw;setView(v);if(v==='beam'){const G=V(V(C0,[0,.15*S,0]),TD,s.D);want.at=mix(V(C0,[0,.3*S,0]),G,.5);want.dist=Math.max(46,s.D*1.9)+10*(S-1)+(all?sp*1.2:0)}else{want.at=V(want.at,C0);want.dist+=all&&EMS.length>1?sp*2.2:0}if(orbit)want.yaw=oy}
  if(want){for(const k of['yaw','pitch','dist'])cam[k]+=(want[k]-cam[k])*.08;cam.at=mix(cam.at,want.at,.08)}
  nC=0;MS=[];const sc={t:tt,sun:SUN,pd:PD,pu:UP,pr:.25,neb:1,sunI:1.6,ships:[],beams:[],sprites:[],lamps:[],post:{ex:1,th:1.6,fade:1,shim:1,grain:.015,flash:0,fcol:[.55,.75,1],bloom:glow?2.1:1}};
  hull();player();
  // the shared ship, placed by the picked emitter's distance, and each emitter's grip on her near face
  let SH=null;if(shared)SH=ship(s.D);
  let flash=0,fcol=null,shake=0;
  EMS.forEach((e,i)=>{const P=posOf(e),es=e.s,n0=nC,s0=sc.sprites.length,l0=sc.lamps.length,b0=sc.beams.length,w0=(sc.walls||[]).length,t0n=(sc.nets||[]).length,m0=MS.length;t0r=e.t0;
   GREL=SH?sub(V(SH.H,sub(P,SH.ce),.6),P):null;
   const D=DESIGNS[e.d||'A'];D.draw(es,tt,sc);EPV=D.ep;AXV=D.ax();VENTS=D.vents();D.charge(sc,tt,es);warm(sc,tt,es);beam(sc,tt,es);fx(sc,tt,es);EPV=()=>[0,.3*S,0];AXV=UP;VENTS=null;if(!SH&&(EMS.length<2||e.cur!=='idle'))target(es.D);
   // the selection ring on the deck round the emitter you control
   if(EMS.length>1&&(i===sel||all)){const pulse=.5+.5*Math.sin(tt*4);sc.sprites.push({k:'ring',p:[0,.03*S,0],s:(S===1?1.6:6.5)*(1+.03*pulse),n:UP,c:all?[.45,.7,1,.35]:[1,.72,.3,.6+.4*pulse]})}
   for(let j=n0;j<nC;j++){const o=j*14;CB[o]+=P[0];CB[o+2]+=P[2]}for(let j=m0;j<MS.length;j++){MS[j].m[12]+=P[0];MS[j].m[14]+=P[2]}
   for(let j=s0;j<sc.sprites.length;j++){const q=sc.sprites[j];q.p=V(q.p,P);if(q.a)q.a=V(q.a,P)}
   for(let j=l0;j<sc.lamps.length;j++)sc.lamps[j].p=V(sc.lamps[j].p,P);
   for(let j=b0;j<sc.beams.length;j++){sc.beams[j].A=V(sc.beams[j].A,P);sc.beams[j].B=V(sc.beams[j].B,P)}
   for(let j=w0;j<(sc.walls||[]).length;j++)sc.walls[j].at=V(sc.walls[j].at,P);for(let j=t0n;j<(sc.nets||[]).length;j++)sc.nets[j].at=V(sc.nets[j].at,P);
   flash=Math.max(flash,es.flash);if(es.fcol)fcol=es.fcol;shake=Math.max(shake,es.shake)});
  GREL=null;sc.cubes={d:CB,n:nC};sc.meshes=MS;if(EMS.length>1){const g=1/Math.sqrt(EMS.length);for(const l of sc.lamps)l.i*=g;for(const q of sc.sprites)if(q.k==='glow'&&q.s>1.2*S)q.c[3]*=.5+.5*g;sc.post.ex=1/(1+.06*(EMS.length-1))}sc.post.flash=calm?0:flash;if(fcol)sc.post.fcol=fcol;
  // too many lights for the shader: keep the brightest
  if(sc.lamps.length>8){const ca=cam.at,sco=l=>l.i*l.r/(1+len(sub(l.p,ca)));sc.lamps.sort((x,y)=>sco(y)-sco(x));sc.lamps.length=8}
  const e=eyeOf(),sh=calm?0:shake*.012;sc.cam={eye:V(e,[Math.sin(tt*37)*sh*cam.dist*.1,Math.sin(tt*31)*sh*cam.dist*.1,0]),at:cam.at,fov:cam.fov,near:Math.max(.02,cam.dist*.01),far:3000};
  TBG.frame(sc);
  {const r=$('cv').getBoundingClientRect();syncSound(r.width,r.height)}
  // the labels follow their emitters on screen
  if(labels&&EMS.length>1){const r=$('cv').getBoundingClientRect();[...LB.children].forEach((d,i)=>{const p=proj(V(posOf(EMS[i]),[0,.9*S,0]),r.width,r.height);d.style.display=p&&p[0]>-20&&p[0]<r.width+20&&p[1]>-20&&p[1]<r.height+20?'':'none';if(p)d.style.transform=`translate(${p[0].toFixed(0)}px,${p[1].toFixed(0)}px) translate(-50%,-100%)`;d.classList.toggle('on',all||i===sel)})}
  // the readout, for the emitter you control
  $('st').textContent=s.status;$('md').textContent=s.mode;$('pl').hidden=!s.planned;$('pl').textContent=s.auto?'AUTO RE-LATCH, PLANNED':s.warm?'WARM WINDOW, PLANNED':'PLANNED FOR THE GAME';
  $('ht').textContent=Math.round(s.heat);bar('hb',s.heat/1000,s.heat>=800?'#ff5a3c':s.heat>=600?'#ffa040':'#5aa0ff');$('sv').textContent=(s.strain*20).toFixed(1);bar('sb',s.strain,s.strain>.7?'#ff5a3c':s.strain>.35?'#ffa040':'#5aa0ff');
  $('ch').hidden=!s.charging;if(s.charging){bar('cb',s.c,'#7fb4ff');$('cl').textContent=(s.quick?'Quick charge ':'Charging ')+(Math.max(0,(s.quick?1:3)*(1-s.c))).toFixed(1)+' s'}
  fn++;if(now-ft>1000){fps=Math.round(fn*1000/(now-ft));fn=0;ft=now;$('res').textContent=`${TBG.w}\u00d7${TBG.h} \u00b7 ${fps} fps \u00b7 ${nC} parts`}
  requestAnimationFrame(loop)}
$('load').hidden=true;setView('close');cam.yaw=want.yaw;cam.pitch=want.pitch;cam.dist=want.dist;cam.at=want.at;requestAnimationFrame(loop);
window.__em={wantSet:v=>{want=Object.assign(want||{},v)},setDesign,get auto(){return autoCam},set auto(v){autoCam=v},play,setView,setS:v=>{S=v},cam,A,EMS,addEm,remEm,select,set:(k,v)=>{TG[k][1](v);syncToggles()},
 at:(id,u)=>{for(const e of(all?EMS:[EMS[sel]])){e.cur=id;e.t0=simT-u}cur=id;t0=simT-u;t0r=t0;sound()},snap:()=>{if(want){cam.yaw=want.yaw;cam.pitch=want.pitch;cam.dist=want.dist;cam.at=want.at}}};
})();
