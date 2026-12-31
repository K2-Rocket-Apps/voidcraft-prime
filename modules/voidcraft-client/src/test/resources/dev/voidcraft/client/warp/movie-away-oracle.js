// Runs the Movie's own staging code (movie.js) and writes what it gives, for ChaseAwayTest: how she gets away.
const fs=require('fs');const src=fs.readFileSync(process.argv[2],'utf8').split('\n');
const cut=(a,b)=>src.slice(a-1,b).join('\n');
const i0=src.findIndex(l=>l.startsWith('const V=(a,b,k=1)'))+1,i1=src.findIndex(l=>l.startsWith('function arm()'));
const s0=src.findIndex(l=>l.startsWith('const DIR='))+1,s1=src.findIndex(l=>l.startsWith('function inInv('));
const g0=src.findIndex(l=>l.startsWith('const GONE='))+1;
const head=src.slice(7,13).join('\n').replace(/const \$=.*$/m,'const calm=true;');
const code=head+'\n'+cut(i0,i1)+'\n'+cut(s0,s1)+'\n'+cut(g0,g0+3)+`

return{set(k,b,a){kind=k;story='inv';END=29;ang='auto';rip=true;view='all';N=a.length;B={size:b,n:1};A=a.map(s=>({size:s,n:1}));if(k==='n')stageInv();else stageJoin()},
 go:(q,g)=>{const t=7.6+q*.1,w=kind==='n'?worldInv(t,'out'):worldJoin(t,'out'),p0=w.all.map(o=>[...o.pos]),b0=[...w.bp];awayFrom(w,q);lq=q;ang=g;const o=shotLost(t,w);ang='auto';lq=null;return{L,La,w,p0,b0,o}}}`;
let made;try{made=new Function(code)()}catch(e){
 // names the cut already holds
 const m=/Identifier '(\w+)'/.exec(e.message);console.error(e.message);process.exit(1)}
const out=[],r=v=>+v.toFixed(5),E=[26,14,64],C=[60,74,400],S=[9,6,14],T=[90,40,300];
const casts=[[E,[E]],[E,[E,E,E,E,E]],[C,[E,E,S]],[E,[T,E]]];
for(const k of['n','t','m'])casts.forEach(([b,a],c)=>{made.set(k,b,a);for(let q=0;q<=4.6001;q+=.2)for(const g of['auto','front','side','behind','above']){const x=made.go(q,g);
 out.push([k,c,g,r(q),r(x.L),r(x.La),r(x.w.az),r(x.w.bst),x.w.gone?1:0,r(x.w.pos[2]-x.p0[0][2]),...x.w.pos.map(r),...x.w.bp.map(r),...x.o.eye.map(r),...x.o.at.map(r),r(x.o.roll)].join())}});
fs.writeFileSync(process.argv[3],out.join('\n')+'\n');console.log(out.length,'rows')
