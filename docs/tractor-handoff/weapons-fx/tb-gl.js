// tb-gl.js: the picture engine for the tractor beam film.
// Ships are built from their own blocks. The beam is a real volume, marched through per pixel against the depth of the hulls,
// lit hulls take the beam's light, a cube planet and its sun fill the sky, and a debris field drifts through.
// Every frame is worked out from the time t, so the film can be stopped, dragged or replayed and always shows the same picture.
'use strict';
const TBG=(()=>{
const V=(a,b,k=1)=>[a[0]+b[0]*k,a[1]+b[1]*k,a[2]+b[2]*k],sub=(a,b)=>[a[0]-b[0],a[1]-b[1],a[2]-b[2]],mul=(a,k)=>[a[0]*k,a[1]*k,a[2]*k],
  dot=(a,b)=>a[0]*b[0]+a[1]*b[1]+a[2]*b[2],crs=(a,b)=>[a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]],len=a=>Math.hypot(a[0],a[1],a[2]),nor=a=>mul(a,1/(len(a)||1));
const hex=h=>{const n=parseInt(h.replace('#',''),16);return[(n>>16&255)/255,(n>>8&255)/255,(n&255)/255]};
function persp(fov,asp,n,f){const t=1/Math.tan(fov*Math.PI/360);return[t/asp,0,0,0,0,t,0,0,0,0,(f+n)/(n-f),-1,0,0,2*f*n/(n-f),0]}
function lookAt(e,c,u){const z=nor(sub(e,c)),x=nor(crs(u,z)),y=crs(z,x);return[x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-dot(x,e),-dot(y,e),-dot(z,e),1]}
function mm(a,b){const o=new Array(16);for(let i=0;i<4;i++)for(let j=0;j<4;j++){let s=0;for(let k=0;k<4;k++)s+=a[k*4+j]*b[i*4+k];o[i*4+j]=s}return o}
function inv(a){const o=new Array(16),b00=a[0]*a[5]-a[1]*a[4],b01=a[0]*a[6]-a[2]*a[4],b02=a[0]*a[7]-a[3]*a[4],b03=a[1]*a[6]-a[2]*a[5],b04=a[1]*a[7]-a[3]*a[5],b05=a[2]*a[7]-a[3]*a[6],b06=a[8]*a[13]-a[9]*a[12],b07=a[8]*a[14]-a[10]*a[12],b08=a[8]*a[15]-a[11]*a[12],b09=a[9]*a[14]-a[10]*a[13],b10=a[9]*a[15]-a[11]*a[13],b11=a[10]*a[15]-a[11]*a[14];
  let d=b00*b11-b01*b10+b02*b09+b03*b08-b04*b07+b05*b06;d=1/d;
  o[0]=(a[5]*b11-a[6]*b10+a[7]*b09)*d;o[1]=(a[2]*b10-a[1]*b11-a[3]*b09)*d;o[2]=(a[13]*b05-a[14]*b04+a[15]*b03)*d;o[3]=(a[10]*b04-a[9]*b05-a[11]*b03)*d;
  o[4]=(a[6]*b08-a[4]*b11-a[7]*b07)*d;o[5]=(a[0]*b11-a[2]*b08+a[3]*b07)*d;o[6]=(a[14]*b02-a[12]*b05-a[15]*b01)*d;o[7]=(a[8]*b05-a[10]*b02+a[11]*b01)*d;
  o[8]=(a[4]*b10-a[5]*b08+a[7]*b06)*d;o[9]=(a[1]*b08-a[0]*b10-a[3]*b06)*d;o[10]=(a[12]*b04-a[13]*b02+a[15]*b00)*d;o[11]=(a[9]*b02-a[8]*b04-a[11]*b00)*d;
  o[12]=(a[5]*b07-a[4]*b09-a[6]*b06)*d;o[13]=(a[0]*b09-a[1]*b07+a[2]*b06)*d;o[14]=(a[13]*b01-a[12]*b03-a[14]*b00)*d;o[15]=(a[8]*b03-a[9]*b01+a[10]*b00)*d;return o}

let gl,cv,P={},T={},W=0,H=0,ready=false,RT={},HDR=true,why='',why2='';
const NOISE=`
float h1(float n){return fract(sin(n)*43758.5453);}
float h3(vec3 p){p=fract(p*.1031);p+=dot(p,p.yzx+33.33);return fract((p.x+p.y)*p.z);}
float vn(vec3 p){vec3 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);
 return mix(mix(mix(h3(i),h3(i+vec3(1,0,0)),f.x),mix(h3(i+vec3(0,1,0)),h3(i+vec3(1,1,0)),f.x),f.y),mix(mix(h3(i+vec3(0,0,1)),h3(i+vec3(1,0,1)),f.x),mix(h3(i+vec3(0,1,1)),h3(i+vec3(1,1,1)),f.x),f.y),f.z);}
float fbm(vec3 p){float s=0.,a=.5;for(int i=0;i<4;i++){s+=a*vn(p);p=p*2.03+vec3(1.7,9.2,3.1);a*=.5;}return s;}
`;
// the light every solid thing shares: the sun, the planet's glow from below, the dark of space, the beams as long lights, and small lamps
const LIGHT=`uniform vec3 sun,pd,eye;uniform vec4 bA[2],bB[2],bC[2];uniform vec4 pl[8],pc[8];uniform int npl;uniform float sunI;
vec3 light(vec3 alb,vec3 n,vec3 P,float ao,float gloss){vec3 v=normalize(eye-P);float k=max(dot(n,sun),0.);vec3 h=normalize(sun+v);
 float sp=pow(max(dot(n,h),0.),56.)*gloss;vec3 c=alb*vec3(1.,.93,.84)*k*sunI+vec3(1.,.95,.88)*sp*k*sunI*.4;
 float up=clamp(dot(n,-pd)*.5+.5,0.,1.);c+=alb*mix(vec3(.13,.085,.06),vec3(.018,.026,.055),up)*ao;
 c+=vec3(.25,.4,.75)*pow(1.-max(dot(n,v),0.),5.)*.07*ao;
 for(int i=0;i<2;i++){if(bA[i].w<=0.)continue;vec3 a=bA[i].xyz,ab=bB[i].xyz-a;float s=clamp(dot(P-a,ab)/max(dot(ab,ab),1e-4),0.,1.);vec3 d=a+ab*s-P;float r=max(length(d),.3);
  float at=bA[i].w/(1.+r*r/(bB[i].w*bB[i].w));c+=bC[i].rgb*at*(alb*(max(dot(n,d/r),0.)*.85+.15)+pow(max(dot(n,normalize(d/r+v)),0.),24.)*.25*gloss);}
 for(int i=0;i<8;i++){if(i>=npl)break;vec3 d=pl[i].xyz-P;float r=max(length(d),.3);float at=pc[i].w/(1.+r*r/(pl[i].w*pl[i].w));c+=pc[i].rgb*at*(alb*(max(dot(n,d/r),0.)*.85+.15));}
 return c;}`;
const FULL=`in vec2 a;out vec2 U;void main(){U=a*.5+.5;gl_Position=vec4(a,0.,1.);}`;

function sh(type,src){const s=gl.createShader(type);gl.shaderSource(s,'#version 300 es\nprecision highp float;\n'+src);gl.compileShader(s);if(!gl.getShaderParameter(s,gl.COMPILE_STATUS)){const e=gl.getShaderInfoLog(s);console.error(e,src.split('\n').map((l,i)=>(i+3)+': '+l).join('\n'));throw new Error(e)}return s}
function prog(vs,fs){const p=gl.createProgram();gl.attachShader(p,sh(gl.VERTEX_SHADER,vs));gl.attachShader(p,sh(gl.FRAGMENT_SHADER,fs));gl.bindAttribLocation(p,0,'a');gl.linkProgram(p);if(!gl.getProgramParameter(p,gl.LINK_STATUS))throw new Error(gl.getProgramInfoLog(p));
  const u={},at={};const nu=gl.getProgramParameter(p,gl.ACTIVE_UNIFORMS);for(let i=0;i<nu;i++){const inf=gl.getActiveUniform(p,i);const nm=inf.name.replace(/\[0\]$/,'');u[nm]=gl.getUniformLocation(p,inf.name)}
  const na=gl.getProgramParameter(p,gl.ACTIVE_ATTRIBUTES);for(let i=0;i<na;i++){const inf=gl.getActiveAttrib(p,i);at[inf.name]=gl.getAttribLocation(p,inf.name)}return{p,u,a:at}}
function Uf(p,o){for(const k in o){const l=p.u[k];if(l==null)continue;const v=o[k];if(typeof v==='number')gl.uniform1f(l,v);else if(v instanceof Float32Array&&v.length>4){if(v.length%4===0&&k!=='vp'&&k!=='iv'&&k!=='R')gl.uniform4fv(l,v);else if(v.length===9)gl.uniformMatrix3fv(l,false,v);else gl.uniformMatrix4fv(l,false,v)}
  else if(v.length===2)gl.uniform2fv(l,v);else if(v.length===3)gl.uniform3fv(l,v);else if(v.length===4)gl.uniform4fv(l,v);else if(v.length===9)gl.uniformMatrix3fv(l,false,v);else if(v.length===16)gl.uniformMatrix4fv(l,false,v)}}
function ctex(w,h){const t=gl.createTexture();gl.bindTexture(gl.TEXTURE_2D,t);if(HDR)gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA16F,w,h,0,gl.RGBA,gl.HALF_FLOAT,null);else gl.texImage2D(gl.TEXTURE_2D,0,gl.RGBA8,w,h,0,gl.RGBA,gl.UNSIGNED_BYTE,null);
  for(const[k,v]of[[gl.TEXTURE_MIN_FILTER,gl.LINEAR],[gl.TEXTURE_MAG_FILTER,gl.LINEAR],[gl.TEXTURE_WRAP_S,gl.CLAMP_TO_EDGE],[gl.TEXTURE_WRAP_T,gl.CLAMP_TO_EDGE]])gl.texParameteri(gl.TEXTURE_2D,k,v);return t}
