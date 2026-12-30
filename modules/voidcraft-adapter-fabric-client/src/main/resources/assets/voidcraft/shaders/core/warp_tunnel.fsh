#version 150

// The Movie's transwarp tunnel (movie.js P.tun), per pixel: the ray from the eye is followed down a pipe that bends and
// winds, and the pipe's burning skin is drawn where it meets the wall, sinking into the dark with distance; far ahead a
// light, which grows to fill the end of it as she nears the way out.
uniform float Time;
uniform float Alpha;
uniform vec3 Eye;
uniform vec2 Winding;
uniform float End;

in vec3 dir;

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

void main() {
    float t = mod(Time, 1000.0);
    vec3 d = normalize(dir);
    float a = max(dot(d.xy, d.xy), 1e-5);
    float z = 0.0;
    float s = 0.0;
    vec2 o = Eye.xy;
    for (int i = 0; i < 4; i++) {
        // Astern it hardly bends: there is no light at that end to hide where a ray would leave the pipe.
        o = Eye.xy - Winding * z * z * (d.z > 0.0 ? 0.012 : -0.0003);
        float b = dot(o, d.xy);
        float c = dot(o, o) - 1.0;
        s = (-b + sqrt(max(b * b - a * c, 0.0))) / a;
        z = min(s * abs(d.z), 34.0);
    }
    if (d.z < 0.0 && (s < 0.0 || dot(o, o) > 1.0)) {
        s = 90.0 / max(-d.z, 0.001);
    }
    vec2 round = normalize(o + s * d.xy);
    float fog = exp(-min(s * abs(d.z), 90.0) * 0.075);
    vec3 col = skin(round, s * d.z + Eye.z, t) * fog * (0.8 + 0.5 * fog);
    float fw = max(normalize(vec3(d.xy - Winding * 0.35, d.z)).z, 0.0);
    col += mix(vec3(0.55, 0.12, 0.75), vec3(1.0, 0.9, 1.0), End) * (pow(fw, 120.0) * (0.7 + End * 2.5)
            + pow(fw, 14.0) * (0.16 + End * 0.9) + End * End * pow(fw, 3.0) * 0.6);
    fragColor = vec4(1.0 - exp(-col * 1.35), Alpha);
}
