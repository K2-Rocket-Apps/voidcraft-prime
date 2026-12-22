// The outside view: what someone floating nearby sees. Ship frame, metres, +z is her course.
const OUT_LEN={depart:17,arrive:11}, FIRE_AT={depart:10.5,arrive:3};
const pCube=prog(G('cubev'),G('cubef')), pCard=prog(G('cardv'),G('cardf'));
const NCUBE=128*14;
const cubeVA=(()=>{ const va=gl.createVertexArray(); gl.bindVertexArray(va); gl.bindBuffer(gl.ARRAY_BUFFER,cubeBuf); gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0,3,gl.FLOAT,false,24,0); gl.enableVertexAttribArray(1); gl.vertexAttribPointer(1,3,gl.FLOAT,false,24,12);
  const b=gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER,b); gl.bufferData(gl.ARRAY_BUFFER,Float32Array.from({length:NCUBE},(_,i)=>i),gl.STATIC_DRAW); gl.enableVertexAttribArray(2); gl.vertexAttribPointer(2,1,gl.FLOAT,false,4,0); gl.vertexAttribDivisor(2,1); return va; })();
const CAMS={ depart:{eye:[-205,-40,-262],at:[42,16,120],fov:54,sun:norm([-.70,.50,.10]),pl:[-20,-196,215],pls:100,plr:[.42,-.26]},
  arrive:{eye:[182,-40,268],at:[-32,10,-30],fov:54,sun:norm([.62,.52,.58]),pl:[90,-168,-190],pls:84},
  front:{eye:[190,-44,400],at:[-10,10,20],fov:52,sun:norm([.7,.5,.3]),pl:[-160,60,-190],pls:40} };
