#version 150

// Flares: arcs of plasma that leap off the skin round a hit, loop through the air and fall back in, as a star's do.
// Each is a strip: x along it, y across it, z which one. The first ten answer the hit; the rest go on for as long as a
// beam holds.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Center;
uniform vec3 AxisX;
uniform vec3 AxisY;
uniform vec3 AxisZ;
uniform vec3 Radii;
uniform float Girth;
uniform float Time;
uniform mat4 Hit;

out vec2 along;
out float turn;
out float strength;
out float seed;

float hash(float n) {
    return fract(sin(n * 91.17 + Hit[2].w * 311.7) * 43758.5453);
}

vec3 foot1;
vec3 foot2;
vec3 sway;
float high;

vec3 path(float s) {
    vec3 q = mix(foot1, foot2, s);
    vec3 dir = normalize(q / Radii);
    float bow = 4.0 * s * (1.0 - s);
    vec3 lie = normalize(dir / Radii);
    vec3 p = dir * Radii + lie * high * bow;
    // It whips as it flies.
    p += sway * bow * sin(s * 7.0 + Time * 6.0 + seed * 30.0) * 0.35;
    p += cross(sway, lie) * bow * sin(s * 13.0 - Time * 9.0 + seed * 50.0) * 0.14;
    return Center + AxisX / Radii.x * p.x + AxisY / Radii.y * p.y + AxisZ / Radii.z * p.z;
}

// By weapon: how many arcs answer the hit, how high they stand, how far they reach, and how long the hit waits.
vec4 throw1(float by) {
    if (by < 0.5) return vec4(10.0, 1.0, 1.0, 0.0);
    if (by < 1.5) return vec4(5.0, 0.8, 0.6, 0.0);
    if (by < 2.5) return vec4(8.0, 0.55, 1.2, 0.0);
    if (by < 3.5) return vec4(7.0, 2.3, 0.75, 0.0);
    if (by < 4.5) return vec4(10.0, 1.2, 1.35, 0.0);
    if (by < 5.5) return vec4(6.0, 0.9, 1.0, 0.0);
    if (by < 6.5) return vec4(10.0, 1.7, 1.5, 0.8);
    return vec4(0.0);
}

void main() {
    float id = Position.z;
    vec4 kit = throw1(floor(Hit[2].w + 0.001));
    float full = Hit[1].y;
    float age = Hit[1].x - kit.w;
    float go = id;
    if (id < 9.5) {
        turn = (age - 0.38 * hash(id + 0.1)) / (0.55 + 0.55 * hash(id + 0.2));
        strength = id < kit.x ? Hit[1].z : 0.0;
    } else {
        float t = Time * (0.9 + 0.7 * hash(id + 0.3)) + hash(id + 0.4);
        turn = fract(t);
        go = id + mod(floor(t), 97.0) * 31.0;
        strength = kit.x > 0.0 ? Hit[1].w : 0.0;
    }
    strength *= Hit[3].a;
    seed = hash(go + 0.5);
    vec3 at = Hit[0].xyz * Radii;
    vec3 n = normalize(Hit[0].xyz / Radii);
    vec3 e1 = normalize(cross(n, abs(n.y) < 0.8 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0)));
    vec3 e2 = cross(n, e1);
    float a = 6.2832 * hash(go + 0.6);
    float b = a + 1.5 * (hash(go + 0.7) - 0.5);
    float r = full * (0.20 + 0.50 * hash(go + 0.8)) * kit.z;
    foot1 = at + (e1 * cos(a) + e2 * sin(a)) * full * 0.07;
    foot2 = at + (e1 * cos(b) + e2 * sin(b)) * r;
    sway = (e2 * cos(b) - e1 * sin(b)) * r * 0.35;
    float rise = 1.0 - (1.0 - clamp(turn, 0.0, 1.0)) * (1.0 - clamp(turn, 0.0, 1.0));
    high = r * kit.y / max(kit.z, 0.1) * (0.35 + 0.65 * hash(go + 0.9)) * (0.35 + 0.65 * rise);
    vec3 eye = path(Position.x);
    vec3 way = path(min(Position.x + 0.02, 1.0)) - path(max(Position.x - 0.02, 0.0));
    vec3 wide = cross(way, eye);
    wide /= max(length(wide), 1e-4);
    eye += wide * Position.y * max(full * 0.040, length(eye) * 0.005);
    along = Position.xy;
    gl_Position = ProjMat * ModelViewMat * vec4(eye, 1.0);
    if (turn <= 0.0 || turn >= 1.0 || strength < 0.01) {
        gl_Position = vec4(0.0, 0.0, 2.0, 1.0);
    }
}
