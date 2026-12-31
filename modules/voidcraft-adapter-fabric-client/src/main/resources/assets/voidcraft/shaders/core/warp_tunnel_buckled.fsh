#version 150

// Turbulence in transwarp: the tunnel buckles. The Movie's tunnel (warp_tunnel.fsh) whipping from side to side, squeezed
// by throats that run back over her, its skin cracking in plates onto the black outside with the edges white-hot.
uniform float Time;
uniform float Alpha;
uniform vec3 Eye;
uniform vec2 Winding;
uniform float End;
uniform float Storm;
uniform float Front;
uniform float Flash;
uniform float Clear;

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

// movie.js SKIN, as warp_tunnel.fsh has it.
vec3 skin(vec2 c, float v, float t) {
    float tw = v * 0.16;
    vec2 e = vec2(c.x * cos(tw) - c.y * sin(tw), c.x * sin(tw) + c.y * cos(tw));
    float n = ns(vec3(e * 1.9, v * 0.5 + t * 2.1));
    float k = ns(vec3(e * 5.5, v * 0.8 + t * 3.7));
    float m = ns(vec3(e * 1.1 + 9.0, v * 0.18 + t * 0.6));
    float a = atan(e.y, e.x) * 0.95493;
    vec3 o = mix(vec3(0.035, 0.004, 0.10), vec3(0.36, 0.03, 0.46), n * n * 1.3);
    o += mix(vec3(1.0, 0.16, 0.62), vec3(0.32, 0.30, 1.0), smoothstep(0.3, 0.7, m)) * pow(k, 3.2) * 1.25;
    float q = abs(fract(a + 0.35 * n) - 0.5);
    float l = sst(0.055, 0.0, q) * pow(ns(vec3(floor(a + 0.35 * n) * 3.1, v * 0.35 + t * 2.4, 1.0)), 2.0);
    o += vec3(1.0, 0.72, 0.95) * l * 1.5;
    float rb = abs(fract(v * 0.11 + t * 0.5) - 0.5);
    return o + vec3(0.75, 0.2, 0.8) * sst(0.06, 0.0, rb) * 0.35;
}

// How wide the tunnel is so far ahead: throats run back over her, one behind the other.
float wide(float z, float t) {
    float w = 1.0 - Storm * 0.36 * pow(0.5 + 0.5 * sin(z * 0.62 + t * 5.2), 5.0) * smoothstep(0.2, 2.5, abs(z))
            - Storm * 0.07 * sin(z * 2.3 + t * 9.0) * smoothstep(0.0, 1.5, abs(z));
    if (Front > 0.0 && Front < 1.0) {
        // The first throat, seen coming.
        float at = Front * 24.0;
        w -= 0.62 * exp(-pow((z - at) * 0.55, 2.0)) * smoothstep(1.0, 0.85, Front);
    }
    return max(w, 0.22);
}

vec2 middle(float z, float t, float way) {
    vec2 whip = vec2(sin(z * 0.33 + t * 2.7), cos(z * 0.27 - t * 2.1)) * 0.085 * z * Storm;
    return Winding * z * z * 0.012 * way + whip * way;
}

// The skin's plates: how far from the nearest edge between two of them, and which plate it is.
vec3 plates(vec2 p) {
    vec2 g = floor(p);
    vec2 f = fract(p);
    vec2 near = vec2(9.0);
    float id = 0.0;
    for (int j = -1; j <= 1; j++) {
        for (int i = -1; i <= 1; i++) {
            vec2 b = vec2(float(i), float(j));
            vec2 cell = vec2(mod(g.x + b.x, 14.0), g.y + b.y);
            vec2 o = b + 0.15 + 0.7 * vec2(hs(cell.x * 3.7 + cell.y * 17.3), hs(cell.x * 9.1 + cell.y * 5.9)) - f;
            float d = dot(o, o);
            if (d < near.x) {
                near = vec2(d, near.x);
                id = hs(cell.x * 1.3 + cell.y * 7.7);
            } else if (d < near.y) {
                near.y = d;
            }
        }
    }
    return vec3(sqrt(near.y) - sqrt(near.x), id, sqrt(near.x));
}

