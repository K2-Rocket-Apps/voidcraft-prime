// tb-sound.js: the film's whole soundtrack, made once from sums in an offline audio context, then played in step with the picture.
// Quiet on purpose: the loudest moment peaks well below the game's own combat sounds at the same volume.
'use strict';
const TBS=(()=>{
let SR=44100;
function noiseBuf(ctx,sec,brown){const n=Math.ceil(sec*SR),b=ctx.createBuffer(1,n,SR),d=b.getChannelData(0);let l=0,s=1;for(let i=0;i<n;i++){s=(s*16807)%2147483647;const w=s/1073741823.5-1;if(brown){l=(l+.02*w)/1.02;d[i]=l*3.5}else d[i]=w}return b}
function impulse(ctx,sec){const n=Math.ceil(sec*SR),b=ctx.createBuffer(2,n,SR);let s=3;for(let c=0;c<2;c++){const d=b.getChannelData(c);for(let i=0;i<n;i++){s=(s*16807)%2147483647;d[i]=(s/1073741823.5-1)*Math.pow(1-i/n,3.2)}}return b}
async function render(F,sr){SR=sr||44100;const END=F.END,ctx=new OfflineAudioContext(2,Math.ceil(END*SR),SR);
  const master=ctx.createGain();master.gain.value=.9;const comp=ctx.createDynamicsCompressor();comp.threshold.value=-20;comp.ratio.value=3;comp.attack.value=.01;comp.release.value=.3;comp.connect(master);master.connect(ctx.destination);
  const rev=ctx.createConvolver();rev.buffer=impulse(ctx,3.2);const rg=ctx.createGain();rg.gain.value=.32;rev.connect(rg);rg.connect(comp);
  const W=noiseBuf(ctx,4,false),B=noiseBuf(ctx,4,true);
  const out=(pan=0,wet=.3)=>{const g=ctx.createGain(),p=ctx.createStereoPanner();p.pan.value=pan;g.connect(p);p.connect(comp);const s=ctx.createGain();s.gain.value=wet;g.connect(s);s.connect(rev);return g};
  const env=(g,t0,a,h,r,peak)=>{g.gain.setValueAtTime(0,t0);g.gain.linearRampToValueAtTime(peak,t0+a);g.gain.setValueAtTime(peak,t0+a+h);g.gain.exponentialRampToValueAtTime(1e-4,t0+a+h+r);g.gain.setValueAtTime(0,t0+a+h+r+.01)};
  const osc=(type,f,t0,t1,dest)=>{const o=ctx.createOscillator();o.type=type;o.frequency.value=f;o.connect(dest);o.start(t0);o.stop(t1);return o};
  const nz=(buf,t0,t1,dest,rate=1)=>{const s=ctx.createBufferSource();s.buffer=buf;s.loop=true;s.playbackRate.value=rate;s.connect(dest);s.start(t0,Math.random()*2);s.stop(t1);return s};
  const filt=(type,f,q,dest)=>{const b=ctx.createBiquadFilter();b.type=type;b.frequency.value=f;b.Q.value=q;b.connect(dest);return b};
  const strain=t=>F.strainAt(t);
  const S={
   // the score: a low, slow chord under everything; darker under the strain, opening up at the end
   bed(){const g=out(0,.6);g.gain.setValueAtTime(0,0);g.gain.linearRampToValueAtTime(.09,4);g.gain.setValueAtTime(.09,29);g.gain.linearRampToValueAtTime(.13,33);g.gain.linearRampToValueAtTime(.08,44);g.gain.setValueAtTime(.08,58);g.gain.linearRampToValueAtTime(.12,64);g.gain.linearRampToValueAtTime(0,END);
    const lp=filt('lowpass',380,.4,g);lp.frequency.setValueAtTime(260,0);lp.frequency.linearRampToValueAtTime(520,33);lp.frequency.linearRampToValueAtTime(300,46);lp.frequency.linearRampToValueAtTime(900,65);
    const chord=(fs,t0,t1)=>fs.forEach((f,i)=>{for(const d of[-.12,.12]){const o=osc('sawtooth',f*(1+d/100),t0,t1+2,lp);const k=ctx.createGain();o.disconnect();o.connect(k);k.connect(lp);k.gain.setValueAtTime(0,t0);k.gain.linearRampToValueAtTime(.5/fs.length,t0+2);k.gain.setValueAtTime(.5/fs.length,t1);k.gain.linearRampToValueAtTime(0,t1+2)}});
    chord([73.42,110,146.8,174.6],0,30.5);chord([69.3,103.8,138.6,164.8],30.5,46);chord([73.42,110,146.8,185],46,END-1);
    const r=nz(B,0,END,filt('lowpass',120,.7,g),.5);},
   // the Warp movie's drop out of warp (Voidcraft bridge, normal warp), sample for sample: the rise before it, the falling zip, the boom
   warpout(o){const t0=this._t,D=o.at,a=D-1.6,end=D+5,n=Math.ceil((end-a)*SR),buf=ctx.createBuffer(1,n,SR),d=buf.getChannelData(0),TP=2*Math.PI;let b1=0,b3=0,pr=0,pz=0,pb=0,seed=7;const rnd=()=>{seed=seed*16807%2147483647;return seed/1073741823.5-1};
    const ez=(a,b,v)=>{v=Math.max(0,Math.min(1,(v-a)/(b-a)));return v*v*(3-2*v)};
    for(let i=0;i<n;i++){const t=a+i/SR,w=rnd();b1+=(w-b1)*.012;b3+=(w-b3)*.25;let v=0;
     if(t<=D+.1){const x=(t-a)/(D-a),e=ez(0,.5,x)*(1-ez(D-.04,D+.08,t))*.5;pr+=(60+70*x*x)/SR;v+=(Math.sin(pr*TP)*.11+Math.sin(pr*TP*1.505)*.055)*e*(1+.25*x*Math.sin(t*50))+b3*.13*e*x*x}
     {const x=t-D;if(x>-.5&&x<.9){const u=-x,f=u<0?180+120*(u+.5):240*Math.pow(9,Math.min(1,u*2.4)),e=x<0?Math.pow((x+.5)*2,2):Math.exp(-x*5);pz+=f/SR;v+=e*(Math.sin(pz*TP)*.16+Math.sin(pz*TP*1.498)*.09+(w-b3)*.09)}}
     {const x=t-D;if(x>0&&x<5){const e=Math.exp(-x*1.5);pb+=(28+75*Math.exp(-x*3))/SR;v+=.62*(Math.sin(pb*TP)*.72*e+(b3*.5*Math.exp(-x*6)+w*.11*Math.exp(-x*13))+b1*2.8*e)}}
     d[i]=Math.tanh(v*1.1)*.8}
    const src=ctx.createBufferSource();src.buffer=buf;const g=out(0,.25);g.gain.value=.5;src.connect(g);src.start(t0)},
   drop(){const t0=this._t,g=out(0,.5);g.gain.setValueAtTime(.0001,t0);g.gain.exponentialRampToValueAtTime(.14,t0+.5);g.gain.exponentialRampToValueAtTime(1e-4,t0+1.6);const bp=filt('bandpass',400,1.2,g);bp.frequency.setValueAtTime(200,t0);bp.frequency.exponentialRampToValueAtTime(3200,t0+.5);bp.frequency.exponentialRampToValueAtTime(300,t0+1.5);nz(W,t0,t0+1.8,bp);
    const b=out(0,.5);env(b,t0+.5,.005,.2,2.4,.3);const o=osc('sine',60,t0+.5,t0+3.2,b);o.frequency.setValueAtTime(90,t0+.5);o.frequency.exponentialRampToValueAtTime(28,t0+2.6);
    [261.6,392,523.3].forEach((f,i)=>{const k=out(i?.3*(i-1.5):0,.8);env(k,t0+.55,.01,.3,2.4,.03);osc('sine',f,t0+.55,t0+3.5,k)})},
   arrive(){const t0=this._t,g=out(0,.4);env(g,t0,1.5,1.5,3,.24);const o=osc('sine',52,t0,t0+7,g);o.frequency.setValueAtTime(58,t0);o.frequency.exponentialRampToValueAtTime(40,t0+5.5);nz(B,t0,t0+7,filt('lowpass',240,.6,g));},
   engage(){const t0=this._t;for(const d of[0,.16]){const g=out(0,.35);env(g,t0+d,.002,.03,.35,.09);nz(W,t0+d,t0+d+.4,filt('bandpass',d?480:260,6,g));const s=out(0,.3);env(s,t0+d,.002,.02,.25,.12);osc('sine',d?70:55,t0+d,t0+d+.3,s)}},
   charge(o){const t0=this._t,t1=o.to,d=t1-t0,g=out(-.1,.35),pk=o.fast?.06:.055;g.gain.setValueAtTime(0,t0);g.gain.linearRampToValueAtTime(pk*.4,t0+d*.3);g.gain.linearRampToValueAtTime(pk,t1-.12);g.gain.linearRampToValueAtTime(pk*.3,t1-.02);g.gain.linearRampToValueAtTime(0,t1+.05);
    const bp=filt('bandpass',600,3,g);const a=osc('sawtooth',110,t0,t1+.1,bp),a2=osc('sawtooth',110*1.5,t0,t1+.1,bp);a.frequency.setValueAtTime(110,t0);a.frequency.exponentialRampToValueAtTime(o.fast?900:780,t1);a2.frequency.setValueAtTime(165,t0);a2.frequency.exponentialRampToValueAtTime(o.fast?1350:1170,t1);bp.frequency.setValueAtTime(350,t0);bp.frequency.exponentialRampToValueAtTime(3000,t1);
    const b=osc('sine',220,t0,t1+.1,g);b.frequency.setValueAtTime(220,t0);b.frequency.exponentialRampToValueAtTime(1760,t1);
    // a sub swell under it, and a pulse that speeds up with the picture's
    const sw=out(0,.2);sw.gain.setValueAtTime(0,t0);sw.gain.linearRampToValueAtTime(.07,t1-.1);sw.gain.linearRampToValueAtTime(0,t1+.02);const so=osc('sine',38,t0,t1+.1,sw);so.frequency.linearRampToValueAtTime(62,t1);
    let tt=t0;while(tt<t1-.05){const p=(tt-t0)/d;const k=out(0,.25);env(k,tt,.003,.02,.12,.04+.05*p);osc('sine',90+p*60,tt,tt+.18,k);tt+=1/((2+7*p*.5)*(1+p))}
    // the pull-in just before it fires: everything drops away for a moment
    const r=out(0,.6);r.gain.value=0;r.gain.setValueAtTime(.0001,t1-.35);r.gain.exponentialRampToValueAtTime(.04,t1-.02);r.gain.linearRampToValueAtTime(0,t1);nz(W,t1-.35,t1+.05,filt('highpass',1200,.7,r));
    for(let i=0;i<Math.floor(d*12);i++){const tc=t0+d*(i/(d*12))**.7,c=out((Math.random()-.5)*.8,.2);env(c,tc,.002,.01,.05,.025*(.3+.7*(tc-t0)/d));nz(W,tc,tc+.08,filt('highpass',3000,.7,c))}},
   beep(o){for(let i=0;i<o.n;i++){const t0=this._t+i*.24,g=out(0,.15);env(g,t0,.005,.06,.08,.045);osc('sine',1320,t0,t0+.2,g)}},
   lock(){const t0=this._t;[[880,0],[1318.5,.11]].forEach(([f,d])=>{const g=out(0,.3);env(g,t0+d,.004,.12,.4,.05);osc('sine',f,t0+d,t0+d+.6,g);osc('triangle',f*2,t0+d,t0+d+.6,(()=>{const k=ctx.createGain();k.gain.value=.15;k.connect(g);return k})())})},
   fire(o){const t0=this._t,pn=o.pan||0,g=out(pn,.35);env(g,t0,.01,.15,1.6,.3);const so=osc('sine',90,t0,t0+2,g);so.frequency.setValueAtTime(110,t0);so.frequency.exponentialRampToValueAtTime(38,t0+1.4);
    const w=out(pn,.5);env(w,t0,.02,.2,.7,.16);const bp=filt('bandpass',500,.9,w);bp.frequency.setValueAtTime(300,t0);bp.frequency.exponentialRampToValueAtTime(2600,t0+.42);nz(W,t0,t0+1.2,bp);
    const z=out(.15,.4);env(z,t0,.005,.3,.5,.05);const zo=osc('sawtooth',2200,t0,t0+1,filt('lowpass',3000,1,z));zo.frequency.setValueAtTime(2400,t0);zo.frequency.exponentialRampToValueAtTime(520,t0+.6)},
   latch(){const t0=this._t;const g=out(0,.45);env(g,t0,.003,.05,1.4,.22);const s=osc('sine',62,t0,t0+1.6,g);s.frequency.setValueAtTime(80,t0);s.frequency.exponentialRampToValueAtTime(42,t0+.6);
    [211,467,893,1337,2011].forEach((f,i)=>{const k=out((i%2?.3:-.3),.5);env(k,t0,.002,.02,.9-i*.12,.05/(1+i*.4));nz(W,t0,t0+1.2,filt('bandpass',f,38,k))});
    const n=out(0,.3);env(n,t0,.002,.03,.25,.12);nz(W,t0,t0+.35,filt('lowpass',1800,.7,n))},
   hum(o){const t0=this._t,t1=o.until,k=o.k,g=out(k===1?-.15:.15,.35),base=k===1?98:146.8;g.gain.setValueAtTime(0,t0);g.gain.linearRampToValueAtTime(.075,t0+.6);g.gain.setValueAtTime(.075,t1-.05);g.gain.linearRampToValueAtTime(0,t1+.5);
    const lp=filt('lowpass',700,1.2,g);const a=osc('sawtooth',base,t0,t1+.6,lp),b=osc('sawtooth',base*1.006,t0,t1+.6,lp),c=osc('sine',base*2,t0,t1+.6,lp);
    for(let t=t0;t<t1;t+=.1){const s=strain(t);a.frequency.setValueAtTime(base*(1-s*.1+Math.sin(t*17)*s*.02),t);b.frequency.setValueAtTime(base*1.006*(1-s*.1),t);lp.frequency.setValueAtTime(600+s*1400,t)}
    const am=ctx.createGain();am.gain.value=0;const ao=osc('sine',k===1?3.1:2.3,t0,t1,am);am.connect(g.gain);am.gain.value=.012;
    const sh=out(0,.3);sh.gain.setValueAtTime(0,t0);sh.gain.linearRampToValueAtTime(.02,t0+1);sh.gain.setValueAtTime(.02,t1-.1);sh.gain.linearRampToValueAtTime(0,t1+.3);nz(W,t0,t1+.4,filt('bandpass',k===1?3200:4100,2.5,sh))},
   snap(){const t0=this._t;const g=out(0,.5);env(g,t0,.001,.04,1.8,.32);nz(W,t0,t0+2,filt('lowpass',5000,.6,g));
    const b=out(0,.4);env(b,t0,.002,.1,1.5,.3);const o=osc('sine',70,t0,t0+1.8,b);o.frequency.setValueAtTime(95,t0);o.frequency.exponentialRampToValueAtTime(30,t0+1.2);
    const w=out(0,.6);env(w,t0,.002,.05,1.1,.07);const z=osc('sawtooth',1800,t0,t0+1.2,filt('bandpass',1500,4,w));z.frequency.setValueAtTime(1900,t0);z.frequency.exponentialRampToValueAtTime(140,t0+1);
    [173,389,811,1411].forEach((f,i)=>{const k=out(i%2?.4:-.4,.6);env(k,t0+.02,.002,.03,1.6-i*.2,.045);nz(W,t0,t0+2,filt('bandpass',f,30,k))})},
   warn(o){for(let i=0;i<(o.hot?3:2);i++){const t0=this._t+i*.2,g=out(0,.2);env(g,t0,.005,.07,.08,.04);osc('square',o.hot?988:784,t0,t0+.2,filt('lowpass',2200,.7,g))}},
   cough(){for(const d of[0,.27,.55]){const t0=this._t+d,g=out(0,.3);env(g,t0,.01,.04,.25,.11);nz(B,t0,t0+.4,filt('lowpass',500,.8,g),.7)}},
   surge(o){const t0=this._t,t1=o.until,g=out(.1,.3);g.gain.setValueAtTime(0,t0);g.gain.linearRampToValueAtTime(.2,t0+.6);
    for(let t=t0+.6;t<t1;t+=.05)g.gain.setValueAtTime(F.thrust(t)/2.5*.2,t);
    nz(B,t0,t1,filt('lowpass',420,.7,g),.9);const r=osc('sawtooth',44,t0,t1,filt('lowpass',160,.7,g))},
   groan(o){const t0=this._t,t1=o.until,g=out(-.1,.5),pk=o.soft?.025:.05;g.gain.setValueAtTime(0,t0);g.gain.linearRampToValueAtTime(pk,t0+Math.min(1.2,(t1-t0)*.6));g.gain.setValueAtTime(pk,Math.max(t0+.1,t1-.3));g.gain.linearRampToValueAtTime(0,t1+.05);
    const bp=filt('bandpass',420,6,g);const a=osc('sawtooth',61,t0,t1,bp);for(let t=t0;t<t1;t+=.25){a.frequency.setValueAtTime(58+Math.sin(t*2.3)*7+Math.sin(t*5.1)*3,t);bp.frequency.linearRampToValueAtTime(380+300*Math.abs(Math.sin(t*.9)),t)}
    for(let t=t0+.4;t<t1;t+=.7+Math.random()*.9){const k=out((Math.random()-.5),.5);env(k,t,.01,.05,.4,.045);nz(W,t,t+.5,filt('bandpass',700+Math.random()*900,22,k))}},
   alarm(o){for(let t=this._t,i=0;t<o.until;t+=.42,i++){const g=out(0,.2);env(g,t,.02,.25,.1,.035);osc('triangle',i%2?554:660,t,t+.4,filt('lowpass',2000,.7,g))}},
   sputter(){for(let i=0;i<9;i++){const t0=this._t+i*.16+Math.random()*.06,g=out(.1,.3);env(g,t0,.005,.03,.18,.12*(1-i/10));nz(B,t0,t0+.25,filt('lowpass',380,.8,g),.8)}},
   // a held chord for the short films: o.ch lists chords, o.at when each starts
   pad(o){const g=out(0,.6),E=o.until;g.gain.setValueAtTime(0,0);g.gain.linearRampToValueAtTime(.1,3);g.gain.setValueAtTime(.1,E-3);g.gain.linearRampToValueAtTime(0,E);const lp=filt('lowpass',420,.4,g);lp.frequency.setValueAtTime(280,0);lp.frequency.linearRampToValueAtTime(700,E);
    o.ch.forEach((fs,j)=>{const t0=o.at[j],t1=j+1<o.ch.length?o.at[j+1]:E;fs.forEach(f=>{for(const d of[-.12,.12]){const k=ctx.createGain();const oo=osc('sawtooth',f*(1+d/100),t0,t1+2,k);k.connect(lp);k.gain.setValueAtTime(0,t0);k.gain.linearRampToValueAtTime(.5/fs.length,t0+2);k.gain.setValueAtTime(.5/fs.length,t1);k.gain.linearRampToValueAtTime(0,t1+2)}})});nz(B,0,E,filt('lowpass',120,.7,g),.5)},
   // push: soft outward thumps, one with each pulse that runs out along the beam
   push(o){for(let t=this._t;t<o.until;t+=1/1.4/5*5){const g=out(0,.3);env(g,t,.01,.05,.45,.05);const s=osc('sine',70,t,t+.5,g);s.frequency.setValueAtTime(90,t);s.frequency.exponentialRampToValueAtTime(45,t+.45)}},
   // dock: the clamps close with two clunks, then a chime
   // the armour plates: a servo whirr and eight latch clicks that run round the ring as the plates move (o.close: they run back and seat)
   plates(o){const t0=this._t,dur=o.close?1.2:.5,w=out(0,.25);w.gain.setValueAtTime(1e-4,t0);w.gain.exponentialRampToValueAtTime(.05,t0+.08);w.gain.setValueAtTime(.05,t0+dur-.08);w.gain.exponentialRampToValueAtTime(1e-4,t0+dur+.05);
    const bp=filt('bandpass',o.close?700:500,3,w);bp.frequency.setValueAtTime(o.close?900:420,t0);bp.frequency.linearRampToValueAtTime(o.close?420:900,t0+dur);nz(W,t0,t0+dur+.1,bp);
    for(let i=0;i<8;i++){const tc=t0+(i+.5)/8*dur,g=out((i/7-.5)*.6,.25);env(g,tc,.001,.008,.06,.07);nz(W,tc,tc+.08,filt('bandpass',1800+i*90,8,g))}},
   // steam venting out of the four corner vents: a hard burst that thins into a long hiss
   vent(o){const t0=this._t,len=o.len||2.4;for(const[pan,f]of[[-.5,3200],[.5,3600],[-.2,2600],[.2,4200]]){const g=out(pan,.35);g.gain.setValueAtTime(1e-4,t0);g.gain.exponentialRampToValueAtTime(.07,t0+.03);g.gain.exponentialRampToValueAtTime(.025,t0+.6);g.gain.exponentialRampToValueAtTime(1e-4,t0+len);nz(W,t0,t0+len+.1,filt('highpass',f,.7,g))}
    const lo=out(0,.3);env(lo,t0,.005,.05,.5,.08);nz(B,t0,t0+.6,filt('lowpass',260,.9,lo))},
   // the Gyre's capacitor banks filling: a rising blip and a contact click, a little higher for each bank
   cap(o){const t0=this._t,n=o.n||0,g=out((n%2?.3:-.3),.3);env(g,t0,.004,.05,.25,.06);const f=osc('sine',420+n*110,t0,t0+.35,filt('lowpass',3000,.7,g));f.frequency.setValueAtTime(300+n*90,t0);f.frequency.exponentialRampToValueAtTime(700+n*160,t0+.12);
    const c=out(0,.2);env(c,t0,.001,.006,.05,.06);nz(W,t0,t0+.06,filt('bandpass',2600,6,c))},
   // a heavy collar or door seating: a low knock with a metal ring
   clunk(o){const t0=this._t,n=o.n||0,g=out(0,.3);env(g,t0,.002,.02,.22,.11);osc('sine',70+n*12,t0,t0+.3,g);const r=out(0,.35);env(r,t0,.001,.01,.35,.04);osc('triangle',620+n*80,t0,t0+.4,filt('bandpass',700+n*90,9,r));
    const h=out(0,.2);env(h,t0,.001,.01,.08,.07);nz(W,t0,t0+.1,filt('bandpass',1200,3,h))},
   // a servo moving doors or the turret: a whirr that rises and falls
   servo(o){const t0=this._t,d=o.low?.45:.4,g=out(0,.25);g.gain.setValueAtTime(1e-4,t0);g.gain.exponentialRampToValueAtTime(.045,t0+.06);g.gain.setValueAtTime(.045,t0+d-.08);g.gain.exponentialRampToValueAtTime(1e-4,t0+d);
    const f=osc('sawtooth',o.low?90:140,t0,t0+d+.05,filt('lowpass',900,1.5,g));f.frequency.setValueAtTime(o.low?80:120,t0);f.frequency.linearRampToValueAtTime(o.low?140:230,t0+d*.5);f.frequency.linearRampToValueAtTime(o.low?100:160,t0+d)},
   // the Lance's recoil: a deep thump and a short crack
   recoil(){const t0=this._t,g=out(0,.35);env(g,t0,.002,.03,.4,.14);const f=osc('sine',58,t0,t0+.5,g);f.frequency.setValueAtTime(90,t0);f.frequency.exponentialRampToValueAtTime(40,t0+.4);
    const c=out(0,.3);env(c,t0,.001,.01,.12,.08);nz(W,t0,t0+.15,filt('highpass',1800,.7,c))},
   // a containment field or hard-light lattice coming on: a low sweep that swells with a shimmer on top (o.down: the field going out)
   field(o){const t0=this._t,d=o.soft?.6:1,g=out(0,.45);if(o.down){g.gain.setValueAtTime(.06,t0);g.gain.exponentialRampToValueAtTime(1e-4,t0+.7)}else{g.gain.setValueAtTime(1e-4,t0);g.gain.exponentialRampToValueAtTime(.06*d,t0+.35);g.gain.exponentialRampToValueAtTime(.02*d,t0+1.1);g.gain.exponentialRampToValueAtTime(1e-4,t0+1.8)}
    const f=osc('sine',55,t0,t0+1.9,g);f.frequency.setValueAtTime(o.down?160:40,t0);f.frequency.exponentialRampToValueAtTime(o.down?35:150,t0+(o.down?.7:.5));
    const sh=out(0,.5);if(o.down){sh.gain.setValueAtTime(.025,t0);sh.gain.exponentialRampToValueAtTime(1e-4,t0+.5)}else{sh.gain.setValueAtTime(1e-4,t0);sh.gain.exponentialRampToValueAtTime(.03*d,t0+.4);sh.gain.exponentialRampToValueAtTime(1e-4,t0+1.6)}const bp=filt('bandpass',2400,4,sh);nz(W,t0,t0+1.7,bp);
    for(const[fq,dl]of[[880,.3],[1320,.42]]){if(o.down)break;const k2=out(0,.6);env(k2,t0+dl,.01,.05,.8,.018*d);osc('sine',fq,t0+dl,t0+dl+1,k2)}},
   clamp(){const t0=this._t;for(const d of[0,.22]){const g=out(0,.3);env(g,t0+d,.002,.02,.3,.1);nz(W,t0+d,t0+d+.35,filt('bandpass',d?520:300,5,g));const s=out(0,.25);env(s,t0+d,.002,.02,.25,.1);osc('sine',d?82:64,t0+d,t0+d+.3,s)}
    [659.3,880,1174.7].forEach((f,i)=>{const k=out(0,.6);env(k,t0+.6+i*.12,.005,.1,1.2,.03);osc('sine',f,t0+.6+i*.12,t0+2.4,k)})},
   reel(o){const t0=this._t,t1=o.until,g=out(0,.25);g.gain.setValueAtTime(0,t0);g.gain.linearRampToValueAtTime(.04,t0+.8);g.gain.setValueAtTime(.04,t1-.6);g.gain.linearRampToValueAtTime(0,t1);
    const a=osc('triangle',310,t0,t1,filt('lowpass',1200,.7,g));a.frequency.setValueAtTime(260,t0);a.frequency.linearRampToValueAtTime(380,t1);const am=ctx.createGain();am.gain.value=.015;osc('sine',11,t0,t1,am);am.connect(g.gain)},
   tow(o){const t0=this._t,t1=o.until,g=out(0,.6);g.gain.setValueAtTime(0,t0);g.gain.linearRampToValueAtTime(.09,t0+3);g.gain.linearRampToValueAtTime(0,t1+1);const o2=osc('sine',49,t0,t1+1,g);nz(B,t0,t1+1,filt('lowpass',200,.6,g),.6)},
   release(){const t0=this._t,g=out(0,.6);g.gain.setValueAtTime(.0001,t0-.4);g.gain.exponentialRampToValueAtTime(.12,t0+.15);g.gain.exponentialRampToValueAtTime(1e-4,t0+.9);const bp=filt('bandpass',2000,.8,g);bp.frequency.setValueAtTime(2600,t0-.4);bp.frequency.exponentialRampToValueAtTime(380,t0+.8);nz(W,t0-.4,t0+1,bp);
    [1318.5,987.8,739.99].forEach((f,i)=>{const k=out(0,.6);env(k,t0+.25+i*.14,.005,.1,1.4,.03);osc('sine',f,t0+.25+i*.14,t0+2.2,k)})},
   lamps(){for(let i=0;i<4;i++){const t0=this._t+i*.18,g=out(.2,.2);env(g,t0,.002,.01,.06,.03);nz(W,t0,t0+.08,filt('bandpass',2400,4,g))}},
   end(){const t0=this._t,g=out(0,.7);g.gain.setValueAtTime(0,t0);g.gain.linearRampToValueAtTime(.05,t0+1.5);g.gain.linearRampToValueAtTime(0,END);[293.7,370,440,587.3].forEach(f=>osc('sine',f,t0,END,filt('lowpass',1400,.5,g)))}};
  for(const[t,k,o]of F.cues()){if(!S[k])continue;S._t=t;try{S[k].call(S,o||{})}catch(e){console.error(k,e)}}
  const buf=await ctx.startRendering();
  // the loudest sample sits at about -10 dBFS before the volume slider
  let pk=0;for(let c=0;c<2;c++){const d=buf.getChannelData(c);for(let i=0;i<d.length;i++){const a=Math.abs(d[i]);if(a>pk)pk=a}}const k=pk>0?.316/pk:1;for(let c=0;c<2;c++){const d=buf.getChannelData(c);for(let i=0;i<d.length;i++)d[i]*=k}
  return buf}
return{render};
})();
