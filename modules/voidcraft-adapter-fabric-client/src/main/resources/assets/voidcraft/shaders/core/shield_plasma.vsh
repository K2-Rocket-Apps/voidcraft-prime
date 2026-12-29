#version 150

// The skin of the shield: a unit ball pushed out onto the ship's bubble, then dented and rippled by every hit on it.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Center;
uniform vec3 AxisX;
uniform vec3 AxisY;
uniform vec3 AxisZ;
uniform vec3 Radii;
// Half way round the bubble, metres.
uniform float Girth;
uniform float Time;
// 1 for a viewer who asked for less motion: the skin lies still.
uniform float Still;
uniform float Count;
uniform mat4 Hit0;
uniform mat4 Hit1;
uniform mat4 Hit2;
uniform mat4 Hit3;
uniform mat4 Hit4;
uniform mat4 Hit5;
uniform mat4 Hit6;
uniform mat4 Hit7;
uniform mat4 Hit8;
uniform mat4 Hit9;
uniform mat4 Hit10;
uniform mat4 Hit11;

out vec3 around;
out vec3 eye;

// What struck it, as ShieldHitSource counts: 0 unknown, 1 beam, 2 phaser, 3 spinal, 4 torpedo, 5 missile, 6 Nullstar,
// 7 flak, 8 another ship.
float source(mat4 h) {
    return floor(h[2].w + 0.001);
}

// How each weapon moves the skin: how wide its dent is and how deep, how strong the wave it sends, and how long it
// waits before it goes off. A beam drills, a spinal shot punches, a warhead shoves, a Nullstar pulls in and bursts.
vec4 blow(float by) {
    if (by < 0.5) return vec4(0.24, 1.0, 1.0, 0.0);
    if (by < 1.5) return vec4(0.11, 0.9, 0.35, 0.0);
    if (by < 2.5) return vec4(0.30, 0.55, 0.55, 0.0);
    if (by < 3.5) return vec4(0.13, 1.9, 1.7, 0.0);
    if (by < 4.5) return vec4(0.42, 1.35, 1.6, 0.0);
    if (by < 5.5) return vec4(0.26, 1.0, 1.0, 0.0);
    if (by < 6.5) return vec4(0.46, 2.1, 2.0, 0.8);
    if (by < 7.5) return vec4(0.40, 0.45, 0.0, 0.0);
    return vec4(0.60, 1.25, 0.5, 0.0);
}

// How far the skin stands off its rest at d metres from a hit, metres: the dent springing back, the wave it sends round
// the ship, and the ripples a beam keeps up.
float lift(mat4 h, float d) {
    float by = source(h);
    vec4 b = blow(by);
    float age = h[1].x - b.w;
    float full = max(h[1].y, 0.01);
    float power = h[1].z;
    float held = h[1].w;
    float deep = (1.0 - Still) * min(0.13 * full * b.y, 0.34 * min(Radii.x, min(Radii.y, Radii.z)));
    float t = max(age, 0.0);
    float spring = smoothstep(0.0, 0.05, t) * exp(-3.4 * t) * cos(9.0 * t);
    if (by > 5.5 && by < 6.5) {
        // Drawn in, further and further, then let go outward.
        float drawn = smoothstep(0.0, b.w, h[1].x);
        spring = age < 0.0 ? drawn * drawn : exp(-3.0 * t) * cos(10.0 * t);
    }
    if (by > 7.5) {
        // Two shields leaning on each other: no spring in it.
        spring = smoothstep(0.0, 0.25, t) * exp(-1.6 * t);
    }
    float in1 = d / (b.x * full);
    float up = -deep * exp(-in1 * in1) * (power * spring + 0.55 * held);
    float x = (d - Girth * (0.03 + 0.62 * t)) / (0.045 * Girth);
    float wave = exp(-x * x * 0.8) * cos(x * 2.6);
    if (by > 2.5 && by < 3.5) {
        // A second wave on the heels of the first.
        float y = x + 2.9;
        wave += 0.7 * exp(-y * y * 0.8) * cos(y * 2.6);
    }
    up += (1.0 - Still) * step(0.0, age) * b.z * 0.017 * Girth * power * exp(-1.9 * t) * wave;
    float fine = by > 1.5 && by < 2.5 ? 34.0 : 84.0;
    up += (1.0 - Still) * held * 0.0035 * Girth * sin(d * fine / Girth - Time * 15.0) * exp(-d / (0.4 * full));
    return up;
}

float at(mat4 h) {
    return h[0].w > 0.5 ? 0.0 : lift(h, length((Position - h[0].xyz) * Radii));
}

void main() {
    around = Position;
    float up = 0.0;
    if (Count > 0.5) up += at(Hit0);
    if (Count > 1.5) up += at(Hit1);
    if (Count > 2.5) up += at(Hit2);
    if (Count > 3.5) up += at(Hit3);
    if (Count > 4.5) up += at(Hit4);
    if (Count > 5.5) up += at(Hit5);
    if (Count > 6.5) up += at(Hit6);
    if (Count > 7.5) up += at(Hit7);
    if (Count > 8.5) up += at(Hit8);
    if (Count > 9.5) up += at(Hit9);
    if (Count > 10.5) up += at(Hit10);
    if (Count > 11.5) up += at(Hit11);
    vec3 lie = normalize(Position / Radii);
    vec3 n = AxisX / Radii.x * lie.x + AxisY / Radii.y * lie.y + AxisZ / Radii.z * lie.z;
    eye = Center + AxisX * Position.x + AxisY * Position.y + AxisZ * Position.z + n * up;
    gl_Position = ProjMat * ModelViewMat * vec4(eye, 1.0);
}