void main() {
    float t = mod(Time, 1000.0);
    vec3 d = normalize(dir);
    float across = max(length(d.xy), 1e-3);
    // Followed step by step now that its walls move: out along the ray until it is past the wall there.
    float s = 0.0;
    float gap = 0.0;
    float way = sign(d.z);
    vec2 o = Eye.xy;
    float step0 = 0.0;
    for (int i = 0; i < 40; i++) {
        float z = s * d.z;
        o = Eye.xy + d.xy * s - middle(abs(z), t, way);
        gap = wide(z, t) - length(o);
        if (gap < 0.004 || s > 60.0) {
            break;
        }
        step0 = max(gap * 0.75 / max(across, 0.10), 0.015);
        s += min(step0, 2.2);
    }
    vec2 round = normalize(o + 1e-5);
    float z = s * d.z;
    float v = z + Eye.z;
    float fog = exp(-min(abs(z), 90.0) * 0.075);
    vec3 col = skin(round, v, t) * fog * (0.8 + 0.5 * fog);
    // Where it is squeezed it burns.
    float tight = clamp((1.0 - wide(z, t)) * 2.2, 0.0, 1.0);
    col += (vec3(1.0, 0.30, 0.66) * 0.9 + vec3(1.0, 0.8, 0.95) * pow(ns(vec3(round * 6.0, v * 1.4 + t * 6.0)), 4.0) * 1.8) * tight * fog;

    // Cracks: plates of it lift off the black outside. More of them go with every blow.
    float a = atan(round.y, round.x) / 6.28318 + 0.5;
    vec3 pl = plates(vec2(a * 14.0, (v + t * 5.5) * 1.15));
    float broken = smoothstep(0.62, 0.70, pl.y + 0.30 * Flash) * Storm;
    float torn = ns(vec3(round * 9.0, (v + t * 5.5) * 3.0));
    float line = sst(0.035 + 0.10 * torn * torn, 0.0, pl.x);
    vec3 outside = vec3(0.004, 0.002, 0.012) + vec3(0.8, 0.88, 1.0) * step(0.994, h3(floor(vec3(round * 150.0, v * 26.0 + t * 90.0)))) * 1.1;
    float hole = broken * smoothstep(0.06, 0.16, pl.x);
    col = mix(col, outside * fog, hole);
    float veins = line * Storm * (0.10 + 0.90 * smoothstep(0.42, 0.66, ns(vec3(round * 2.4, (v + t * 5.5) * 0.4))) + 0.5 * broken);
    col += (vec3(1.0, 0.42, 0.80) * veins * 1.2 + vec3(1.0, 0.93, 1.0) * veins * veins * 1.6) * (0.55 + 1.3 * Flash + 0.9 * broken) * fog;

    // Bolts leaping down the wall.
    for (int i = 0; i < 3; i++) {
        float fi = float(i);
        float beat = floor(t * 3.1 + fi * 0.37);
        float age = fract(t * 3.1 + fi * 0.37);
        float at = hs(beat * 5.3 + fi * 2.1) + 0.16 * (ns(vec3(v * 0.9, beat, fi)) - 0.5) + 0.05 * (ns(vec3(v * 4.0, beat, fi + 3.0)) - 0.5);
        float off = abs(fract(a - at + 0.5) - 0.5);
        col += vec3(0.80, 0.62, 1.0) * min(0.0022 / (off + 0.0009), 2.6) * exp(-age * 5.0) * step(0.4, hs(beat + fi * 9.0)) * Storm * fog;
    }
    vec3 fd = vec3(d.xy - Winding * 0.35, d.z);
    float fw = max(normalize(fd).z, 0.0);
    float light = (1.0 - 0.75 * Storm);
    col += mix(vec3(0.55, 0.12, 0.75), vec3(1.0, 0.9, 1.0), max(End, Clear)) * (pow(fw, 120.0) * (0.7 + End * 2.5 + Clear * 2.5)
            + pow(fw, 14.0) * (0.16 + End * 0.9 + Clear * 0.8) + End * End * pow(fw, 3.0) * 0.6) * max(light, Clear);
    col += vec3(1.0, 0.72, 0.95) * Flash * (0.07 + 0.30 * fog);
    fragColor = vec4(1.0 - exp(-col * 1.35), Alpha);
}
