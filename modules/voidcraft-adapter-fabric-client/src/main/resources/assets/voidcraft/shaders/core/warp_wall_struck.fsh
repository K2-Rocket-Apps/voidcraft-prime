#version 150

// Her bubble in turbulence: the Movie's wall (warp_wall.fsh), dented where each blow lands (warp_wall_struck.vsh), a
// ring of light running out from it round her, and arcs crawling over it while it is overloaded.
uniform float Time;
uniform float Alpha;
uniform float Inside;
uniform vec3 Col;
uniform float Storm;
// Where each blow lands, on the bubble's own sphere, and how long ago in w (below zero: not yet).
uniform vec4 Blow0;
uniform vec4 Blow1;
uniform vec4 Blow2;
uniform vec3 Power;

in vec3 dir;
in vec3 world;
in vec3 normal;

out vec4 fragColor;

float hs(float n) { return fract(sin(n * 127.1) * 43758.5453); }
float h3(vec3 p) { p = fract(p * 0.1031); p += dot(p, p.yzx + 33.33); return fract((p.x + p.y) * p.z); }
float ns(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(mix(h3(i), h3(i + vec3(1, 0, 0)), f.x), mix(h3(i + vec3(0, 1, 0)), h3(i + vec3(1, 1, 0)), f.x), f.y),
               mix(mix(h3(i + vec3(0, 0, 1)), h3(i + vec3(1, 0, 1)), f.x), mix(h3(i + vec3(0, 1, 1)), h3(i + vec3(1, 1, 1)), f.x), f.y), f.z);
}
float sst(float a, float b, float x) { float t = clamp((x - a) / (b - a), 0.0, 1.0); return t * t * (3.0 - 2.0 * t); }
float cloud(vec3 p) { return ns(p) * 0.5 + ns(p * 2.03 + 11.0) * 0.27 + ns(p * 4.1 + 5.0) * 0.15 + ns(p * 8.3) * 0.08; }

vec3 struck(vec3 d, vec4 b, float hard, float t) {
    if (b.w < 0.0 || b.w > 2.6) {
        return vec3(0.0);
    }
    float far = acos(clamp(dot(d, b.xyz), -1.0, 1.0));
    float fade = exp(-b.w * 1.9) * hard;
    float torn = ns(d * 9.0 + t * 2.0) - 0.5;
    float ring = exp(-pow((far - b.w * 2.4 + torn * 0.16) * 9.0, 2.0)) + 0.45 * exp(-pow((far - b.w * 1.7 + 0.22) * 12.0, 2.0));
    float spot = exp(-far * far * 7.0) * exp(-b.w * 5.0) * hard;
    float veins = pow(1.0 - abs(ns(d * 13.0 + b.w * 3.0) - 0.5) * 2.0, 14.0) * exp(-far * 1.6) * exp(-b.w * 1.4) * hard;
    return mix(vec3(1.0, 0.42, 0.10), vec3(0.75, 0.9, 1.0), 0.35) * ring * fade * 0.85 + vec3(0.9, 0.96, 1.0) * spot * 2.2
            + vec3(0.6, 0.82, 1.0) * veins * 1.3;
}

void main() {
    float t = mod(Time, 1000.0);
    vec3 d = normalize(dir);
    vec3 n = normalize(normal);
    float f = 1.0 - abs(dot(n, normalize(-world)));
    float flow = ns(vec3(d.xy * 6.0, d.z * 3.0 + t * 1.6));
    float fl = ns(vec3(d.xy * 17.0, d.z * 5.0 + t * 3.2));
    float f5 = pow(f, 5.0);
    float e = Alpha * (0.015 + 0.85 * f5 * (0.7 + 0.6 * flow) + 0.13 * f * f * flow + 0.08 * pow(fl, 4.0) * (1.0 + 2.0 * f));
    vec3 hot = mix(Col, vec3(1.0, 0.24, 0.10), 0.7 * Storm);
    vec3 c = hot * e * (1.0 + 0.35 * Storm * sin(t * 47.0));
    c += hot * Inside * (0.04 + 0.10 * pow(flow, 3.0) + 0.16 * pow(fl, 6.0));
    float crawl = pow(1.0 - abs(ns(d * 6.0 + vec3(0.0, t * 0.7, t * 1.9)) - 0.5) * 2.0, 26.0)
            * step(0.55, ns(d * 2.2 + floor(t * 9.0) * 1.7));
    c += vec3(0.5, 0.76, 1.0) * crawl * Storm * 0.55 * (1.0 - 0.8 * min(Inside * 3.0, 1.0));
    c += struck(d, Blow0, Power.x, t) + struck(d, Blow1, Power.y, t) + struck(d, Blow2, Power.z, t);
    fragColor = vec4(1.0 - exp(-c * 1.15), 1.0);
}
