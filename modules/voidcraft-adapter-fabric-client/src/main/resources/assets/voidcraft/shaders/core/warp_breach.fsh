#version 150

// A bubble's wall while ships break in through it (movie.js P.wall, normal warp, with its holes). The wall itself is
// warp_wall's. Where a ship leans on it the wall glows and rings run out; cracks grow from there, each its own jagged
// line that forks; then it tears open with a burning edge, and the shock runs off round the bubble. Added as light.
uniform float Time;
uniform float Alpha;
uniform float Inside;
uniform float Reveal;
uniform vec3 Col;
uniform vec3 Hot;
uniform float CrackScale;
uniform float Holes;
uniform vec4 At0;
uniform vec4 At1;
uniform vec4 At2;
uniform vec4 At3;
uniform vec4 At4;
uniform vec4 Of0;
uniform vec4 Of1;
uniform vec4 Of2;
uniform vec4 Of3;
uniform vec4 Of4;

in vec3 dir;
in vec3 world;
in vec3 normal;

out vec4 fragColor;

// The Movie's noise (movie.js N3): a lattice hash and smooth value noise.
float hs(float n) { return fract(sin(n * 127.1) * 43758.5453); }
float h3(vec3 p) { p = fract(p * 0.1031); p += dot(p, p.yzx + 33.33); return fract((p.x + p.y) * p.z); }
float ns(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(mix(h3(i), h3(i + vec3(1, 0, 0)), f.x), mix(h3(i + vec3(0, 1, 0)), h3(i + vec3(1, 1, 0)), f.x), f.y),
               mix(mix(h3(i + vec3(0, 0, 1)), h3(i + vec3(1, 0, 1)), f.x), mix(h3(i + vec3(0, 1, 1)), h3(i + vec3(1, 1, 1)), f.x), f.y), f.z);
}
// smoothstep that is defined with its edges either way round, as the Movie uses it.
float sst(float a, float b, float x) { float t = clamp((x - a) / (b - a), 0.0, 1.0); return t * t * (3.0 - 2.0 * t); }