function fbo(col,dep){const f=gl.createFramebuffer();gl.bindFramebuffer(gl.FRAMEBUFFER,f);gl.framebufferTexture2D(gl.FRAMEBUFFER,gl.COLOR_ATTACHMENT0,gl.TEXTURE_2D,col,0);if(dep)gl.framebufferTexture2D(gl.FRAMEBUFFER,gl.DEPTH_ATTACHMENT,gl.TEXTURE_2D,dep,0);return f}

function init(canvas){cv=canvas;gl=cv.getContext('webgl2',{antialias:false,alpha:false,depth:false,preserveDrawingBuffer:true,powerPreference:'high-performance'});
  if(!gl){why='no WebGL 2';return false}HDR=!!(gl.getExtension('EXT_color_buffer_float')||gl.getExtension('EXT_color_buffer_half_float'));gl.getExtension('OES_texture_float_linear');
  T.tri=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,T.tri);gl.bufferData(gl.ARRAY_BUFFER,new Float32Array([-1,-1,3,-1,-1,3]),gl.STATIC_DRAW);
  // ---- the sky: stars, a soft nebula, the sun, and a planet built of blocks with its air glowing at the edge
  P.sky=prog(FULL,NOISE+`in vec2 U;out vec4 o;uniform mat4 iv;uniform vec3 sun,pd,pu;uniform float pr,t,neb;
   float star(vec3 d,float s,float th){vec3 p=d*s,c=floor(p),f=fract(p)-.5;float h=h3(c);if(h<th)return 0.;vec3 q=(vec3(h3(c+7.),h3(c+13.),h3(c+29.))-.5)*.6;return smoothstep(.13,0.,length(f-q))*(.35+.65*(h-th)/(1.-th));}
   void main(){vec4 w=iv*vec4(U*2.-1.,1.,1.);vec3 d=normalize(w.xyz/w.w);
    float s=star(d,80.,.94)*1.2+star(d,190.,.955)*.8+star(d,430.,.965)*.5;vec3 c=vec3(s)*mix(vec3(.7,.82,1.),vec3(1.,.88,.72),h3(floor(d*80.)))*.9;
    // a band of dust and gas across the sky
    float band=exp(-pow(dot(d,normalize(vec3(.3,.9,.25)))*2.6,2.));float n=fbm(d*2.4+vec3(3.,1.,7.)),m=fbm(d*5.1+vec3(9.,2.,1.)+n);
    vec3 nb=mix(vec3(.05,.08,.16),vec3(.12,.05,.14),m)*smoothstep(.35,.85,n)*band*1.3+vec3(.02,.05,.09)*smoothstep(.5,.9,m*n*1.7)*band;c+=nb*neb;c*=1.-.6*smoothstep(.5,.8,fbm(d*7.+2.))*band;
    float sd=max(dot(d,sun),0.);c+=vec3(1.,.93,.82)*(pow(sd,3000.)*60.+pow(sd,300.)*1.5+pow(sd,24.)*.08);
    // the planet: a cube seen from far off, its faces made of land, sea and cloud blocks
    vec3 X=normalize(cross(pu,pd)),Y=cross(pd,X);mat3 B=mat3(X,Y,pd);float D=1./tan(pr);vec3 ro=-vec3(0.,0.,D),rd=transpose(B)*d;
    float ca=.55,sa=.84;mat3 Rq=mat3(ca,0.,-sa,0.,1.,0.,sa,0.,ca)*mat3(1.,0.,0.,0.,.94,.34,0.,-.34,.94);vec3 o2=Rq*ro*1.,v2=Rq*rd;vec3 iv2=1./v2,t0=(-1.-o2)*iv2,t1=(1.-o2)*iv2,mn=min(t0,t1),mx=max(t0,t1);
    float ta=max(mn.x,max(mn.y,mn.z)),tb=min(mx.x,min(mx.y,mx.z));vec3 ls=Rq*(transpose(B)*sun);
    float closest=length(cross(o2,v2))-1.45;
    if(tb>ta&&ta>0.){vec3 hp=o2+v2*ta,nn=-sign(v2)*step(mn.yzx,mn.xyz)*step(mn.zxy,mn.xyz);vec3 q=floor(hp*14.-nn*.01)/14.;float l=fbm(q*3.6+3.),cl=fbm(q*5.2+vec3(t*.004,0.,0.)+11.);
     vec3 g=l>.52?mix(vec3(.2,.32,.12),vec3(.42,.36,.22),smoothstep(.55,.7,l)):mix(vec3(.02,.07,.2),vec3(.05,.16,.3),smoothstep(.3,.52,l));g=mix(g,vec3(.85,.88,.92),smoothstep(.56,.62,cl)*.85);
     g*=.85+.3*h3(floor(hp*28.-nn*.01));vec3 gr=abs(fract(hp*14.)-.5);float e=smoothstep(.44,.5,max(max(gr.x*(1.-abs(nn.x)),gr.y*(1.-abs(nn.y))),gr.z*(1.-abs(nn.z))));
     float k=dot(nn,ls);c=g*(max(k,0.)*1.5+.012)*(1.-e*.25)+vec3(.25,.5,1.)*pow(1.-max(dot(-v2,nn),0.),3.)*.35*max(k+.35,0.);}
    else c+=vec3(.25,.5,1.)*exp(-max(closest,0.)*18.)*.5*smoothstep(-1.,1.,dot(normalize(cross(cross(o2,v2),v2)),ls)+.6)*step(0.,dot(d,pd));
    o=vec4(c,0.);}`);
  // ---- a ship, built from her own blocks
  P.ship=prog(`in vec3 p;in vec4 c;in vec3 n;uniform mat4 vp;uniform mat3 R;uniform vec3 at,mid;uniform float st;out vec3 L,N,Wp;out vec4 C;
   void main(){L=p;N=n;C=c;vec3 q=p-mid;q.z*=st;Wp=at+R*q;gl_Position=vp*vec4(Wp,1.);}`,
   NOISE+LIGHT+`in vec3 L,N,Wp;in vec4 C;out vec4 o;uniform mat3 R;uniform float t,pw,em,metal;uniform vec4 gp[3],gs[3],gc[3],dm[3];
   void main(){vec3 n=normalize(N),wn=R*n,v=normalize(eye-Wp);vec3 alb=pow(C.rgb,vec3(2.2));vec3 cell=floor(L-n*.5);float hv=h3(cell);alb*=.82+.32*hv;
    vec3 f=abs(fract(L)-.5);float e=(n.x!=0.?max(f.y,f.z):n.y!=0.?max(f.x,f.z):max(f.x,f.y));float fwE=fwidth(e)*1.5;float edge=smoothstep(.42-fwE,.5,e)*(1.-smoothstep(.25,.6,fwE*6.));
    vec3 pc=floor(L/4.-n*.13);float pv=h3(pc*1.7+3.);alb*=mix(1.,.9+.18*pv,metal);vec3 pf=abs(fract(L/4.)-.5);float pe=(n.x!=0.?max(pf.y,pf.z):n.y!=0.?max(pf.x,pf.z):max(pf.x,pf.y));float fwP=fwidth(pe)*1.5;pe=smoothstep(.47-fwP,.5,pe)*metal*(1.-smoothstep(.15,.5,fwP*6.));
    vec3 col=light(alb,wn,Wp,1.-edge*.4,.7-hv*.4)*(1.-edge*.3-pe*.35);
    if(metal>0.){vec3 rf=reflect(-v,wn);float fr=.04+.5*pow(1.-max(dot(wn,v),0.),4.);vec3 env=mix(vec3(.16,.11,.07),vec3(.03,.045,.09),clamp(dot(rf,-pd)*.5+.5,0.,1.))+vec3(1.,.9,.75)*pow(max(dot(rf,sun),0.),200.)*sunI*1.5;col+=min(env*fr,vec3(.35))*metal*(.6+.6*(1.-hv));}
    // windows and lamps, which flicker when her power is failing
    float fl=pw>=1.?1.:pw*(.55+.45*step(.35,h3(vec3(floor(t*11.),cell.xz))));col+=alb*C.a*em*fl*mix(1.,.6+.8*h3(cell+3.),.5);
    // burns where she was hit
    for(int i=0;i<3;i++){if(dm[i].w<=0.)continue;float r=length(L-dm[i].xyz)/dm[i].w;float nz=fbm(L*.7+float(i)*9.);float m=smoothstep(1.2,.4,r+nz*.6-.3);col=mix(col,col*.12,m);
     float emb=m*smoothstep(.62,.8,fbm(L*1.3+vec3(0.,t*.7,0.)))*(.6+.4*sin(t*7.+hv*30.));col+=vec3(1.,.36,.08)*emb*1.6;}
    // the grip: where the beam holds her the block seams light up and a wave of light runs out over her hull
    for(int g=0;g<3;g++){if(gs[g].y<=0.)continue;float d=length(L-gp[g].xyz);float sp=smoothstep(gs[g].x,gs[g].x*.55,d),fr=exp(-pow((d-gs[g].x)/2.2,2.))*step(.01,gs[g].x);
     float lat=edge*(.55+.45*sin(d*.9-t*7.))+smoothstep(.85,.97,h3(cell+floor(t*9.)))*.6;float fall=exp(-d*.045);
     col+=gc[g].rgb*(sp*(lat*.45+.02)*fall+fr*.8)*gs[g].y;col+=gc[g].rgb*pow(1.-max(dot(wn,v),0.),3.)*.16*gs[g].y*gs[g].z;}
    o=vec4(col,0.);}`);
  // ---- real 3D models (GLB from Blender): PBR-style metal and paint, lit like the rest of the scene, with glowing parts the page can dim and tint
  P.mesh=prog(`in vec3 a;in vec3 nn;uniform mat4 vp,mw;out vec3 N,Wp,Lp;
   void main(){Lp=a;vec4 w=mw*vec4(a,1.);Wp=w.xyz;N=mat3(mw)*nn;gl_Position=vp*w;}`,
   NOISE+LIGHT+`in vec3 N,Wp,Lp;out vec4 o;uniform vec3 bc,emc,tcol;uniform vec4 mr;
    vec3 envc(vec3 r){vec3 c=mix(vec3(.012,.014,.02),vec3(.09,.12,.19),smoothstep(-.4,.9,r.y));c+=vec3(.25,.18,.35)*pow(max(0.,1.-abs(r.y-.15)*2.),3.)*.25;c+=vec3(1.,.95,.85)*pow(max(dot(r,sun),0.),220.)*7.*sunI;return c;}
    void main(){vec3 n=normalize(N);vec3 v=normalize(eye-Wp);if(dot(n,v)<0.)n=-n;float mtl=mr.x,gl=clamp(1.-mr.y,0.,1.);
     float wear=vn(Lp*90.)*.5+vn(Lp*22.)*.5;vec3 alb=bc*(.88+.24*wear);vec3 r=reflect(-v,n);float fr=pow(1.-max(dot(n,v),0.),5.);vec3 F0=mix(vec3(.04),alb,mtl);vec3 F=F0+(1.-F0)*fr;
     vec3 col=light(alb*(1.-mtl*.85),n,Wp,1.,gl*(1.+mtl*2.));col+=envc(r)*F*(.25+.75*gl*gl);
     float el=max(emc.r,max(emc.g,emc.b));col+=mix(emc,tcol*el,mr.w)*mr.z*.3;o=vec4(col,0.);}`);
  // ---- instanced blocks: the debris field, loose pieces, and the bridge you look out from
  P.cube=prog(`in vec3 a;in vec3 nn;in vec3 ip;in vec3 is;in vec4 iq;in vec4 ic;uniform mat4 vp;out vec3 N,Wp,Lc,Sz,Ln;out vec4 C,Qv;
   vec3 qr(vec4 q,vec3 v){return v+2.*cross(q.xyz,cross(q.xyz,v)+q.w*v);}
   void main(){Lc=a*is;Sz=is;Ln=nn;Qv=iq;Wp=ip+qr(iq,Lc);N=qr(iq,nn);C=ic;gl_Position=vp*vec4(Wp,1.);}`,
   NOISE+LIGHT+`in vec3 N,Wp,Lc,Sz,Ln;in vec4 C,Qv;out vec4 o;
    vec3 qr2(vec4 q,vec3 v){return v+2.*cross(q.xyz,cross(q.xyz,v)+q.w*v);}
    // space as a metal part sees it: dark below, a cool glow above, the sun as a hard highlight
    vec3 envc(vec3 r){vec3 c=mix(vec3(.012,.014,.02),vec3(.09,.12,.19),smoothstep(-.4,.9,r.y));c+=vec3(.25,.18,.35)*pow(max(0.,1.-abs(r.y-.15)*2.),3.)*.25;c+=vec3(1.,.95,.85)*pow(max(dot(r,sun),0.),220.)*7.*sunI;return c;}
    void main(){vec3 n=normalize(N);vec3 alb=pow(C.rgb,vec3(2.2));float em=C.a;
    if(em>-.5){float hv=h3(floor(Wp*1.)+floor(C.rgb*40.));alb*=.8+.35*hv;vec3 col=light(alb,n,Wp,1.,.35);if(em>0.)col+=alb*em*(1.+.3*sin(Wp.x*3.+Wp.y*5.));o=vec4(col,0.);return;}
    // a made part: metal (em -1 to -2) or painted (em -2 to -3), with bevelled edges, an inset panel line and a little wear
    float mtl=em>-2.?clamp(-em-1.,0.,1.):0.,gl=em>-2.?.9:clamp(-em-2.,0.,1.);vec3 hs=Sz*.5,dd=hs-abs(Lc);
    vec3 ln=abs(Ln);float d1,d2,h1,h2;vec3 a1,a2;if(ln.x>.5){d1=dd.y;d2=dd.z;h1=hs.y;h2=hs.z;a1=vec3(0.,sign(Lc.y),0.);a2=vec3(0.,0.,sign(Lc.z));}else if(ln.y>.5){d1=dd.x;d2=dd.z;h1=hs.x;h2=hs.z;a1=vec3(sign(Lc.x),0.,0.);a2=vec3(0.,0.,sign(Lc.z));}else{d1=dd.x;d2=dd.y;h1=hs.x;h2=hs.y;a1=vec3(sign(Lc.x),0.,0.);a2=vec3(0.,sign(Lc.y),0.);}
    float mn=min(hs.x,min(hs.y,hs.z)),mx=max(hs.x,max(hs.y,hs.z)),bw=max(min(mn*.45,mx*.08),1e-4),fw=max(fwidth(d1)+fwidth(d2),1e-5);
    float e1=1.-smoothstep(0.,bw,d1),e2=1.-smoothstep(0.,bw,d2);vec3 bn=normalize(Ln+a1*e1*1.3+a2*e2*1.3);n=normalize(qr2(Qv,bn));
    float face=min(d1,d2),ins=bw*2.6,ln2=1.-smoothstep(0.,fw*1.2+bw*.15,abs(face-ins)),big=step(ins*3.,min(h1,h2));
    float wear=vn(Wp*28.)*.5+vn(Wp*7.)*.5;alb*=.85+.3*wear;alb*=1.-ln2*big*.55;
    vec3 v=normalize(eye-Wp),r=reflect(-v,n);float fr=pow(1.-max(dot(n,v),0.),5.);vec3 F0=mix(vec3(.04),alb,mtl);vec3 F=F0+(1.-F0)*fr;
    vec3 col=light(alb*(1.-mtl*.85),n,Wp,1.,gl*(1.+mtl*2.));col+=envc(r)*F*(.35+.65*gl)*(1.-ln2*big*.6);
    col+=vec3(1.,.97,.9)*max(e1,e2)*.06*(.5+gl)*max(dot(n,sun),0.)*sunI;
    o=vec4(col,0.);}`);
  // ---- the beam, marched through as a volume. Two beams at most. Writes light, and in alpha how much it bends the picture
  try{
  P.beam=prog(FULL,NOISE+`in vec2 U;out vec4 o;uniform mat4 iv;uniform vec3 eye,cf;uniform float near,far,t;uniform sampler2D dep;
   uniform vec4 bA[2],bB[2],bP[2],bQ[2],bK[2];
   void main(){vec4 w=iv*vec4(U*2.-1.,1.,1.);vec3 d=normalize(w.xyz/w.w-eye);float z=texture(dep,U).r*2.-1.;float vz=2.*near*far/(far+near-z*(far-near));float dist=vz/max(dot(d,cf),1e-3);
    vec3 acc=vec3(0.);float bend=0.;
    for(int b=0;b<2;b++){if(bA[b].w<=0.)continue;vec3 A=bA[b].xyz,ab=bB[b].xyz-A;float L=length(ab);vec3 ax=ab/L;float head=bB[b].w,r0=bP[b].x,r1=bP[b].y,I=bP[b].z,st=bP[b].w,dir=bQ[b].x,sd=bQ[b].y,cap=bQ[b].z,ret=bQ[b].w;vec3 bk=bK[b].xyz;
     vec3 rf=abs(ax.y)<.9?vec3(0.,1.,0.):vec3(1.,0.,0.),sx=normalize(cross(ax,rf)),sy=cross(sx,ax);
     float Rm=max(r0,r1)*1.7+length(bk)+st*r1*.6;vec3 wv=eye-A;vec3 dd=d-ax*dot(d,ax),ww=wv-ax*dot(wv,ax);float qa=dot(dd,dd),qb=dot(dd,ww),qc=dot(ww,ww)-Rm*Rm;float ds=qb*qb-qa*qc;if(ds<0.||qa<1e-6)continue;ds=sqrt(ds);
     float t0=(-qb-ds)/qa,t1=(-qb+ds)/qa;float da=dot(d,ax),sa=dot(wv,ax),s0=L*ret,s1=L*head;if(abs(da)>1e-5){float ta=(s0-sa)/da,tb=(s1-sa)/da;t0=max(t0,min(ta,tb));t1=min(t1,max(ta,tb));}else if(sa<s0||sa>s1)continue;
     t0=max(t0,0.);t1=min(t1,dist);if(t1<=t0)continue;
     const int N=26;float stp=(t1-t0)/float(N);float jit=h3(vec3(gl_FragCoord.xy,t*60.));
     for(int i=0;i<N;i++){float tt=t0+(float(i)+jit)*stp;vec3 p=eye+d*tt;float s=dot(p-A,ax),u=clamp(s/L,0.,1.);
      vec3 cen=A+ax*s+bk*sin(3.14159*u);
      float kk=st*st;cen+=(sx*sin(s*.23+t*11.+sd)+sy*cos(s*.17-t*9.+sd*2.))*kk*r1*.28*sin(3.14159*u);
      vec3 q=p-cen;q-=ax*dot(q,ax);float R=mix(r0,r1,pow(u,1.4))*(1.+.7*exp(-u*L/r0*.35))*(1.+.12*sin(s*.5-t*3.*dir)*st);float r=length(q),x=r/R;if(x>1.55)continue;
      float ph=atan(dot(q,sy),dot(q,sx));float flow=s/R*.5-t*2.6*dir;
      float nz=fbm(vec3(dot(q,sx)/R*1.3,dot(q,sy)/R*1.3,s*.07-t*1.9*dir)+sd);
      float body=exp(-x*x*2.2)*(.35+.9*nz);float sheath=exp(-pow((x-.88)*7.,2.))*(.55+.6*nz);float core=exp(-x*x*22.);
      float fil=0.;for(int k=0;k<3;k++){float a=ph-s/R*.42*(1.+.6*st)+t*1.7*dir+float(k)*2.0944+sd;float dp=mod(a+3.14159,6.28318)-3.14159;fil+=exp(-dp*dp*14.)*exp(-pow((x-.6)*5.,2.));}
      float a2=-ph-s/R*.27+t*1.1*dir+sd*3.;float dp2=mod(a2+3.14159,6.28318)-3.14159;fil+=exp(-dp2*dp2*24.)*exp(-pow((x-.36)*6.,2.))*.6;
      float ring=exp(-pow((fract(flow*.32)-.5)*7.,2.))*exp(-pow((x-.8)*3.,2.));
      float hd=exp(-pow((s-s1)/(R*.55),2.))*cap*exp(-x*x*1.5);float base=exp(-pow((s-s0)/(R*.7),2.))*.9;
      float m=smoothstep(1.5,1.1,x)*smoothstep(0.,R*.4,s-s0+R*.2);
      vec3 cE=mix(vec3(.18,.45,1.),vec3(1.,.42,.1),st),cF=mix(vec3(.5,.42,1.),vec3(1.,.66,.25),st),cC=mix(vec3(.78,.9,1.),vec3(1.,.9,.7),st);
      vec3 cc=cE*(body*.1+sheath*.5+ring*.55)+cF*fil*1.1+cC*(core*.7+hd*4.+base*1.6);
      float fk=1.+st*.25*sin(t*37.+s*.3+sd)*nz;acc+=cc*m*I*fk*stp*.11;bend+=(body*.3+sheath*.5+hd*2.)*m*I*stp*.012;}}
    o=vec4(acc,bend);}`);
  }catch(e){console.error(e);P.beam=null;why2+=' beam'}
  // ---- motes caught in a beam, spiralling along it
  try{
  P.mote=prog(`in vec2 a;in vec4 r;uniform mat4 vp;uniform vec3 A,B,bk,cr,cu;uniform vec4 bp;uniform float t,dir,head,ret,sd;out vec2 V;out float F;out vec3 C;
   void main(){vec3 ab=B-A;float L=length(ab);vec3 ax=ab/L;vec3 rf=abs(ax.y)<.9?vec3(0.,1.,0.):vec3(1.,0.,0.),sx=normalize(cross(ax,rf)),sy=cross(sx,ax);
    float sp=(.035+.07*r.y)*(dir<0.?2.8:1.);float u=fract(r.x+t*sp*sign(dir+.001)*(abs(dir)<.01?0.2:1.));float s=u*L;
    float R=mix(bp.x,bp.y,pow(u,1.4));float an=r.z*6.2832+t*(.5+r.w*.9)*(r.y>.5?1.:-1.);float rad=mix(.12,1.05,sqrt(r.w))*R;
    vec3 c=A+ax*s+bk*sin(3.14159*u)+(sx*cos(an)+sy*sin(an))*rad;c+=(sx*sin(t*23.+r.x*40.)+sy*cos(t*19.+r.y*40.))*bp.w*R*.12;
    float vis=step(u,head)*step(ret,u)*sin(3.14159*u);float sz=(.12+.32*r.y*r.y)*(1.+bp.w*.6);vec3 w=c+(cr*a.x+cu*a.y)*sz;V=a;F=vis*bp.z*(.5+.5*sin(t*(3.+r.w*6.)+r.x*50.));C=mix(mix(vec3(.55,.8,1.),vec3(1.),r.y*r.y),vec3(1.,.7,.35),bp.w);gl_Position=vp*vec4(w,1.);}`,
   `in vec2 V;in float F;in vec3 C;out vec4 o;void main(){float d=dot(V,V);o=vec4(C*exp(-d*4.)*F*1.1,0.);}`);
  }catch(e){console.error(e);P.mote=null;why2+=' mote'}
  // ---- light sprites: glows, streaks, rings, lens flares, and smoke
  try{
  P.spr=prog(`in vec3 p;in vec2 uv;in vec4 c;in float md;uniform mat4 vp;out vec2 V;out vec4 C;flat out int M;void main(){V=uv;C=c;M=int(md+.5);gl_Position=vp*vec4(p,1.);}`,
   NOISE+`in vec2 V;in vec4 C;flat in int M;out vec4 o;uniform float t;void main(){float a=0.;vec2 u=V;
    if(M==0){float d=dot(u,u);a=exp(-d*5.)+exp(-d*28.)*1.5;}
    else if(M==1){float y=abs(u.y),x=abs(u.x);a=exp(-y*y*9.)*smoothstep(1.,.6,x)+exp(-y*y*60.)*.8*smoothstep(1.,.85,x);}
    else if(M==2){float r=length(u),x=abs(r-.82);a=(exp(-x*x*900.)*1.2+exp(-x*x*70.)*.35)*smoothstep(1.,.95,r);}
    else if(M==3){float d=dot(u,u);float n=fbm(vec3(u*2.2,t*.3+C.a*7.));a=smoothstep(1.,.2,d+n*.6-.3)*C.a;o=vec4(C.rgb*a*.4,a*.5);return;}
    else if(M==4){a=exp(-u.y*u.y*260.)*exp(-u.x*u.x*3.)+exp(-dot(u,u)*14.)*.4;}
    else if(M==5){float r=length(u),x=abs(r-.7);a=exp(-x*x*500.)*smoothstep(1.,.9,r)*.5+exp(-r*r*3.)*.03;o=vec4(C.rgb*a*C.a,a*C.a*.6);return;}
    o=vec4(C.rgb*a*C.a,0.);}`);
  }catch(e){console.error(e);P.spr=null;why2+=' spr'}
  P.down=prog(FULL,`in vec2 U;out vec4 o;uniform sampler2D i;uniform vec2 px;uniform float th;void main(){vec3 c=vec3(0.);
   c+=texture(i,U).rgb*.5;c+=texture(i,U+px*vec2(-1,-1)).rgb*.125;c+=texture(i,U+px*vec2(1,-1)).rgb*.125;c+=texture(i,U+px*vec2(-1,1)).rgb*.125;c+=texture(i,U+px*vec2(1,1)).rgb*.125;
   if(th>0.){float b=max(c.r,max(c.g,c.b));c*=smoothstep(th*.5,th*1.8,b);}o=vec4(min(c,vec3(80.)),1.);}`);
  P.up=prog(FULL,`in vec2 U;out vec4 o;uniform sampler2D i;uniform vec2 px;void main(){vec3 c=texture(i,U).rgb*4.;
   c+=texture(i,U+px*vec2(-1,0)).rgb*2.+texture(i,U+px*vec2(1,0)).rgb*2.+texture(i,U+px*vec2(0,-1)).rgb*2.+texture(i,U+px*vec2(0,1)).rgb*2.;
   c+=texture(i,U+px*vec2(-1,-1)).rgb+texture(i,U+px*vec2(1,-1)).rgb+texture(i,U+px*vec2(-1,1)).rgb+texture(i,U+px*vec2(1,1)).rgb;o=vec4(c/16.,1.);}`);
  // ---- the final picture: heat shimmer where the beam bends the light, bloom, a blue lens streak, ghosts, exposure, colour, vignette and grain
  P.comp=prog(FULL,NOISE+`in vec2 U;out vec4 o;uniform sampler2D scn,bl,bs;uniform float ex,bloom,flash,grain,t,asp,ca,sat,fade,shim;uniform vec3 fcol,tint;uniform vec2 pxs;
   float lu(vec3 x){x=x/(1.+x);return dot(x,vec3(.299,.587,.114));}
   vec3 fxaa(vec2 u){vec3 m=texture(scn,u).rgb,nw=texture(scn,u+vec2(-1.,-1.)*pxs).rgb,ne=texture(scn,u+vec2(1.,-1.)*pxs).rgb,sw=texture(scn,u+vec2(-1.,1.)*pxs).rgb,se=texture(scn,u+vec2(1.,1.)*pxs).rgb;float lM=lu(m),lNW=lu(nw),lNE=lu(ne),lSW=lu(sw),lSE=lu(se),mn=min(lM,min(min(lNW,lNE),min(lSW,lSE))),mx=max(lM,max(max(lNW,lNE),max(lSW,lSE)));if(mx-mn<max(.0312,mx*.125))return m;
    vec2 d=vec2(-((lNW+lNE)-(lSW+lSE)),(lNW+lSW)-(lNE+lSE));float r=max((lNW+lNE+lSW+lSE)*.03125,1./128.),rc=1./(min(abs(d.x),abs(d.y))+r);d=clamp(d*rc,-8.,8.)*pxs;vec3 A=.5*(texture(scn,u+d*(1./3.-.5)).rgb+texture(scn,u+d*(2./3.-.5)).rgb),B=A*.5+.25*(texture(scn,u-d*.5).rgb+texture(scn,u+d*.5).rgb);float lB=lu(B);return(lB<mn||lB>mx)?A:B;}

   vec3 aces(vec3 x){return clamp((x*(2.51*x+.03))/(x*(2.43*x+.59)+.14),0.,1.);}
   void main(){vec2 u=U;float bd=texture(scn,u).a;vec2 sw=vec2(fbm(vec3(u*vec2(asp,1.)*18.,t*2.3)),fbm(vec3(u*vec2(asp,1.)*18.+7.,t*2.1)))-.5;u+=sw*min(bd,1.5)*.018*shim;
    vec2 ce=u-.5;vec3 c=fxaa(u);c.r=mix(c.r,texture(scn,u-ce*ca).r,.6);c.b=mix(c.b,texture(scn,u+ce*ca*1.4).b,.6);
    vec3 b1=texture(bl,u).rgb;vec3 st=vec3(0.);for(int i=-8;i<=8;i++){st+=texture(bs,u+vec2(float(i)*.022,0.)).rgb*exp(-abs(float(i))*.28);}
    vec3 gh=vec3(0.);for(int i=1;i<4;i++){vec2 g=.5+(.5-u)*(.35*float(i)+.1);gh+=texture(bs,g).rgb*vec3(.3,.5,1.)*(.12/float(i))*smoothstep(.75,.1,length(g-.5));}
    c+=b1*bloom+st*vec3(.45,.65,1.)*.03*bloom+gh*bloom;c+=fcol*flash;c*=ex*tint;
    float vg=smoothstep(1.3,.3,length((U-.5)*vec2(asp*.75,1.)));c*=mix(.45,1.,vg);c=aces(c);float l=dot(c,vec3(.299,.587,.114));c=mix(vec3(l),c,sat);
    c=pow(max(c,0.),vec3(1./2.2));c+=(h3(vec3(U*vec2(1371.,913.),floor(t*24.)))-.5)*grain;o=vec4(c*fade,1.);}`);
  try{const FR='uniform mat4 vp;uniform vec3 at,bx,by,bz,eye;uniform float sc,q,md;vec3 wo(vec3 p){return at+(bx*p.x+by*p.y+bz*p.z)*sc;}';
  P.net=prog('in vec4 a;'+FR+`uniform float ten,push,tear,ga;out float V,G,Z;
vec3 F(float s,float an){if(md<.5){float z=-2.6+s*14.6;z=z>0.?12.*pow(z/12.,1.+1.5*max(ten,0.)):z*(1.+.7*ten);float f=z>0.?mix(1.,pow(clamp(1.-z/12.,0.,1.),1.15),ten):1.+ten*.10*z*z*.4;float w=q>0.?exp(-q*1.7)*.42*sin(z*1.7-q*24.+an*3.)*smoothstep(-2.6,0.,z)*smoothstep(12.,7.,z):0.;return vec3(cos(an)*(.92*f+w),sin(an)*(.80*f+w),z);}
 if(md<1.5||md>2.5){float rr=.05+s*(md>2.?2.4:3.4),b=md>2.?push/(1.+rr*rr*.9):push*(.55+.45/(1.+rr*rr*1.6))-rr*rr*(.34+.30*exp(-max(q,0.)*1.6)),w=q>0.?.26*exp(-q*1.5)*sin(rr*5.2-q*19.)*smoothstep(0.,.6,rr):0.;return vec3(cos(an)*rr,sin(an)*rr,b+w);}
 float z=q*58.-s*(6.+q*40.);return vec3(cos(an),sin(an),0.)*(.05+s*(.5+q*7.))+vec3(0.,0.,min(z,60.));}
void main(){vec3 p=F(a.x,a.y),p2=a.w<.5?F(a.x+.012,a.y):F(a.x,a.y+.03),w=wo(p),T=wo(p2)-w,e=w-eye;float d=length(e);w+=normalize(cross(T,e)+1e-5)*a.z*d*(a.w<.5?.0052:.0040)*(1.+1.2*exp(-abs(q)*4.));V=a.z;Z=p.z;
 float g=1.;if(md<.5){float rv=smoothstep(-2.7,-1.1,q)*15.;g=smoothstep(rv,rv-3.,abs(p.z))*(.26+.50*ten*ten);if(q>0.)g=.95*exp(-q*1.9)+2.2*exp(-abs(p.z-q*34.)*.55)*exp(-q*1.2);g*=smoothstep(12.2,10.,p.z)*smoothstep(-3.6,-1.6,p.z);if(a.w>.5)g*=.75;}
 else if(md<1.5){g=smoothstep(-.5,-.05,q)*exp(-max(q,0.)*1.5)*smoothstep(1.,.35,a.x)*(.38+1.5*exp(-abs(a.x*3.4-q*4.6)*1.6))*(a.w>.5?1.25:.55);}else{g=exp(-q*3.2)*smoothstep(1.,.1,a.x)*step(a.w,.5);}
 G=g*ga*smoothstep(.0,.06,a.x);gl_Position=vp*vec4(w,1.);}`,`in float V,G,Z;uniform vec3 ca,cb;out vec4 o;void main(){if(isnan(G)||isnan(Z)||isnan(V))discard;float x=max(0.,1.-V*V);vec3 c=mix(cb,ca,smoothstep(-1.,4.,Z));vec3 r=(1.-exp(-(c*x*x+vec3(1.)*pow(x,6.)*.7)*max(G,0.)*1.5))*.55;if(any(isnan(r)))discard;o=vec4(r,0.);}`);
  const v=[],qd=(k,f,g)=>{for(const[i,d]of[[0,-1],[1,-1],[1,1],[0,-1],[1,1],[0,1]])v.push(...(i?g:f),d,k)};for(let i=0;i<18;i++)for(let j=0;j<44;j++){const an=i/18*2*Math.PI;qd(0,[j/44,an],[(j+1)/44,an])}for(let i=1;i<15;i++)for(let j=0;j<54;j++)qd(1,[i/15,j/54*2*Math.PI],[i/15,(j+1)/54*2*Math.PI]);
  T.net=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,T.net);gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(v),gl.STATIC_DRAW);T.netN=v.length/4;
  P.wall=prog('in vec3 a;uniform mat4 vp;uniform vec3 at,rad;out vec3 D,Wq;uniform float t;void main(){D=a;float k=1.+.012*sin(a.y*7.+t*1.7)*sin(a.z*5.-t*2.3);Wq=at+rad*a*k;gl_Position=vp*vec4(Wq,1.);}',
   NOISE+`in vec3 D,Wq;uniform vec3 eye,col,rad;uniform float al,t;out vec4 o;void main(){vec3 d=normalize(D),n=normalize(d/rad);float f=1.-abs(dot(n,normalize(eye-Wq)));
   float flow=vn(vec3(d.xy*6.,d.z*3.+t*1.6)),fl=vn(vec3(d.xy*17.,d.z*5.+t*3.2)),f5=pow(f,5.),e=al*(.015+.85*f5*(.7+.6*flow)+.13*f*f*flow+.08*pow(fl,4.)*(1.+2.*f));o=vec4(col*e*.9,0.);}`);
  const bv=[],ns=32,na=48,pt=(i,j)=>{const th=i/ns*Math.PI,ph=j/na*2*Math.PI;return[Math.sin(th)*Math.cos(ph),Math.sin(th)*Math.sin(ph),Math.cos(th)]};for(let i=0;i<ns;i++)for(let j=0;j<na;j++){const A=pt(i,j),B=pt(i+1,j),C=pt(i+1,j+1),Dd=pt(i,j+1);bv.push(...A,...B,...C,...A,...C,...Dd)}
  T.ball=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,T.ball);gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(bv),gl.STATIC_DRAW);T.ballN=bv.length/3}catch(e){console.error(e);P.net=null;P.wall=null;why2+=' net'}
  T.spb=gl.createBuffer();T.spi=gl.createBuffer();T.cubeI=gl.createBuffer();T.moteI=gl.createBuffer();
  {const v=[];const F=[[0,1,2,1],[0,1,2,-1],[1,2,0,1],[1,2,0,-1],[2,0,1,1],[2,0,1,-1]];for(const[a,b,c,sg]of F){const n=[0,0,0];n[a]=sg;const C=sg>0?[[-1,-1],[1,-1],[1,1],[-1,-1],[1,1],[-1,1]]:[[-1,-1],[1,1],[1,-1],[-1,-1],[-1,1],[1,1]];
    for(const[x,y]of C){const o=[0,0,0];o[a]=.5*sg;o[b]=.5*x;o[c]=.5*y;v.push(...o,...n)}}
   T.cube=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,T.cube);gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(v),gl.STATIC_DRAW)}
  {const q=[-1,-1,1,-1,1,1,-1,-1,1,1,-1,1];T.quad=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,T.quad);gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(q),gl.STATIC_DRAW);
   const r=new Float32Array(2400*4);let s=7;const rnd=()=>{s=(s*16807)%2147483647;return s/2147483647};for(let i=0;i<r.length;i++)r[i]=rnd();gl.bindBuffer(gl.ARRAY_BUFFER,T.moteI);gl.bufferData(gl.ARRAY_BUFFER,r,gl.STATIC_DRAW)}
  T.vao=gl.createVertexArray();gl.bindVertexArray(T.vao);ready=true;return true}

