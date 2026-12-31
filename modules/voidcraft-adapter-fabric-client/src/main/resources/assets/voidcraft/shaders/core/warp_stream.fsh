#version 150

// The stream's light: amber cloud wound round it and hot threads racing down it; clear close to the eye when she is
// inside it.
uniform float Time;
uniform float Alpha;
uniform vec2 Ends;
uniform float Inside;
uniform float Unit;

in vec3 world;
in vec2 place;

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


void main() {
    float t = mod(Time, 1000.0);
    float s = place.x;
    float a = place.y;
    float turn = a * 6.28318 + s * 0.012;
    vec2 c = vec2(cos(turn), sin(turn));
    float n = ns(vec3(c * 2.4, s * 0.035 - t * 2.6));
    float k = ns(vec3(c * 7.0, s * 0.02 - t * 4.5));
    float cloud = n * n * 0.7 + pow(k, 5.0) * 2.2;
    float lane = a * 9.0 + s * 0.006;
    float thread = sst(0.09, 0.0, abs(fract(lane) - 0.5)) * pow(fract(s * 0.01 - t * 1.9 + floor(lane) * 0.37), 4.0);
    float head = Ends.y * 48.0;
    float astern = Ends.x * 48.0;
    float fade = smoothstep(astern, astern + 90.0, s) * sst(head + 4.0, head - 26.0, s);
    vec3 o = mix(vec3(1.0, 0.45, 0.10), vec3(1.0, 0.82, 0.50), k) * (cloud * 0.55 + thread * 1.1) * fade * Alpha
            * mix(1.0, smoothstep(6.0, 60.0, length(world) * Unit), Inside);
    fragColor = vec4(1.0 - exp(-o * 0.8), 1.0);
}
