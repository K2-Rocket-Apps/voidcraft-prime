#version 150

// The shield breaking, and coming back. The bubble is cut into some hundreds of uneven plates. When it falls the plates
// crack apart from where it was struck, tumble away and burn out; when it returns they fly in, turn flat and lock.
// Position is a corner of a plate and Normal the plate's middle, both directions; UV0 is how far in from the plate's rim
// the corner is, and the plate's own chance.
in vec3 Position;
in vec2 UV0;
in vec3 Normal;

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
uniform float Still;

out vec3 eye;
out float inward;
out float local;
out float chance;

float hash(float n) {
    return fract(sin(n * 127.1) * 43758.5453);
}

void main() {
    inward = UV0.x;
    chance = UV0.y;
    float age = Hit[1].x;
    vec3 mid = normalize(Normal);
    float round1 = acos(clamp(dot(mid, Hit[0].xyz), -1.0, 1.0)) / 3.14159;
    vec3 middle = mid * Radii;
    vec3 corner = Position * Radii - middle;
    vec3 lie = normalize(mid / Radii);
    vec3 axis = normalize(vec3(hash(chance + 0.1), hash(chance + 0.2), hash(chance + 0.3)) * 2.0 - 1.0 + 1e-3);
    vec3 away = normalize(lie * 1.1 + axis * 0.7);
    float off;
    float spin;
    float size = 1.0;
    if (Hit[0].w < 1.5) {
        local = age - (0.20 + 0.75 * round1 + 0.16 * hash(chance + 0.4));
        float t = max(local, 0.0);
        off = Girth * (0.05 + 0.16 * hash(chance + 0.5)) * (1.0 - exp(-1.5 * t)) + Girth * 0.004 * smoothstep(-0.12, 0.0, local);
        spin = t * (1.2 + 4.0 * hash(chance + 0.6));
        size = mix(0.985, 0.25, smoothstep(0.2, 1.7, t));
    } else {
        local = age - (0.40 + 0.95 * round1 + 0.14 * hash(chance + 0.4));
        float t = clamp(-local / 0.42, 0.0, 1.0);
        off = Girth * 0.12 * t * t;
        spin = t * t * (1.5 + 2.5 * hash(chance + 0.6));
        size = 1.0 - 0.75 * t;
    }
    // For a viewer who asked for less motion the plates only light and go.
    off *= 1.0 - Still;
    spin *= 1.0 - Still;
    size = mix(size, 0.985, Still);
    float s = sin(spin);
    float c = cos(spin);
    corner = corner * c + cross(axis, corner) * s + axis * dot(axis, corner) * (1.0 - c);
    vec3 p = middle + corner * size + away * off;
    eye = Center + AxisX / Radii.x * p.x + AxisY / Radii.y * p.y + AxisZ / Radii.z * p.z;
    gl_Position = ProjMat * ModelViewMat * vec4(eye, 1.0);
}
