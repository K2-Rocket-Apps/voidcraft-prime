// ------------------------------------------------------------------------------------------------
// The conductor: stage + time in, every uniform and the cabin light out. Pure function of its input,
// so two players see the same thing and a frame can be frozen. This is what the mod keeps in Java.
// ------------------------------------------------------------------------------------------------
const clamp=(x,a=0,b=1)=>Math.min(b,Math.max(a,x));
const lerp=(a,b,t)=>a+(b-a)*t;
const ss=(a,b,x)=>{const t=clamp((x-a)/(b-a));return t*t*(3-2*t);};
const easeOut=(t,p=3)=>1-Math.pow(1-clamp(t),p), easeIn=(t,p=3)=>Math.pow(clamp(t),p);
const bell=(x,w)=>Math.exp(-(x/w)*(x/w));
const hex=h=>[1,3,5].map(i=>Math.pow(parseInt(h.substr(i,2),16)/255,2.2));
const mixc=(a,b,t)=>a.map((v,i)=>lerp(v,b[i],t));
const mul=(a,s)=>a.map(v=>v*s), addc=(a,b)=>a.map((v,i)=>v+b[i]);

//            F ahead     G rifling   S abeam     A astern
const SCRIPT={
  normal:{
    load :['#FFE6BE','#8FE3E6','#0C1B2B','#0D0B1E'],
    fire :['#FFC27E','#8FB8FF','#1C1C4C','#120A2C'],
    keys:[[0.00,['#FFC98A','#93BEFF','#1D2150','#150D30']],   // Forge
          [0.16,['#FFD396','#86DCF2','#16375A','#171338']],
          [0.32,['#FFDDA6','#6FE6E4','#0F4C60','#141542']],   // Glacier
          [0.58,['#F4F0FF','#86A8FF','#1C2C78','#240F42']],   // Deep
          [0.80,['#FFE9CC','#A9C8FF','#2A3C72','#2A1646']],
          [1.00,['#FFD694','#C4D2FF','#2C3670','#2C1A4A']]]}, // Dawn
  emergency:{
    load :['#FFE6D0','#FF6A3A','#2A0C0C','#12060A'],
    fire :['#FFD2B0','#FF4A1E','#5E0E08','#24040A'],
    keys:[[0.00,['#FFC79A','#FF4A1C','#0E0D1C','#0B0714']],
          [0.50,['#FFB488','#FF3A20','#0E0A1C','#0A0616']],
          [1.00,['#FFD0A4','#FF5A24','#150D1C','#0D0714']]]},
  safe:{
    load :['#FFFBE8','#9CCBFF','#0B1A3A','#070C22'],
    fire :['#FFF4CE','#CFE4FF','#1C3A78','#0A1238'],
    keys:[[0.00,['#FFF1C4','#BBD8FF','#17336E','#0A1238']],
          [0.45,['#FFF6DA','#7FB6FF','#123A8C','#0A1048']],
          [1.00,['#FFEFB8','#D6E6FF','#2A4C94','#101A4C']]]},
  safeEmergency:{
    load :['#FFF3C4','#FFC02E','#2A2004','#0C0A04'],
    fire :['#FFF3C4','#FFB400','#5A3E00','#181000'],
    keys:[[0.00,['#FFEFB4','#FFB000','#1E1604','#0A0803']],
          [1.00,['#FFF3C4','#FFC02E','#241B06','#0C0A04']]]}};
function scriptAt(keys,p){
  let i=0; while(i<keys.length-2&&p>keys[i+1][0]) i++;
  const a=keys[i],b=keys[i+1],t=ss(a[0],b[0],p); return a[1].map((c,n)=>mixc(hex(c),hex(b[1][n]),t));
}

const V0=2.9;                       // rows a second in steady transit
const KICK=120, KT=.62;             // extra rows covered by the shot, and how fast that speed bleeds off

