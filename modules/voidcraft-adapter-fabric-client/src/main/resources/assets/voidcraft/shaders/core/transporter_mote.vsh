#version 150

// The motes of a transporter beam. Every mote is four corners that know only which mote they belong to; where it is
// comes from that number and the moment. Two in three are bits of the passenger: each waits at its place on the body
// until the sheet of light comes by, then is carried off up the beam, or, arriving, comes down it to that place. The
// rest drift in the light. Run backwards, as an aborted beam is, every one goes home.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float Time;
uniform vec3 Feet;
uniform vec3 Up;
uniform vec4 Shape;
uniform vec4 Wind;
uniform vec4 Body;
uniform vec3 Right;
uniform vec3 Above;
uniform vec3 Tint;
// How many of them there are, how bright, where the sequence is in ticks, 1 to hold still.
uniform vec4 Many;

out vec2 corner;
out vec3 light;

// Chance out of whole numbers, the same on every card: the sine of a great number is not.
float chance(uint n) {
    n = (n ^ 61u) ^ (n >> 16u);
    n *= 9u;
    n ^= n >> 4u;
    n *= 668265261u;
    n ^= n >> 15u;
    return float(n & 16777215u) / 16777216.0;
}

void main() {
    uint id = (uint(Position.z + 0.5) + uint(Wind.w * 1024.0) * 1031u) * 5u;
    vec4 r = vec4(chance(id), chance(id + 1u), chance(id + 2u), chance(id + 3u));
    float more = chance(id + 4u);
    vec3 side = normalize(cross(Up, abs(Up.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0)));
    vec3 other = cross(Up, side);
    float high = Shape.x;
    float turn = r.z * 6.28318;
    float s;
    float wide;
    float shown;
    float size;
    if (fract(Position.z / 3.0) < 0.6) {
        // Its place on the body: legs close in, shoulders wide.
        float h = r.y;
        float start = mix(0.14, 0.34, smoothstep(0.2, 0.55, h)) * (0.55 + 0.45 * r.w);
        start = mix(start, 0.20 * r.w, smoothstep(0.78, 0.84, h));
        float gone = more * 0.3 + 0.7 * (Body.w > 0.5 ? abs(2.0 * h - 1.0) : h);
        // When the sheet is there, and how long ago that is or how long yet, seconds.
        float moment = Body.w > 0.5 ? 33.0 + 16.0 * (1.0 - gone) : 16.0 + 14.0 * gone / 0.95;
        float age = (Many.z - moment) / 20.0 * (Body.w > 0.5 ? -1.0 : 1.0);
        float life = 0.55 + 0.5 * r.x;
        float u = age / life;
        shown = smoothstep(0.0, 0.06, u) * (1.0 - smoothstep(0.35, 1.0, u)) * 0.85;
        s = h * Body.x + age * (0.5 + 1.1 * r.x) + 1.5 * age * age;
        wide = start + (0.62 * Shape.y * (0.75 + 0.3 * r.w) - start) * smoothstep(0.0, 0.8, u);
        turn += Wind.z * age * (1.5 + 2.5 * r.w);
        size = mix(0.009, 0.020, r.x * r.x);
    } else {
        float pace = 0.16 + 0.25 * r.y;
        float u = fract(r.x + Time * pace * Wind.z);
        s = u * high;
        wide = Shape.y * mix(0.25, 1.08, sqrt(r.w));
        turn += Time * Wind.z * (0.5 + 1.2 * more);
        shown = sin(3.14159 * u) * (0.45 + 0.55 * mix(sin(Time * (4.0 + 7.0 * r.w) + r.x * 50.0), 0.3, Many.w)) * 0.75;
        size = mix(0.007, 0.016, r.w * r.w);
    }
    shown = max(shown, 0.0) * step(Position.z, Many.x) * step(0.0, s) * step(s, high - 0.05);
    vec3 at = Feet + Up * s + (side * cos(turn) + other * sin(turn)) * wide;
    corner = Position.xy;
    light = mix(pow(Tint, vec3(2.2)), vec3(1.0), 0.15 + 0.55 * r.x * r.x) * shown * Many.y;
    // One that does not show takes up no room; one far off is never less than it can be seen.
    float far = length(at);
    shown *= smoothstep(0.35, 1.0, far);
    light *= smoothstep(0.35, 1.0, far);
    size = max(size, far * 0.0011);
    at += (Right * corner.x + Above * corner.y) * size * 2.2 * step(0.004, shown);
    gl_Position = ProjMat * ModelViewMat * vec4(at, 1.0);
}
