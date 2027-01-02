#version 150

// What a burst throws off the hull: sparks, drawn out along their way, and glowing pieces of plating that tumble. x and
// y a corner, z which one; the first 40 are pieces.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Hull;
uniform vec3 Way;
uniform vec3 Across;
uniform vec4 Burst;
uniform vec4 Flight;

out vec2 at;
out float piece;
out float life;
out float chance;

float hash(float n) {
    return fract(sin(n * 127.1 + Burst.w * 311.7) * 43758.5453);
}

void main() {
    float id = Position.z;
    piece = id < 39.5 ? 1.0 : 0.0;
    chance = hash(id + 0.9);
    at = Position.xy;
    float age = Burst.x - Flight.x;
    float span = piece > 0.5 ? 1.5 + 1.8 * hash(id + 0.1) : 0.30 + 0.75 * hash(id + 0.1);
    life = age / span;
    vec3 side = cross(Way, Across);
    float turn = 6.2831853 * hash(id + 0.2);
    // Mostly out along the plating and back: a cone about the way the round came from.
    float open = piece > 0.5 ? 0.25 + 1.0 * hash(id + 0.3) : 0.15 + 1.35 * hash(id + 0.3);
    vec3 go = normalize(-Way * cos(open) + (Across * cos(turn) + side * sin(turn)) * sin(open));
    float quick = Burst.y * (piece > 0.5 ? 1.1 + 2.6 * hash(id + 0.4) : 3.0 + 6.0 * hash(id + 0.4) * hash(id + 0.5));
    float drag = piece > 0.5 ? 0.35 : 2.2;
    float t = max(age, 0.0);
    vec3 middle = Hull - Way * Burst.y * 0.08 + go * quick * (1.0 - exp(-drag * t)) / drag;
    vec3 fast = go * quick * exp(-drag * t);
    vec3 eye;
    if (piece > 0.5) {
        float size = Burst.y * (0.030 + 0.070 * chance * chance);
        vec3 view = normalize(middle);
        vec3 right = normalize(cross(view, vec3(0.0, 1.0, 0.013)));
        vec3 up = cross(right, view);
        float spin = (Flight.z > 0.5 ? 0.0 : t * (3.0 + 8.0 * hash(id + 0.6))) + turn;
        float thin = 0.45 + 0.55 * abs(cos(spin * 0.7 + turn));
        vec2 c = vec2(at.x, at.y * thin);
        c = vec2(c.x * cos(spin) - c.y * sin(spin), c.x * sin(spin) + c.y * cos(spin)) * size;
        eye = middle + right * c.x + up * c.y;
    } else {
        vec3 wide = cross(fast, middle);
        wide /= max(length(wide), 1e-4);
        float slim = max(Burst.y * 0.012, length(middle) * 0.0016) * (1.1 - clamp(life, 0.0, 1.0));
        eye = middle + fast * at.x * 0.030 + wide * at.y * slim;
    }
    gl_Position = ProjMat * ModelViewMat * vec4(eye, 1.0);
    // The more power is left, the more it throws.
    if (age < 0.0 || life >= 1.0 || hash(id + 0.7) > 0.30 + 0.70 * Burst.z) {
        gl_Position = vec4(0.0, 0.0, 2.0, 1.0);
    }
}