const SHIP=[43,46,150];
function conductOutside(o){
  const arr=o.dir==='arrive', T=o.t-FIRE_AT[arr?'arrive':'depart'], rm=o.rm?1:0, rf=o.rf?1:0, em=o.emergency?1:0;
  const pal=o.cs?(em?SCRIPT.safeEmergency:SCRIPT.safe):(em?SCRIPT.emergency:SCRIPT.normal), L=pal.load.map(hex), F=pal.fire.map(hex);
  const S={T,arr,build:1,lock:3,glow:0,shot:0,fade:1,cards:[],ship:1,F:em&&!o.cs?hex('#FFB07C'):F[0],G:L[1],C:L[1],S:L[2],door:[0,0,0,0],litC:[0,0,0],litZ:0,litR:120};
  const hot3=o.cs?hex(em?'#FFB400':'#FFD890'):hex(em?'#FF5A24':'#FFCE84'); const W=[1,1,1], card=(kind,b0,b1,col,col2,A)=>S.cards.push({kind,b0,b1,col,col2,A});
  if(!arr){
    const c=clamp((T+10.5)/7.5), s=T+3, spin=ss(.2,1.9,s), hush=ss(1.95,2.3,s), strike=ss(2.8,3,s);
    S.build=c*1.03; S.lock=s<0?0:easeOut((s-.1)/.36)+easeOut((s-.52)/.36)+easeOut((s-.94)/.36);
    S.glow=(.15+.75*c+1.4*spin)*(1-hush*.97); const doorZ=SHIP[2]*16, ds=SHIP[0]*2.6;
    if(T<0){
      const open=ss(.9,2.0,s); S.door=[doorZ,ds,(.9*open)*(1-.82*hush)+1.6*strike*(rf?.3:1),0];
      if(open>0) card(3,[0,0,doorZ],[ds/.62*lerp(.02,1,easeOut(open,4)),ds/.62,0],S.F,W,[.75*open*(1-.93*hush)+.7*strike,.9*open*(1-.35*hush),0,rm?0:s+8*strike]);
      if(open>0) card(2,[0,0,doorZ-2],[ds*5,0,0],S.F,W,[.22*open*(1-.95*hush)+.4*strike*(rf?.2:1),1,5,0]);
      // light gathers in her drives and along her axis
      card(0,[-15,-15,-SHIP[2]*1.05],[15,15,lerp(-SHIP[2],doorZ,easeIn(clamp((s-.6)/1.4),2))],S.G,W,[.16*spin*(1-hush),3.2,0,.6]);
      S.litC=mul(S.G,2.2*spin*(1-hush)+.3*c*(1-hush)); S.litZ=-SHIP[2]*.6; S.litR=120;
      if(strike>0) card(0,[-SHIP[0]*1.05,-SHIP[1]*.62,-SHIP[2]*1.05],[SHIP[0]*1.05,SHIP[1]*.62,lerp(-SHIP[2],SHIP[2]*1.05,strike)],S.F,W,[(rf?.08:.55)*strike,1.6,0,1.2]);
    } else {
      S.G=hot3; S.ship=rm?1-ss(.0,.9,T):0;
      const pow=rf?.24*ss(0,.30,T):1;
      if(rm){ const f=ss(0,.5,T)*(1-ss(.6,1.8,T)); card(0,[-SHIP[0]*1.5,-SHIP[1]*1.2,-SHIP[2]*1.5],[SHIP[0]*1.5,SHIP[1]*1.2,SHIP[2]*1.5],S.F,W,[.6*f*pow,1.5,-1,1]); S.shot=f*.4;
        S.door=[doorZ,ds,.6*(1-ss(.6,2,T)),0]; card(3,[0,0,doorZ],[ds/.62,ds/.62*lerp(1,.02,ss(.8,2,T)),0],S.F,W,[.5*(1-ss(.8,2,T)),.8*(1-ss(1.2,2.2,T)),0,0]); }
      else {
        const v=SHIP[2]*26, head=-SHIP[2]+v*T+SHIP[2]*2, tail=-SHIP[2]+v*Math.max(T-.05,0);
        const slug=1-ss(.24,.42,T), wake=Math.exp(-T/.55);
        if(slug>0) card(0,[-SHIP[0]*.9,-SHIP[1]*.7,Math.min(tail,doorZ-60)],[SHIP[0]*.9,SHIP[1]*.7,Math.min(head,doorZ)],S.F,W,[2.4*slug*pow,2.6,.35,3]);
        // the wake: a square column that thins to a wire
        const w1=lerp(.55,.05,easeOut(T/1.4)); card(0,[-SHIP[0]*w1,-SHIP[0]*w1,-SHIP[2]*1.0],[SHIP[0]*w1,SHIP[0]*w1,Math.min(head,doorZ)],mixc(S.G,S.F,wake),W,[1.5*wake*pow,2.2,0,2.4]);
        const wide=1-ss(0,.9,T); card(0,[-SHIP[0]*2.0,-SHIP[0]*2.0,-SHIP[2]*1.1],[SHIP[0]*2.0,SHIP[0]*2.0,Math.min(head,doorZ)],S.G,W,[.20*wide*pow,2.6,0,0]);
        S.shot=(2.6*Math.exp(-T/.16)+.5*Math.exp(-T/.8))*pow; S.litC=[0,0,0];
        const fl=Math.exp(-T/.07); if(!rf) card(2,[0,0,-SHIP[2]*.3],[SHIP[2]*4.2*(1+T*2),0,0],S.F,W,[1.5*fl,1,3.6,0]);
        // blast squares, thrown off the collars
        [[-1.06,0,1.5,1.],[2.2,.10,1.7,.8]].forEach(([z,d,g,a])=>{ const x=T-d; if(x>0){ const r=SHIP[0]*(1.6+g*4.2*(1-Math.exp(-x*1.15))); const f=(1-ss(.1,.95,x))*Math.exp(-x*1.8); if(f>0) card(1,[0,0,SHIP[2]*z],[r,r,0],mixc(S.G,S.F,Math.exp(-x*3)),W,[a*1.5*f*(rf?.4*ss(0,.25,x):1),.085,.6,2/56]); } });
        const dc=1-ss(.30,.62,T); S.door=[doorZ,ds,3*Math.exp(-Math.max(T-.2,0)/.12)*pow*dc,0]; if(dc>0){ card(3,[0,0,doorZ],[ds/.62*dc,ds/.62*(.02+.98*dc),0],S.F,W,[1.6*dc*pow,1.5,0,rm?0:12+T*9]); }
        const wink=Math.exp(-Math.pow((T-.26)/.11,2)); card(2,[0,0,doorZ],[ds*9,0,0],S.F,W,[1.1*wink*pow,1,5,0]);
      }
    }
  } else {
    const pre=T+3, doorZ=-SHIP[2]*4.8, ds=SHIP[0]*2.1, pow=rf?.24*(T<0?1:ss(0,.30,T)):1;
    S.G=T<0?L[1]:hot3; S.build=clamp((T+1.5)/1.25)*1.03; S.lock=3; S.ship=T<0?0:1; S.glow=.9*ss(-1.6,-.4,T)*(1-ss(-.35,-.12,T));
    if(T<0){ // a hairline, a door, a held breath
      const line=ss(-2.9,-2.2,T), open=ss(-1.7,-.9,T), hush=ss(-.42,-.2,T);
      if(line>0) card(3,[0,0,doorZ],[ds/.62*Math.max(.012,easeOut(open,4)),ds/.62*line,0],S.F,W,[.75*open*(1-.85*hush),1.1*line*(1-.4*hush),0,rm?0:-T*1.5]);
      card(2,[0,0,doorZ+2],[ds*5,0,0],S.F,W,[.24*(.25*line+open)*(1-.9*hush),1,5,0]); S.door=[doorZ,ds,.9*open*(1-.85*hush),0];
      const inn=clamp((T+.10)/.10); if(inn>0&&!rm) card(0,[-SHIP[0]*.9,-SHIP[1]*.7,doorZ],[SHIP[0]*.9,SHIP[1]*.7,lerp(doorZ,SHIP[2]*1.05,inn)],S.F,W,[2.2*pow,2.6,.35,3]);
    } else {
      const drain=rm?ss(0,1.4,T):easeOut(T/.42,2), z1=SHIP[2]*1.08; const f=1-drain;
      if(f>0) card(0,[-SHIP[0]*1.1,-SHIP[1]*.8,rm?-z1:lerp(doorZ,-z1,ss(0,.12,T))],[SHIP[0]*1.1,SHIP[1]*.8,lerp(z1,-SHIP[2]*.9,rm?0:drain)],S.F,W,[(rm?.7:2.6)*f*pow,1.9,rm?-1:0,2.2]);
      const wake=Math.exp(-T/.5), w1=lerp(.5,.04,easeOut(T/1.2)); if(!rm) card(0,[-SHIP[0]*w1,-SHIP[0]*w1,doorZ],[SHIP[0]*w1,SHIP[0]*w1,-SHIP[2]*.95],mixc(S.G,S.F,wake),W,[1.5*wake*pow,2.2,0,2.4]);
      S.shot=(rm?.3*(1-ss(.5,2,T)):2.4*Math.exp(-T/.18)+.55*Math.exp(-T/1.1))*pow;
      S.litC=mul(S.F,(rm?1.2*(1-ss(.3,2.4,T)):7*Math.exp(-T/.35)+1.5*Math.exp(-T/1.5))*pow); S.litZ=lerp(60,-SHIP[2]*1.3,easeOut(T/1.2)); S.litR=170;
      if(!rf&&!rm) card(2,[0,0,SHIP[2]*.7],[SHIP[2]*3.8*(1+T*2),0,0],S.F,W,[1.5*Math.exp(-T/.075),1,3.6,0]);
      if(!rm) [[1.02,0,1.6,1.]].forEach(([z,d,g,a])=>{ const x=T-d; if(x>0){ const r=SHIP[0]*(1.6+g*4.2*(1-Math.exp(-x*1.15))); const f=(1-ss(.1,.95,x))*Math.exp(-x*1.8); if(f>0) card(1,[0,0,SHIP[2]*z+SHIP[2]*.5*(1-Math.exp(-x*2))],[r,r,0],mixc(S.G,S.F,Math.exp(-x*3)),W,[a*1.5*f*(rf?.4*ss(0,.25,x):1),.085,.6,2/56]); } });
      const dc=1-ss(.25,.9,T); S.door=[doorZ,ds,2.2*dc*Math.exp(-T/.4)*pow,0]; if(dc>0) card(3,[0,0,doorZ],[ds/.62*(.02+.98*dc),ds/.62*Math.min(1,dc*1.6),0],S.F,W,[1.6*dc*pow,1.3*dc,0,rm?0:-T*3]);
    }
  }
  return S;
}
function renderOutside(o){
  const S=conductOutside(o), K=CAMS[o.cam||(S.arr?'arrive':'depart')]; const x=S.T;
  const kick=(o.rm||o.noshake||x<0)?0:Math.exp(-x/.35); const eye=K.eye.map((v,i)=>v+kick*[1.6,2.2,1.2][i]*Math.sin(x*[47,39,33][i]));
  const C=camera(eye,norm(K.at.map((v,i)=>v-eye[i])),0,K.fov*Math.PI/180,cv.width/cv.height,2,6000);
  gl.disable(gl.DEPTH_TEST); gl.bindVertexArray(vaEmpty); pSpace.set({uCam:C.cam,uTan:C.tan,uPix:C.pix,uSunD:K.sun,uPlanet:1,uPlC:K.pl,uPlS:K.pls,uPlR:K.plr||[.55,.42]}); gl.drawArrays(gl.TRIANGLES,0,3);
  gl.enable(gl.DEPTH_TEST); gl.depthFunc(gl.LEQUAL);
  if(S.ship>0.01){ gl.enable(gl.CULL_FACE); if(S.ship<1){gl.enable(gl.BLEND);gl.blendFunc(gl.ONE,gl.ONE_MINUS_SRC_ALPHA);} gl.bindVertexArray(mShip.va); pBox.set({uVP:C.vp,uModel:I4,uMode:1,uSunD:K.sun,uEye:eye,uLitC:S.litC,uLitP:[0,0,S.litZ,S.litR],uShipA:S.ship,uTime:o.t}); gl.drawArraysInstanced(gl.TRIANGLES,0,36,mShip.n); gl.disable(gl.CULL_FACE); gl.disable(gl.BLEND); }
  { const q=S.arr?[78,-34,158]:[-92,-38,-150]; const M=new Float32Array([.92,0,.39,0, 0,1,0,0, -.39,0,.92,0, ...q,1]); gl.bindVertexArray(mShuttle.va); pBox.set({uVP:C.vp,uModel:M,uMode:1,uSunD:K.sun,uEye:eye,uLitC:S.litC,uLitP:[0,0,S.litZ,S.litR],uShipA:1}); gl.drawArraysInstanced(gl.TRIANGLES,0,36,mShuttle.n); }
  gl.bindVertexArray(cubeVA);
  pCube.set({uVP:C.vp,uT:S.T,uBuild:S.build,uLock:S.lock,uArr:S.arr?1:0,uCalm:o.rm?1:0,uEmg:o.emergency?1:0,uFade:S.fade,uSize:SHIP,uEye:eye,uSunD:K.sun,uColF:S.F,uColG:S.G,uColS:S.S,uColC:S.C,uGlow:S.glow,uShot:S.shot,uPixW:C.pix,uDoor:S.door});
  gl.drawArraysInstanced(gl.TRIANGLES,0,36,NCUBE);
  gl.enable(gl.BLEND); gl.blendFunc(gl.ONE,gl.ONE_MINUS_SRC_ALPHA); gl.depthMask(false);   // cards write alpha 0 to add light; only the door covers what is behind it
  for(const c of S.cards){ gl.bindVertexArray(cubeVA); pCard.set({uVP:C.vp,uKind:c.kind,uB0:c.b0,uB1:c.b1,uCol:c.col,uCol2:c.col2,uA:c.A,uEye:eye,uRight:C.r,uUp:C.u,uPixW:C.pix});
    if(c.kind===0){ gl.enable(gl.CULL_FACE); gl.drawArrays(gl.TRIANGLES,0,36); gl.disable(gl.CULL_FACE);} else gl.drawArrays(gl.TRIANGLES,30,6); }
  gl.depthMask(true); gl.disable(gl.BLEND);
}
