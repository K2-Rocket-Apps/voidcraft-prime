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
        float fade=1.-smoothstep(.46,1.,u);
        vec3 span=b-a;
        float len=max(length(span),.001);
        vec3 axis=span/len;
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
            float radius=beam?.138:exhaust?.097:k<1.5?.032:.048;
            radius=max(radius, .00094*z);
            float flicker=.94+.06*sin(21.*h-8.*age);
            float hot=beam?1.65:exhaust?1.73:.77;
            light+=c*fog(d,beam?3.8:exhaust?4.25:2.45)*fade*hot;
            if (z>.025 && z<wall+.055) {
                float l=r/radius;
                float corona=gaussian(l*.31);
                float pulse=exhaust ? (.05+.95*h/len) : 1.;
                plasma+=fade*flicker*pulse*((.92+c*.72)*gaussian(l*1.6)
                    +c*(.64*gaussian(l*.67)+.28*corona+.07*gaussian(l*.103)));
                if (beam) {
                    distortion+=.0035*corona*fade*vec2(sin(uv.y*280.+age*2.),cos(uv.x*188.-age*2.5));
                }
            }
        } else {
            // Muzzle, surface scar, torpedo burst, or charge and vent spill.
            float z=dot(a,ray);
            float r=length(a-ray*z);
            float d=length(a-world);
            bool blast=k>6.5 && k<7.5;
            bool mark=k>5.5 && k<6.5;
            bool vent=k>7.5;
            float power=blast?3.3:mark?.9:vent?.45:1.8;
            float flash=exp(-u*(blast?5.:mark?9.:3.));
            light+=c*power*fog(d,blast?8.:mark?2.5:3.6)*flash;
            if (mark && device<1.) {
                // The mark follows the actual surface depth, including grazing views.
                float s=d/.153;
                soot=max(soot,fade*(1.-smoothstep(.57,.97,s))*.95);
                plasma+=c*(gaussian((s-.84)*6.)+.2*gaussian(s*.7))*fade;
            }
            if (z>.015 && z<wall+.16) {
                float size=blast?(.85+u*2.65):mark?.17:vent?.16:.35;
                float v=r/size;
                plasma+=flash*((c+.88)*gaussian(v*2.2)+c*(.53*gaussian(v)+.22*gaussian(v*.27)));
                if (blast) {
                    float front=gaussian((r-4.8*sqrt(u))*9.);
                    float cloud=sin(dot(ray,vec3(51.,67.,90.))+age*.43)
                            *sin(dot(ray,vec3(83.,-61.,111.))-age*.51);
                    float shell=gaussian((v-.85+.18*cloud)*3.5);
                    plasma+=c*(front*fade+shell*.75*exp(-u*2.5));
                    distortion+=.009*front*(uv-.5);
                }
            }
        }
    }
    vec3 scene=texture(Scene,clamp(uv+distortion,vec2(.001),vec2(.999))).rgb;
    // Re-light visible surfaces. Modulate their albedo so block and player texture stays readable.
    vec3 surface=scene+light*(.14+.9*scene)*(device<1.?1.:0.);
    fragColor=vec4(surface*(1.-soot)+plasma,1.);
}