function size(w,h,again){if(w===W&&h===H&&!again)return;W=w;H=h;cv.width=w;cv.height=h;
  for(const k in RT){const r=RT[k];if(r.t)gl.deleteTexture(r.t);if(r.f)gl.deleteFramebuffer(r.f)}RT={};
  const col=ctex(w,h),dep=gl.createTexture();gl.bindTexture(gl.TEXTURE_2D,dep);gl.texImage2D(gl.TEXTURE_2D,0,gl.DEPTH_COMPONENT24,w,h,0,gl.DEPTH_COMPONENT,gl.UNSIGNED_INT,null);
  for(const[k,v]of[[gl.TEXTURE_MIN_FILTER,gl.NEAREST],[gl.TEXTURE_MAG_FILTER,gl.NEAREST],[gl.TEXTURE_WRAP_S,gl.CLAMP_TO_EDGE],[gl.TEXTURE_WRAP_T,gl.CLAMP_TO_EDGE]])gl.texParameteri(gl.TEXTURE_2D,k,v);
  RT.main={t:col,d:dep,f:fbo(col,dep),w,h};if(gl.checkFramebufferStatus(gl.FRAMEBUFFER)!==gl.FRAMEBUFFER_COMPLETE){if(HDR){HDR=false;return size(w,h,true)}why='this GPU cannot draw the film';}RT.vol={f:fbo(col,null),w,h};RT.bl=[];let bw=w,bh=h;for(let i=0;i<6;i++){bw=Math.max(1,bw>>1);bh=Math.max(1,bh>>1);const t=ctex(bw,bh);RT.bl.push({t,f:fbo(t,null),w:bw,h:bh})}}

