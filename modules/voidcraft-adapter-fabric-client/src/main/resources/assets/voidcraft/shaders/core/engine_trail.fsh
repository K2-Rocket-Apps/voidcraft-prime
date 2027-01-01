#version 150

// What an engine leaves behind it, hanging in the world where it was left. Each sort of engine leaves its own.
uniform sampler2D Depth;
uniform sampler2D Noise;
uniform mat4 ProjMat;
uniform vec2 Screen;
uniform float Time;
uniform float Calm;
uniform vec3 Camera;

in vec3 at;
in vec2 uv;
in vec4 tint;
in vec2 run;

out vec4 fragColor;

// How long each sort glows, in seconds: EngineLook.Act.streak.
const float PUFF = 0.90;
const float BLAST = 1.70;
const float BEAM = 5.50;
const float COLUMN = 3.20;
// The pattern along a streak repeats after this many metres, so every wave fits into it a whole number of times.
const float REPEAT = 256.0;

// The camera's place starts over every 4096 m (EngineFireRenderer.STREAK_REPEAT). The noise comes round after 256 of its
// cells, so each scale it is asked at is a whole number of sixteenths: then nothing moves as that happens.
float noise(vec3 p) {
    vec3 i = mod(floor(p), 256.0);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 rg = textureLod(Noise, (i.xy + vec2(37.0, 17.0) * i.z + f.xy + 0.5) / 256.0, 0.0).yx;
    return mix(rg.x, rg.y, f.z);
}

float sq(float x) {
    return x * x;
}

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

// This many waves to the repeat, as an angle.
float wave(float many) {
    return run.x * 6.2832 * many / REPEAT;
}

// Single hot grains, each a point of its own that comes and goes: at most one to a cell, and only in some.
float grains(vec3 p, float fine, float few) {
    vec3 cell = mod(floor(p * fine), 256.0);
    vec3 from = fract(p * fine);
    vec3 luck = fract(sin(vec3(dot(cell, vec3(12.99, 78.23, 37.72)), dot(cell, vec3(39.35, 11.14, 83.16)),
            dot(cell, vec3(73.16, 52.24, 9.15)))) * 43758.5);
    float off = length(from - 0.25 - 0.5 * luck);
    float when = Calm > 0.5 ? 0.6 : 0.5 + 0.5 * sin(Time * (5.0 + 6.0 * luck.y) + luck.z * 40.0);
    return step(few, fract(luck.x * 7.31 + luck.y * 3.17)) * exp(-sq(off / 0.11)) * when;
}

// A violet braid: two threads wound round a white-hot one, bright beads running out along them.
vec3 beam(float x, float left, vec3 p, vec3 hot, vec3 deep) {
    float old = 1.0 - left;
    x += (noise(p * 0.375) - 0.5) * 0.55 * old;
    float turn = wave(20.0);
    float reach = 0.16 + 0.34 * old;
    float thin = 0.045 + 0.075 * old;
    float one = exp(-sq((x - reach * sin(turn)) / thin)) * (0.65 + 0.35 * cos(turn));
    float two = exp(-sq((x + reach * sin(turn)) / thin)) * (0.65 - 0.35 * cos(turn));
    float heart = exp(-sq(x / (0.05 + 0.04 * old))) * left * left * left;
    float bead = pow(0.5 + 0.5 * cos(wave(16.0) + (Calm > 0.5 ? 0.0 : Time * 5.0)), 6.0);
    float haze = exp(-x * x * 7.0) * (0.35 + 0.9 * noise(p * 0.875 + vec3(0.0, 0.0, Time * 0.2)));
    vec3 light = hot * heart * (1.5 + 1.8 * bead);
    light += mix(tint.rgb, hot, 0.45 * left) * (one + two) * (0.75 + 0.9 * bead) * (0.25 + 0.75 * left);
    light += mix(deep, tint.rgb, left) * haze * 0.30 * left;
    light += hot * grains(p, 1.75, 0.55) * exp(-x * x * 4.0) * left * 2.2;
    return light;
}

// Torn gouts of fire, one for each blow of the engine, going from yellow through orange to a dull red.
vec3 blast(float x, float left, vec3 p, vec3 hot, vec3 deep) {
    float old = 1.0 - left;
    vec3 q = p - vec3(0.0, Time * 0.35, 0.0);
    float big = noise(q * 0.875);
    float fine = noise(q * 2.6875 + 5.0);
    float blow = 0.5 + 0.5 * cos(wave(84.0) + (big - 0.5) * 5.0);
    float edge = abs(x) * (1.15 - 0.35 * blow) + (fine - 0.5) * 0.5;
    float fire = (1.0 - smoothstep(0.25, 0.85, edge)) * smoothstep(0.30 + 0.45 * old, 0.75 + 0.35 * old, 0.45 * big + 0.45 * fine + 0.35 * blow);
    vec3 heat = mix(deep * 0.7, tint.rgb, smoothstep(0.15, 0.55, left));
    heat = mix(heat, tint.rgb * 1.3 + vec3(0.25, 0.22, 0.02), smoothstep(0.70, 1.0, left) * fire);
    float ember = grains(q + vec3(0.0, Time * 0.6, 0.0), 2.375, 0.35) * (1.0 - smoothstep(0.55, 0.95, abs(x)));
    return heat * fire * (0.25 + 1.15 * left * left) + (tint.rgb + vec3(0.35, 0.15, 0.0)) * ember * left * 3.0;
}

