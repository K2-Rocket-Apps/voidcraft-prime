#version 150
uniform sampler2D Depth;
uniform sampler2D Scene;
uniform mat4 AxInverse;
uniform int AxCount;
// Start.xyz camera-relative, w elapsed ticks. End.w selects the effect.
// Tint.w is the lifetime in ticks, RGB is linear light.
uniform vec4 Start[16];
uniform vec4 End[16];
uniform vec4 Tint[16];
uniform float Width[16];
uniform float Intensity[16];
in vec2 uv;
out vec4 fragColor;

float gaussian(float x) { return exp(-x*x); }
float fog(float r, float reach) {
    float t = max(0.0, 1.0 - r/reach);
    return t*t;
}

void main() {
    float device = texture(Depth, uv).r;
    vec4 p = AxInverse * vec4(uv*2.-1., device*2.-1., 1.);
    vec3 world = p.xyz/p.w;
    float wall = length(world);
    vec3 ray = world/max(wall, .001);
    vec3 light = vec3(0.), plasma = vec3(0.);
    vec2 distortion = vec2(0.);
    float soot = 0.;
    for (int i=0; i<16; i++) {
        if (i>=AxCount) break;
        vec3 a=Start[i].xyz, b=End[i].xyz, c=Tint[i].rgb;
        float age=Start[i].w, k=End[i].w;
        float u=clamp(age/Tint[i].w,0.,1.);
        float gain=Intensity[i];
        float fade=gain*(1.-smoothstep(k==3.?.71:.46,1.,u));
        vec3 span=b-a;
        float len=max(length(span),.001);
        vec3 axis=span/len;
        if (k==13.) {
            // Hand phasers already have geometry for the white core. Add a traveling pressure
            // front, a pair of short helical discharge strands and local bounce on visible surfaces.
            float w=Width[i];
            float strength=.30+6.*w;
            float power=strength*(1.-smoothstep(.08,1.,u));
            float contact=clamp(dot(world-a,axis),0.,len);
            light+=power*c*(.54*fog(length(world-a-axis*contact),1.4+6.*w)
                +1.15*fog(length(world-a),2.6)+gain*1.65*fog(length(world-b),2.2+9.*w));
            float cosT=dot(axis,ray);
            float h=clamp((dot(a,ray)*cosT-dot(a,axis))/max(.00001,1.-cosT*cosT),0.,len);
            vec3 foot=a+h*axis;
            float depth=dot(ray,foot);
            if (depth>.05 && depth<wall+.06) {
                vec3 offset=foot-ray*depth;
                float r=length(offset);
                float front=gaussian((h-len*min(1.,.08+u*2.1))/(.4+.08*len));
                float phase=8.*h-5.*age;
                float helix=dot(offset/max(.0001,r),vec3(sin(phase),cos(phase),sin(phase+.8)));
                float filament=gaussian((r-w*(1.5+.46*helix))/(.18*w+.002));
                plasma+=power*c*(.4*front*gaussian(r/(w*2.7))+.38*filament
                    *smoothstep(.25,1.,h)+.086*gaussian(r/(w*3.5)));
            }
            continue;
        }
        if (k<4.5) {
            // Finite capsule: closest point on its axis to this pixel's viewing ray.
            float cosT=dot(axis,ray);
            float h=clamp((dot(a,ray)*cosT-dot(a,axis))/max(.00001,1.-cosT*cosT),0.,len);
            vec3 foot=a+h*axis;
            float z=dot(ray,foot);
            float r=length(foot-ray*z);
            float x=clamp(dot(world-a,axis),0.,len);
            float d=length(world-(a+x*axis));
            bool beam=k>2.5 && k<3.5;
            bool exhaust=k>3.5;
            float envelope=beam ? mix(.095,Width[i]*.5,smoothstep(1.,14.,h)) : .32;
            float radius=beam?min(.32,.055+.14*envelope):exhaust?.045+.11*h/len:k<1.5?.032:.048;
            radius=max(radius, .00094*z);
            float flicker=.94+.06*sin(21.*h-8.*age);
            float hot=beam?1.65:exhaust?1.73:.77;
            light+=c*fog(d,beam?3.8+Width[i]*.55:exhaust?6.25:2.45)*fade*hot;
            if (z>.025 && z<wall+.055 && r<max(14.*radius,1.4*envelope)) {
                float l=r/radius;
                float corona=gaussian(l*.31);
                float pulse=exhaust ? (.05+.95*h/len) : 1.;
                plasma+=fade*flicker*pulse*((.92+c*.72)*gaussian(l*1.6)
                    +c*(.64*gaussian(l*.67)+.28*corona+.07*gaussian(l*.103)));
                if (k==2.) {
                    float filament=gaussian(44.*(r-.16-.07*sin(h*4.-age)-.025*sin(h*14.+age)));
                    plasma+=fade*c*filament*.42*smoothstep(.3,2.,h);
                }
                if (beam || exhaust) {
                    vec3 radial=(foot-ray*z)/max(.001,r);
                    float strand=dot(radial,vec3(sin(h*2.-age),cos(h*2.-age),sin(h*3.+age)));
                    float ridges=sin(h*5.3-age*2.+strand)*sin(12.*h+age+strand*2.);
                    float shell=r/envelope;
                    if (beam) {
                        float arc=gaussian(32.*(shell-.54-.18*strand-.061*ridges));
                        float veil=gaussian(5.*(shell-.76+.09*ridges));
                        float roll=.76+.24*sin(2.5*h-age*2.+strand);
                        plasma+=fade*roll*smoothstep(.65,4.,h)*(c*(.16*veil+.22*gaussian(shell*1.8))
                               +(.42*c+.085)*arc);
                        distortion+=.0024*gaussian(shell)*fade*vec2(sin(uv.y*280.+age*2.),ridges);
                    } else {
                        float bell=.24+.76*(1.-h/len);
                        float vortex=gaussian(6.*(shell-bell+.09*ridges+.13*strand));
                        plasma+=fade*c*(.32*vortex+.24*gaussian(shell))*(.4+.6*pulse);
                    }
                }
            }
        } else {
            // Muzzle, surface scar, torpedo burst, or charge and vent spill.
            float z=dot(a,ray);
            float r=length(a-ray*z);
            float d=length(a-world);
            if (k>11.5) {
                if (z>.02 && z<wall+.1) {
                    float plume=gaussian(r*3.5);
                    distortion+=gain*.0023*plume*vec2(sin(210.*uv.y+age*1.1),cos(166.*uv.x-age*.7));
                    light+=vec3(1.,.2,.04)*gain*.34*fog(d,1.5);
                }
                continue;
            }
            bool blast=k>6.5 && k<7.5;
            bool mark=k>5.5 && k<6.5;
            bool vent=k>7.5 && k<8.5;
            bool shield=k>8.5 && k<10.5;
            bool launch=k>10.5;
            float reach=blast ? max(5.,Width[i]) : shield ? 3.7 : 1.25;
            float power=blast?3.3:mark?1.2:vent?.76:1.8;
            float flash=gain*exp(-u*(blast?5.:mark?9.:vent?2.:3.));
            light+=c*power*fog(d,blast?reach*1.8:mark?2.5:shield?6.:3.6)*flash;
            if (mark && device<1.) {
                // The mark follows the actual surface depth, including grazing views.
                float s=d/.153;
                soot=max(soot,fade*(1.-smoothstep(.57,.97,s))*.95);
                plasma+=c*(gaussian((s-.84)*6.)+.2*gaussian(s*.7))*fade;
            }
            if (z>.015 && z<wall+.16) {
                if (vent) {
                    distortion+=.0018*flash*gaussian(r*2.5)*vec2(sin(uv.y*250.+age),cos(uv.x*217.-age));
                }
                if (launch || shield) {
                    float ripple=r/max(.02,reach*sqrt(u));
                    float edge=gaussian((ripple-1.)*27.);
                    vec3 shellColor=shield && k<9.5 ? mix(c,vec3(.18,.64,1.),.6) : c;
                    float wave=sin(r*13.-age*2.);
                    plasma+=fade*shellColor*(edge*.7+gaussian(ripple*1.4)*(.22+.15*wave));
                    distortion+=fade*.004*edge*(ray*z-a).xy;
                }
                float size=blast?(.85+u*reach*.68):mark?.17:vent?.16:.35;
                float v=r/size;
                plasma+=flash*((c+.88)*gaussian(v*2.2)+c*(.53*gaussian(v)+.22*gaussian(v*.27)));
                if (blast) {
                    float front=gaussian((r-reach*sqrt(u))*9.);
                    float cloud=sin(dot(ray,vec3(51.,67.,90.))+age*.43)
                            *sin(dot(ray,vec3(83.,-61.,111.))-age*.51);
                    float shell=gaussian((v-.85+.18*cloud)*3.5);
                    plasma+=c*(front*fade+shell*gain*.85*exp(-u*2.5));
                    plasma+=fade*c*.35*gaussian((r-.66*reach*sqrt(u))*6.);
                    distortion+=.013*front*fade*(ray*z-a).xy/max(.1,r);
                }
            }
        }
    }
    vec3 scene=texture(Scene,clamp(uv+distortion,vec2(.001),vec2(.999))).rgb;
    // Re-light visible surfaces. Modulate their albedo so block and player texture stays readable.
    vec3 surface=scene+light*(.14+.9*scene)*(device<1.?1.:0.);
    fragColor=vec4(surface*(1.-soot)+plasma/(1.+.24*plasma),1.);
}