// ---------- ships ----------
const SHIPS={};
async function inflate(b64){const raw=Uint8Array.from(atob(b64),c=>c.charCodeAt(0));return new Uint8Array(await new Response(new Blob([raw]).stream().pipeThrough(new DecompressionStream('deflate-raw'))).arrayBuffer())}
// the ships come baked: each one's block faces already merged into squares, so a phone only has to build a vertex buffer
async function ship(id){if(SHIPS[id])return SHIPS[id];const r=await fetch('ships/'+id+'.mesh.json');if(!r.ok)throw new Error('ship file '+id+' '+r.status);const s=await r.json();
  const raw=await inflate(s.q),q=new Uint16Array(raw.buffer,raw.byteOffset,raw.byteLength>>1),n=s.quads,cols=s.cols.map(c=>[...hex(c[0]),c[1]]);
  const buf=new ArrayBuffer(n*4*20),f32=new Float32Array(buf),u8=new Uint8Array(buf),i8=new Int8Array(buf),idx=new Uint32Array(n*6),AX=[[0,1,2],[1,2,0],[2,0,1]];
  for(let k=0;k<n;k++){const o=k*7,A=q[o]&3,neg=q[o]>>2&1,pa=q[o+1],u=q[o+2],v=q[o+3],w=q[o+4],h=q[o+5],cc=cols[q[o+6]]||[.5,.5,.5,0],Ua=AX[A][1],Va=AX[A][2];
    const cs=[[0,0],[w,0],[w,h],[0,h]];for(let c=0;c<4;c++){const vi=k*4+c,b5=vi*5;const pq=[0,0,0];pq[A]=pa;pq[Ua]=u+cs[c][0];pq[Va]=v+cs[c][1];f32[b5]=pq[0];f32[b5+1]=pq[1];f32[b5+2]=pq[2];
      const b8=vi*20;u8[b8+12]=cc[0]*255;u8[b8+13]=cc[1]*255;u8[b8+14]=cc[2]*255;u8[b8+15]=cc[3]*255;i8[b8+16]=A===0?(neg?-127:127):0;i8[b8+17]=A===1?(neg?-127:127):0;i8[b8+18]=A===2?(neg?-127:127):0}
    const v0=k*4,ii=k*6;if(neg){idx[ii]=v0;idx[ii+1]=v0+2;idx[ii+2]=v0+1;idx[ii+3]=v0;idx[ii+4]=v0+3;idx[ii+5]=v0+2}else{idx[ii]=v0;idx[ii+1]=v0+1;idx[ii+2]=v0+2;idx[ii+3]=v0;idx[ii+4]=v0+2;idx[ii+5]=v0+3}}
  const vb=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,vb);gl.bufferData(gl.ARRAY_BUFFER,buf,gl.STATIC_DRAW);const ib=gl.createBuffer();gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,ib);gl.bufferData(gl.ELEMENT_ARRAY_BUFFER,idx,gl.STATIC_DRAW);
  const S={id,size:s.size,mid:s.size.map(v=>v/2),vb,ib,n:idx.length,g:null,X:0,Y:0,Z:0};
  // the block grid, only for a ship the beam has to find a hull point on
  if(s.runs){const X=s.size[0]+2,Y=s.size[1]+2,Z=s.size[2]+2,b=await inflate(s.runs),g=new Uint8Array(X*Y*Z);for(let i=0,o=0;i<b.length;){const v=b[i++];let l=0,k=0,c;do{c=b[i++];l|=(c&127)<<k;k+=7}while(c&128);if(v)g.fill(v,o,o+l);o+=l}Object.assign(S,{g,X,Y,Z})}
  SHIPS[id]=S;return S}
