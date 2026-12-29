#version 150

// The Movie's warp-space sky (movie.js P.sky), per pixel: a deep blue dark, long blue and violet clouds streaming back
// past her, four depths of light streaks pouring past on every side, and a glow far ahead where she is going.
uniform float Time;
uniform float Alpha;

in vec3 dir;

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
    float r = max(length(d.xy), 1e-3);
    float a = atan(d.x, d.y) / 6.28318 + 0.5;
    float z = d.z / r;
    float y = sign(z) * log(1.0 + abs(z)) * 1.6;
    vec2 c = d.xy / r;
    float n = ns(vec3(c * 1.6, y * 0.45 + t * 0.5)) * 0.6 + ns(vec3(c * 3.7 + 7.0, y + t * 0.9)) * 0.4;
    float m = ns(vec3(c * 1.1 + 3.0, y * 0.25 + t * 0.22));
    vec3 col = vec3(0.004, 0.010, 0.030) + mix(vec3(0.02, 0.10, 0.30), vec3(0.20, 0.05, 0.34), smoothstep(0.35, 0.7, m))
            * pow(n, 2.6) * 1.5 + vec3(0.03, 0.30, 0.42) * pow(max(n - 0.52, 0.0) * 2.0, 2.0) * 1.6;
    for (int i = 0; i < 4; i++) {
        float fi = float(i);
        float q = 34.0 + fi * 41.0;
        float x = a * q;
        float id = floor(x);
        float f = abs(fract(x) - 0.5);
        float h = hs(id + fi * 91.0);
        float g = hs(id * 1.7 + fi * 13.0);
        float s = fract(z * (0.10 + 0.16 * h) + t * (0.35 + 0.7 * h) + h * 17.0);
        float w = 0.05 + 0.13 * g;
        float b = sst(w, 0.0, f) * pow(s, 5.0 + 9.0 * g) * sst(1.0, 0.985, s) * step(0.42, g);
        col += mix(vec3(0.16, 0.5, 1.0), vec3(0.85, 0.95, 1.0), h) * b * smoothstep(0.03, 0.4, r) * (1.1 - 0.16 * fi);
    }
    float fw = max(d.z, 0.0);
    col *= mix(1.0, 0.35, pow(abs(d.z), 40.0));
    col += vec3(0.35, 0.6, 1.0) * pow(fw, 90.0) * 0.5 + vec3(0.05, 0.16, 0.45) * pow(fw, 10.0) * 0.5;
    fragColor = vec4(1.0 - exp(-col * 1.25), Alpha);
}
