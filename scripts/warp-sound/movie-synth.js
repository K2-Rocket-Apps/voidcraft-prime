function score(){const S={soak:[],boom:[],zip:[],rise:[],drone:[-9,-8],groan:null,alarm:null,shots:!trip(),pad:[0,0],near:()=>0};
  if(fw==='lost'){const g=GONE;S.shots=false;S.rise.push([0,g,70,260,.9]);S.zip.push([g,1,1]);S.boom.push([g,.5]);if(kind==='t'){S.drone=[-1,g];S.boom.push([1.7,.5])}if(kind==='m')S.soak.push([.5,.8,2,0]);S.near=t=>.5*(1-ez(g,g+1,t));return S}
  if(trip()){for(let n=0;n<N;n++){const v=n?.5:1;if(kind==='t'){S.boom.push([D+dd(n),n?.3:1])}else{S.zip.push([J+dj(n),v,1],[D+dd(n),v,-1]);S.boom.push([J+dj(n),.55*v],[D+dd(n),.62*v])}}
    if(kind==='t'){S.boom.push([J-3.3,.6],[J+.05,.8],[D-1.5,.6]);S.drone=[J-.2,D];S.rise.push([J-3.4,J,55,170,.8],[D-3,D,60,210,1])}else S.rise.push([J-3.1,J,58,220,.9],[D-1.6,D,60,130,.5]);
    if(kind==='m'){S.rise.push([12.5,16.8,60,150,.7]);S.boom.push([16.8,.6],[28,.35])}S.pad=[D+1,END];S.near=t=>t>J&&t<D?.75:.2}
  else if(kind==='t'){S.drone=[-1,END];S.boom.push([TOUCH,.45],[RIP,.9],[shutT()+1.1,.3]);S.rise.push([TOUCH,RIP,50,190,.75]);for(let n=0;n<N;n++)S.soak.push([RIP+.1+joinD(n),n?.6:.9,1.3,1]);S.groan=[TOUCH+.3,RIP];S.alarm=TOUCH+1;S.near=t=>.3+.3*bump(t,TOUCH,RIP,RIP+1,IN)}
  else if(kind==='m'){for(let n=0;n<N;n++)S.soak.push([mT(n)-.6,n?.55:1,4.6,0]);S.boom.push([mT(0)+2.5,.28]);S.alarm=RIP+.1;S.pad=[IN,END];S.near=t=>.5}
  else{S.rise.push([5,RIP,60,rip?290:150,1]);if(rip){S.boom.push([RIP,1.1]);if(kind==='n')for(let n=1;n<N;n++)S.boom.push([RIP+OFF[n][3],.6]);S.groan=[TOUCH,RIP]}else S.boom.push([RIP,.35]);S.alarm=RIP+.35;S.pad=[RIP+1.5,END];S.near=t=>.5+.4*ez(5,TOUCH,t)*(1-ez(RIP+1,IN,t))}
  return S}
