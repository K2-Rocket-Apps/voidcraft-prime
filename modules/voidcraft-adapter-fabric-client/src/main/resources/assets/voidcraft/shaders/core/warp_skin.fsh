#version 150

// The comet's light: strands, not a skin. Each starts somewhere on the hull, runs aft and lets go; amber on her, white
// hot at the bow, blue down the tail.
uniform float Time;
uniform float Alpha;
uniform float Reveal;
uniform float Unit;

in vec3 world;
in vec3 place;

out vec4 fragColor;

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


float strand(float n, float width) { return max(0.0, 1.0 - abs(n - 0.5) * width); }

void main() {
    float t = mod(Time, 1000.0);
    float v = place.x;
    float shown = v - 0.02 - 1.05 * Reveal;
    if (shown > 0.0) {
        discard;
    }
    vec3 n = normalize(cross(dFdx(world), dFdy(world)));
    float f = 1.0 - abs(dot(n, normalize(-world)));
    float tail = clamp((v - 0.54) / 0.46, 0.0, 1.0);
    float nose = sst(0.17, 0.0, v);
    vec2 round = vec2(cos(place.y), sin(place.y));
    float z = place.z * Unit * 0.010 + t * 1.5;
    float s1 = pow(strand(ns(vec3(round * 7.0, z)), 9.0), 2.0);
    float s2 = pow(strand(ns(vec3(round * 17.0 + 3.0, z * 1.7)), 7.0), 3.0);
    float gate = smoothstep(0.40, 0.72, ns(vec3(round * 4.0 + 9.0, z * 0.8 + t * 0.6)));
    float hull = (s1 * 0.75 + s2 * 0.5) * gate * (0.55 + 0.45 * smoothstep(0.0, 0.5, v)) * (1.0 - 0.75 * pow(f, 3.0));
    float t1 = pow(strand(ns(vec3(round * 3.2, z * 0.7 + 4.0)), 5.0), 1.6);
    float t2 = pow(strand(ns(vec3(round * 6.5 + 5.0, z * 1.1)), 5.5), 2.0);
    float comet = (t1 * 0.75 + t2 * 0.7 + s1 * 0.35 + 0.05) * (0.75 + 0.25 * gate) * pow(1.0 - tail, 1.15)
            * (1.15 - 0.35 * f * f);
    float e = mix(hull, comet, smoothstep(0.0, 0.10, tail));
    e += sst(0.16, 0.0, tail) * smoothstep(0.40, 0.54, v) * (0.10 + 0.5 * s1);
    e += nose * nose * (0.35 + 0.65 * s2 + 0.3 * sin(t * 17.0 + place.y * 3.0)) * 0.55;
    vec3 c = mix(vec3(1.0, 0.48, 0.12), vec3(0.24, 0.55, 1.0), smoothstep(0.10, 0.80, tail));
    c = mix(c, vec3(1.0, 0.88, 0.66), clamp(s2 * gate * 0.6 + nose * 0.7 + t2 * (1.0 - tail) * 0.35 * step(0.54, v), 0.0, 0.9));
    e += exp(shown * 30.0) * step(Reveal, 0.995) * 1.1 * (0.4 + s1 + s2);
    fragColor = vec4(1.0 - exp(-c * e * Alpha * 1.7), 1.0);
}
