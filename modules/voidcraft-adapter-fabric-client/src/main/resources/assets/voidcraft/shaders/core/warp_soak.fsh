#version 150

// The stream's light: amber cloud wound round it and hot threads racing down it; clear close to the eye when she is
// inside it. A ship that joins soaks through: her amber spreads from where she touched and runs back down the stream.
uniform float Time;
uniform float Alpha;
uniform vec2 Ends;
uniform float Inside;
uniform float Unit;
uniform vec3 Cold;
uniform vec3 Bright;
// Where ships joined: which way round (xy), how far along (z), and how far her colour has soaked in (w).
uniform vec4 Soak0;
uniform vec4 Soak1;
uniform vec4 Soak2;
uniform vec4 Soak3;
uniform vec4 Soak4;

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


float soaked(vec4 at, vec2 c, float s) {
    float z = (s - at.z) * 0.012;
    float g = 1.0 - dot(c, at.xy);
    return at.w * exp(-g * 3.2 / (1.0 + max(-z, 0.0) * 0.8)) * exp(-z * z * (z > 0.0 ? 1.6 : 0.10));
}

void main() {
    float t = mod(Time, 1000.0);
    float s = place.x;
    float a = place.y;
    float turn = a * 6.28318 + s * 0.012;
    vec2 c = vec2(cos(turn), sin(turn));
    float n = ns(vec3(c * 2.4, s * 0.035 - t * 2.6));
    float k = ns(vec3(c * 7.0, s * 0.02 - t * 4.5));
    float lane = a * 9.0 + s * 0.006;
    // A thread runs bright to its head, which is rounded off so it never ends in a cut edge.
    float run = fract(s * 0.01 - t * 1.9 + floor(lane) * 0.37);
    float thread = sst(0.09, 0.0, abs(fract(lane) - 0.5)) * pow(run, 4.0) * sst(1.0, 0.86, run) * 1.25;
    float head = Ends.y * 48.0;
    float astern = Ends.x * 48.0;
    float fade = smoothstep(astern, astern + 90.0, s) * sst(head + 4.0, head - 26.0, s);
    vec2 round = vec2(cos(a * 6.28318), sin(a * 6.28318));
    float hers = min(soaked(Soak0, round, s) + soaked(Soak1, round, s) + soaked(Soak2, round, s) + soaked(Soak3, round, s)
            + soaked(Soak4, round, s), 1.0);
    vec3 o = (mix(mix(Cold, Bright, k), mix(vec3(1.0, 0.42, 0.08), vec3(1.0, 0.8, 0.45), k), hers)
            * (n * n * 0.7 * 0.55 + pow(k, 5.0) * 2.2 * 0.55 + thread * 1.1) + vec3(1.0, 0.5, 0.15) * hers * (0.10 + 0.35 * n * n))
            * fade * Alpha * mix(1.0, smoothstep(6.0, 60.0, length(world) * Unit), Inside);
    fragColor = vec4(1.0 - exp(-o * 0.8), 1.0);
}
