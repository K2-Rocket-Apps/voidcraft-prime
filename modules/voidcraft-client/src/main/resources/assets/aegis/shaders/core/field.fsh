#version 150

uniform sampler2D Scene;
uniform sampler2D Depth;
uniform mat4 Inverse;
uniform vec4 Eye;
uniform vec4 Phase;
uniform vec2 Comfort;
uniform vec3 Radii;
in vec2 uv;
out vec4 fragColor;

float sq(float x) { return x*x; }
float hash(vec2 x) { return fract(sin(dot(x,vec2(45.17,97.41)))*43758.54); }
vec3 hex(vec2 p) {
    vec2 s=vec2(1.,1.73205);
    vec2 a=mod(p,s)-s*.5;
    vec2 b=mod(p+s*.5,s)-s*.5;
    vec2 g=dot(a,a)<dot(b,b)?a:b;
    vec2 r=abs(g);
    float d=max(r.x,dot(r,vec2(.5,.866)));
    return vec3(1.-smoothstep(.0,.049,.5-d),hash(p-g),d);
}
void main() {
    vec3 source=texture(Scene,uv).rgb;
    fragColor=vec4(source,1.);
    vec4 farPoint=Inverse*vec4(uv*2.-1.,texture(Depth,uv).r*2.-1.,1.);
    vec3 ray=farPoint.xyz/farPoint.w;
    float wall=length(ray);
    ray/=max(wall,.0001);
    float t=Phase.x;
    float k=Phase.w;
    float strain=Phase.z;
    vec3 radii=Radii*(1.+.075*sin(6.28*k)-.29*k*k);
    vec3 ro=Eye.xyz/radii;
    vec3 rd=ray/radii;
    float a=dot(rd,rd), b=dot(ro,rd), c=dot(ro,ro)-1.;
    bool within=c<0.;
    float delta=b*b-a*c;
    if(delta<=0.) discard;
    float z=(-b+(within?1.:-1.)*sqrt(delta))/a;
    if(z<0. || z>wall) discard;
    vec3 n=normalize(ro+rd*z);
    vec3 normal=normalize(n/radii);
    float rim=pow(1.-abs(dot(normal,ray)),2.25);
    float clock=t*Comfort.y;
    float lat=asin(n.y);
    vec2 sphere=vec2(atan(n.x,n.z)*6.3662,lat*8.);
    float drift=sin(13.*n.y+4.*n.x+clock*.08)+cos(8.*n.z-clock*.06);
    float lines=pow(.5+.5*sin(53.*lat+drift+clock*.12),12.);
    float noise=sin(dot(n,vec3(11.,9.,12.))+clock*.17);
    vec3 grid=hex(sphere);
    float edge=grid.x;
    float seed=grid.y;
    float fault=strain*(.35+.65*sq(sin(t*.41+seed*7.)));
    float front=(n.y+1.)*.5-Phase.y*1.22+.11+noise*.035;
    float visible=1.-smoothstep(-.025,.025,front);
    float build=exp(-abs(front)*38.)*smoothstep(.0,.08,Phase.y);
    vec3 cyan=vec3(.055,.73,1.);
    vec3 tint=mix(cyan,vec3(1.,.21,.05),strain*strain*.88);
    float inner=within?.11:1.;
    float flow=exp(-abs(12.*lat+drift+2.*sin(n.x*4.+clock*.047))*2.);
    vec3 base=tint*(.029+.048*lines+.15*edge*(.44+.32*drift)+.81*rim+.25*pow(rim,6.)+flow*.18);
    base+=tint*edge*rim*.62;
    base+=tint*(.21+.58*edge)*fault*Comfort.x;
    base*=inner*visible;
    float drop=smoothstep(.05,.68,k);
    float shards=smoothstep(k-.09,k+.06,seed);
    base*=mix(1.,shards,drop);
    float ring=exp(-abs(n.y+.15+sin(n.x*6.)*.09)*16.)*sin(3.14159*k);
    float pop=exp(-sq((k-.13)*11.))*smoothstep(0.,.065,k);
    float crack=exp(-abs(sin(4.*sphere.x+drift)+cos(sphere.y*3.5+noise))*18.);
    float fragments=clamp(1.-abs(k-seed)*7.,0.,1.)*smoothstep(.07,.33,k)*(1.-k);
    base+=tint*inner*(.23*crack*strain+fragments*(.42+1.55*edge));
    base+=cyan*inner*edge*shards*drop*(1.-k)*1.6;
    vec3 flare=cyan*(.46+edge)*build;
    flare+=(vec3(1.,.53,.23)*(pop*(.4+edge)+ring*1.6)+cyan*edge*drop*shards*.8*(1.-k));
    flare*=Comfort.x*(within?.36:1.);
    vec4 gradient=inverse(Inverse)*vec4(normal*(.04*lines+.18*build+.2*ring),0.);
    vec2 offset=clamp(gradient.xy*.013,vec2(-.03),vec2(.03))*Comfort.y;
    vec3 warped=texture(Scene,clamp(uv+offset,.001,.999)).rgb;
    float fade=smoothstep(0.,.052,wall-z);
    vec3 energy=base+flare;
    fragColor.rgb+=fade*(warped-source+energy*(1.-.53*warped)-warped*min(.21,energy.b*.22));
}
