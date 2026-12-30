// tb-modes.js: the other tractor modes, each its own short film, with the same engine, views and readout as "Tow line".
// "Push off" shows PUSH: the beam reels the Strake out to nine tenths of its reach (86.4 m) at 2 m/s and lets go (PUSHED_CLEAR).
// "Bringing her in" shows DOCK: the beam leads the runabout Halcyon to a dock point on the Cosco at 1 m/s, turns her to the dock's
// attitude at no more than 0.15 rad/s, and reports DOCKED within 0.5 m, 3 degrees and 0.2 m/s, then holds her there.
// Numbers follow TractorTuning.STANDARD and TractorBehaviour.DEFAULT. The charge-up before a cold emitter fires is planned, not in the game.
'use strict';
const TBM=(()=>{
const V=(a,b,k=1)=>[a[0]+b[0]*k,a[1]+b[1]*k,a[2]+b[2]*k],sub=(a,b)=>[a[0]-b[0],a[1]-b[1],a[2]-b[2]],mul=(a,k)=>[a[0]*k,a[1]*k,a[2]*k],
  crs=(a,b)=>[a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]],len=a=>Math.hypot(a[0],a[1],a[2]),nor=a=>mul(a,1/(len(a)||1)),
  mix=(a,b,k)=>[a[0]+(b[0]-a[0])*k,a[1]+(b[1]-a[1])*k,a[2]+(b[2]-a[2])*k],cl=(v,a=0,b=1)=>v<a?a:v>b?b:v,ez=(a,b,v)=>{const t=cl((v-a)/(b-a));return t*t*(3-2*t)},
  lerp=(a,b,k)=>a+(b-a)*k,hs=n=>{const s=Math.sin(n*127.1+311.7)*43758.5453;return s-Math.floor(s)},wob=(t,s)=>Math.sin(t*1.3+s)*.6+Math.sin(t*2.9+s*2.3)*.3+Math.sin(t*5.3+s*4.1)*.12;
const qa=(ax,an)=>{const s=Math.sin(an/2),n=nor(ax);return[n[0]*s,n[1]*s,n[2]*s,Math.cos(an/2)]},qm=(a,b)=>[a[3]*b[0]+a[0]*b[3]+a[1]*b[2]-a[2]*b[1],a[3]*b[1]-a[0]*b[2]+a[1]*b[3]+a[2]*b[0],a[3]*b[2]+a[0]*b[1]-a[1]*b[0]+a[2]*b[3],a[3]*b[3]-a[0]*b[0]-a[1]*b[1]-a[2]*b[2]],
  qr=(q,v)=>{const u=[q[0],q[1],q[2]],c1=crs(u,v),c2=crs(u,V(c1,v,q[3]));return V(v,c2,2)},cols=q=>[qr(q,[1,0,0]),qr(q,[0,1,0]),qr(q,[0,0,1])],
  slerp=(a,b,k)=>{let d=a[0]*b[0]+a[1]*b[1]+a[2]*b[2]+a[3]*b[3];if(d<0){b=b.map(x=>-x);d=-d}if(d>.9995){const r=a.map((x,i)=>x+(b[i]-x)*k),l=Math.hypot(...r);return r.map(x=>x/l)}const th=Math.acos(d),s=Math.sin(th),wa=Math.sin((1-k)*th)/s,wb=Math.sin(k*th)/s;return a.map((x,i)=>x*wa+b[i]*wb)};
const BLUE=[.32,.58,1],SUN=nor([.72,.42,-.3]),PD=nor([.22,-.55,-.8]);
const E1=[101.5-133,120.5-78,516-261.5+.7],E2=[165.5-133,120.5-78,515-261.5+.7],FW=[0,0,1],RX=[1,0,0],RY=[0,1,0];
const fall=L=>L<=48?1:Math.max(.4,1-.6*(L-48)/48); // force cap by beam length (TractorSpringMath.rangeFalloff)
let S1=null,S2=null,S3=null;const CB=new Float32Array(14*900);

// a few shared pieces of picture
function packCubes(list){let n=0;for(const b of list){if(n>=900)break;const o=n*14,c=typeof b.c==='string'?[parseInt(b.c.slice(1,3),16)/255,parseInt(b.c.slice(3,5),16)/255,parseInt(b.c.slice(5,7),16)/255]:b.c;CB.set([...b.p,...b.s,...b.q,...c,b.e],o);n++}return{d:CB,n}}
function armour(cubes,E,open,c){for(let i=0;i<8;i++){const a=i/8*6.2832+.39,d=[Math.cos(a),Math.sin(a),0],r=2.1+open*3.2,q=qa([-d[1],d[0],0],-open*.5);
  cubes.push({p:V(V(E,d,r),FW,.6+open*.5),s:[2.1,1.4,.8],q,c:'#353b44',e:0},{p:V(V(E,d,r-.82),FW,.95+open*.5),s:[1.9,.18,.22],q,c:[.35,.62,1],e:open*(.8+c*1.6)},{p:V(V(E,d,r+.75),FW,.95+open*.5),s:[1.2,.12,.18],q,c:[1,.6,.25],e:open*.9})}
  if(open>0)cubes.push({p:V(E,FW,.4),s:[2.4,2.4,.3],q:[0,0,0,1],c:[.4,.62,1],e:.4+c*1.6})}
// the planned charge-up, the same build as in "Tow line"
function charge(sc,t,E,t0,t1,k){if(t<t0||t>t1+1.2)return;const d=t1-t0,p=cl((t-t0)/d),f=t<=t1?1:0,c=p*p,ph=(t-t0)*(2+7*p*.5)*(1+p),beat=Math.pow(.5+.5*Math.cos(ph*6.2832),6),pull=ez(.9,1,p)*f,core=(1-pull*.6)*(.5+c*2.4)*f;
  sc.sprites.push({k:'glow',p:V(E,FW,.8),s:1+c*3.2+beat*.8,c:[.45,.7,1,core*.55*(1+beat*.6)]},{k:'flare',p:V(E,FW,.9),s:.4+c*1.1,ar:14,c:[.45,.7,1,core*.5]},{k:'glow',p:V(E,FW,.8),s:8+c*8,c:[.18,.38,1,c*.08*f]});
  for(let r=0;r<3;r++){const on=ez(.12+r*.18,.22+r*.18,p)*f;if(on<=0)continue;const z=(1.3+r*1.5)*(1-pull*.85),R=(3.6-r*.55)*(1-pull*.7),spin=(t-t0)*(1.5+r*.9+c*9)*(r%2?-1:1);
   sc.sprites.push({k:'ring',p:V(E,FW,z),s:R,n:FW,c:[.38,.65,1,on*(.9+c*1.4+beat*.6)]});for(let j=0;j<10;j++){const a=spin+j/10*6.2832;sc.sprites.push({k:'glow',p:V(V(V(E,FW,z),RX,Math.cos(a)*R*.82),RY,Math.sin(a)*R*.82),s:.32+c*.25,c:[.7,.88,1,on*(1.2+c)]})}}
  const nS=Math.floor(12+48*p);for(let i=0;i<nS;i++){const life=.9-p*.45,s0=hs(i*7.1+k*31),u=((t-t0)/life+s0)%1,id=Math.floor((t-t0)/life+s0),a0=hs(id*3.3+i)*6.2832,r0=9+hs(id*5.7+i)*16,at=u2=>{const rr=r0*(1-u2)*(1-u2),a=a0+u2*3.2*(i%2?1:-1);return V(V(V(E,RX,Math.cos(a)*rr),RY,Math.sin(a)*rr*.75),FW,-2.5*(1-u2)+.4)};
   sc.sprites.push({k:'streak',a:at(Math.max(0,u-.06)),p:at(u),w:.06+u*.05,c:[.55,.8,1,(.6+u*1.6)*f*ez(0,.1,p)]})}
  for(let i=0;i<4;i++){const seed=Math.floor(t*(10+18*p))+i*13+k*7;if(hs(seed)>.25+.6*p)continue;const a=hs(seed*1.7)*6.2832;let P=V(V(E,RX,Math.cos(a)*3.9),RY,Math.sin(a)*3.9);for(let j=0;j<6;j++){const Q=V(mix(P,V(E,FW,.6),.3),[(hs(seed+j*3)-.5)*1.1,(hs(seed+j*5)-.5)*1.1,hs(seed+j*7)*.3]);sc.sprites.push({k:'streak',a:P,p:Q,w:.07,c:[.7,.85,1,1.8*f]});P=Q}}
  if(f)sc.sprites.push({k:'wave',p:V(E,FW,.4),s:2+(ph%1)*14,n:FW,c:[.55,.8,1,(1-ph%1)*.6*c]});sc.lamps.push({p:V(E,FW,2.5),r:5+c*3,c:[.35,.6,1],i:(.6+c*2.4)*(1+beat*.4)*(1-pull*.5)*f});
  const q=t-t1;if(q>0&&q<1.2){sc.sprites.push({k:'glow',p:V(E,FW,1),s:5+q*18,c:[.6,.82,1,1.3*Math.exp(-q*7)]},{k:'ring',p:V(E,FW,1.2),s:2+q*40,n:FW,c:[.5,.75,1,1.6*Math.exp(-q*3)]},{k:'wave',p:V(E,FW,1),s:3+q*50,n:FW,c:[.6,.8,1,1.2*Math.exp(-q*2.5)]});sc.lamps.push({p:V(E,FW,3),r:14,c:[.45,.7,1],i:4*Math.exp(-q*6)})}}
// running lights and the sun, as on the Cosco in "Tow line"
function lights(sc,t,eye){const strobe=(t*1.1)%1<.07?1:0;for(const[l,c,i]of[[[-132.5,38.5,127],[1,.15,.1],.9],[[132.5,38.5,127],[.15,1,.3],.9],[[-3.5,79,130],[1,1,1],strobe*2.4],[[-95,70,-262.5],[1,1,1],strobe*2],[[88,72,-253.5],[1,1,1],strobe*2]]){if(i<=0)continue;sc.sprites.push({k:'glow',p:l,s:3.2,c:[...c,i]},{k:'flare',p:l,s:.9,ar:7,c:[...c,i*.4]})}
  sc.sprites.push({k:'glow',p:V(eye,SUN,4000),s:260,c:[1,.92,.8,.55]},{k:'flare',p:V(eye,SUN,4000),s:60,ar:16,c:[1,.85,.7,.5]})}
// a beam from an emitter to a grip: the reach out, the volume, the motes and its light
function beam(sc,E,B,age,o={}){if(age<0)return 0;let head=ez(0,.42,age)**1.3;const ret=o.ret||0;if(o.head!==undefined)head=Math.min(head,o.head);const I=ez(0,.25,age)*(1+1.6*Math.exp(-Math.max(0,age-.42)*3.2))*(o.I??1);
  sc.beams.push({on:1,A:E,B,head,ret,r0:1.9,r1:o.r1||7.2,I,strain:o.st||0,dir:o.dir??.35,seed:o.seed||0,cap:age<.5?1:o.cap??.04,bend:[0,0,0],motes:ez(.3,1.2,age)*(o.motes??1),nm:900,light:1.2*I,lr:13,lc:BLUE});
  const la=age-.42;if(la>0&&la<2.2){sc.sprites.push({k:'glow',p:B,s:3+la*14,c:[.6,.82,1,1.4*Math.exp(-la*5)]},{k:'ring',p:B,s:2+la*24,n:nor(sub(E,B)),c:[.5,.75,1,1.2*Math.exp(-la*2.6)]});sc.lamps.push({p:B,r:18,c:[.4,.65,1],i:5*Math.exp(-la*4)})}
  return head}
function post(sc,t,end,fl=0){sc.post={ex:.92,th:1.6,flash:fl,fcol:[.55,.75,1],fade:ez(0,1.2,t)*(1-ez(end-1.4,end,t)),shim:1,grain:.02}}
function shake(cam0,amt,t){const j=[wob(t*4,1)*amt*.5,wob(t*4.3,2)*amt*.5,0];return{eye:V(cam0.eye,j,.4),at:V(cam0.at,j),fov:cam0.fov,up:nor([Math.sin(cam0.roll||0),1,0]),near:1,far:12000}}
const filmCam=(SH,t)=>(SH.find(s=>t>=s[0]&&t<s[1])||SH[SH.length-1])[2](t);

// ================= PUSH =================
function makePush(){const END=34,TP=9,FAST=3.2,L0=12,LREL=96*.9,TR=TP+(LREL-L0)/2/FAST,SMID=[20.5,7,50],GRIP=[20.5,7,0],AX=nor([.02,-.035,1]);
  const Lat=t=>t<TP?L0:t<TR?L0+2*FAST*(t-TP):LREL+2*(t-TR);
  const strQ=t=>qm(qa([0,1,0],.04+.02*Math.sin(t*.3)),qa([0,0,1],.03*Math.sin(t*.5+1)));
  const grip=t=>V(E1,AX,Lat(t)),strakeAt=t=>{const R=cols(strQ(t));const g=grip(t),d=sub(SMID,GRIP);return V(g,[R[0][0]*d[0]+R[1][0]*d[1]+R[2][0]*d[2],R[0][1]*d[0]+R[1][1]*d[1]+R[2][1]*d[2],R[0][2]*d[0]+R[1][2]*d[1]+R[2][2]*d[2]])};
  const F=t=>t<TP?.06:t<TR?.12+.03*Math.sin(t*3):0,heat=(()=>{const a=new Float32Array(END*20+2);let h=40;for(let i=0;i<a.length;i++){const t=i/20;h=Math.max(0,h+10*F(t)/1.5-3+3*(t<TR?.9:0));a[i]=h}return a})(),H=t=>heat[cl(Math.round(t*20),0,heat.length-1)];
  const SH=[[0,5,t=>{const k=ez(0,5,t),s=strakeAt(t),m=mix(E1,s,.5);return{eye:V(m,[lerp(-230,-180,k),lerp(120,90,k),lerp(-60,-10,k)]),at:m,fov:40}}],
   [5,9,t=>{const k=ez(5,9,t);return{eye:V(E1,[lerp(-30,-24,k),lerp(14,11,k),lerp(-8,-2,k)]),at:V(grip(t),[0,-2,14]),fov:50,roll:.03}}],
   [9,15,t=>{const k=ez(9,15,t),g=grip(t),m=mix(E1,g,.55);return{eye:V(m,[lerp(-70,-55,k),lerp(10,16,k),lerp(-10,10,k)]),at:V(m,[0,0,8]),fov:44}}],
   [15,TR+.05,t=>{const k=ez(15,TR,t);return{eye:V(E1,[lerp(-12,-9,k),lerp(17,15,k),lerp(-8,-12,k)]),at:V(grip(t),[0,-4,10]),fov:lerp(44,36,k)}}],
   [TR+.05,25,t=>{const k=ez(TR,25,t),g=grip(t),m=mix(E1,g,.6);return{eye:V(m,[lerp(60,75,k),lerp(14,20,k),lerp(-5,15,k)]),at:V(g,[0,0,10]),fov:46,roll:-.04}}],
   [25,29.5,t=>{const k=ez(25,29.5,t),s=strakeAt(t);return{eye:V([0,0,0],[lerp(-300,-340,k),lerp(110,140,k),lerp(120,60,k)]),at:mix([0,20,200],s,.6),fov:40}}],
   [29.5,END,t=>{const k=ez(29.5,END,t),s=strakeAt(t);return{eye:V([0,0,0],[lerp(-340,-380,k),lerp(140,160,k),lerp(60,0,k)]),at:mix([0,20,200],s,.5),fov:40}}]];
  const VIEWS={film:'Film cut',side:'Side',front:'Front',above:'Above',behind:'Behind',e1:'Emitter'};let VIEW='film';
  const focus=t=>mix(E1,strakeAt(t),.5),span=t=>Lat(t)+90;
  const VC={side:t=>{const f=focus(t),d=Math.max(170,span(t)*1.45);return{eye:V(f,[-d,d*.16,-d*.12]),at:f,fov:44}},front:t=>{const f=focus(t),d=Math.max(170,span(t)*1.35);return{eye:V(f,[-d*.4,-d*.02,d]),at:V(f,[0,8,-25]),fov:46}},
   above:t=>{const f=focus(t),d=Math.max(190,span(t)*1.6);return{eye:V(f,[d*.08,d,-d*.3]),at:f,fov:44}},behind:t=>({eye:[60,245,-260],at:V(focus(t),[0,-8,25]),fov:40}),e1:t=>({eye:V(E1,[-11,9,-3]),at:V(grip(t),[0,0,10]),fov:52})};
  const CAP=[[1.2,4.8,'The Cosco holds the Strake at the 12 m standoff.','Time to send her clear before the Cosco jumps.'],[5.4,8.8,'The crew switches the beam to PUSH.','It reels her out at 2 m/s to 86 m, nine tenths of the beam\'s reach, then lets go.'],
   [9.4,14.8,'Pushing her out.','Shown about three times faster than the game\'s 2 m/s.'],[15.2,TR-.1,'Past 48 m the force falls off.','A standard emitter gives 40% at its 96 m reach. A push needs little force.'],
   [TR+.1,24.8,'86 m: PUSHED CLEAR.','The link ends on its own. It isn\'t a fault, so there is no alarm.'],[25.2,29.3,'She drifts on at 2 m/s, in real time now.','Auto re-latch stays off for a push, so the beam doesn\'t grab her back. Planned for the game, not in it yet.']];
  function scene(t){const sh=VIEW==='film'?filmCam(SH,t):VC[VIEW](t),sc={t,sun:SUN,pd:PD,pu:[0,1,0],pr:.2,neb:1,sunI:1.55,ships:[],beams:[],sprites:[],lamps:[],post:{}};
   const sq=strQ(t),sp=strakeAt(t),cubes=[];sc.ships.push({S:S1,at:[0,0,0],R:[[1,0,0],[0,1,0],[0,0,1]],pw:1,em:1.35,metal:1});
   const on=t<TR+.8,gr=t<TR?1:1-ez(TR,TR+.9,t);sc.ships.push({S:S2,at:sp,R:cols(sq),pw:.6+.4*Math.sin(t*.4),em:1.4,grips:on?[{p:GRIP,r:46,i:gr,c:BLUE,rim:.8}]:[]});
   if(GRAV.on&&GRAV.loaded)GRAV.draw(sc,E1,FW,{open:t<TR+.8?1:1-ez(TR+.8,TR+2.4,t),c:0,beam:t<TR,strain:0,trip:-1,t});else armour(cubes,E1,t<TR?1:1-ez(TR+.8,TR+2,t),.3);
   // the beam: holding, then pushing out with pulses running out along it, then letting go from her end back to the emitter
   if(on){const g=grip(t),ret=t<TR?0:ez(TR,TR+.7,t);beam(sc,E1,g,t+20,{dir:t<TP?.35:t<TR?1.8:.6,ret,I:t<TR?1:1-ret*.6,cap:.04});
    if(t>=TP&&t<TR)for(let i=0;i<2;i++){const u=((t-TP)*.7+i/2)%1,p=V(E1,AX,Lat(t)*u);sc.sprites.push({k:'ring',p,s:2.2+u*5,n:AX,c:[.5,.78,1,.9*Math.sin(u*3.14)]},{k:'glow',p,s:2+u*2,c:[.5,.78,1,.35*Math.sin(u*3.14)]})}
    if(t>=TR){const q=t-TR;sc.sprites.push({k:'wave',p:g,s:3+q*40,n:AX,c:[.6,.85,1,1.2*Math.exp(-q*2.5)]},{k:'glow',p:g,s:6+q*16,c:[.6,.85,1,1.2*Math.exp(-q*5)]});sc.lamps.push({p:g,r:20,c:[.45,.7,1],i:4*Math.exp(-q*4)})}}
   // the order on the console, as a light on the emitter: a quick blink when the mode changes
   if(t>7.9&&t<8.6)sc.sprites.push({k:'glow',p:V(E1,FW,1),s:3,c:[.6,.85,1,1.2*(1-ez(7.9,8.6,t))]});
   lights(sc,t,sh.eye);sc.cubes=packCubes(cubes);post(sc,t,END,t>TR?Math.exp(-(t-TR)*10)*.05:0);sc.cam=shake(sh,t>TR&&t<TR+1?Math.exp(-(t-TR)*5)*.6:0,t);return sc}
  function hud(t){const c=CAP.find(q=>t>=q[0]&&t<q[1]),L=Lat(t),mode=t<8?'HOLD':t<TR?'PUSH':'PUSHED CLEAR';
   return{shot:'',room:false,cap:c?{a:c[2],b:c[3],k:Math.min(ez(c[0],c[0]+.4,t),1-ez(c[1]-.4,c[1],t))}:null,
    read:t>4.8&&t<29?{f1:t<TR?F(t)*1.5*fall(L):0,h1:H(t),st:0,ov:0,len:t<TR?L:0,mode:mode,link:'',two:false,cap:t<TR?1.5*fall(L):0,k:ez(4.8,5.4,t)*(1-ez(28.4,29,t))}:null,
    title:t<4.6?{k:ez(.3,1.3,t)*(1-ez(3.6,4.6,t))}:null,end:t>29.6?{k:ez(29.8,31,t)}:null}}
  const cues=()=>[[0,'pad',{ch:[[73.42,110,146.8,174.6],[82.4,123.5,164.8,196]],at:[0,TR],until:END}],[0,'hum',{until:TR,k:1}],[7.9,'beep',{n:2}],[TP,'reel',{until:TR}],[TP,'push',{until:TR}],[TR,'release',{}],[29.5,'end',{}]];
  return{id:'push',TITLE:'Push off',SUB:'PUSH: out to 86 m, then it lets go',ENDLINE:'PUSH on a standard emitter. The numbers follow the game\u2019s rules.',END,VIEWS,get view(){return VIEW},setView(v){if(VIEWS[v])VIEW=v},
   load:async()=>{S1=await TBG.ship('cosco');S2=await TBG.ship('strake')},scene,hud,cues,strainAt:()=>0,thrust:()=>0,POSTER:16}}

// ================= DOCK =================
function makeDock(){const END=32,ENG=5.6,T1=8.6,TL=T1+.42,FAST=6,HMID=[7.5,2.5,11.5],HG=[7.5,0,11.5],DK=[0,42.5,262.2];
  const docked=V(DK,[0,-2.5,1+11.5]),Qd=qa([0,1,0],Math.PI),start=[14,52,332],Q0=qm(qa([0,1,0],Math.PI-.55),qm(qa([1,0,0],.18),qa([0,0,1],.25)));
  const dist=len(sub(start,docked)),TA=TL+.6,TD=TA+dist/1/FAST,TDK=TD+2.2; // the approach at 1 m/s (shown six times faster), then the last metres slow to under 0.2 m/s
  const drift=t=>V(start,nor(sub(docked,start)),Math.min(t,TL)*.9); // before the latch she drifts in at about 0.9 m/s
  const at=t=>{if(t<TL)return drift(t);const p0=drift(TL);if(t<TD){const u=ez(TA-.6,TD+.4,t)*.97;return V(mix(p0,docked,u),[0,0,0])}const u=.97+.03*ez(TD,TDK,t);return mix(p0,docked,u)};
  const att=t=>{if(t<TL)return qm(Q0,qa([.3,1,.2],(t-TL)*.06));const k=ez(TL+.3,TD+.6,t);return slerp(Q0,Qd,k)};
  const angleLeft=t=>{const q=att(t),d=Math.abs(q[0]*Qd[0]+q[1]*Qd[1]+q[2]*Qd[2]+q[3]*Qd[3]);return 2*Math.acos(Math.min(1,d))*57.3};
  const midAt=t=>{const R=cols(att(t)),d=sub(HMID,HG);return V(at(t),[R[0][0]*d[0]+R[1][0]*d[1]+R[2][0]*d[2],R[0][1]*d[0]+R[1][1]*d[1]+R[2][1]*d[2],R[0][2]*d[0]+R[1][2]*d[1]+R[2][2]*d[2]])};
  const gripW=t=>at(t),L=t=>len(sub(gripW(t),E1)),toDock=t=>len(sub(at(t),docked));
  const isDocked=t=>t>=TDK;
  const SH=[[0,5.6,t=>{const k=ez(0,5.6,t),h=midAt(t);return{eye:V(h,[lerp(-40,-28,k),lerp(14,10,k),lerp(55,40,k)]),at:mix(h,[0,40,250],.25),fov:42}}],
   [5.6,9.3,t=>{const k=ez(5.6,9.3,t),o=lerp(-.85,-.55,k);return{eye:V(E1,[Math.sin(o)*lerp(30,20,k),lerp(8,5,k),Math.cos(o)*lerp(30,20,k)]),at:V(E1,[lerp(5,3,k),lerp(-.5,0,k),lerp(7,5,k)]),fov:lerp(40,34,k),roll:.04}}],
   [9.3,15,t=>{const k=ez(9.3,15,t),h=midAt(t),m=mix(E1,h,.5);return{eye:V(m,[lerp(-80,-60,k),lerp(25,18,k),lerp(10,30,k)]),at:m,fov:44}}],
   [15,TD+.4,t=>{const k=ez(15,TD,t),h=midAt(t);return{eye:V(DK,[lerp(40,28,k),lerp(10,6,k),lerp(60,42,k)]),at:mix(h,DK,.3),fov:42,roll:-.03}}],
   [TD+.4,24.5,t=>{const k=ez(TD,24.5,t);return{eye:V(DK,[lerp(-22,-18,k),lerp(7,5,k),lerp(34,30,k)]),at:V(DK,[0,0,8]),fov:40}}],
   [24.5,END,t=>{const k=ez(24.5,END,t);return{eye:[lerp(-320,-380,k),lerp(160,190,k),lerp(520,560,k)],at:[0,20,180],fov:40}}]];
  const VIEWS={film:'Film cut',side:'Side',front:'Front',above:'Above',behind:'Behind',e1:'Emitter',dock:'Dock'};let VIEW='film';
  const focus=t=>mix(E1,midAt(t),.5);
  const VC={side:t=>{const f=focus(t);return{eye:V(f,[-170,30,-10]),at:f,fov:44}},front:t=>{const f=focus(t);return{eye:V(f,[-50,10,170]),at:V(f,[0,0,-10]),fov:46}},above:t=>{const f=focus(t);return{eye:V(f,[10,190,-50]),at:f,fov:44}},
   behind:t=>({eye:[60,245,-260],at:V(focus(t),[0,-8,25]),fov:40}),e1:t=>({eye:V(E1,[-11,9,-3]),at:midAt(t),fov:52}),dock:t=>({eye:V(DK,[-22,7,34]),at:V(DK,[0,0,8]),fov:40})};
  const CAP=[[1.2,5.2,'The runabout Halcyon is coming home with her engine out.','The Cosco will bring her in on a tractor beam.'],[5.8,8.4,'Her emitter is cold, so it charges for 3 seconds.','Planned for the game, not in it yet.'],
   [9.2,14.6,'Latched, in DOCK mode.','The beam leads her toward the dock at 1 m/s, shown six times faster.'],[15,TD-.2,'It turns her to the dock\'s angle, no faster than 0.15 rad/s.','Her bow comes round to face the port.'],
   [TD,TDK-.1,'The last metres, slowing right down.',''],[TDK,24.4,'DOCKED.','Within 0.5 m, 3\u00b0 and 0.2 m/s of the dock. The beam holds her there.']];
  function scene(t){const sh=VIEW==='film'?filmCam(SH,t):VC[VIEW](t),sc={t,sun:SUN,pd:PD,pu:[0,1,0],pr:.2,neb:1,sunI:1.55,ships:[],beams:[],sprites:[],lamps:[],post:{}};const cubes=[];
   sc.ships.push({S:S1,at:[0,0,0],R:[[1,0,0],[0,1,0],[0,0,1]],pw:1,em:1.35,metal:1});
   const hq=att(t),hm=midAt(t),lt=t>=TL;sc.ships.push({S:S3,at:hm,R:cols(hq),pw:.35+.3*Math.sin(t*.6),em:1.6,metal:.7,grips:lt?[{p:HG,r:16,i:ez(TL,TL+.2,t),c:BLUE,rim:.8}]:[]});
   if(GRAV.on&&GRAV.loaded)GRAV.draw(sc,E1,FW,{open:cl((t-ENG)/1.8),c:t>=ENG&&t<T1?cl((t-ENG)/(T1-ENG)):0,beam:t>=T1,strain:0,trip:-1,t,t0:ENG});else armour(cubes,E1,ez(ENG,ENG+.5,t),t<T1?cl((t-ENG)/(T1-ENG)):1);charge(sc,t,E1,ENG,T1,1);
   // the beam, with its motes running toward the ship while it leads her in
   beam(sc,E1,gripW(t),t-T1,{dir:isDocked(t)?.2:-1.1,cap:.04,I:isDocked(t)?.75:1});
   // the dock port on the saucer's rim: a frame, guide lights that chase toward it, clamps that close when she's in
   const dk=isDocked(t),g=ez(TDK,TDK+.6,t),c=dk?[.3,1,.5]:[.35,.62,1];
   for(const[x,y,w,h]of[[0,4.2,10,.5],[0,-4.2,10,.5],[-5,0,.5,8.9],[5,0,.5,8.9]])cubes.push({p:V(DK,[x,y,-.3]),s:[w,h,.6],q:[0,0,0,1],c,e:1.4+g});
   for(const s of[-1,1])cubes.push({p:V(DK,[s*(6.5-1.2*g),0,.6+1.6*g]),s:[1.4,3,1.2+2.2*g],q:[0,0,0,1],c:'#4a525c',e:0},{p:V(DK,[s*(6-1.2*g),0,1.4+2.4*g]),s:[.3,2.4,.3],q:[0,0,0,1],c,e:2*g});
   if(t>T1&&!dk)for(let i=0;i<6;i++){const u=((t*1.5)+i/6)%1,z=lerp(40,1,u);for(const s of[-1,1])sc.sprites.push({k:'glow',p:V(DK,[s*5.5,-5,z]),s:.7,c:[.4,.7,1,.9*(1-u)]})}
   if(dk){const q=t-TDK;sc.sprites.push({k:'glow',p:V(DK,[0,0,1]),s:4+q*10,c:[.4,1,.6,1.2*Math.exp(-q*4)]});sc.lamps.push({p:V(DK,[0,0,3]),r:14,c:[.3,1,.5],i:3*Math.exp(-q*2)+.5})}
   else sc.lamps.push({p:V(DK,[0,0,3]),r:12,c:[.35,.62,1],i:.8});
   lights(sc,t,sh.eye);sc.cubes=packCubes(cubes);post(sc,t,END,t>TL&&t<TL+.3?.05:0);
   const kick=t>T1&&t<T1+1?Math.exp(-(t-T1)*6)*1.2:t>=ENG&&t<T1?((t-ENG)/(T1-ENG))**2*.5:0;sc.cam=shake(sh,kick,t);return sc}
  function hud(t){const c=CAP.find(q=>t>=q[0]&&t<q[1]),dk=isDocked(t),Ln=L(t);
   return{shot:'',room:false,cap:c?{a:c[2],b:c[3],k:Math.min(ez(c[0],c[0]+.4,t),1-ez(c[1]-.4,c[1],t))}:null,
    read:t>=T1-.2&&t<24.4?{f1:dk?.05:t<TL?0:.1+.05*Math.sin(t*2),h1:Math.max(0,(t-T1)*6*(dk?.2:1)),st:0,ov:0,len:Ln,mode:dk?'DOCKED':'DOCK \u00b7 '+toDock(t).toFixed(1)+' m to go \u00b7 '+Math.round(angleLeft(t))+'\u00b0',link:'',two:false,cap:1.5*fall(Ln),k:ez(T1-.2,T1+.4,t)*(1-ez(23.8,24.4,t))}:null,
    charge:t>=ENG&&t<T1?{p:cl((t-ENG)/(T1-ENG)),left:T1-t,k:'Charging'}:null,
    title:t<4.6?{k:ez(.3,1.3,t)*(1-ez(3.6,4.6,t))}:null,end:t>24.6?{k:ez(24.8,26,t)}:null}}
  const cues=()=>[[0,'pad',{ch:[[69.3,103.8,138.6,164.8],[73.42,110,146.8,185]],at:[0,TDK],until:END}],[ENG,'engage',{}],[ENG,'charge',{to:T1}],[T1,'fire',{}],[TL,'latch',{}],[TL,'hum',{until:END-2,k:1}],[TA,'reel',{until:TD+1}],[TDK-.3,'clamp',{}],[24.6,'end',{}]];
  return{id:'dock',TITLE:'Bringing her in',SUB:'DOCK: led to the dock, turned and held',ENDLINE:'DOCK on a standard emitter. The numbers follow the game\u2019s rules.',END,VIEWS,get view(){return VIEW},setView(v){if(VIEWS[v])VIEW=v},
   load:async()=>{S1=await TBG.ship('cosco');S3=await TBG.ship('halcyon')},scene,hud,cues,strainAt:()=>0,thrust:()=>0,POSTER:13}}
return{push:makePush(),dock:makeDock()};
})();
