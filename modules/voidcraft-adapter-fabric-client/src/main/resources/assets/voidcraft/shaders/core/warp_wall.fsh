#version 150

// The Movie's bubble wall, per pixel: clear where it faces you, bright at its Fresnel rim, a flow of noise through it,
// a bright front where it sweeps on over her from the bow, and a glow on its inside for her own crew. Added as light
// (the renderer blends it ONE, ONE_MINUS_SRC_COLOR, as the Movie does).
uniform float Time;
uniform float Alpha;
uniform float Inside;
uniform float Reveal;
uniform vec3 Col;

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
    float t = mod(Time, 1000.0);
    vec3 d = normalize(dir);
    vec3 n = normalize(normal);
    float rz = d.z - (1.1 - 2.2 * Reveal);
    if (rz < 0.0) {
        discard;
    }
    float f = 1.0 - abs(dot(n, normalize(-world)));
    float flow = ns(vec3(d.xy * 6.0, d.z * 3.0 + t * 1.6));
    float fl = ns(vec3(d.xy * 17.0, d.z * 5.0 + t * 3.2));
    float f5 = pow(f, 5.0);
    float e = Alpha * (0.015 + 0.85 * f5 * (0.7 + 0.6 * flow) + 0.13 * f * f * flow + 0.08 * pow(fl, 4.0) * (1.0 + 2.0 * f));
    vec3 c = Col * e;
    if (Reveal < 0.999) {
        c += mix(Col, vec3(1.0), 0.4) * exp(-rz * 14.0) * Alpha * 1.6;
    }
    c += Col * Inside * (0.04 + 0.10 * pow(flow, 3.0) + 0.16 * pow(fl, 6.0));
    fragColor = vec4(1.0 - exp(-c * 1.15), 1.0);
}
