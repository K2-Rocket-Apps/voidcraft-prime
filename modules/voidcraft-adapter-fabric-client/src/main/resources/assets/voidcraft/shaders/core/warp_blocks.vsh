#version 150

// The Movie's blocks of space (movie.js P.cubes): one cube each, placed, turned and sized here from its own four chances.
// Mode 0 they break off round the hole and are dragged down it, 1 they are blown out of it, 2 they fly back and slot in.
in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 At;
uniform vec3 Bx;
uniform vec3 By;
uniform vec3 Bz;
uniform float Size;
uniform float Mode;
uniform float Clock;
uniform float Open;
uniform float Life;
uniform float Few;

out vec3 local;
out vec3 facing;
out float heat;
out float off;
out vec2 seed;

const float CELL = 0.17;
const float ROUND = 6.2832;

float sst(float a, float b, float x) { float t = clamp((x - a) / (b - a), 0.0, 1.0); return t * t * (3.0 - 2.0 * t); }

mat3 turn(vec3 u, float a) {
    float c = cos(a);
    float s = sin(a);
    float i = 1.0 - c;
    return mat3(c + u.x * u.x * i, u.y * u.x * i + u.z * s, u.z * u.x * i - u.y * s,
                u.x * u.y * i - u.z * s, c + u.y * u.y * i, u.z * u.y * i + u.x * s,
                u.x * u.z * i + u.y * s, u.y * u.z * i - u.x * s, c + u.z * u.z * i);
}

vec2 cell(float angle, float r) { return (floor(vec2(cos(angle), sin(angle)) * r / CELL) + 0.5) * CELL; }

void main() {
    vec4 e = vec4(UV0, Color.rg);
    float angle = e.y * ROUND;
    float size = 0.16 * (0.75 + 0.6 * e.w);
    float spin = 0.0;
    vec3 p = vec3(0.0);
    vec3 axis = normalize(e.xyz - 0.5 + 0.01);
    heat = 0.0;
    if (Mode < 0.5) {
        float period = 2.1;
        float k = Clock / period + e.z;
        float age = fract(k) * period;
        float turnNo = floor(k);
        angle += turnNo * 2.4;
        vec2 c = cell(angle, Open * (0.95 + 0.55 * e.x));
        float r = length(c) * exp(-age * age * 0.75);
        float an = atan(c.y, c.x) + age * age * 1.5;
        p = vec3(cos(an) * r, sin(an) * r, -0.55 * sin(min(age * 2.2, 3.14)) * (0.4 + e.w) + 0.75 * age * age * age);
        spin = age * (2.0 + 4.0 * e.x);
        size *= sst(0.0, 0.10, age) * sst(period, period - 0.5, age) * step(0.12, Open)
                * step(e.z * period, Clock + 0.0001) * sst(Life, Life - 0.3, Clock);
        heat = exp(-age * 3.0);
    } else if (Mode < 1.5) {
        float t = max(Clock - e.w * 0.22, 0.0);
        float d = (1.0 - exp(-t * 1.15)) / 1.15;
        vec2 c = cell(angle, sqrt(e.x) * Open);
        p = vec3(c * (1.0 + d * (1.7 + 3.2 * e.z)), d * (1.2 + 6.8 * e.w * e.w + 2.0 * e.z));
        spin = t * (3.0 + 7.0 * e.x) * exp(-t * 0.3);
        size *= step(0.0001, t) * sst(Life, Life * 0.45, Clock) * 1.15;
        heat = exp(-t * 2.2);
    } else {
        float late = e.x * 0.55;
        float t = clamp((Clock - late) / 0.62, 0.0, 1.0);
        float k = t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
        vec2 c = cell(angle, sqrt(e.z) * 1.25);
        vec3 from = vec3(cos(angle + 2.5) * (1.9 + 1.3 * e.w), sin(angle + 2.5) * (1.9 + 1.3 * e.w), -(0.6 + 2.0 * e.w));
        p = mix(from, vec3(c, 0.0), k);
        spin = (1.0 - k) * 7.0;
        size = mix(size, 0.17, k) * sst(0.0, 0.15, Clock - late + 0.1) * sst(1.55, 1.2, Clock);
        heat = k * exp(-max(Clock - late - 0.62, 0.0) * 5.0);
    }
    size *= step(Color.b, Few);
    off = length(p.xy);
    // One flying at the eye is gone before it is all there is to see. At is from the eye, so this is how far off it is.
    float away = length(At / Size + Bx * p.x + By * p.y + Bz * p.z);
    size *= sst(1.2, 3.0, away / max(size, 0.001));
    mat3 m = turn(axis, spin);
    facing = m * Normal;
    local = Position;
    seed = e.xy;
    vec3 at = p + m * (Position * size);
    vec3 w = At + (Bx * at.x + By * at.y + Bz * at.z) * Size;
    gl_Position = ProjMat * ModelViewMat * vec4(w, 1.0);
}
