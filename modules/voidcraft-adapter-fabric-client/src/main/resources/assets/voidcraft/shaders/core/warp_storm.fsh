#version 150

// Turbulence in the ordinary warp: an ion storm across her lane. The Movie's sky (warp_sky.fsh) with its streaks sheared
// sideways, thunderheads boiling past on every side, lit from inside, and forked lightning running back past her.
uniform float Time;
uniform float Alpha;
uniform float Storm;
uniform float Front;
uniform float Flash;
uniform float Clear;
uniform vec2 Bend;

in vec3 dir;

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

// One forked bolt running along her lane. a is the place round her, y the place along, both as the streaks have them.
float bolt(float a, float y, float seed, float t) {
    float beat = floor(t * 2.3 + seed * 3.7);
    float age = fract(t * 2.3 + seed * 3.7);
    float on = step(0.30, hs(beat * 3.1 + seed)) * exp(-age * 4.0) * (0.6 + 0.4 * sin(age * 90.0));
    float at = hs(beat * 7.3 + seed * 1.9);
    float way = at + 0.13 * (ns(vec3(y * 1.6, beat, seed)) - 0.5) + 0.05 * (ns(vec3(y * 6.0, beat, seed + 4.0)) - 0.5)
            + 0.02 * (ns(vec3(y * 21.0, beat, seed + 8.0)) - 0.5);
    float d = abs(fract(a - way + 0.5) - 0.5);
    float fork = way + (y - 1.2) * 0.07 * (hs(beat + seed * 5.0) - 0.5) + 0.05 * (ns(vec3(y * 9.0, beat, seed + 2.0)) - 0.5);
    float e = abs(fract(a - fork + 0.5) - 0.5);
    float core = 0.0030 / (d + 0.0008) + 0.0013 / (e + 0.0008);
    return on * (core + 0.42 * exp(-d * 20.0));
}

void main() {
    float t = mod(Time, 1000.0);
    vec3 d = normalize(dir);
    // The lane itself bends away: what is far ahead swings furthest.
    d.xy -= Bend * max(d.z, 0.0) * max(d.z, 0.0);
    d = normalize(d);
    float r = max(length(d.xy), 1e-3);
    float z = d.z / r;
    float y = sign(z) * log(1.0 + abs(z)) * 1.6;
    float a = atan(d.x, d.y) / 6.28318 + 0.5;
    a += Storm * (0.055 * sin(y * 1.7 - t * 3.1) + 0.03 * sin(y * 4.1 + t * 5.3));
    vec2 c = vec2(-sin(a * 6.28318), -cos(a * 6.28318));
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
        float w = (0.05 + 0.13 * g) * (1.0 + 0.8 * Clear);
        float b = sst(w, 0.0, f) * pow(s, (5.0 + 9.0 * g) * (1.0 - 0.75 * Clear)) * sst(1.0, 0.985, s) * step(0.42 * (1.0 - Clear), g);
        col += mix(vec3(0.16, 0.5, 1.0), vec3(0.85, 0.95, 1.0), h) * b * smoothstep(0.03, 0.4, r) * (1.1 - 0.16 * fi)
                * (1.0 - 0.55 * Storm + 1.4 * Clear);
    }
    float fw = max(d.z, 0.0);
    col *= mix(1.0, 0.35, pow(abs(d.z), 40.0));
    col += (vec3(0.35, 0.6, 1.0) * pow(fw, 90.0) * 0.5 + vec3(0.05, 0.16, 0.45) * pow(fw, 10.0) * 0.5) * (1.0 - 0.7 * Storm)
            + vec3(0.55, 0.8, 1.0) * (pow(fw, 60.0) * 2.0 + pow(fw, 6.0) * 0.5) * Clear;

    // The thunderheads: thick dark cloud with torn bright rims, lit from inside where the lightning is.
    float sheet = smoothstep(0.02, 0.35, r);
    float in1 = cloud(vec3(c * 2.1, y * 1.15 + t * 1.55));
    float in2 = cloud(vec3(c * 2.1 + 0.10, y * 1.15 + t * 1.55 + 0.12));
    float body = smoothstep(0.42, 0.56, in1) * Storm * sheet;
    float rim = clamp((in1 - in2) * 7.0, 0.0, 1.0);
    float pulse = pow(ns(vec3(c * 1.3, y * 0.6 + t * 1.1 + floor(t * 7.0) * 3.0)), 5.0) * 3.0;
    vec3 thunder = vec3(0.006, 0.011, 0.028) + vec3(0.16, 0.30, 0.62) * rim + mix(vec3(0.10, 0.28, 0.75), vec3(0.42, 0.22, 0.85), m)
            * (pulse * 1.5 + Flash * 1.5) * in1 * in1 * 1.9;
    col = mix(col, thunder, body * 0.93);
    float zap = 0.0;
    for (int i = 0; i < 5; i++) {
        zap += bolt(a, y, float(i) * 1.37 + 0.4, t);
    }
    col += (vec3(0.35, 0.62, 1.0) * min(zap, 3.0) + vec3(1.0) * max(zap - 1.4, 0.0) * 0.6) * (0.25 * smoothstep(0.0, 0.3, Storm) + Storm)
            * smoothstep(0.05, 0.3, r);

    // Its front, seen coming: a wall of boiling cloud with a crackling edge, small and far, then everything.
    if (Front > 0.0 && Front < 1.0) {
        float wide = 0.05 / (Front + 0.015);
        float off = d.z > 0.0 ? r / max(d.z, 0.02) : 60.0;
        vec2 at = d.xy / max(wide, 0.05);
        // Billows turning over each other, finer and finer, so that it stays sharp when it is close.
        float big = cloud(vec3(at * 1.5, t * 0.7));
        float fine = cloud(vec3(at * 5.5 + big * 2.0, t * 1.3 + 9.0));
        float shape = off / wide + (0.5 - big) * 0.9 + (0.5 - fine) * 0.45;
        float in0 = 1.0 - smoothstep(0.92, 1.0, shape);
        float edge = in0 * smoothstep(0.62, 1.0, shape);
        float show = smoothstep(1.0, 0.85, Front) * smoothstep(0.0, 0.10, Front);
        float lit = clamp((big - cloud(vec3(at * 1.5 + 0.09, t * 0.7 + 0.05))) * 6.0 + 0.25, 0.0, 1.0);
        float flick = step(0.5, ns(vec3(t * 13.0, 3.0, 1.0)));
        float fork = pow(1.0 - abs(ns(vec3(at * 2.6, floor(t * 9.0) * 3.1)) - 0.5) * 2.0, 34.0) * step(0.4, hs(floor(t * 9.0)));
        vec3 wall = vec3(0.006, 0.010, 0.026) + vec3(0.10, 0.20, 0.46) * lit * fine * 1.7
                + vec3(0.22, 0.42, 1.0) * pow(big, 4.0) * 5.0 * flick;
        col = mix(col, wall, in0 * show) + vec3(0.40, 0.68, 1.0) * edge * edge * (0.35 + 1.1 * fine) * show
                + vec3(0.75, 0.9, 1.0) * fork * in0 * show * 2.4;
    }
    col += vec3(0.55, 0.75, 1.0) * Flash * (0.10 + 0.25 * in1);
    fragColor = vec4(1.0 - exp(-col * 1.25), Alpha);
}
