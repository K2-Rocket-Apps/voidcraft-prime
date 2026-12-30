// tb-grav.js: the Graviton emitter (built in Blender, loaded as a 3D model) for the tractor films. Four clamp arms lie folded over a
// black mirror mass; on boot they swing up round it, a containment field swells into a bubble like the Warp movie's, and an accretion
// ring spins up. Strain warps the field amber. The films call GRAV.draw at each emitter; with GRAV.on false they draw the classic armour.
'use strict';
const GRAV=(()=>{
const V=(a,b,k=1)=>[a[0]+b[0]*k,a[1]+b[1]*k,a[2]+b[2]*k],sub=(a,b)=>[a[0]-b[0],a[1]-b[1],a[2]-b[2]],mul=(a,k)=>[a[0]*k,a[1]*k,a[2]*k],dot=(a,b)=>a[0]*b[0]+a[1]*b[1]+a[2]*b[2],
 crs=(a,b)=>[a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]],len=a=>Math.hypot(a[0],a[1],a[2]),nor=a=>{const l=len(a)||1;return[a[0]/l,a[1]/l,a[2]/l]},mix=(a,b,k)=>a.map((x,i)=>x+(b[i]-x)*k),
 cl=(x,a=0,b=1)=>Math.min(b,Math.max(a,x)),ez=(a,b,x)=>{const t=cl((x-a)/(b-a));return t*t*(3-2*t)},hs=n=>{const x=Math.sin(n*127.1+311.7)*43758.5453;return x-Math.floor(x)},
 qa=(ax,an)=>{const s=Math.sin(an/2),n=nor(ax);return[n[0]*s,n[1]*s,n[2]*s,Math.cos(an/2)]},qm=(a,b)=>[a[3]*b[0]+a[0]*b[3]+a[1]*b[2]-a[2]*b[1],a[3]*b[1]-a[0]*b[2]+a[1]*b[3]+a[2]*b[0],a[3]*b[2]+a[0]*b[1]-a[1]*b[0]+a[2]*b[3],a[3]*b[3]-a[0]*b[0]-a[1]*b[1]-a[2]*b[2]],
 qr=(q,v)=>{const u=[q[0],q[1],q[2]],c1=crs(u,v),c2=crs(u,V(c1,v,q[3]));return V(v,c2,2)};
const UP=[0,1,0],RED=[1,.25,.12],L1=.21,L2=.2;
let on=true,loaded=false;
function load(){if(typeof TBG==='undefined'||!TBG.glb)return;fetch('models/graviton.glb').then(r=>{if(!r.ok)throw new Error(r.status);return r.arrayBuffer()}).then(b=>{TBG.glb('graviton',b);loaded=true}).catch(e=>console.warn('Graviton model did not load',e))}
// o: {open: boot 0..1, c: charge 0..1, beam: holding, strain 0..1, trip: seconds since a trip or -1, t, k: size in metres per emitter unit}
function draw(sc,E,fw,o){if(!loaded)return false;const k=o.k||4,t=o.t,X=nor(Math.abs(fw[0])>.9?[0,1,0]:crs(UP,fw).map(x=>-x)),Y=fw,Z=crs(X,Y);
  const W=v=>[X[0]*v[0]+Y[0]*v[1]+Z[0]*v[2],X[1]*v[0]+Y[1]*v[1]+Z[1]*v[2],X[2]*v[0]+Y[2]*v[1]+Z[2]*v[2]],P=v=>V(E,W(v),k);
  sc.meshes=sc.meshes||[];const M=(id,p,ax,ay,az,g,tc,s=[1,1,1])=>{const a=mul(W(ax),s[0]*k),b=mul(W(ay),s[1]*k),c=mul(W(az),s[2]*k),q=P(p);sc.meshes.push({id,g,tc,m:new Float32Array([...a,0,...b,0,...c,0,...q,1])})};
  const MQ=(id,p,q,g,tc,s)=>M(id,p,qr(q,[1,0,0]),qr(q,[0,1,0]),qr(q,[0,0,1]),g,tc,s);
  const MLen=(id,A,B,L0,g,tc)=>{const v=sub(B,A),l=len(v),d=mul(v,1/(l||1));let x=crs(UP,d);x=len(x)<1e-4?[1,0,0]:nor(x);M(id,A,x,d,crs(x,d),g,tc,[1,l/L0,1])};
  const dep=cl(o.open),trip=o.trip>=0,tq=trip?o.trip:9,busy=o.beam||(o.c>0&&o.c<1),lens=trip?0:(.25+(o.c>0&&!o.beam?o.c*o.c*2.4:0)+(o.beam?1:0));
  const unl=ez(0,.25,dep),arm=ez(.15,.55,dep),bub=ez(.4,.8,dep),disk=ez(.55,.9,dep),core=ez(.6,1,dep),hot=cl(o.heat||0);
  const FC=trip?RED:mix([.42,.72,1],[1,.55,.2],cl((o.strain||0)*.9+hot*.4)),Cg=[0,.34+.1*core,0];
  M('E_body',[0,0,0],[1,0,0],[0,1,0],[0,0,1],(.25+.6*unl),FC);
  const tips=[];
  for(const[x,z]of[[1,1],[1,-1],[-1,1],[-1,-1]]){const H=[x*.39,.22,z*.39],out=nor([x,0,z]),T0=[x*.07,.34,z*.07],T1=V(Cg,nor([x,.45,z]),.4+(trip?.1*Math.exp(-tq*2):0)),T=mix(T0,T1,arm),Eb=V(V(mix(H,T,.5),UP,.1+.06*arm),out,.04);
   const dT=nor(sub(Cg,T));MLen('E_upper',H,Eb,L1,.5,FC);MLen('E_fore',Eb,T,L2,(.3+lens*.7)*unl,FC);MLen('E_tip',T,V(T,dT,.07),.07,(.4+lens*1.4)*arm,FC);tips.push(P(V(T,dT,.04)))}
  const cq=qm(qa(UP,t*.6),qa([1,0,1],.955));MQ('E_core',Cg,cq,0);
  if(disk>0){const tl=qa([1,0,.3],.35+((o.strain||0)*.3*Math.sin(t*9))),R=.17+.03*bub,spd=o.c>0&&!o.beam?3+o.c*14:busy?5:1.2;MQ('E_disk',Cg,qm(tl,qa(UP,-t*spd)),(.5+lens*1.4)*disk*.6,null,[R/.17,disk,R/.17])}
  // the field: the Warp bubble's shader, flickering on, swelling, warping under strain, popping on a trip
  const pop=trip?Math.exp(-tq*9):0,wob=(o.strain||0)*.18,Rb=(.1+.2*bub)*(1+(o.c>0&&!o.beam?.04*Math.sin(t*(8+o.c*20))*o.c:0));
  const fl=dep<.82&&dep>.38?(.4+.6*(hs(Math.floor(t*30))>.35?1:0)):1,al=trip?pop*2.5:bub*fl*(.55+.45*Math.min(lens,1.3));
  const Cw=P(Cg);if(al>.01)(sc.walls=sc.walls||[]).push({at:Cw,rad:mul([Rb*(1+wob*Math.sin(t*17)),Rb*(1-wob*.6*Math.sin(t*17+1)),Rb*(1+wob*Math.cos(t*13))],k*(1+pop*.6)),col:FC,al});
  (sc.lamps=sc.lamps||[]).push({p:Cw,r:2.4*k,c:FC,i:(lens*1.1+.2)*k*.5*bub});
  // lightning from the clamp tips onto the field while it works
  if(busy&&bub>.5)for(let i=0;i<4;i++){const sd=Math.floor(t*(8+(o.c>0&&!o.beam?o.c*20:4)))+i*13+Math.floor(E[0]*7);if(hs(sd)>(o.c>0&&!o.beam?.25+.6*o.c:.18))continue;const A0=tips[i],end=V(Cw,nor(sub(A0,Cw)),Rb*k);let Pp=A0;
   for(let j=1;j<=4;j++){const Q=j<4?V(mix(Pp,end,1/(5-j)),[(hs(sd+j*3)-.5)*.05*k,(hs(sd+j*5)-.5)*.05*k,(hs(sd+j*7)-.5)*.05*k]):end;sc.sprites.push({k:'streak',a:Pp,p:Q,w:.008*k,c:[...mix(FC,[1,1,1],.4),2]});Pp=Q}}
  // charging: gravitons falling in on spiral paths, and a ripple across the field each beat
  if(o.c>0&&!o.beam&&o.c<1){const p=o.c,c=p*p,t0=o.t0||0;for(let i=0;i<20+Math.floor(36*p);i++){const life=1-p*.45,u=((t-t0)/life+hs(i*7.1))%1,id=Math.floor((t-t0)/life+hs(i*7.1)),d=W(nor([hs(id*3.3+i)-.5,hs(id*5.7+i)-.3,hs(id*9.1+i)-.5])),r=(.7*(1-u)*(1-u)+Rb)*k;
    sc.sprites.push({k:'glow',p:V(Cw,d,r),s:(.018+.02*u)*k,c:[.6,.82,1,(.4+u*1.3)*ez(0,.08,p)]})}
   sc.sprites.push({k:'glow',p:Cw,s:(Rb*1.4+c*.3)*k,c:[.45,.7,1,(.3+c*1.6)*.25]})}
  return{ep:V(Cw,fw,Rb*k),cg:Cw}}
return{load,draw,get on(){return on},set on(v){on=!!v},get loaded(){return loaded}};
})();