// Silk: soft threads of light side by side that sway and part as they go, and thin flat discs of pressure across them.
vec3 column(float x, float left, vec3 p, vec3 hot, vec3 deep) {
    float old = 1.0 - left;
    float sway = noise(p * 0.25 - vec3(0.0, Time * 0.08, 0.0)) - 0.5;
    float soft = noise(p * 0.6875 + vec3(0.0, Time * 0.15, 0.0));
    float at1 = x + sway * (0.25 + 0.75 * old);
    // Threads of two sizes; where both meet it shines.
    float wide = pow(0.5 + 0.5 * cos(at1 * 9.0 + sway * 5.0), 3.0);
    float fine = pow(0.5 + 0.5 * cos(at1 * 23.0 - soft * 4.0 * old - sway * 9.0), 5.0);
    float body = exp(-sq(at1 / (0.30 + 0.25 * old)));
    vec3 cool = mix(deep, tint.rgb, left);
    vec3 light = cool * body * (0.10 + 0.50 * wide + 0.55 * wide * fine + 0.18 * fine) * (0.45 + 0.9 * soft) * left * 0.85;
    light += hot * exp(-sq(at1 / 0.10)) * left * left * left * 0.55;
    // A disc seen from its edge: a flat line that bows a little, brightest at the rim, thinning as it opens.
    float gap = REPEAT / 32.0;
    float ahead = (fract(run.x / gap) - 0.5) * gap;
    float reach = 0.30 + 0.50 * sqrt(old);
    float bow = ahead + 0.55 * sq(x / reach) - 0.3;
    float disc = exp(-sq(bow / (0.07 + 0.16 * old))) * (1.0 - smoothstep(reach - 0.10, reach + 0.04, abs(x)));
    light += mix(tint.rgb, hot, 0.5) * disc * (0.35 + 0.65 * smoothstep(0.3, 1.0, abs(x) / reach)) * left * left * 0.36;
    return light;
}

// Cold gas: small separate puffs of pale mist with ice glinting in them.
vec3 puff(float x, float left, vec3 p, vec3 hot, vec3 deep) {
    float old = 1.0 - left;
    float soft = noise(p * 1.625);
    float fine = noise(p * 4.1875 + 3.0);
    float bit = 0.5 + 0.5 * cos(wave(150.0) + soft * 4.0);
    float mist = exp(-x * x * (4.5 - 2.0 * old)) * smoothstep(0.35 + 0.30 * old, 0.95, 0.4 * bit + 0.4 * soft + 0.4 * fine);
    vec3 pale = mix(tint.rgb, vec3(0.78, 0.93, 1.0), 0.5);
    float ice = grains(p, 3.375, 0.45) * (1.0 - smoothstep(0.5, 0.9, abs(x)));
    return pale * mist * left * 1.15 + (pale + 0.3) * ice * left * 2.8;
}

void main() {
    float off = metres(texture(Depth, gl_FragCoord.xy / Screen).r) - metres(gl_FragCoord.z);
    if (off <= 0.0) {
        discard;
    }
    float act = floor(run.y + 0.5);
    float life = act < 0.5 ? PUFF : act < 1.5 ? BLAST : act < 2.5 ? BEAM : COLUMN;
    float left = clamp(1.0 - uv.y / life, 0.0, 1.0);
    vec3 p = at + Camera;
    vec3 hot = mix(tint.rgb, vec3(1.0), 0.62);
    // What cools goes darker and deeper, never to another engine's colour.
    vec3 deep = tint.rgb * tint.rgb * 0.75;
    vec3 light = act < 0.5 ? puff(uv.x, left, p, hot, deep) : act < 1.5 ? blast(uv.x, left, p, hot, deep)
            : act < 2.5 ? beam(uv.x, left, p, hot, deep) : column(uv.x, left, p, hot, deep);
    light *= 1.0 - smoothstep(0.85, 1.0, abs(uv.x));
    // It goes out softly at its end, against what stands in it, and round an eye that flies through it.
    light *= smoothstep(0.0, 0.12, left) * min(1.0, off / 0.5) * smoothstep(0.5, 4.0, length(at));
    fragColor = vec4(max(light, 0.0) * tint.a * 0.85, 1.0);
}
