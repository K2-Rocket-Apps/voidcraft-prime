#version 150

// Sparks: beads of plasma flung off the hit that the field drags back down. x and y a corner, z which one; 0 is the
// glare of the hit itself.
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
uniform float Calm;

out vec2 at;
out float spark;
out float life;
out float strength;

float hash(float n) {
    return fract(sin(n * 127.1 + Hit[2].w * 311.7) * 43758.5453);
}

// By weapon: how many sparks, how fast, how tight about the way out (1 a jet, 0 a splash), and how long the hit waits.
vec4 throw1(float by) {
    if (by < 0.5) return vec4(40.0, 1.0, 0.3, 0.0);
    if (by < 1.5) return vec4(26.0, 1.3, 0.75, 0.0);
    if (by < 2.5) return vec4(22.0, 0.7, 0.2, 0.0);
    if (by < 3.5) return vec4(40.0, 2.4, 0.9, 0.0);
    if (by < 4.5) return vec4(40.0, 1.5, 0.25, 0.0);
    if (by < 5.5) return vec4(34.0, 1.2, 0.3, 0.0);
    if (by < 6.5) return vec4(40.0, 2.0, 0.1, 0.8);
    if (by < 7.5) return vec4(12.0, 1.6, 0.4, 0.0);
    return vec4(40.0, 0.9, 0.0, 0.0);
}

void main() {
    at = Position.xy;
    float by = floor(Hit[2].w + 0.001);
    vec4 kit = throw1(by);
    float age = Hit[1].x - kit.w;
    float full = Hit[1].y;
    vec3 n = normalize(Hit[0].xyz / Radii);
    vec3 x1 = AxisX / Radii.x;
    vec3 y1 = AxisY / Radii.y;
    vec3 z1 = AxisZ / Radii.z;
    vec3 up = normalize(x1 * n.x + y1 * n.y + z1 * n.z);
    vec3 foot = Center + AxisX * Hit[0].x + AxisY * Hit[0].y + AxisZ * Hit[0].z;
    vec3 eye;
    spark = min(Position.z, 1.0);
    if (Position.z < 0.5) {
        life = 0.0;
        strength = (age < 0.0 || by > 7.5 ? 0.0 : Hit[1].z * exp(-5.0 * age)) + Hit[1].w * (0.55 + 0.1 * (1.0 - Calm) * sin(Time * 47.0));
        strength *= 1.0 - 0.7 * Calm;
        vec3 view = normalize(foot);
        vec3 right = normalize(cross(view, vec3(0.0, 1.0, 0.013)));
        eye = foot - view * min(0.05 * full, 1.5) + (right * at.x + cross(right, view) * at.y) * full * 0.55 * (by > 0.5 && by < 1.5 ? 0.7 : by > 6.5 ? 0.8 : by > 5.5 ? 0.9 : by > 2.5 ? 1.0 : 1.0);
    } else {
        float id = Position.z;
        float go = id;
        float span = 0.45 + 0.9 * hash(id + 0.1);
        if (id < 40.5) {
            life = (age - 0.05 * hash(id + 0.2)) / span;
            strength = id <= kit.x ? Hit[1].z : 0.0;
        } else {
            float t = Time / span + hash(id + 0.3);
            life = fract(t);
            go += mod(floor(t), 97.0) * 53.0;
            strength = Hit[1].w;
        }
        vec3 any = vec3(hash(go + 0.4), hash(go + 0.5), hash(go + 0.6)) * 2.0 - 1.0;
        any -= up * dot(any, up);
        vec3 way = normalize(up * (0.1 + 0.9 * hash(go + 0.7) + 3.5 * kit.z * kit.z) + normalize(any + 1e-4));
        float speed = full * kit.y * (0.35 + 1.25 * hash(go + 0.8) * hash(go + 0.9));
        float t1 = clamp(life, 0.0, 1.0);
        vec3 now = way * speed * (1.0 - (1.0 - t1) * (1.0 - t1)) - up * speed * 0.55 * t1 * t1;
        vec3 fast = way * speed * 2.0 * (1.0 - t1) - up * speed * 1.1 * t1;
        vec3 middle = foot + now;
        vec3 wide = cross(fast, middle);
        wide /= max(length(wide), 1e-4);
        float slim = max(full * 0.0060, length(middle) * 0.0013) * (1.15 - t1);
        eye = middle + fast * at.x * 0.030 + wide * at.y * slim;
    }
    strength *= Hit[3].a;
    gl_Position = ProjMat * ModelViewMat * vec4(eye, 1.0);
    if (life < 0.0 || life >= 1.0 || strength < 0.01) {
        gl_Position = vec4(0.0, 0.0, 2.0, 1.0);
    }
}
