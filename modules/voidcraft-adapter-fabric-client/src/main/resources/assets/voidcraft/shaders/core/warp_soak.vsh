#version 150

// The stream two ships share (movie.js paintJoin): a long tube round both, which bulges out to meet a ship coming
// alongside, takes her in, and rings where she went through. Position.x runs from its end astern to its head, Position.y
// is the angle.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 At;
uniform vec3 Bx;
uniform vec3 By;
uniform vec3 Bz;
// Its ends and its width, in blocks; the joining ship's length.
uniform vec2 Reach;
uniform float Wide;
uniform float Guest;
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
    float z = (s - meet.z) / (Guest * 0.75);
    float a = (1.0 - dot(round, meet.xy)) * 9.0;
    return pull.x * 0.42 * Guest / Wide * exp(-min(z * z + a, 60.0))
            + 0.035 * pull.y * sin(z * 3.0 + t * 9.0) * exp(-abs(z) * 0.5 - a * 0.2);
}

void main() {
    float t = mod(Time, 1000.0);
    float s = mix(Reach.x, Reach.y, Position.x);
    vec2 round = vec2(cos(Position.y), sin(Position.y));
    float back = clamp(s / Reach.x, 0.0, 1.0);
    vec2 middle = vec2(sin(s / Guest * 0.55 + t * 1.1), cos(s / Guest * 0.5 - t)) * Guest * 0.5 * back;
    float r = Wide * (1.0 + 0.035 * sin(s / Guest * 2.1 - t * 5.0))
            * mix(1.0, 0.5, smoothstep(Reach.y * 0.5, Reach.y, s))
            * (1.0 + swell(Meet0, Pull0, round, s, t) + swell(Meet1, Pull1, round, s, t) + swell(Meet2, Pull2, round, s, t)
            + swell(Meet3, Pull3, round, s, t) + swell(Meet4, Pull4, round, s, t));
    vec3 p = vec3(middle + round * r, s);
    // Along it as the Movie's 48 m ship has it, and once round it.
    place = vec2(s * 48.0 / Guest, Position.y / 6.28318);
    world = At + Bx * p.x + By * p.y + Bz * p.z;
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}