function* synth(){arm();const S=score(),LV=N>1?.7:1,n=Math.ceil((END+.6)*SR),M=new Float32Array(n),I=new Float32Array(n),TP=2*Math.PI;let b1=0,b2=0,b3=0,b4=0,p3=0,pd=0,seed=7;const pr=S.rise.map(()=>0),pb=S.boom.map(()=>0),pz=S.zip.map(()=>0),ps=S.soak.map(()=>0),rnd=()=>{seed=seed*16807%2147483647;return seed/1073741823.5-1};
  for(let i=0;i<n;i++){const t=i/SR,w=rnd();b1+=(w-b1)*.012;b2+=(b1-b2)*.02;b3+=(w-b3)*.25;const nr=S.near(t),dr=ez(S.drone[0],S.drone[0]+.8,t)*(1-ez(S.drone[1]-.1,S.drone[1]+.5,t));
    let v=b2*4.5*(.45+.6*nr)+(Math.sin(t*TP*49)*.09+Math.sin(t*TP*49.6)*.09+Math.sin(t*TP*73.5)*.05*(1+Math.sin(t*1.1)))*(.7+.4*nr);
    if(dr>0){pd+=(62+9*Math.sin(t*.9)+5*Math.sin(t*2.3))/SR;b4+=(w-b4)*(.05+.04*Math.sin(t*1.7));v+=dr*(Math.sin(pd*TP)*.15+Math.sin(pd*TP*1.503+Math.sin(t*3.1)*2)*.10+Math.sin(pd*TP*4.02+Math.sin(t*5.7)*3)*.045+b4*.55*(.7+.3*Math.sin(t*4.4))+b1*.9)}
    for(let k=0;k<S.rise.length;k++){const[a,b,f0,f1,g]=S.rise[k];if(t<a||t>b+.1)continue;const x=(t-a)/(b-a),e=ez(0,.5,x)*(1-ez(b-.04,b+.08,t))*g;pr[k]+=(f0+(f1-f0)*x*x)/SR;v+=(Math.sin(pr[k]*TP)*.11+Math.sin(pr[k]*TP*1.505)*.055)*e*(1+.25*x*Math.sin(t*50))+b3*.13*e*x*x}
    for(let k=0;k<S.boom.length;k++){const[a,g]=S.boom[k],x=t-a;if(x<0||x>5)continue;const e=Math.exp(-x*1.5);pb[k]+=(28+75*Math.exp(-x*3))/SR;v+=g*(Math.sin(pb[k]*TP)*.72*e+b3*.5*Math.exp(-x*6)+w*.11*Math.exp(-x*13)+b1*2.8*e)}
    for(let k=0;k<S.zip.length;k++){const[a,g,d]=S.zip[k],x=t-a;if(x<-.5||x>.9)continue;const u=d>0?x:-x,f=u<0?180+120*(u+.5):240*Math.pow(9,Math.min(1,u*2.4)),e=x<0?Math.pow((x+.5)*2,2):Math.exp(-x*5);pz[k]+=f/SR;v+=g*e*(Math.sin(pz[k]*TP)*.16+Math.sin(pz[k]*TP*1.498)*.09+(w-b3)*.09)}
    // a soft swell: something slides in. fast air for the tunnel, a slow bend upward for the stream
    for(let k=0;k<S.soak.length;k++){const[a,g,l,q]=S.soak[k],x=(t-a)/l;if(x<=0||x>=1)continue;const e=Math.sin(x*Math.PI)**2*g;ps[k]+=(q?300-190*x:130+85*x*x)/SR;v+=e*(Math.sin(ps[k]*TP)*(q?.05:.10)+Math.sin(ps[k]*TP*1.5)*(q?.02:.05)+(b3-b1)*(q?.30:.10))}
    const pad=ez(S.pad[0],S.pad[0]+2,t)*(1-ez(END-.8,END+.3,t));if(pad>0)v+=(Math.sin(t*TP*110)+Math.sin(t*TP*(trip()?138.6:130.8))+Math.sin(t*TP*164.8)*.7)*.028*pad;
    if(S.shots&&t>FIGHT)for(const[a,q]of SHOT){const x=t-a;if(x>0&&x<.3)v+=Math.sin(TP*(q?520:760)*(x-x*x*1.4))*.17*LV*Math.exp(-x*9);const y=x-FLY;if(y>0&&y<.8)v+=(b1*4.5+Math.sin(TP*55*y)*.35)*LV*Math.exp(-y*6)}
    M[i]=Math.tanh(v*1.1)*.8*ez(0,.6,t)*(1-ez(END-.3,END+.5,t));
    // only heard aboard the ship being hit: groans, then the alarm
    let c=0;if(S.groan){const st=bump(t,S.groan[0],S.groan[0]+.6,S.groan[1]-.1,S.groan[1]+.1);if(st>0){p3+=(58+16*Math.sin(t*2.1)+9*Math.sin(t*5.3))/SR;const g=Math.max(0,Math.sin(t*2.6))**2;c+=(Math.sin(p3*TP)+.5*Math.sin(p3*2*TP+Math.sin(t*37)))*.16*g*st}}
    if(S.alarm!==null){const al=t-S.alarm;if(al>0&&t<END-.4){const u=al%1.5,f=u<.5?587:440,g=u<1?Math.min(1,(u%.5)*30)*Math.min(1,(.5-u%.5)*12):0;c+=(Math.sin(TP*f*t)+.3*Math.sin(2*TP*f*t))*.085*g*(rip?1:.6)}}I[i]=c;
    if(i%5000===4999)yield}
  return[M,I]}