function conduct(o){
  const em=o.emergency?1:0, rm=o.rm?1:0, rf=o.rf?1:0;
  const pal=o.cs?(em?SCRIPT.safeEmergency:SCRIPT.safe):(em?SCRIPT.emergency:SCRIPT.normal);
  const U={z:4000,Lz:1.7,R:9.2,open:0,wave:[0,0,.2,0],place:1,end:9999,gap:0,roll:0,fog:.010,deep:0,void:0,
    F:hex(pal.load[0]),G:hex(pal.load[1]),S:hex(pal.load[2]),A:hex(pal.load[3]),
    muz:0,muzS:.030,aim:[0,0],grv:0,pulse:0,lit:999,heat:0,trace:0,traceT:0,flash:0,front:[0,0],rim:0,expo:1,
    alpha:1,debris:0,debrisT:0,emg:em,calm:rm||(rf&&em)?1:0,planet:0,shake:[0,0,0],fov:0};
  const t=o.t, T=o.clock; let cab=.0;       // cab: cabin light strength
  U.time=T;

  if(o.stage==='charge'){
    const c=clamp(o.charge);
    U.place=c; U.end=44; U.fog=.004;
    U.grv=(.35+.75*c)*(1-.13*em*(1-Math.sin(T*2.1)*(1-ss(.9,1,c)))); U.lit=-4+54*c; U.muz=.20; U.starlit=1; U.F=mixc(hex('#BFDCFF'),U.F,em*.5); U.pulse=T*6;
    U.S=mul(U.S,.55); U.A=mul(U.A,.5);
    U.expo=1; cab=.10+.10*c;
  }
  else if(o.stage==='spin'){
    const s=t;                                   // 0..3
    U.end=44; U.fog=.004;
    // three beats of the breech locking, each a ring of blocks driven home from astern to ahead
    const beats=[.10,.52,.94]; let R=9.2;
    for(const b of beats){ const x=(s-b)/.42; if(x>0) R-=.42*easeOut(x*2.2);
      if(x>0&&x<1.15){ U.wave=[lerp(-34,46,x),rm?.35:1.25,rm?.10:.22,(rf?.5:1.)*1.5*(1-ss(.75,1.15,x))]; } }
    U.R=R;
    U.F=mixc(hex('#BFDCFF'),U.F,Math.max(em*.5,ss(.55,1.05,s))); const spin=ss(.2,1.9,s), hush=ss(1.95,2.30,s), strike=ss(2.80,3.0,s);
    U.grv=lerp(em?.96:1.10,2.0,spin)*(1-hush); U.pulse=T*6+70*spin*spin*(rm?.12:1);
    U.void=ss(.95,1.5,s);
    U.S=mul(U.S,lerp(.55,.9,spin)*(1-.93*hush)); U.A=mul(U.A,.5*(1-.9*hush));
    U.muz=(.20*(1-ss(.6,1.2,s))+.40*ss(.9,1.9,s))*(1-hush); U.starlit=s<.90; U.core=1; U.muzS=lerp(.006,.090,easeOut((s-.90)/.62));   // the light is born as a point and opens to a square

    U.rim=.7*ss(1.5,2.1,s)*(1-.72*hush)+(rf?.5:2.2)*strike;
    U.muzS=lerp(U.muzS,.012,ss(2.2,2.9,s));
    if(!rm) U.R-=.6*hush;
    cab=lerp(lerp(.20,.62,spin),.035,hush)+.10*strike;
    if(!rm) U.shake=[.0012*spin*(1-hush)*Math.sin(T*61),.0010*spin*(1-hush)*Math.sin(T*53+1),0];
    U.fov=-.05*hush;                              // breath held: the view tightens
  }
  else { // transit, including the shot; and the way out
    const D=o.duration, exiting=o.stage==='exit';
    const tau=exiting?D+Math.min(t,0):t, p=clamp(o.progress);
    const pc=scriptAt(pal.keys,p), fi=pal.fire.map(hex);
    const hot=Math.exp(-tau/1.5);
    [U.F,U.G,U.S,U.A]=pc.map((c,i)=>mixc(c,fi[i],clamp(hot*1.15)));
    const v0=rm?.22:V0*(em?1.25:1);
    U.z=4000+o.seed+v0*tau+(rm?0:KICK*(1-Math.exp(-tau/KT)));
    U.Lz=rm?1.25:1.7+15*Math.exp(-tau/.42);
    U.deep=1; U.gap=lerp(0,em?.50:.46,ss(.4,3.,tau));
    U.fog=lerp(.0045,em?.020:.0155,ss(.3,3.,tau));
    // the walls are thrown open by the shot, overshoot, and close to the running bore
    const sp=Math.exp(-tau*2.1);
    U.open=rm?0:7.*sp*(Math.cos(tau*4.2)*.6+.4)*(1-Math.exp(-tau*26));
    U.R=9.2;
    U.roll=rm?0:(.17+.20*Math.sin(tau*.071+.4)+.07*Math.sin(tau*.193))*ss(0,5,tau);
    const sway=rm?0:ss(1,6,tau);
    U.aim=[.012*Math.sin(tau*.23)*sway,.010*Math.sin(tau*.31+1)*sway];
    const breathe=1+.10*Math.sin(tau*.37)+.06*Math.sin(tau*.91);
    U.muz=(.78+.5*ss(.75,1,p))*breathe*(1+1.3*Math.exp(-tau/.7)); U.muzS=.032+.05*Math.exp(-tau/.5)+.012*ss(.85,1,p);
    U.grv=(em?.95:1.05)*(1+.8*hot); U.pulse=o.pulse0+(rm?1.6:26)*tau+(rm?0:60*(1-Math.exp(-tau/.8)));
    U.heat=1.5*Math.exp(-tau/1.5); U.trace=rm?0:.85+1.2*Math.exp(-tau/.8); U.traceT=(em?70:58)*tau+90*(1-Math.exp(-tau/.7));
    cab=(em?.62:.70)*breathe*lerp(.9,1.15,ss(.7,1,p));
    if(em){ // the ship is hurting itself: light ahead swings and gutters
      U.aim=rm?[.02,-.012]:[.045*Math.sin(tau*.83)+.02*Math.sin(tau*2.3),.035*Math.sin(tau*.71+2)+.015*Math.sin(tau*3.1)];
      const g=(rf||rm)?1:.80+.20*Math.sin(tau*7.3)*Math.sin(tau*2.9+1);
      U.muz*=.72*g; U.grv*=g; cab*=g; U.fog*=1.25;
      if(!rm) U.shake=[.0010*Math.sin(tau*47),.0012*Math.sin(tau*39+1),.0008*Math.sin(tau*31)];
    }
    // --- the shot
    if(!exiting||t<0){
      if(rm){ const dark=1-ss(0,1.6,tau); U.expo=lerp(1,.05,dark); cab*=1-.92*dark; U.place=lerp(.55,1,ss(0,2.6,tau)); U.heat*=.5;}
      else {
        const hit=Math.exp(-tau/.023);
        U.flash=rf?0:2.4*hit*(1-ss(.035,.085,tau)); U.front=[Math.PI*easeOut(tau/.55,1.7),(rf?.22:2.6)*(1-ss(.34,.58,tau))];
        // the eye stops down after the flash, then opens: black, gold shards, then the bore
        U.expo=rf?lerp(.25,1,ss(0,1.3,tau)):1-.62*bell(tau-.26,.24);
        cab=cab*U.expo+(rf?0:3.2*hit)+(rf?.25:.9)*Math.exp(-tau/.45);
        const k=Math.exp(-tau/.33); U.shake=addc(U.shake,[.020*k*Math.sin(tau*58),.026*k*Math.cos(tau*49),.016*k*Math.sin(tau*41)]);
        U.fov=.24*Math.exp(-tau/.42);
        U.debris=(1-ss(.9,1.5,tau)); U.debrisT=tau*.62;
      }
    }
    // --- turbulence: 1.6 s
    if(o.turb>=0&&o.turb<1.6){
      const x=o.turb/1.6, env=ss(0,.06,x)*(1-ss(.55,1,x));
      U.wave=[lerp(46,-46,Math.pow(x,.75)*1.05),rm?.5:3.8,rm?.07:.27,(rf?.35:rm?.6:1.7)*env];
      U.expo*=1-(rm||rf?.25:.42)*bell(x-.42,.22); cab*=1-.45*bell(x-.42,.22);
      if(!rm){ const k=Math.exp(-o.turb*2.4)*ss(0,.08,o.turb); U.shake=addc(U.shake,[.014*k*Math.sin(o.turb*31),.018*k*Math.sin(o.turb*27+1),.020*k*Math.sin(o.turb*19)]);
        U.roll+=.16*env*Math.sin(o.turb*5.2); U.aim=[U.aim[0]+.05*k*Math.sin(o.turb*9),U.aim[1]+.04*k*Math.sin(o.turb*11+1)];
        U.debris=ss(.10,.2,x)*(1-ss(.7,1,x)); U.debrisT=o.turb*.62; }
    }
    // --- the way out
    U.planet=0;
    if(exiting){
      U.planet=1;
      const e=t, vio=em;
      if(rm){ // the bore is unbuilt around you, block by block, and the sky is already there
        const g=ss(0,1.2,e); U.place=1-.8*g; U.deep=1; U.void=0; U.end=9999; U.muz*=1-ss(.1,.8,e); U.muzOpen=ss(.1,.8,e); U.grv*=1-.7*g; U.alpha=1-ss(.05,1.1,e);
        U.fog*=1-g; cab*=lerp(1,.3,g);
      } else {
        // the end of the bore is a fixed place: the ship runs at it and through it
        const run=e<.46?48*Math.pow(clamp(e/.46),1.8):48+85*easeOut((e-.46)/.95,2.2);
        U.z=4000+o.seed+v0*D+KICK+run; U.endAbs=Math.floor(4000+o.seed+v0*D+KICK+48);
        U.Lz=1.7+2.6*bell(e-.42,.30)*ss(0,.2,e); U.traceT+=95*e; U.pulse+=70*e;
        // the light swells, clears, and there is a sky in the square: then the square goes by
        const swell=ss(0,.16,e), clear=ss(.12,.27,e), gone=ss(.44,.54,e);
        U.muz*=(1+.9*swell*(1-clear))*(1-.72*clear)*(1-gone); U.muzS=lerp(U.muzS,.16,easeIn(e/.27,1.6)); U.muzOpen=clear; U.void=1-clear;
        U.trace*=(1+1.5*ss(0,.30,e))*(1-ss(.40,.52,e)); U.grv*=1+1.0*ss(0,.3,e)-1.*ss(.6,1.2,e); U.heat=(vio?1.4:.9)*ss(.05,.3,e)*(1-ss(.6,1.1,e)); U.fog*=1-.75*clear;
        U.flash=rf?0:(vio?.70:.24)*bell(e-.47,.028); U.front=[Math.PI*easeOut((e-.45)/.42,1.4),(rf?.12:(vio?2.4:1.3))*ss(.45,.46,e)*(1-ss(.62,.80,e))];
        U.alpha=1-ss(.9,1.5,e);
        U.debris=ss(.42,.5,e)*(1-ss(1.0,2.2,e)); U.debrisT=.10+.42*easeOut((e-.42)/2.0,1.6);
        const k=Math.exp(-Math.max(e-.44,0)/.30)*ss(.30,.46,e)*(vio?1.9:1);
        U.shake=addc(mul(U.shake,1-ss(.4,.8,e)),[.013*k*Math.sin(e*57),.017*k*Math.cos(e*46),(vio?.024:.008)*k*Math.sin(e*37)]);
        U.fov=.12*ss(0,.4,e)-.30*ss(.4,.5,e)*Math.exp(-Math.max(e-.45,0)/.35);
        if(vio){ // the bore gives way before the ship is out of it
          const cr=ss(0,.42,e); U.R-=1.6*cr; U.emg=1+1.0*cr; U.wave=[lerp(34,-30,e/.6),3.6*(1-ss(.5,.8,e)),.20,1.0*(1-ss(.5,.9,e))*(rf?.4:1)]; U.gap=.25;
        }
        cab=cab*(1-ss(.45,.8,e))+(rf?.3:(vio?2.4:1.6))*bell(e-.46,.09)+.34*ss(.6,1.3,e);
      }
    } else if(p>.97) U.planet=0;
  }
  // cabin light: what comes in at the front, side and top windows, linear, to be eased by the game
  const dim=U.expo;
  const base=addc(mul(U.F,.75+.25*clamp(U.muz)),mul(U.G,.12)), side=addc(mul(U.G,.30),mul(U.S,1.8));
  U.cabF=mul(base,cab*1.25); U.cabS=mul(side,cab*.95*Math.max(dim,.2)); U.cab=cab;
  return U;
}