const solid=(S,p)=>{if(!S.g)return false;const x=Math.floor(p[0])+1,y=Math.floor(p[1])+1,z=Math.floor(p[2])+1;if(x<1||y<1||z<1||x>=S.X-1||y>=S.Y-1||z>=S.Z-1)return false;return S.g[x+S.X*y+S.X*S.Y*z]>1};

// ---------- drawing ----------
function full(){gl.bindBuffer(gl.ARRAY_BUFFER,T.tri);gl.enableVertexAttribArray(0);gl.vertexAttribPointer(0,2,gl.FLOAT,false,0,0);gl.drawArrays(gl.TRIANGLES,0,3);gl.disableVertexAttribArray(0)}
function lightU(sc){const o={sun:sc.sun,pd:sc.pd,eye:sc.cam.eye,sunI:sc.sunI??2.1};const A=new Float32Array(8),B=new Float32Array(8),C=new Float32Array(8);
  (sc.beams||[]).slice(0,2).forEach((b,i)=>{if(!b.on)return;const e=V(b.A,sub(b.B,b.A),b.head);A.set([...V(b.A,sub(b.B,b.A),b.ret||0),b.light??6],i*4);B.set([...e,b.lr??14],i*4);C.set([...(b.lc||[.3,.55,1]),0],i*4)});
  o.bA=A;o.bB=B;o.bC=C;const pl=new Float32Array(32),pc=new Float32Array(32);const L=(sc.lamps||[]).slice(0,8);L.forEach((l,i)=>{pl.set([...l.p,l.r],i*4);pc.set([...l.c,l.i],i*4)});o.pl=pl;o.pc=pc;o.npl=L.length;return o}
