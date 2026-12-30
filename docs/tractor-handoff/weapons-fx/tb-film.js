// tb-film.js: "Tow line", one tractor beam film, told as a scene.
// The Strake has lost her engines and is drifting into a debris field. The USS Cosco comes in bow first and takes her with a standard
// tractor emitter. Her damaged engine relights and pulls harder than one beam can hold, so a second emitter joins, and the Cosco backs out
// of the debris with her in tow. The numbers on screen follow the game's own rules for a standard emitter (TractorTuning.STANDARD,
// TractorBehaviour.DEFAULT): 1.5 MN, 96 m reach, a 1 s latch ramp, 2 m/s reel, 12 m standoff, heat +10 a tick at full force and -3 a tick
// cooling, warning at 600, damage at 800, trip at 900; strain grows by how far the spring asks past the cap and breaks the link at 20.
'use strict';
const TBF=(()=>{
const V=(a,b,k=1)=>[a[0]+b[0]*k,a[1]+b[1]*k,a[2]+b[2]*k],sub=(a,b)=>[a[0]-b[0],a[1]-b[1],a[2]-b[2]],mul=(a,k)=>[a[0]*k,a[1]*k,a[2]*k],
  dot=(a,b)=>a[0]*b[0]+a[1]*b[1]+a[2]*b[2],crs=(a,b)=>[a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]],len=a=>Math.hypot(a[0],a[1],a[2]),nor=a=>mul(a,1/(len(a)||1)),
  mix=(a,b,k)=>[a[0]+(b[0]-a[0])*k,a[1]+(b[1]-a[1])*k,a[2]+(b[2]-a[2])*k],cl=(v,a=0,b=1)=>v<a?a:v>b?b:v,ez=(a,b,v)=>{const t=cl((v-a)/(b-a));return t*t*(3-2*t)},
  lerp=(a,b,k)=>a+(b-a)*k,bump=(t,a,b,c,d)=>ez(a,b,t)*(1-ez(c,d,t)),hs=n=>{const s=Math.sin(n*127.1+311.7)*43758.5453;return s-Math.floor(s)},
  wob=(t,s)=>Math.sin(t*1.3+s)*.6+Math.sin(t*2.9+s*2.3)*.3+Math.sin(t*5.3+s*4.1)*.12,jolt=(t,s)=>Math.sin(t*31+s)*.55+Math.sin(t*43.7+s*2)*.45;
const qa=(ax,an)=>{const s=Math.sin(an/2),n=nor(ax);return[n[0]*s,n[1]*s,n[2]*s,Math.cos(an/2)]},qm=(a,b)=>[a[3]*b[0]+a[0]*b[3]+a[1]*b[2]-a[2]*b[1],a[3]*b[1]-a[0]*b[2]+a[1]*b[3]+a[2]*b[0],a[3]*b[2]+a[0]*b[1]-a[1]*b[0]+a[2]*b[3],a[3]*b[3]-a[0]*b[0]-a[1]*b[1]-a[2]*b[2]],
  qr=(q,v)=>{const u=[q[0],q[1],q[2]],c1=crs(u,v),c2=crs(u,V(c1,v,q[3]));return V(v,c2,2)},cols=q=>[qr(q,[1,0,0]),qr(q,[0,1,0]),qr(q,[0,0,1])];
const END=69,BLUE=[.32,.58,1],AMBER=[1,.55,.2];
// ---- the world ----
const SUN=nor([.72,.42,-.3]),PD=nor([.22,-.55,-.8]),CMID=[133,78,261.5],SMID=[20.5,7,50];
const E1L=[101.5-133,120.5-78,516-261.5+.7],E2L=[165.5-133,120.5-78,515-261.5+.7];
const T1=20.05,T2=33.8,REL=60.6,MASS=1.6; // first latch, both emitters fire again, release; her mass in thousands of tonnes
// the Cosco: comes in from far astern and stops bow on; later backs out with the Strake in tow
const towD=t=>-92*ez(53.4,65,t);
const DROP=7.0,ENG1=17.05,QUICK=1; // she drops out of warp; the first engage; the planned quick charge
// she drops out of warp exactly as in the Warp movie (Voidcraft bridge, normal warp): she shoots in stretched,
// is caught by the net, bounces in it, then glides on (here, to her spot 47 m from the Strake)
const LAC=523,OWN=[237.6,193,387],netZ=q=>q<=0?0:2.5*Math.exp(-q*1.9)*Math.sin(q*6.4);
const restZ=t=>t<DROP?-1000:-1000*(1-ez(DROP,12.4,t));
const warpQ=t=>t-DROP;
const coscoAt=t=>{const q=warpQ(t);let z=restZ(t);if(q<0)z-=LAC*(7*-q+820*q*q);else z+=LAC*netZ(q)*.95;return[0,0,z+towD(t)]};
const coscoSt=t=>{const q=warpQ(t);return q<0?1+52*-q:1-.2*Math.exp(-q*4)*Math.cos(q*9)};
const E1=t=>V(coscoAt(t),E1L),E2=t=>V(coscoAt(t),E2L);
// the Strake's spin: free until the beam takes her, then damped out (the beam's angular damping), ending bow away from the Cosco
const W0=.17,KD=.42,AXS=nor([.35,1,.22]);const qF=qm(qa([0,1,0],.05),qa([1,0,0],-.03));
const spin=t=>t<T1?W0*(t-T1):W0*(1-Math.exp(-KD*(t-T1)))/KD;
const strakeQ=t=>{let q=qm(qF,qa(AXS,spin(t)-W0/KD));const s=surge(t);if(s>0)q=qm(q,qa([0,0,1],.012*s*Math.sin(t*1.7)));return q};
// her engine: coughs, burns at 2.5 MN, sputters and dies
function thrust(t){if(t<30.3||t>36.1)return 0;const cough=t<31?.35*(Math.sin(t*41)>.3?1:0)*(t>30.6?1:.5):0,on=ez(30.95,31.5,t)*(1-ez(35,36,t));const sp=t>35?(Math.sin(t*29)>-.1?1:.15):1;return Math.max(cough,on*sp)*2.5}
// the game's rules run tick by tick on a simple spring: the beam asks m(x + 2v) to put her back, capped at 1.5 MN a beam.
// Strain grows by ask/cap - 1 each tick and breaks the link at 20; heat gains 10 a tick at full force and loses 3.
// latch lengths (m), checked against the hull: the Strake is inside 48 m, where a standard emitter gives full force
const LA0=47.0,LB0=46.6,LC0=46.4;
const SIM=(()=>{const n=Math.ceil(END*20)+2,o={cap:new Float32Array(n),h1:new Float32Array(n),h2:new Float32Array(n),f1:new Float32Array(n),f2:new Float32Array(n),st:new Float32Array(n),ov:new Float32Array(n),x:new Float32Array(n),snap:null};
  let h1=0,h2=0,st=0,x=0,v=0,snap=null;for(let i=0;i<n;i++){const t=i/20,T=thrust(t),lat=T2+.42;const on1=t>=T1+.42&&snap===null,onb=t>=lat&&t<REL;const r1=on1?Math.min(1,t-T1-.42):0,rb=onb?Math.min(1,t-lat):0;
    const fall=L=>L<=48?1:Math.max(.4,1-.6*(L-48)/48),cap=1.5*r1*fall(LA0+Math.max(0,x))+1.5*rb*(fall(LB0+Math.max(0,x))+fall(LC0+Math.max(0,x))),ask=MASS*(x+2*v),Fb=cap>0?Math.max(-cap,Math.min(cap,ask)):0;v+=(T-Fb)/MASS*.05;x+=v*.05;if(t>REL)x*=.98;
    const ov=cap>0?Math.max(0,Math.abs(ask)/cap-1):0;if(on1){st=ov>0?st+ov:Math.max(0,st-.05);if(st>=20){snap=t;o.snap=t}}else if(snap!==null)st=Math.max(0,st-.5);
    const f1=on1?Math.min(1,Math.abs(Fb)/1.5):onb?Math.min(1,Math.abs(Fb)/3):0,f2=onb?f1:0;o.cap[i]=cap;
    // the hold before the surge: her spin is damped out, which costs some force for a few seconds
    const sp=on1&&t<31?.55*Math.exp(-(t-T1-.42)/2.4)*r1:0;h1=Math.min(1000,Math.max(0,h1+10*Math.max(f1,sp)-3));h2=Math.min(1000,Math.max(0,h2+10*f2-3));
    o.h1[i]=h1;o.h2[i]=h2;o.f1[i]=Math.max(f1,sp);o.f2[i]=f2;o.st[i]=st;o.ov[i]=on1||onb?ov:0;o.x[i]=x}
  return o})();
const SNAP=SIM.snap;
const sim=(k,t)=>{const a=SIM[k],i=cl(t*20,0,a.length-1.001),j=Math.floor(i),f=i-j;return a[j]*(1-f)+a[j+1]*f};
const surge=t=>Math.max(0,sim('x',t));
// where she is: drifting into the debris, caught, pulled out by her engine and back, reeled in, towed
const C0=[-6,40.5,313],VD=[-.24,.06,1.12];
function strakeAt(t){let p;if(t<T1)p=V(C0,VD,t);else{const pl=V(C0,VD,T1);p=V(pl,VD,(1-Math.exp(-(t-T1)*.9))/.9)}
  const f=qr(strakeQ(t),[0,0,1]);p=V(p,f,surge(t));
  // reel in to the 12 m standoff (shown six times faster than the game's 2 m/s)
  const rl=ez(46.2,53.2,t);if(rl>0){const g=reelGoal();p=mix(p,V(p,g,1),rl)}
  const lag=towD(Math.min(t,REL)-.7)+(t>REL?(towD(REL+.3)-towD(REL-.7))*.35*(1-Math.exp(-(t-REL)*.7)):0);p=V(p,[0,0,1],lag);
  p=V(p,[wob(t*.3,1)*.25,wob(t*.25,2)*.3,0]);return p}
// the reel: carry her so the first emitter's grip ends 12 m from it, along the line it already has
let RG=null;function reelGoal(){if(RG)return RG;const t=46.2,E=E1(t),p0=strakeAt(t),G0=V(p0,qr(strakeQ(t),sub(gripL('b'),SMID)));RG=sub(V(E,nor(sub(G0,E)),12),G0);return RG}
// the point on her hull each beam holds: the first block a line from the emitter meets, fixed to her once latched
let S1=null,S2=null;const latchCache={};
function hullHit(S,from,at,q,aim){const qi=[-q[0],-q[1],-q[2],q[3]],loc=w=>V(qr(qi,sub(w,at)),SMID),a=loc(from);
  // the solid block nearest the aim point, then the first block the line from the emitter to it meets
  let best=null,bd=1e9;for(let z=-6;z<=6;z++)for(let y=-6;y<=6;y++)for(let x=-6;x<=6;x++){const p=[aim[0]+x,aim[1]+y,aim[2]+z];if(TBG.solid(S,p)){const d=x*x+y*y+z*z;if(d<bd){bd=d;best=p}}}const b=best||aim,d=nor(sub(b,a));
  let p=a;for(let i=0;i<800;i++){p=V(p,d,.3);if(TBG.solid(S,p))return V(p,d,-.3);if(dot(sub(b,p),d)<0)break}return b}
const toWorld=(loc,t)=>V(strakeAt(t),qr(strakeQ(t),sub(loc,SMID)));
function gripL(k){if(latchCache[k])return latchCache[k];const t=(k==='a'?T1:T2)+.42,E=k==='c'?E2(t):E1(t);latchCache[k]=hullHit(S2,E,strakeAt(t),strakeQ(t),k==='a'?[20.5,7,6]:k==='b'?[11,6,4]:[30,6,4]);return latchCache[k]}
// ---- the debris field: rocks made of blocks, scrap from her hull, and fine grit
const ROCKS=[];{let s=11;const r=()=>{s=(s*16807)%2147483647;return s/2147483647};const RC=['#5b5650','#6b655d','#4b4743','#77695a','#3f3b38','#82786b'];
  const add=(c,sp,n,sz,col,em)=>{const cubes=[];for(let i=0;i<n;i++){const o=[(r()-.5)*sp,(r()-.5)*sp*.8,(r()-.5)*sp];const z=sz*(.5+r());cubes.push({o,s:[z,z*(.6+r()*.6),z*(.6+r()*.7)],c:col||RC[(r()*RC.length)|0],e:em&&r()<.25?2.5:0})}
   ROCKS.push({c,v:[(r()-.5)*.6,(r()-.5)*.3,(r()-.5)*.6],ax:nor([r()-.5,r()-.5,r()-.5]),w:(r()-.5)*.5,cubes})};
  for(let i=0;i<70;i++){const big=r()<.18;const c=[(r()-.5)*560,(r()-.5)*240+30,420+r()*520];add(c,big?26:10,big?18:6+((r()*6)|0),big?7:3.2)}
  for(let i=0;i<16;i++){const c=[(r()-.5)*140,40+(r()-.5)*70,300+r()*190];if(Math.abs(c[0])<35&&Math.abs(c[1]-41)<20)c[0]+=c[0]<0?-45:45;add(c,7,4+((r()*4)|0),2.2)}
  for(let i=0;i<14;i++){const c=[(r()-.5)*90,40+(r()-.5)*40,330+r()*120];add(c,5,3,1.4,['#8a9099','#5d646c','#b5bbc3'][(r()*3)|0],true)}
  for(let i=0;i<520;i++){const c=[(r()-.5)*700,(r()-.5)*300+30,180+r()*800];ROCKS.push({c,v:[(r()-.5)*.4,(r()-.5)*.2,(r()-.5)*.4],ax:nor([r()-.5,r()-.5,r()-.5]),w:(r()-.5)*1.5,cubes:[{o:[0,0,0],s:[.3+r()*.9,.3+r()*.7,.3+r()*.8],c:RC[(r()*RC.length)|0],e:0}]})}}
const CB=new Float32Array(9000*14);
function cubes(t,bridge){let n=0;const put=(p,s,q,c,e)=>{if(n>=9000)return;const o=n*14;CB[o]=p[0];CB[o+1]=p[1];CB[o+2]=p[2];CB[o+3]=s[0];CB[o+4]=s[1];CB[o+5]=s[2];CB[o+6]=q[0];CB[o+7]=q[1];CB[o+8]=q[2];CB[o+9]=q[3];const cc=typeof c==='string'?[parseInt(c.slice(1,3),16)/255,parseInt(c.slice(3,5),16)/255,parseInt(c.slice(5,7),16)/255]:c;CB[o+10]=cc[0];CB[o+11]=cc[1];CB[o+12]=cc[2];CB[o+13]=e;n++};
  const tw=towD(t);for(const R of ROCKS){const q=qa(R.ax,R.w*t+R.c[0]);const c=V(R.c,R.v,t);for(const k of R.cubes)put(V(c,qr(q,k.o)),k.s,q,k.c,k.e)}
  if(bridge)for(const b of bridge)put(b.p,b.s,b.q,b.c,b.e);return{d:CB,n}}
// ---- the bridge you look out from, built of blocks, fixed to the Cosco
const BR_EYE=[0,61.5,226];
function bridge(t,alarm,lock){const at=V(coscoAt(t),BR_EYE),L=[];const q0=[0,0,0,1],tilt=qa([1,0,0],-.55);const w=(p,s,c,e=0,q=q0)=>L.push({p:V(at,p),s,q,c,e});
  const red=alarm>0&&Math.floor(t*2.4)%2===0;
  w([0,-1.75,1.5],[13,.3,11],'#23272d');w([0,2.55,1.5],[13,.3,11],'#1b1f24');w([-6.3,.4,1.5],[.4,4.4,11],'#262b31');w([6.3,.4,1.5],[.4,4.4,11],'#262b31');w([0,.4,-3.8],[13,4.4,.4],'#1f2328');
  w([0,2.15,6.6],[13,.9,.5],'#2c3138');w([0,-1.15,6.6],[13,1.3,.5],'#2c3138');for(const x of[-4.4,-1.45,1.45,4.4])w([x,.5,6.6],[.28,3.2,.45],'#353b43');
  w([0,-.48,6.25],[12.4,.06,.2],[.25,.55,1],1.6);
  for(const x of[-2.9,2.9]){w([x,-1.05,4.1],[2.1,1.1,1.1],'#2f353d');w([x,-.38,3.82],[1.7,.75,.07],lock>0&&x<0?[.15,.4,.9]:red&&x>0?[.9,.2,.12]:[.1,.22,.5],.6,tilt);for(let i=0;i<5;i++)w([x-.6+i*.3,-.5,4.68],[.14,.04,.1],i%2?[1,.6,.2]:[.3,.8,1],1.4);
   w([x,-.2,3.05],[.36,.36,.36],'#c69472');w([x,-.12,2.98],[.39,.3,.3],x<0?'#3b2a1e':'#1b1b1b');w([x,-.68,3.12],[.5,.62,.3],x<0?'#2a5aa8':'#8a2121');w([x,-1.2,3.12],[.5,.5,.6],'#20262e')}
  w([0,-.95,.35],[1.1,.18,1.0],'#3a3f47');w([0,-.25,-.15],[1.1,1.3,.2],'#3a3f47');w([0,-1.4,.35],[.3,.7,.3],'#2a2e34');
  w([-5.9,1.2,4.5],[.12,.8,1.4],[.2,.5,1],1.4);w([5.9,1.2,4.5],[.12,.8,1.4],red?[1,.2,.12]:[.2,.5,1],1.4);
  if(alarm>0){w([0,2.35,1.5],[8,.08,.25],red?[1,.12,.08]:[.25,.04,.03],red?3:.3)}
  return L}

// ---- the cuts ----
// each shot gives the camera; positions are worked out from where the ships are at that moment
const SH=[];const shot=(t0,t1,name,f)=>SH.push({t0,t1,name,f});
shot(0,6.6,'adrift',t=>{const s=strakeAt(t),k=ez(0,6.6,t);return{eye:V(s,[lerp(-70,-48,k),lerp(12,6,k),lerp(150,108,k)]),at:V(s,[lerp(6,0,k),-6,0]),fov:38,roll:-.04}});
shot(6.6,12.4,'arrive',t=>{const G=LAC*.85,c=[0,0,restZ(t)],k=ez(DROP+1.4,12.4,t),a=lerp(.62,2.5,k),r=G*lerp(2.7,2.3,k)+LAC*.8;return{eye:V(c,[Math.sin(a)*r,G*lerp(.4,.55,k),Math.cos(a)*r]),at:c,fov:40,roll:.06-.1*k}});
shot(17.5,20.12,'charge',t=>{const e=E1(t),k=ez(17.5,20.12,t),o=lerp(-.85,-.55,k);return{eye:V(e,[Math.sin(o)*lerp(30,20,k),lerp(8,5,k),Math.cos(o)*lerp(30,20,k)]),at:V(e,[lerp(5,3,k),lerp(-.5,0,k),lerp(7,5,k)]),fov:lerp(40,34,k),roll:.04}});
shot(12.4,17.5,'bridge',t=>{const e=V(coscoAt(t),BR_EYE);const s=strakeAt(t);return{eye:e,at:mix(V(e,[0,-1.8,20]),s,.1),fov:50,room:1}});
shot(20.12,24.6,'fire',t=>{const a=E1(t),b=toWorld(gripL('a'),t),m=mix(a,b,.48),ax=nor(sub(b,a)),sd=nor(crs(ax,[0,1,0])),k=ez(20.12,24.6,t);return{eye:V(V(m,sd,lerp(96,84,k)),[0,1,0],lerp(9,7,k)),at:V(m,ax,lerp(-2,6,k)),fov:38}});
shot(24.6,31,'hold',t=>{const s=strakeAt(t),k=ez(24.6,31,t),an=lerp(-1.25,-.55,k),r=110;return{eye:V(s,[Math.sin(an)*r,lerp(30,16,k),-Math.cos(an)*r*.55-18]),at:V(s,[0,-3,-30]),fov:40}});
shot(31,32.95,'surge',t=>{const s=strakeAt(t),a=E1(t),m=mix(a,s,.55),k=ez(31,32.95,t);return{eye:V(m,[lerp(126,116,k),lerp(16,22,k),lerp(-8,4,k)]),at:V(m,[0,0,lerp(4,10,k)]),fov:42}});
shot(32.95,33.8,'alarm',t=>{const e=V(coscoAt(t),BR_EYE);const s=strakeAt(t);return{eye:e,at:mix(V(e,[0,-1.8,20]),s,.1),fov:50,room:1}});
shot(33.8,35.5,'second',t=>{const e=E2(t),k=ez(33.8,35.5,t);return{eye:V(e,[lerp(26,22,k),lerp(13,11,k),lerp(5,8,k)]),at:V(strakeAt(t),[0,-4,-22]),fov:44}});
shot(35.5,41.6,'braid',t=>{const s=strakeAt(t),c=mix(E1(t),E2(t),.5),m=mix(c,s,.4),k=ez(35.5,41.6,t);return{eye:V(m,[lerp(-46,-30,k),lerp(30,24,k),lerp(-58,-50,k)]),at:V(m,[0,-2,18]),fov:44}});
shot(41.6,46.4,'dies',t=>{const s=strakeAt(t),k=ez(41.6,46.4,t);const q=strakeQ(t),f=qr(q,[0,0,1]),r=qr(q,[1,0,0]);return{eye:V(V(V(s,f,lerp(-6,2,k)),r,-lerp(62,54,k)),[0,lerp(14,18,k),0]),at:V(s,f,-36),fov:36}});
shot(46.4,53.4,'reel',t=>{const s=strakeAt(t),c=E1(t),m=mix(c,s,.45),k=ez(46.4,53.4,t);return{eye:V(m,[lerp(170,150,k),lerp(20,26,k),lerp(-30,-10,k)]),at:V(m,[0,4,lerp(4,-8,k)]),fov:lerp(30,34,k)}});
shot(53.4,60.4,'tow',t=>{const c=coscoAt(t),k=ez(53.4,60.4,t);return{eye:V(c,[lerp(-250,-215,k),lerp(95,80,k),lerp(530,505,k)]),at:V(c,[lerp(-10,0,k),lerp(30,36,k),lerp(285,275,k)]),fov:34}});
shot(60.4,64.4,'release',t=>{const s=strakeAt(t),c=mix(E1(t),E2(t),.5),m=mix(c,s,.35),k=ez(60.4,64.4,t);return{eye:V(m,[lerp(-80,-96,k),lerp(52,60,k),lerp(96,110,k)]),at:V(m,[0,-2,lerp(4,10,k)]),fov:40}});
shot(64.4,END,'end',t=>{const s=strakeAt(t),c=coscoAt(t),k=ez(64.4,END,t);return{eye:V(mix(V(c,[0,40,250]),s,.5),[lerp(-200,-240,k),lerp(70,90,k),lerp(140,200,k)]),at:mix(V(c,[0,40,250]),s,.55),fov:40}});
const filmShot=t=>SH.find(s=>t>=s.t0&&t<s.t1)||SH[SH.length-1];
// ---- one view for the whole film, like the Warp movie's view buttons
let VIEW='film';
const VIEWS={film:'Film cut',side:'Side',front:'Front',above:'Above',behind:'Behind',bridge:'Bridge',both:'Both emitters',e1:'Emitter 1',e2:'Emitter 2'};
const focusAt=t=>{const s=strakeAt(t),m=mix(E1(t),s,.45);return mix(s,m,ez(DROP,DROP+3.5,t))};
const spanAt=t=>t<DROP?120:lerp(120,len(sub(E1(t),strakeAt(t)))+90,ez(DROP,DROP+3.5,t));
const VCAM={
 side:t=>{const f=focusAt(t),d=Math.max(170,spanAt(t)*1.45);return{eye:V(f,[-d,d*.16,-d*.12]),at:f,fov:44}},
 front:t=>{const f=focusAt(t),d=Math.max(170,spanAt(t)*1.35);return{eye:V(f,[-d*.4,-d*.02,d]),at:V(f,[0,8,-25]),fov:46}},
 above:t=>{const f=focusAt(t),d=Math.max(190,spanAt(t)*1.6);return{eye:V(f,[d*.08,d,-d*.3]),at:f,fov:44}},
 behind:t=>{const c=coscoAt(t),f=focusAt(t);return{eye:V(c,[60,245,-260]),at:V(f,[0,-8,25]),fov:40}},
 e1:t=>{const e=E1(t),s=t>=T2?toWorld(gripL('b'),t):t>=T1?toWorld(gripL('a'),t):strakeAt(t),ax=nor(sub(s,e));return{eye:V(V(e,ax,-3),[-11,9,0]),at:V(e,ax,30),fov:52}},
 e2:t=>{const e=E2(t),s=t>=T2?toWorld(gripL('c'),t):strakeAt(t),ax=nor(sub(s,e));return{eye:V(V(e,ax,-2),[4,11,0]),at:V(e,ax,30),fov:54}},
 both:t=>{const a=E1(t),b=E2(t),m=mix(a,b,.5);return{eye:V(m,[0,13,74]),at:V(m,[0,-4,8]),fov:56}},
 bridge:t=>{const e=V(coscoAt(t),BR_EYE);return{eye:e,at:mix(V(e,[0,-1.8,20]),strakeAt(t),.1),fov:50,room:1}}};
const shotAt=t=>{if(VIEW==='film')return filmShot(t);const f=t<DROP+.4&&VIEW!=='side'&&VIEW!=='front'&&VIEW!=='above'?VCAM.side:VCAM[VIEW];
 const name=VIEW==='bridge'&&t>=DROP?(t>=SNAP&&t<T2?'alarm':t<T1+.3?'bridge':'bview'):'v_'+VIEW;return{name,t0:0,t1:END,f}};

// ---- what's on screen: words, readouts, the lock ----
const H6=(()=>{let a=null,b=null;for(let t=0;t<END;t+=.05){if(a===null&&sim('h1',t)>=600)a=t;if(b===null&&sim('h1',t)>=800)b=t}return{w:a,d:b}})();
const PEAK=(()=>{let m=0,at=0;for(let t=0;t<END;t+=.05){const h=sim('h1',t);if(h>m){m=h;at=t}}return{h:Math.round(m),t:at}})();
const CAP=[[1.2,6.2,'The Strake has lost her engines.','She is drifting into the debris field.'],[7,12.2,'The USS Cosco comes in bow first.','About 47 m out: full force inside 48 m, down to 40% at the 96 m reach.'],
  [12.9,16.9,'From the bridge: the Strake is in the 45° cone and in range.','Locked.'],[17.3,19.95,'Charging: 3 seconds for a standard emitter.','Planned for the game, not in it yet.'],[20.5,24.4,'Latched.','The force ramps in over one second.'],[25,30.6,'Holding. The beam can give up to 1.5 MN.','The beam damps her spin.'],
  [31.1,32.6,'Her engine relights at 2.5 MN.','One beam gives 1.5. The strain is climbing.'],[32.7,33.75,'Overstrained. Only that link breaks.','Emitter 1 stays warm for 5 seconds.'],[33.8,35.6,'Auto re-latch: emitter 1 grabs her again, warm, with no charge. Auto assist brought emitter 2 in on a 1 second quick charge.','Planned for the game, not in it yet.'],
  [35.7,39.6,'Two beams, 3 MN together.','More than her engine. They haul her back.'],[39.8,41.5,'Heat past 800.','The emitters are taking damage.'],
  [41.8,46.2,'Heat peaks at '+PEAK.h+', just short of the 900 trip.','Her engine is dead. The heat bleeds off.'],[46.7,53.2,'Reeling in to the 12 m standoff.','Shown six times faster than the game\'s 2 m/s.'],
  [53.8,60.2,'The Cosco backs out of the debris','with the Strake in tow.'],[60.8,64.2,'Clear. Release.','']];
function hud(t){const s=shotAt(t),c=CAP.find(q=>t>=q[0]&&t<q[1]);const h1=sim('h1',t),h2=sim('h2',t),st=sim('st',t),ov=sim('ov',t);
  const la=t>=T1+.42&&t<SNAP,lb=t>=T2+.42&&t<REL;const link=t<T1+.42?'':la?'LINKED':t<T2+.42?'LINK LOST: OVERSTRAINED':lb?'LINKED':'RELEASED';
  const g=la?'a':'b',len1=la||lb?len(sub(toWorld(gripL(g),t),E1(t))):0;const mode=t<T1?'':t<46.2?'HOLD':t<53.2?'PULL':t<REL?'TOW':'';
  return{shot:s.name,room:s.name==='bridge'||s.name==='alarm'||s.name==='bview',cap:c?{a:c[2],b:c[3],k:Math.min(ez(c[0],c[0]+.4,t),1-ez(c[1]-.4,c[1],t))}:null,
   read:t>=T1-.2&&t<REL+1.6?{f1:sim('f1',t)*1.5,f2:sim('f2',t)*1.5,h1,h2,st:la?st/20:0,ov:la||lb?ov:0,len:len1,mode,link,two:t>=T2,k:ez(T1-.2,T1+.4,t)*(1-ez(REL+1,REL+1.6,t))}:null,
   lock:s.name==='bridge'?{p:strakeAt(t),k:ez(12.9,13.4,t),got:t>15.0,eng:t>=ENG1?cl((t-ENG1)/(T1-ENG1)):-1,tt:t}:null,charge:t>=ENG1&&t<T1?{p:cl((t-ENG1)/(T1-ENG1)),left:T1-t,k:'Charging'}:t>=SNAP+.15&&t<T2?{p:cl((t-T2+QUICK)/QUICK),left:T2-t,k:'Emitter 2 quick charge',sub:'AUTO RE-LATCH \u00b7 EMITTER 1 WARM, NO CHARGE'}:null,alarm:s.name==='alarm'?{p:strakeAt(t)}:null,
   title:t<5.2?{k:ez(.3,1.3,t)*(1-ez(4.2,5.2,t))}:null,end:t>64.6?{k:ez(64.8,66,t)}:null}}

// how hard each beam is working, 0 calm to 1 at its limit: the first beam from its strain, the pair from their heat
const strainA=t=>cl(sim('st',t)/20*1.05+sim('ov',t)*.12);
const strainB=t=>cl((sim('h1',t)-420)/430)*.42;
function strainAt(t){return t<SNAP?strainA(t):t<T2+.42?0:strainB(t)}
// ---- a frame ----
const COS=()=>TBG&&S1,cq=[0,0,0,1];
async function load(){S1=await TBG.ship('cosco');S2=await TBG.ship('strake')}
const ENG=[[2,4,0],[4,4,0],[36,4,0],[38,4,0]],ENGs=[[19.5,9,33.5],[20.5,9,46.5],[10,4,54],[30,4,54]];
const DMG=[{p:[12,10,10],r:6},{p:[30,6,24],r:5},{p:[22,11,60],r:4}];
function scene(t){const sh=shotAt(t),cam0=sh.f(t);const sc={t,sun:SUN,pd:PD,pu:[0,1,0],pr:.2,neb:1,sunI:1.55,ships:[],beams:[],sprites:[],lamps:[],post:{}};
  const cp=coscoAt(t),sp=strakeAt(t),sq=strakeQ(t),R2=cols(sq);const T=thrust(t);const cubesExtra=[];
  const strain=strainAt(t);
  // the Strake: dark, her lamps failing, burns on her hull
  const pw=t<62?.18+.12*Math.sin(t*.7):.35+.65*ez(62,63.2,t);
  const gA=t>=T1+.3&&t<SNAP+.6,gB=t>=T2+.3&&t<REL+1.2;const sA=strainA(t),sB=strainB(t);
  const gripOf=(k,tl,end)=>{const kk=t<end?ez(tl+.42,tl+.55,t):1-ez(end,end+(k==='a'?.5:1.1),t);return{p:gripL(k),r:cl((t-tl-.42)*26,0,46),i:kk*(1+.6*Math.exp(-(t-tl-.42)*1.8)),c:mix(BLUE,AMBER,k==='a'?sA:sB),rim:.8}};
  const grips=[];if(gA)grips.push(gripOf('a',T1,SNAP));if(gB){grips.push(gripOf('b',T2,REL));grips.push(gripOf('c',T2,REL))}
  sc.ships.push({S:S1,at:cp,R:[[1,0,0],[0,1,0],[0,0,1]],pw:1,em:1.35*(t>=DROP?1+Math.exp(-(t-DROP)):1),hide:t<DROP-.3,metal:1,st:coscoSt(t)});
  sc.ships.push({S:S2,at:sp,R:R2,pw,em:1.4,dmg:DMG,grips});
  // beams: a is the first beam, which snaps; b and c are both emitters together
  const beams=[];const mk=(k,E,tl,end,st)=>{const B=toWorld(gripL(k),t),age=t-tl;if(age<0)return null;const reach=ez(0,.42,age)**1.3;let head=reach,ret=0;
   const col=mix(BLUE,AMBER,st);const L=len(sub(B,E)),ax=nor(sub(B,E));const dir=t<46.2?.35:t<53.2?-1.3:.2;
   if(k==='a'&&t>=SNAP){// it tears in the middle; each half whips back to its own end
    const q=ez(SNAP,SNAP+.55,t);if(q>=1)return null;const bend=mul(nor(crs(ax,[0,1,0])),L*.12*(1-q));
    const base={A:E,B,r0:1.9,r1:7.6,I:1.6*(1-q*.6),strain:1,dir:2,seed:0,cap:3,motes:.6*(1-q),nm:700,light:3*(1-q),lr:14,lc:AMBER,bend};
    sc.beams.push({on:1,...base,head:.5*(1-q),ret:0},{on:1,...base,head:1,ret:.5+.5*q,seed:1,light:0});return{B,age,head:1,snap:q,mid:mix(E,B,.5),col:AMBER}}
   if(t>end){head=1-ez(end+(k==='c'?.08:0),end+.72,t);if(head<=0)return null}
   const I=ez(0,.25,age)*(1+1.6*Math.exp(-Math.max(0,age-.42)*3.2))*(t>end?.7+head*.6:1);
   const bend=mul(nor(crs(ax,[0,1,0])),st*st*(k==='c'?-1:1)*L*.05);
   sc.beams.push({on:1,A:E,B,head,ret,r0:1.9,r1:k==='c'?7:7.6,I,strain:st,dir,seed:k==='c'?1:0,cap:age<.5?1:(t>end?1.2:.04),bend,motes:ez(.3,1.2,age)*(t>end?head:1),nm:900,light:1.2*I,lr:13,lc:col});
   return{B,age,head,col}};
  const ba=t<T2?mk('a',E1(t),T1,SNAP,sA):null,bb=t>=T2?mk('b',E1(t),T2,REL,sB):null,bc=t>=T2?mk('c',E2(t),T2,REL,sB*.92):null;
  // the snap: a burst of sparks and light where it tore, and the emitter kicks
  if(ba&&ba.snap!==undefined){const q=t-SNAP,m=ba.mid;sc.sprites.push({k:'glow',p:m,s:6+q*24,c:[1,.75,.4,1.8*Math.exp(-q*6)]},{k:'wave',p:m,s:3+q*70,n:nor(sub(cam0.eye,m)),c:[1,.8,.6,1.3*Math.exp(-q*3)]},{k:'flare',p:m,s:2.4*Math.exp(-q*3),ar:14,c:[1,.7,.4,2*Math.exp(-q*4)]});
   for(let i=0;i<40;i++){const d=nor([hs(i*3.1)-.5,hs(i*7.7)-.5,hs(i*1.3)-.5]),r=q*(18+hs(i*9)*50);const p=V(m,d,r);sc.sprites.push({k:'streak',a:V(p,d,-2.5-r*.12),p,w:.13,c:[1,.75,.4,2.6*Math.exp(-q*2.2)]})}
   sc.lamps.push({p:m,r:30,c:[1,.6,.3],i:6*Math.exp(-q*4)})}
  const b1=ba&&ba.snap===undefined?ba:bb,b2=bc;
  // charge at the emitter: rings closing in, arcs, light on the bow
  // the charge (planned for the game): armour opens, energy streams in off the hull, three rings spin up, it all pulls in, then it fires
  const fw=[0,0,1],rx=[1,0,0],ry=[0,1,0];
  const armour=(E,t0,t1,k)=>{const open=t<t0?0:t<REL?ez(t0,t0+.5,t):1-ez(REL+.8,REL+2,t),c=t>=t0&&t<t1?cl((t-t0)/(t1-t0)):t>=t1&&t<REL?1:0;
   for(let i=0;i<8;i++){const a=i/8*6.2832+.39,d=[Math.cos(a),Math.sin(a),0],r=2.1+open*3.2,q=qa(V(mul(d,0),[-d[1],d[0],0]),-open*.5);
    cubesExtra.push({p:V(V(E,d,r),fw,.6+open*.5),s:[2.1,1.4,.8],q,c:'#353b44',e:0},{p:V(V(E,d,r-.82),fw,.95+open*.5),s:[1.9,.18,.22],q,c:[.35,.62,1],e:open*(.8+c*1.6)},{p:V(V(E,d,r+.75),fw,.95+open*.5),s:[1.2,.12,.18],q,c:[1,.6,.25],e:open*.9})}
   if(open>0)cubesExtra.push({p:V(E,fw,.4),s:[2.4,2.4,.3],q:[0,0,0,1],c:[.4,.62,1],e:.4+c*1.6})};
  const charge=(E,t0,t1,k)=>{if(t<t0||t>t1+1.2)return;const d=t1-t0,p=cl((t-t0)/d),f=t<=t1?1:0,c=p*p;
   // the pulse quickens: from about 2 a second to 9 a second
   const ph=(t-t0)*(2+7*p*.5)*(1+p),beat=Math.pow(.5+.5*Math.cos(ph*6.2832),6),pull=ez(.9,1,p)*f;
   const core=(1-pull*.6)*(.5+c*2.4)*f;
   sc.sprites.push({k:'glow',p:V(E,fw,.8),s:1+c*3.2+beat*.8,c:[.45,.7,1,core*.55*(1+beat*.6)]},{k:'flare',p:V(E,fw,.9),s:.4+c*1.1,ar:14,c:[.45,.7,1,core*.5]},{k:'glow',p:V(E,fw,.8),s:8+c*8,c:[.18,.38,1,c*.08*f]});
   // three rings ahead of the lens, each with lights running round it
   for(let r=0;r<3;r++){const on=ez(.12+r*.18,.22+r*.18,p)*f;if(on<=0)continue;const z=(1.3+r*1.5)*(1-pull*.85),R=(3.6-r*.55)*(1-pull*.7),spin=(t-t0)*(1.5+r*.9+c*9)*(r%2?-1:1);
    sc.sprites.push({k:'ring',p:V(E,fw,z),s:R,n:fw,c:[.38,.65,1,on*(.9+c*1.4+beat*.6)]});
    for(let j=0;j<10;j++){const a=spin+j/10*6.2832,P=V(V(V(E,fw,z),rx,Math.cos(a)*R*.82),ry,Math.sin(a)*R*.82);sc.sprites.push({k:'glow',p:P,s:.32+c*.25,c:[.7,.88,1,on*(1.2+c)]})}}
   // energy drawn in off the hull: sparks spiralling into the lens
   const nS=Math.floor(12+48*p);for(let i=0;i<nS;i++){const life=.9-p*.45,s0=hs(i*7.1+k*31),ph2=((t-t0)/life+s0)%1,id=Math.floor((t-t0)/life+s0),a0=hs(id*3.3+i)*6.2832,r0=9+hs(id*5.7+i)*16,
     u=ph2,rr=r0*(1-u)*(1-u),a=a0+u*3.2*(i%2?1:-1),P=V(V(V(E,rx,Math.cos(a)*rr),ry,Math.sin(a)*rr*.75),fw,-2.5*(1-u)+.4),u2=Math.max(0,u-.06),rr2=r0*(1-u2)*(1-u2),a2=a0+u2*3.2*(i%2?1:-1),P2=V(V(V(E,rx,Math.cos(a2)*rr2),ry,Math.sin(a2)*rr2*.75),fw,-2.5*(1-u2)+.4);
     sc.sprites.push({k:'streak',a:P2,p:P,w:.06+u*.05,c:[.55,.8,1,(.6+u*1.6)*f*ez(0,.1,p)]})}
   // arcs from the armour to the lens, more and more often
   for(let i=0;i<4;i++){const seed=Math.floor(t*(10+18*p))+i*13+k*7;if(hs(seed)>.25+.6*p)continue;const a=hs(seed*1.7)*6.2832;let P=V(V(E,rx,Math.cos(a)*3.9),ry,Math.sin(a)*3.9);
    for(let j=0;j<6;j++){const Q=V(mix(P,V(E,fw,.6),.3),[(hs(seed+j*3)-.5)*1.1,(hs(seed+j*5)-.5)*1.1,(hs(seed+j*7))*.3]);sc.sprites.push({k:'streak',a:P,p:Q,w:.07,c:[.7,.85,1,1.8*f]});P=Q}}
   // each beat sends a ripple out over the saucer rim
   if(f)sc.sprites.push({k:'wave',p:V(E,fw,.4),s:2+((ph%1))*14,n:fw,c:[.55,.8,1,(1-(ph%1))*.6*c]});
   sc.lamps.push({p:V(E,fw,2.5),r:5+c*3,c:[.35,.6,1],i:(.6+c*2.4)*(1+beat*.4)*(1-pull*.5)*f});
   // the release: a flash, a shock ring and a burst of light on the hull
   const q=t-t1;if(q>0&&q<1.2){sc.sprites.push({k:'glow',p:V(E,fw,1),s:5+q*18,c:[.6,.82,1,1.3*Math.exp(-q*7)]},{k:'ring',p:V(E,fw,1.2),s:2+q*40,n:fw,c:[.5,.75,1,1.6*Math.exp(-q*3)]},{k:'wave',p:V(E,fw,1),s:3+q*50,n:fw,c:[.6,.8,1,1.2*Math.exp(-q*2.5)]},{k:'flare',p:V(E,fw,1),s:2*Math.exp(-q*3),ar:18,c:[.5,.75,1,1.4*Math.exp(-q*4)]});sc.lamps.push({p:V(E,fw,3),r:14,c:[.45,.7,1],i:4*Math.exp(-q*6)})}};
  // the Graviton (built in Blender) in place of the armour when it's picked: boot, charge, hold and close, with strain from its beam
  const grav=(E,t0,t1,b,quick,str)=>{const DUR=quick?.9:1.8,open=t<t0?0:t<REL+.8?cl((t-t0)/DUR):1-ez(REL+.8,REL+2.4,t);if(open<=0)return;
   GRAV.draw(sc,E,fw,{open,c:t>=t0&&t<t1?cl((t-t0)/(t1-t0)):0,beam:!!b&&t>=t1&&t<REL+.3,strain:b?str:0,trip:-1,t,t0})};
  if(GRAV.on&&GRAV.loaded){grav(E1(t),ENG1,T1,b1,false,t<T2?sA:sB);grav(E2(t),T2-QUICK,T2,b2,true,sB*.92)}else{armour(E1(t),ENG1,T1,1);armour(E2(t),T2-QUICK,T2,2)}
  charge(E1(t),ENG1,T1,1);charge(E2(t),T2-QUICK,T2,2);
  // emitter 1 after the snap: still warm (planned rule), so it idles low and re-latches with no charge
  {const E=E1(t);if(t>=SNAP+.15&&t<T2){const w=ez(SNAP+.15,SNAP+.5,t),b=.5+.5*Math.sin(t*9);sc.sprites.push({k:'glow',p:V(E,fw,.8),s:2+b*.5,c:[.45,.7,1,(.5+.2*b)*w]},{k:'ring',p:V(E,fw,1.8),s:3,n:fw,c:[.38,.65,1,.45*w]});
    for(let j=0;j<6;j++){const a=t*1.4+j/6*6.2832;sc.sprites.push({k:'glow',p:V(V(V(E,fw,1.8),rx,Math.cos(a)*2.5),ry,Math.sin(a)*2.5),s:.3,c:[.7,.88,1,.9*w]})}}
   const q=t-T2;if(q>0&&q<1.2){sc.sprites.push({k:'glow',p:V(E,fw,1),s:5+q*18,c:[.6,.82,1,1.3*Math.exp(-q*7)]},{k:'ring',p:V(E,fw,1.2),s:2+q*40,n:fw,c:[.5,.75,1,1.6*Math.exp(-q*3)]},{k:'wave',p:V(E,fw,1),s:3+q*50,n:fw,c:[.6,.8,1,1.2*Math.exp(-q*2.5)]})}}
  // the Warp movie's arrival: the catching net, her trail, and her bubble fading as she settles
  {const q=warpQ(t),p0=[0,0,-1000+LAC*.5],FW=[0,0,1];if(q>-.6&&q<3.4)(sc.nets=sc.nets||[]).push({at:p0,f:[[1,0,0],[0,1,0],[0,0,1]],sc:LAC,q,md:1,push:netZ(q),ca:[.55,.80,1],cb:[1,.62,.3]});
   const trail=(a,b,w,a1)=>{for(let i=0;i<8;i++){const u0=i/8,u1=(i+1)/8,k=(u0+u1)/2;sc.sprites.push({k:'streak',a:mix(a,b,u0),p:mix(a,b,u1),w:w*(.4+.6*k),c:[1,.78,.5,a1*k*1.5]})}};
   if(q<0&&q>-.3)trail(V(p0,FW,-LAC*70),cp,LAC*.2,.9);else if(q>=0&&q<2)trail(V(p0,FW,-LAC*60),V(cp,FW,-LAC*.5),LAC*.16,.8*Math.exp(-q*4));
   if(q>-.3&&q<3.5){const al=q<0?1:Math.exp(-q*1.9),gr=q<0?1:1+.4*(1-Math.exp(-q*3)),st=coscoSt(t);(sc.walls=sc.walls||[]).push({at:cp,rad:[OWN[0]*gr,OWN[1]*gr,OWN[2]*gr*Math.max(1,st*.8)],col:[1,.55,.18],al:al*.85})}}
  // running lights: red to port, green to starboard, white strobes on the dome and the nacelles
  if(t>=DROP){const strobe=(t*1.1)%1<.07?1:0,nav=[[[-132.5,38.5,127],[1,.15,.1],.9],[[132.5,38.5,127],[.15,1,.3],.9],[[-3.5,79,130],[1,1,1],strobe*2.4],[[-95,70,-262.5],[1,1,1],strobe*2],[[88,72,-253.5],[1,1,1],strobe*2]];
   for(const[l,c,i]of nav){if(i<=0)continue;const P=V(cp,l);sc.sprites.push({k:'glow',p:P,s:3.2,c:[...c,i]},{k:'flare',p:P,s:.9,ar:7,c:[...c,i*.4]})}}
  // the sun, far off: a glow and a lens streak, hidden when a hull passes in front of it
  sc.sprites.push({k:'glow',p:V(cam0.eye,SUN,4000),s:260,c:[1,.92,.8,.55]},{k:'flare',p:V(cam0.eye,SUN,4000),s:60,ar:16,c:[1,.85,.7,.5]});
  // emitter mouth while the beam runs
  for(const[b,E,k]of[[b1,E1(t),1],[b2,E2(t),2]]){if(!b)continue;const ax=nor(sub(b.B,E)),ip=1+1.5*Math.exp(-b.age*2.5);const c=b.col,hd=t>REL?b.head:1;
   sc.sprites.push({k:'glow',p:V(E,ax,.4),s:3.2*ip*hd,c:[...mix(c,[1,1,1],.35),.9*hd]},{k:'flare',p:V(E,ax,.4),s:.8*ip*hd,ar:10,c:[...c,.7*hd]});sc.lamps.push({p:V(E,ax,2),r:7,c,i:4*hd});
   // the moment it lands: a flash, a shock ring, sparks off her hull
   const la=b.age-.42;if(la>0&&la<2.2){const n=nor(sub(E,b.B));sc.sprites.push({k:'glow',p:V(b.B,n,1),s:4+la*10,c:[...mix(c,[1,1,1],.5),1.6*Math.exp(-la*3.5)]},{k:'wave',p:V(b.B,n,.6),s:2+la*38,n,c:[.6,.8,1,Math.exp(-la*1.7)]},{k:'ring',p:V(b.B,n,.5),s:1+la*24,n,c:[...c,1.4*Math.exp(-la*2.2)]});
    for(let i=0;i<18;i++){const d=nor(V(n,[hs(i*3+k)-.5,hs(i*7+k)-.5,hs(i*11+k)-.5],1.6)),q=la*(14+hs(i)*26);const p=V(b.B,d,q);sc.sprites.push({k:'streak',a:V(p,d,-2-q*.15),p,w:.09,c:[1,.85,.6,2.2*Math.exp(-la*1.6)]})}}
   if(t<REL&&b.age>.5){const gp=b.B;sc.sprites.push({k:'glow',p:V(gp,nor(sub(E,gp)),.8),s:3,c:[...c,.16+.06*Math.sin(t*9)]});sc.lamps.push({p:V(gp,nor(sub(E,gp)),3),r:9,c,i:2})}
   if(t>REL&&t<REL+1.4){const q=t-REL;sc.sprites.push({k:'glow',p:V(E,ax,.4),s:3+q*10,c:[.6,.8,1,1.6*Math.exp(-q*3)]},{k:'wave',p:V(E,ax,.5),s:2+q*30,n:ax,c:[.6,.8,1,Math.exp(-q*2)]})}}
  // her engine: the surge burns white-orange out of her stern, straight at the Cosco's bow
  const fw2=R2[2];if(T>0){const k=T/2.5;for(const e of ENG){const p=V(sp,qr(sq,sub(e,SMID)));const tail=V(p,fw2,-(10+k*30));
    sc.sprites.push({k:'glow',p:V(p,fw2,-1),s:3+k*4,c:[1,.62,.3,2.2*k]},{k:'streak',a:tail,p:V(p,fw2,-.5),w:1.6+k*1.6,c:[1,.5,.18,1.4*k]},{k:'streak',a:V(p,fw2,-(6+k*12)),p:V(p,fw2,-.5),w:.7,c:[1,.85,.6,2*k]});
    for(let i=0;i<3;i++){const q=((t*1.6+i/3+e[0]*.1)%1);sc.sprites.push({k:'smoke',p:V(V(p,fw2,-(6+q*40)),[0,q*4,0]),s:1.5+q*5,c:[.07,.05,.04,(1-q)*.4*k]})}}
   sc.lamps.push({p:V(sp,qr(sq,sub([20,5,-10],SMID))),r:22,c:[1,.55,.25],i:3.5*k})}
  // her wounds: sparks and venting gas
  for(let i=0;i<DMG.length;i++){const d=DMG[i];const wp=V(sp,qr(sq,sub(d.p,SMID)));const n=nor(qr(sq,[i===1?1:-1,.6,i===2?.5:-.3]));
   for(let j=0;j<6;j++){const ph=(t*(.8+j*.13)+hs(i*9+j))%1,id=Math.floor(t*(.8+j*.13)+hs(i*9+j));if(hs(id*13+i*3+j)<.45)continue;const dd=nor(V(n,[hs(id+j)-.5,hs(id*2+j)-.5,hs(id*3+j)-.5],1.4)),q=ph*(9+hs(id)*12);const p=V(wp,dd,q);sc.sprites.push({k:'streak',a:V(p,dd,-1.4),p,w:.08,c:[1,.7,.35,2.4*(1-ph)]})}
   for(let j=0;j<3;j++){const ph=(t*.35+j/3+i*.2)%1;sc.sprites.push({k:'smoke',p:V(wp,n,1+ph*12),s:.8+ph*4,c:[.05,.05,.05,(1-ph)*.4]})}
   sc.lamps.push({p:V(wp,n,2),r:5,c:[1,.45,.15],i:2.5*(.6+.4*Math.sin(t*13+i))})}
  // the camera, with hand shake from strain, the surge and each latch
  const chg=t>=ENG1&&t<T1?((t-ENG1)/(T1-ENG1))**2*.6:0;const shk=chg+(()=>{const q=t-DROP;return q<0?(q>-1.4?.22*ez(-1.4,0,q)**2:0):q<3?1.5*Math.exp(-q*4.5)+.3*Math.exp(-q*1.6):0})()*.9+(t>T1?Math.exp(-(t-T1)*6)*1.2:0)+(sh.name==='alarm'?.6:0)+(t>SNAP?Math.exp(-(t-SNAP)*3)*1.6:0)+strain*.5+(T>0?.25*T/2.5:0)+Math.exp(-Math.max(0,t-T1-.42)*4)*(t>T1+.42?1.2:0)+(t>T2+.42?Math.exp(-(t-T2-.42)*4)*.8:0);
  const room=!!cam0.room;const amp=shk*(room?.03:.012)*len(sub(cam0.at,cam0.eye));const j=[jolt(t,1)*amp*.6+wob(t*2,1)*amp*.25,jolt(t,2)*amp*.6+wob(t*2,2)*amp*.25,jolt(t,5)*amp*.2];
  const cam={eye:V(cam0.eye,j,.4),at:V(cam0.at,j),fov:cam0.fov,up:nor([Math.sin(cam0.roll||0),1,0]),near:room?.15:(t>DROP-.4&&t<DROP+2.2?4:1.5),far:t>DROP-.4&&t<DROP+2.2?60000:12000};sc.cam=cam;
  const alarm=sh.name==='alarm'?1:0;if(room){const L=bridge(t,alarm,sh.name==='bridge'&&t>15?1:0).concat(cubesExtra);sc.cubes=cubes(t,L);const e=V(cp,BR_EYE);sc.lamps.push({p:V(e,[-2.9,-.1,3.6]),r:1.4,c:[.25,.5,1],i:1.1},{p:V(e,[2.9,-.1,3.6]),r:1.4,c:alarm&&Math.floor(t*2.4)%2===0?[1,.2,.1]:[.25,.5,1],i:1.1});if(alarm)sc.lamps.push({p:V(e,[0,2,1.5]),r:5,c:[1,.15,.08],i:Math.floor(t*2.4)%2===0?6:.6})}
  else sc.cubes=cubes(t,cubesExtra);
  // the picture: fade in and out, a flash when each beam lands, shimmer, colour that warms under strain
  const f1=(t>T1+.42?Math.exp(-(t-T1-.42)*10)*.1:0)+(t>SNAP?Math.exp(-(t-SNAP)*9)*.12:0),f2=t>T2+.42?Math.exp(-(t-T2-.42)*10)*.07:0,fr=t>REL?Math.exp(-(t-REL)*8)*.06:0;
  sc.post={ex:room?1.1:.92,th:1.6,flash:f1+f2+fr,fcol:t>SNAP&&t<T2?[1,.7,.45]:[.55,.75,1],fade:ez(0,1.2,t)*(1-ez(END-1.4,END,t)),shim:1,bloom:1.05,sat:1.06,tint:mix([1,1,1],[1.06,.97,.9],strain),grain:.028,ca:.0016+strain*.002};
  return sc}
return{ENG1,DROP,VIEWS,get view(){return VIEW},setView(v){if(VIEWS[v])VIEW=v},_dbg:()=>{const t=T2+.6;return{ga:gripL('b'),E:E1(t),S:strakeAt(t),W:toWorld(gripL('b'),t),Wc:toWorld(gripL('c'),t),E2:E2(t),q:strakeQ(t),len:len(sub(toWorld(gripL('b'),t),E1(t))),len2:len(sub(toWorld(gripL('c'),t),E2(t))),la:len(sub(toWorld(gripL('a'),T1+.5),E1(T1+.5)))}},load,scene,hud,END,strainAt,SHOTS:SH,T1,T2,REL,SNAP,PEAK,thrust,sim,shotAt,
 // sound cues: [time, name, options]
 cues(){return[[0,'bed',{}],[DROP-1.6,'warpout',{at:DROP}],[12.9,'beep',{n:2}],[15.0,'lock',{}],[ENG1,'engage',{}],[ENG1,'charge',{to:T1}],[T1,'fire',{}],[T1+.42,'latch',{}],[T1+.42,'hum',{until:SNAP,k:1}],
  [30.3,'cough',{}],[30.95,'surge',{until:36.1}],[31.3,'groan',{until:SNAP}],[SNAP,'snap',{}],[SNAP+.12,'alarm',{until:T2}],[T2-QUICK,'engage',{}],[T2-QUICK,'charge',{to:T2,fast:1}],[T2,'fire',{pan:-.3}],[T2+.03,'fire',{pan:.3}],[T2+.42,'latch',{}],
  [T2+.42,'hum',{until:REL,k:1}],[T2+.45,'hum',{until:REL,k:2}],[35,'sputter',{}],[H6.w||40,'warn',{}],[H6.d||41,'warn',{hot:1}],[T2+1,'groan',{until:PEAK.t,soft:1}],[46.2,'reel',{until:53.2}],[53.4,'tow',{until:60.5}],[REL,'release',{}],[62,'lamps',{}],[64.4,'end',{}]]}};
})();
