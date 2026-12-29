#version 150

// The Movie's hole (movie.js P.mouth and CELL): space here is blocks. Those round the hole are lit at their seams as it
// cracks; the ones it has taken are gone, and through the gap is the tunnel going away, or, from behind, the swirl of
// its back; when it shuts, a square of light runs out over the blocks. Colour is already multiplied by its alpha: the
// gap hides what is behind it, the light is added.
uniform float Time;
uniform float Side;
uniform float Open;
uniform float Seams;
uniform float Square;

in vec2 place;
in vec3 view;

out vec4 fragColor;

const float CELL = 0.17;
const vec3 HOT = vec3(1.0, 0.30, 0.85);

// The Movie's noise (movie.js N3): a lattice hash and smooth value noise.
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

// The tunnel's skin (movie.js SKIN) at a place on its wall: c round it, v along it. Violet cloud, magenta and blue
// fire, white-hot seams running along it and rings of light passing down it.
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

float chance(vec2 c) { return fract(sin(dot(c, vec2(41.3, 289.1))) * 43758.5); }
float gone(vec2 c) { return step(length((c + 0.5) * CELL) + (chance(c) - 0.5) * 0.34, Open * 1.02); }

vec3 blocks(vec2 u, float t) {
    vec2 x = u / CELL;
    vec2 c = floor(x);
    vec2 f = fract(x);
    float edge = min(min(f.x, 1.0 - f.x), min(f.y, 1.0 - f.y));
    float h = chance(c + 7.0);
    vec3 o = vec3(0.0);
    if (gone(c) < 0.5) {
        // Whatever stands next to a gap burns where it was torn.
        float e = gone(c + vec2(1.0, 0.0)) * exp(-(1.0 - f.x) * 6.0);
        e = max(e, gone(c - vec2(1.0, 0.0)) * exp(-f.x * 6.0));
        e = max(e, gone(c + vec2(0.0, 1.0)) * exp(-(1.0 - f.y) * 6.0));
        e = max(e, gone(c - vec2(0.0, 1.0)) * exp(-f.y * 6.0));
        o += mix(HOT, vec3(1.0), 0.35 + 0.4 * e) * e * 1.7;
        float line = exp(-edge * 22.0) + 0.25 * exp(-edge * 7.0);
        float lit = step(h, Seams * 1.25 * exp(-max(length((c + 0.5) * CELL) - Open, 0.0) * 1.15))
                * (0.55 + 0.45 * sin(t * 17.0 + h * 40.0));
        o += mix(HOT, vec3(1.0), 0.4) * line * lit * 1.3 + HOT * lit * 0.10;
    }
    float ring = max(abs(c.x + 0.5), abs(c.y + 0.5)) * CELL;
    float w = exp(-abs(ring - Square) * 5.0) * step(0.01, Square) * exp(-Square * 0.75);
    return o + mix(HOT, vec3(1.0), 0.5) * w * (1.6 * exp(-edge * 14.0) + 0.45);
}

void main() {
    float t = mod(Time, 1000.0);
    float r = length(place);
    vec3 o = blocks(place, t);
    float alpha = 0.0;
    if (gone(floor(place / CELL)) > 0.5) {
        vec3 v = normalize(view);
        float z = v.z * Side;
        vec2 c = place / max(r, 1e-3);
        alpha = 1.0;
        if (z > 0.02) {
            float wide = Open * 1.45 + 0.1;
            float a = max(dot(v.xy, v.xy), 1e-5);
            float b = dot(place, v.xy);
            float s = (-b + sqrt(max(b * b - a * min(r * r - wide * wide, -0.01), 0.0))) / a;
            float dz = s * z;
            o = skin(normalize(place + s * v.xy), dz * 1.1 * Side, t) * exp(-dz * 0.10) * 1.25
                    + vec3(1.0, 0.75, 1.0) * (1.0 - exp(-dz * 0.06)) * 0.8;
        } else {
            float swirl = ns(vec3(c * 2.0 + vec2(cos(r * 5.0 - t * 3.0), sin(r * 5.0 - t * 3.0)), t * 0.7));
            o = vec3(0.35, 0.05, 0.45) * swirl + vec3(1.0, 0.4, 0.9) * pow(swirl, 4.0);
        }
    }
    o *= sst(3.6, 2.6, r);
    fragColor = vec4(1.0 - exp(-o * 1.2), alpha);
}