function setLight(p,lu){gl.useProgram(p.p);for(const k of['bA','bB','bC','pl','pc'])if(p.u[k])gl.uniform4fv(p.u[k],lu[k]);Uf(p,{sun:lu.sun,pd:lu.pd,eye:lu.eye,sunI:lu.sunI});if(p.u.npl)gl.uniform1i(p.u.npl,lu.npl)}

function drawShips(sc,vp,lu){const p=P.ship;setLight(p,lu);Uf(p,{vp,t:sc.t});gl.enable(gl.DEPTH_TEST);gl.depthMask(true);gl.disable(gl.BLEND);gl.enable(gl.CULL_FACE);gl.cullFace(gl.BACK);
  for(const s of sc.ships){const S=s.S;if(!S||s.hide)continue;const R=s.R;gl.uniformMatrix3fv(p.u.R,false,[...R[0],...R[1],...R[2]]);Uf(p,{at:s.at,mid:S.mid,pw:s.pw??1,em:s.em??1,metal:s.metal??0,st:s.st??1});
    const G=s.grips||[],gp=new Float32Array(12),gs=new Float32Array(12),gc=new Float32Array(12);G.slice(0,3).forEach((g,i)=>{gp.set([...g.p,0],i*4);gs.set([g.r,g.i,g.rim??1,0],i*4);gc.set([...g.c,1],i*4)});gl.uniform4fv(p.u.gp,gp);gl.uniform4fv(p.u.gs,gs);gl.uniform4fv(p.u.gc,gc);
    const dm=new Float32Array(12);(s.dmg||[]).slice(0,3).forEach((d,i)=>dm.set([...d.p,d.r],i*4));gl.uniform4fv(p.u.dm,dm);
    gl.bindBuffer(gl.ARRAY_BUFFER,S.vb);const at=(nm,n,ty,nz,o)=>{const l=p.a[nm];if(l==null||l<0)return;gl.enableVertexAttribArray(l);gl.vertexAttribPointer(l,n,ty,nz,20,o)};
    at('p',3,gl.FLOAT,false,0);at('c',4,gl.UNSIGNED_BYTE,true,12);at('n',3,gl.BYTE,true,16);gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,S.ib);gl.drawElements(gl.TRIANGLES,S.n,gl.UNSIGNED_INT,0);
    for(const nm of['p','c','n'])if(p.a[nm]>=0)gl.disableVertexAttribArray(p.a[nm])}
  gl.disable(gl.CULL_FACE)}
