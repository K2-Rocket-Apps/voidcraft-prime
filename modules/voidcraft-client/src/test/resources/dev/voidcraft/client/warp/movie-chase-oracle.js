// Runs the Movie's own staging code (movie.js) and writes what it gives, for ChaseRoadTest and ChaseShotsTest:
//   node movie-chase-oracle.js .../movie.js movie-chase.csv
// P, drive, cast, ship, time, her middle, her way, stretch, glow, strain, her right, her bow
// S, drive, cast, angle, time, where, the eye, what it looks at, roll, zoom
// To 25 s: from 25.5 the mod settles her where she really flies, which the Movie does not do.
const fs=require('fs');const src=fs.readFileSync(process.argv[2],'utf8').split('\n');
const cut=(a,b)=>src.slice(a-1,b).join('\n');
const i0=src.findIndex(l=>l.startsWith('const V=(a,b,k=1)'))+1,i1=src.findIndex(l=>l.startsWith('function arm()'));
const s0=src.findIndex(l=>l.startsWith('const DIR='))+1,s1=src.findIndex(l=>l.startsWith('function inInv('));
const head=src.slice(7,13).join('\n').replace(/const \$=.*$/m,'const calm=true;');
const code=head+'\n'+cut(i0,i1)+'\n'+cut(s0,s1)+`

return{set(k,b,a){kind=k;story='inv';END=29;ang='auto';rip=true;view='all';N=a.length;B={size:b,n:1};A=a.map(s=>({size:s,n:1}));if(k==='n')stageInv();else stageJoin()},
 world:(t,v)=>kind==='n'?worldInv(t,v):worldJoin(t,v),shot:(t,w,g)=>{ang=g;const o=kind==='n'?shotInv(t,w):shotJoin(t,w);ang='auto';return o}}`;
let made;try{made=new Function(code)()}catch(e){
 // names the cut already holds
 const m=/Identifier '(\w+)'/.exec(e.message);console.error(e.message);process.exit(1)}
const out=[],r=v=>+v.toFixed(5),E=[26,14,64],C=[60,74,400],S=[9,6,14],T=[90,40,300];
const casts=[[E,[E]],[E,[E,E,E,E,E]],[C,[E,E,S]],[E,[T,E]]];
for(const k of['n','t','m'])casts.forEach(([b,a],c)=>{made.set(k,b,a);
 for(let t=0;t<=25.001;t+=.5){const w=made.world(t,'them');w.all.forEach((o,n)=>out.push(['P',k,c,n,r(t),...o.pos.map(r),...o.tan.map(r),r(o.st),r(o.glow||1),r(o.strain),...o.ax[0].map(r),...o.ax[2].map(r)].join()));
  if(t%1===0)for(const g of['auto','front','side','behind','above']){const v=made.world(t,'out');if(g!=='auto'&&k==='t')v.env='in';const o=made.shot(t,v,g);out.push(['S',k,c,g,r(t),v.env,...o.eye.map(r),...o.at.map(r),r(o.roll||0),r(o.z||1)].join())}}});
fs.writeFileSync(process.argv[3],out.join('\n')+'\n');console.log(out.length,'rows')