void main() {
    vec4 at[5] = vec4[5](At0, At1, At2, At3, At4);
    vec4 of[5] = vec4[5](Of0, Of1, Of2, Of3, Of4);
    float t = mod(Time, 1000.0);
    vec3 d = normalize(dir);
    vec3 n = normalize(normal);
    float rz = d.z - (1.1 - 2.2 * Reveal);
    if (rz < 0.0) {
        discard;
    }
    // The nearest hole decides the tear and its cracks.
    float g = 9.0;
    vec4 a = vec4(0.0, 0.0, 1.0, 0.0);
    vec4 o = vec4(0.0, 0.0, 1.0, 0.0);
    for (int i = 0; i < 5; i++) {
        if (float(i) >= Holes) {
            break;
        }
        float away = acos(clamp(dot(d, at[i].xyz), -1.0, 1.0));
        if (away < g) {
            g = away;
            a = at[i];
            o = of[i];
        }
    }
    vec3 h = a.xyz;
    float open = a.w;
    float push = o.x;
    float ripple = o.y;
    vec3 hv = normalize(cross(h, abs(h.y) > 0.9 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0)));
    vec3 hu = cross(hv, h);
    vec2 pq = vec2(dot(d, hu), dot(d, hv));
    float ph = atan(pq.y, pq.x + 1e-6);
    float jag = 0.42 + 0.55 * ns(vec3(cos(ph) * 2.6, sin(ph) * 2.6, floor(t * 7.0) * 0.37 + 2.0))
            + 0.35 * ns(vec3(cos(ph) * 8.0, sin(ph) * 8.0, 5.0));
    float hole = open * 0.36 * o.z * jag;
    if (open > 0.001 && g < hole) {
        discard;
    }

    float f = 1.0 - abs(dot(n, normalize(-world)));
    float flow = ns(vec3(d.xy * 6.0, d.z * 3.0 + t * 1.6));
    float fl = ns(vec3(d.xy * 17.0, d.z * 5.0 + t * 3.2));
    float e = Alpha * (0.015 + 0.85 * pow(f, 5.0) * (0.7 + 0.6 * flow) + 0.13 * f * f * flow
            + 0.08 * pow(fl, 4.0) * (1.0 + 2.0 * f));
    vec3 c = Col * e;
    if (Reveal < 0.999) {
        c += mix(Col, vec3(1.0), 0.4) * exp(-rz * 14.0) * Alpha * 1.6;
    }
    c += Col * Inside * (0.04 + 0.10 * pow(flow, 3.0) + 0.16 * pow(fl, 6.0));

    // Rings from every ship that leans on it, and the shock of each that broke through.
    float wave = 0.0;
    float heat = 0.0;
    float wn = ns(d * 5.0 + vec3(0.0, 0.0, t * 0.5)) * 1.5;
    for (int i = 0; i < 5; i++) {
        if (float(i) >= Holes) {
            break;
        }
        float r = of[i].y;
        float b = acos(clamp(dot(d, at[i].xyz), -1.0, 1.0));
        if (r > 0.004 && b < 1.5) {
            float x = 0.5 + 0.5 * sin(b * 24.0 - t * 9.0 + wn * (0.35 + b));
            wave += r * (pow(x, 6.0) * 2.1 + x * x * 0.25) * exp(-b * 3.3) * smoothstep(0.0, 0.10, b);
            heat += r * exp(-b * b * 26.0);
        }
        float z = of[i].w - 1.0;
        if (z > 0.0 && z < 2.6) {
            float y = (b - z * 0.95) * (11.0 - z * 3.0);
            wave += exp(-y * y) * exp(-z * 2.2) * 1.05 * (0.6 + 0.5 * flow);
        }
    }
    c += mix(Col, vec3(1.0), 0.22) * wave * (0.55 + 0.75 * f) + Hot * heat * (0.30 + 0.35 * flow);

    float grown = clamp(o.w, 0.0, 1.0);
    float gs = g / CrackScale;
    if (grown > 0.01 && gs < 0.75 * o.z) {
        float sp = ph * 1.4324 + 4.5;
        float reach = (0.12 + 0.27 * grown) * o.z;
        float crack = 0.0;
        // Nine cracks round it; a pixel is only ever near its own and its two neighbours.
        for (int j = -1; j < 2; j++) {
            float id = mod(floor(sp) + float(j) + 18.0, 9.0);
            float h1 = fract(sin(id * 91.7 + 3.1) * 4375.5);
            float h2 = fract(sin(id * 47.3 + 7.7) * 2713.3);
            float ln = reach * (0.55 + 0.75 * h1) + (hole / CrackScale) * 0.6;
            float ce = (floor(sp) + float(j) + 0.5 + 0.34 * (h2 - 0.5) - 4.5) / 1.4324;
            float zz = (ns(vec3(id * 7.3, gs * 17.0, 2.0)) - 0.5) * 0.9 + (ns(vec3(id * 3.1, gs * 46.0, 6.0)) - 0.5) * 0.35;
            float dl = abs(ph - ce - zz * smoothstep(0.0, 0.12, gs)) * gs;
            float en = sst(ln, ln * 0.55, gs);
            float wd = 0.0045 + 0.010 * en * en;
            crack += en * (sst(wd, 0.0, dl) + 0.22 * exp(-dl * 60.0));
            float g0 = ln * (0.3 + 0.25 * h2);
            float fk = gs - g0;
            if (fk > 0.0) {
                float side = h1 > 0.5 ? 1.0 : -1.0;
                float d2 = abs(ph - ce - zz - side * (fk * 1.5 / (gs + 0.05) + 0.10 * sin(gs * 40.0 + id))) * gs;
                crack += sst(ln * 0.95, ln * 0.5, gs) * (sst(0.007, 0.0, d2) + 0.14 * exp(-d2 * 70.0));
            }
        }
        crack *= step(hole / CrackScale, gs) * grown * (1.0 - smoothstep(1.0, 2.6, o.w));
        c += mix(Hot, vec3(1.0, 0.93, 0.80), 0.35 + 0.4 * grown * exp(-gs * 5.0)) * crack
                * (1.5 + 0.35 * sin(t * 23.0 + ph * 3.0)) * 1.25;
    }
    if (open > 0.001) {
        // The torn edge burns.
        float x = g - hole;
        c += (Hot * exp(-x * 20.0) * 2.0 + vec3(1.0, 0.93, 0.8) * exp(-x * 90.0) * 2.4) * open;
    }
    fragColor = vec4(1.0 - exp(-c * 1.15), 1.0);
}