function drawCubes(list,vp,lu){if(!list||!list.n)return;const p=P.cube;setLight(p,lu);Uf(p,{vp});gl.enable(gl.DEPTH_TEST);gl.depthMask(true);gl.disable(gl.BLEND);gl.disable(gl.CULL_FACE);
  gl.bindBuffer(gl.ARRAY_BUFFER,T.cube);const A=(nm,n,s,o)=>{const l=p.a[nm];if(l==null||l<0)return -1;gl.enableVertexAttribArray(l);gl.vertexAttribPointer(l,n,gl.FLOAT,false,s,o);return l};A('a',3,24,0);A('nn',3,24,12);
  gl.bindBuffer(gl.ARRAY_BUFFER,T.cubeI);gl.bufferData(gl.ARRAY_BUFFER,list.d.subarray(0,list.n*14),gl.STREAM_DRAW);const ins=[['ip',3,0],['is',3,12],['iq',4,24],['ic',4,40]].map(([nm,n,o])=>{const l=A(nm,n,56,o);if(l>=0)gl.vertexAttribDivisor(l,1);return l});
  gl.drawArraysInstanced(gl.TRIANGLES,0,36,list.n);for(const l of ins)if(l>=0){gl.vertexAttribDivisor(l,0);gl.disableVertexAttribArray(l)}for(const nm of['a','nn'])if(p.a[nm]>=0)gl.disableVertexAttribArray(p.a[nm]);gl.disable(gl.CULL_FACE)}
// a GLB file: each node's triangles in its own buffers, and its material's colour, metal, roughness and glow
const MESH={};
function glb(name,buf){const dv=new DataView(buf);if(dv.getUint32(0,true)!==0x46546C67)throw new Error('not a GLB: '+name);let o=12,J=null,B=null;
  while(o<buf.byteLength){const n=dv.getUint32(o,true),ty=dv.getUint32(o+4,true);if(ty===0x4E4F534A)J=JSON.parse(new TextDecoder().decode(new Uint8Array(buf,o+8,n)));else if(ty===0x004E4942)B=o+8;o+=8+n}
  const acc=i=>{const a=J.accessors[i],bv=J.bufferViews[a.bufferView],off=B+(bv.byteOffset||0)+(a.byteOffset||0),k={SCALAR:1,VEC2:2,VEC3:3,VEC4:4}[a.type];
   return a.componentType===5126?new Float32Array(buf.slice(off,off+a.count*k*4)):a.componentType===5125?new Uint32Array(buf.slice(off,off+a.count*4)):a.componentType===5123?new Uint32Array(new Uint16Array(buf.slice(off,off+a.count*2))):new Uint32Array(new Uint8Array(buf.slice(off,off+a.count)))};
  const mats=(J.materials||[]).map(m=>{const pb=m.pbrMetallicRoughness||{},bc=(pb.baseColorFactor||[1,1,1,1]).slice(0,3),es=m.extensions?.KHR_materials_emissive_strength?.emissiveStrength??1,em=(m.emissiveFactor||[0,0,0]).map(x=>x*es);
   return{bc,met:pb.metallicFactor??1,rou:pb.roughnessFactor??1,em,tint:em[2]>em[0]*1.2}});
  for(const nd of J.nodes){if(nd.mesh==null)continue;const prims=[];for(const pr of J.meshes[nd.mesh].primitives){const P=acc(pr.attributes.POSITION),N=acc(pr.attributes.NORMAL),I=acc(pr.indices),n=P.length/3,v=new Float32Array(n*6);
    for(let i=0;i<n;i++){v.set(P.subarray(i*3,i*3+3),i*6);v.set(N.subarray(i*3,i*3+3),i*6+3)}
    const vb=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,vb);gl.bufferData(gl.ARRAY_BUFFER,v,gl.STATIC_DRAW);const ib=gl.createBuffer();gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,ib);gl.bufferData(gl.ELEMENT_ARRAY_BUFFER,I,gl.STATIC_DRAW);
    prims.push({vb,ib,n:I.length,m:mats[pr.material]||{bc:[.5,.5,.5],met:0,rou:.5,em:[0,0,0],tint:false}})}
   MESH[nd.name]=prims}
  return Object.keys(MESH).length}
function drawMeshes(list,vp,lu){if(!list||!list.length)return;const p=P.mesh;setLight(p,lu);Uf(p,{vp});gl.enable(gl.DEPTH_TEST);gl.depthMask(true);gl.disable(gl.BLEND);gl.disable(gl.CULL_FACE);
  const la=p.a.a,ln=p.a.nn;gl.enableVertexAttribArray(la);if(ln!=null&&ln>=0)gl.enableVertexAttribArray(ln);
  for(const m of list){const prims=MESH[m.id];if(!prims)continue;gl.uniformMatrix4fv(p.u.mw,false,m.m);const tc=m.tc||[1,1,1];gl.uniform3f(p.u.tcol,tc[0],tc[1],tc[2]);
   for(const q of prims){const M=q.m;gl.uniform3f(p.u.bc,M.bc[0],M.bc[1],M.bc[2]);gl.uniform3f(p.u.emc,M.em[0],M.em[1],M.em[2]);gl.uniform4f(p.u.mr,M.met,M.rou,m.g??1,M.tint&&m.tc?1:0);
    gl.bindBuffer(gl.ARRAY_BUFFER,q.vb);gl.vertexAttribPointer(la,3,gl.FLOAT,false,24,0);if(ln!=null&&ln>=0)gl.vertexAttribPointer(ln,3,gl.FLOAT,false,24,12);
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,q.ib);gl.drawElements(gl.TRIANGLES,q.n,gl.UNSIGNED_INT,0)}}
  gl.disableVertexAttribArray(la);if(ln!=null&&ln>=0)gl.disableVertexAttribArray(ln);gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,null)}
function drawMotes(sc,vp,cam){const p=P.mote;if(!p)return;gl.useProgram(p.p);gl.enable(gl.DEPTH_TEST);gl.depthMask(false);gl.enable(gl.BLEND);gl.blendFunc(gl.ONE,gl.ONE);
  const f=nor(sub(cam.at,cam.eye)),cr=nor(crs(f,cam.up||[0,1,0])),cu=crs(cr,f);
  for(const b of sc.beams||[]){if(!b.on||!b.motes)continue;Uf(p,{vp,A:b.A,B:b.B,bk:b.bend||[0,0,0],cr,cu,bp:[b.r0,b.r1,b.motes,b.strain||0],t:sc.t+(b.seed||0)*13,dir:b.dir??1,head:b.head,ret:b.ret||0});
    gl.bindBuffer(gl.ARRAY_BUFFER,T.quad);gl.enableVertexAttribArray(0);gl.vertexAttribPointer(0,2,gl.FLOAT,false,0,0);const l=p.a.r;gl.bindBuffer(gl.ARRAY_BUFFER,T.moteI);gl.enableVertexAttribArray(l);gl.vertexAttribPointer(l,4,gl.FLOAT,false,0,(b.seed||0)*16*600);gl.vertexAttribDivisor(l,1);
    gl.drawArraysInstanced(gl.TRIANGLES,0,6,b.nm||900);gl.vertexAttribDivisor(l,0);gl.disableVertexAttribArray(l);gl.disableVertexAttribArray(0)}
  gl.depthMask(true)}
// sprites: {k:'glow'|'streak'|'ring'|'smoke'|'flare'|'wave', p, s, c:[r,g,b,a], a (streak end), n (ring normal), w}
const KM={glow:0,streak:1,ring:2,smoke:3,flare:4,wave:5};
function sprites(list,cam){const v=[],ix=[];let n=0;const f=nor(sub(cam.at,cam.eye)),R=nor(crs(f,cam.up||[0,1,0])),Uu=crs(R,f);
  const put=(c4,col,m)=>{const uv=[[-1,-1],[1,-1],[1,1],[-1,1]];for(let k=0;k<4;k++)v.push(...c4[k],uv[k][0],uv[k][1],col[0],col[1],col[2],col[3]??1,m);ix.push(n,n+1,n+2,n,n+2,n+3);n+=4};
  for(const q of list){const m=KM[q.k];const c=q.c;
    if(q.k==='streak'){const a=q.a,b=q.p,d=nor(sub(b,a)),mid=mul(V(a,b),.5),toE=nor(sub(cam.eye,mid)),sd=mul(nor(crs(d,toE)),q.w),hl=mul(sub(b,a),.5);put([V(sub(mid,hl),sd,-1),V(V(mid,hl),sd,-1),V(V(mid,hl),sd),V(sub(mid,hl),sd)],c,m)}
    else if((q.k==='ring'||q.k==='wave')&&q.n){const nn=nor(q.n),r0=Math.abs(nn[1])<.9?[0,1,0]:[1,0,0],a=mul(nor(crs(nn,r0)),q.s),b=mul(nor(crs(nn,a)),q.s);put([V(sub(q.p,a),b,-1),V(V(q.p,a),b,-1),V(V(q.p,a),b),V(sub(q.p,a),b)],c,m)}
    else if(q.k==='flare'){const r=mul(R,q.s*(q.ar||6)),u=mul(Uu,q.s);put([V(sub(q.p,r),u,-1),V(V(q.p,r),u,-1),V(V(q.p,r),u),V(sub(q.p,r),u)],c,m)}
    else{const r=mul(R,q.s),u=mul(Uu,q.s);put([V(sub(q.p,r),u,-1),V(V(q.p,r),u,-1),V(V(q.p,r),u),V(sub(q.p,r),u)],c,m)}}
  return{v:new Float32Array(v),i:new Uint32Array(ix),n:ix.length}}
