#version 150

// The stream ships share (movie.js paintJoin): a long tube round them, which bulges out to meet a ship coming alongside,
// takes her in, and rings where she went through. Also a transwarp tunnel seen from outside, which is a tube of light. Position.x runs from its end astern to its head, Position.y
// is the angle.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 At;
uniform vec3 Bx;
uniform vec3 By;
uniform vec3 Bz;
// Its ends and its width, in blocks; the length its pattern is measured in; the joining ship's.
uniform vec2 Reach;
uniform float Wide;
uniform float Guest;
uniform float Joiner;
// Over how many blocks back from its head it widens, and how wide the head is.
uniform vec2 Taper;
// How far it winds, blocks, and over how many astern of its middle that comes, 0 when it winds all along; how fast.
uniform vec2 Sway;
uniform vec4 Wind;
// How much its width ripples, by the block and by the second; where it was struck (y), how hard (x), how far it carries.
uniform vec3 Ripple;
uniform vec3 Knock;
uniform float Time;
// Where a ship joins: which way round (xy), how far along in blocks (z); how far it bulges and how hard it rings.
uniform vec3 Meet0;
uniform vec3 Meet1;
uniform vec3 Meet2;
uniform vec3 Meet3;
uniform vec3 Meet4;
uniform vec2 Pull0;
uniform vec2 Pull1;
uniform vec2 Pull2;
uniform vec2 Pull3;
uniform vec2 Pull4;

out vec3 world;
out vec2 place;

float swell(vec3 meet, vec2 pull, vec2 round, float s, float t) {
    float z = (s - meet.z) / (Joiner * 0.75);
    float a = (1.0 - dot(round, meet.xy)) * 9.0;
    return pull.x * 0.42 * Joiner / Wide * exp(-min(z * z + a, 60.0))
            + 0.035 * pull.y * sin(z * 3.0 + t * 9.0) * exp(-abs(z) * 0.5 - a * 0.2);
}

void main() {
    float t = mod(Time, 1000.0);
    float s = mix(Reach.x, Reach.y, Position.x);
    vec2 round = vec2(cos(Position.y), sin(Position.y));
    vec2 middle = vec2(sin(s * Wind.x + t * Wind.y), cos(s * Wind.z + t * Wind.w)) * Sway.x
            * (Sway.y > 0.0 ? clamp(-s / Sway.y, 0.0, 1.0) : 1.0);
    float r = Wide * (1.0 + Ripple.x * sin(s * Ripple.y + t * Ripple.z)
            + Knock.x * sin(s * 0.12 - t * 21.0) * exp(-min(abs(s - Knock.y) / Knock.z, 60.0)))
            * (Taper.x > 0.0 ? mix(Taper.y, 1.0, smoothstep(0.0, Taper.x, Reach.y - s)) : 1.0)
            * (1.0 + swell(Meet0, Pull0, round, s, t) + swell(Meet1, Pull1, round, s, t) + swell(Meet2, Pull2, round, s, t)
            + swell(Meet3, Pull3, round, s, t) + swell(Meet4, Pull4, round, s, t));
    vec3 p = vec3(middle + round * r, s);
    // Along it as the Movie's 48 m ship has it, and once round it.
    place = vec2(s * 48.0 / Guest, Position.y / 6.28318);
    world = At + Bx * p.x + By * p.y + Bz * p.z;
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}