function drawSprites(Q,vp,t,blend){if(!Q.n||!P.spr)return;const p=P.spr;gl.useProgram(p.p);Uf(p,{vp,t});gl.enable(gl.DEPTH_TEST);gl.depthMask(false);gl.enable(gl.BLEND);
  if(blend==='smoke')gl.blendFuncSeparate(gl.ONE,gl.ONE_MINUS_SRC_ALPHA,gl.ZERO,gl.ONE);else gl.blendFunc(gl.ONE,gl.ONE);
  gl.bindBuffer(gl.ARRAY_BUFFER,T.spb);gl.bufferData(gl.ARRAY_BUFFER,Q.v,gl.STREAM_DRAW);gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,T.spi);gl.bufferData(gl.ELEMENT_ARRAY_BUFFER,Q.i,gl.STREAM_DRAW);
  const s=10*4,at=(nm,k,o)=>{const l=p.a[nm];if(l==null||l<0)return;gl.enableVertexAttribArray(l);gl.vertexAttribPointer(l,k,gl.FLOAT,false,s,o*4)};at('p',3,0);at('uv',2,3);at('c',4,5);at('md',1,9);
  gl.drawElements(gl.TRIANGLES,Q.n,gl.UNSIGNED_INT,0);for(const nm of['p','uv','c','md'])if(p.a[nm]>=0)gl.disableVertexAttribArray(p.a[nm]);gl.depthMask(true)}

function drawWarp(sc,vp,cam){const nets=sc.nets||[],walls=sc.walls||[];if(!nets.length&&!walls.length)return;gl.enable(gl.DEPTH_TEST);gl.depthMask(false);gl.enable(gl.BLEND);gl.blendFunc(gl.ONE,gl.ONE);gl.disable(gl.CULL_FACE);
  if(P.net)for(const o of nets){const p=P.net;gl.useProgram(p.p);Uf(p,{vp,at:o.at,bx:o.f[0],by:o.f[1],bz:o.f[2],eye:cam.eye,sc:o.sc,q:o.q,md:o.md,ten:o.ten||0,push:o.push||0,tear:0,ga:o.ga??1,ca:o.ca||[.5,.78,1],cb:o.cb||[1,.55,.2]});
   gl.bindBuffer(gl.ARRAY_BUFFER,T.net);gl.enableVertexAttribArray(0);gl.vertexAttribPointer(0,4,gl.FLOAT,false,0,0);gl.drawArrays(gl.TRIANGLES,0,T.netN);gl.disableVertexAttribArray(0)}
  if(P.wall)for(const o of walls){const p=P.wall;gl.useProgram(p.p);Uf(p,{vp,at:o.at,rad:o.rad,eye:cam.eye,col:o.col,al:o.al,t:sc.t});gl.bindBuffer(gl.ARRAY_BUFFER,T.ball);gl.enableVertexAttribArray(0);gl.vertexAttribPointer(0,3,gl.FLOAT,false,0,0);gl.drawArrays(gl.TRIANGLES,0,T.ballN);gl.disableVertexAttribArray(0)}
  gl.depthMask(true)}
function frame(sc){if(!ready)return null;const cam=sc.cam,asp=W/H,near=cam.near||.5,far=cam.far||9000;
  const proj=persp(cam.fov,asp,near,far),view=lookAt(cam.eye,cam.at,cam.up||[0,1,0]),vp=mm(proj,view);const vr=view.slice();vr[12]=vr[13]=vr[14]=0;const ivs=inv(mm(proj,vr));
  gl.bindFramebuffer(gl.FRAMEBUFFER,RT.main.f);gl.viewport(0,0,W,H);gl.clearColor(0,0,0,0);gl.clearDepth(1);gl.depthMask(true);gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);
  gl.disable(gl.DEPTH_TEST);gl.disable(gl.BLEND);const s=P.sky;gl.useProgram(s.p);Uf(s,{iv:new Float32Array(ivs),sun:sc.sun,pd:sc.pd,pu:sc.pu||[0,1,0],pr:sc.pr||.3,t:sc.t,neb:sc.neb??1});full();
  const lu=lightU(sc);drawShips(sc,vp,lu);drawCubes(sc.cubes,vp,lu);drawMeshes(sc.meshes,vp,lu);
  const S=sprites(sc.sprites||[],cam),sm=sprites((sc.sprites||[]).filter(q=>q.k==='smoke'),cam);
  // smoke first, over the hulls; then the beam volume, motes and light
  drawSprites(sm,vp,sc.t,'smoke');
  const b=P.beam;if(b){gl.bindFramebuffer(gl.FRAMEBUFFER,RT.vol.f);gl.disable(gl.DEPTH_TEST);gl.enable(gl.BLEND);gl.blendFunc(gl.ONE,gl.ONE);gl.useProgram(b.p);
  const A=new Float32Array(8),B=new Float32Array(8),Pp=new Float32Array(8),Qq=new Float32Array(8),K=new Float32Array(8);
  (sc.beams||[]).slice(0,2).forEach((x,i)=>{if(!x.on)return;A.set([...x.A,1],i*4);B.set([...x.B,x.head],i*4);Pp.set([x.r0,x.r1,x.I??1,x.strain||0],i*4);Qq.set([x.dir??1,x.seed||0,x.cap||0,x.ret||0],i*4);K.set([...(x.bend||[0,0,0]),0],i*4)});
  for(const[k,v]of[['bA',A],['bB',B],['bP',Pp],['bQ',Qq],['bK',K]])gl.uniform4fv(b.u[k],v);
  gl.activeTexture(gl.TEXTURE0);gl.bindTexture(gl.TEXTURE_2D,RT.main.d);gl.uniform1i(b.u.dep,0);Uf(b,{iv:new Float32Array(inv(vp)),eye:cam.eye,cf:nor(sub(cam.at,cam.eye)),near,far,t:sc.t});
  if((sc.beams||[]).some(x=>x.on))full();}
  gl.bindFramebuffer(gl.FRAMEBUFFER,RT.main.f);drawMotes(sc,vp,cam);{const ix=filterIdx(S,sc.sprites);drawSprites({v:S.v,i:ix,n:ix.length},vp,sc.t,'add')}
  drawWarp(sc,vp,cam);
  // bloom
  const d=P.down,u=P.up;gl.disable(gl.DEPTH_TEST);gl.disable(gl.BLEND);gl.useProgram(d.p);let prev=RT.main;
  for(let i=0;i<RT.bl.length;i++){const r=RT.bl[i];gl.bindFramebuffer(gl.FRAMEBUFFER,r.f);gl.viewport(0,0,r.w,r.h);gl.activeTexture(gl.TEXTURE0);gl.bindTexture(gl.TEXTURE_2D,prev.t);gl.uniform1i(d.u.i,0);Uf(d,{px:[1/prev.w,1/prev.h],th:i===0?(sc.post?.th??1.2):0});full();prev=r}
  gl.useProgram(u.p);gl.enable(gl.BLEND);gl.blendFunc(gl.ONE,gl.ONE);for(let i=RT.bl.length-1;i>0;i--){const r=RT.bl[i-1],s2=RT.bl[i];gl.bindFramebuffer(gl.FRAMEBUFFER,r.f);gl.viewport(0,0,r.w,r.h);gl.bindTexture(gl.TEXTURE_2D,s2.t);gl.uniform1i(u.u.i,0);Uf(u,{px:[1/s2.w,1/s2.h]});full()}
  gl.disable(gl.BLEND);gl.bindFramebuffer(gl.FRAMEBUFFER,null);gl.viewport(0,0,W,H);const c=P.comp;gl.useProgram(c.p);
  const bind=(k,unit,t)=>{gl.activeTexture(gl.TEXTURE0+unit);gl.bindTexture(gl.TEXTURE_2D,t);gl.uniform1i(c.u[k],unit)};bind('scn',0,RT.main.t);bind('bl',1,RT.bl[0].t);bind('bs',2,RT.bl[2].t);
  const po=sc.post||{};Uf(c,{ex:po.ex??1,bloom:(po.bloom??1)*.22,flash:po.flash||0,fcol:po.fcol||[.6,.8,1],grain:po.grain??.03,t:sc.t,asp,ca:po.ca??.0018,sat:po.sat??1.05,fade:po.fade??1,shim:po.shim??1,tint:po.tint||[1,1,1],pxs:[1/W,1/H]});full();gl.activeTexture(gl.TEXTURE0);
  return vp}
// the additive sprite pass skips smoke, which was drawn already
function filterIdx(S,list){const keep=[];let k=0;for(const q of list||[]){if(q.k!=='smoke')for(let j=0;j<6;j++)keep.push(S.i[k*6+j]);k++}return new Uint32Array(keep)}
function project(vp,p){const x=vp[0]*p[0]+vp[4]*p[1]+vp[8]*p[2]+vp[12],y=vp[1]*p[0]+vp[5]*p[1]+vp[9]*p[2]+vp[13],w=vp[3]*p[0]+vp[7]*p[1]+vp[11]*p[2]+vp[15];return{x:(x/w*.5+.5),y:(1-(y/w*.5+.5)),w}}
return{init,size,ship,solid,frame,glb,get meshes(){return Object.keys(MESH)},project,get ready(){return ready},get why(){return why},get missing(){return why2},get hdr(){return HDR},get w(){return W},get h(){return H}};
})();
