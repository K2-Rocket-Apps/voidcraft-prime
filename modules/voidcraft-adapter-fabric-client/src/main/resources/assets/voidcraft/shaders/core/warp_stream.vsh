#version 150

// The stream her light runs into, and the trail it grows from (movie.js P.tube): a long tube round her path, reaching
// far astern and waving there. Position.x runs from its end astern to its head, Position.y is the angle.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 At;
uniform vec3 Bx;
uniform vec3 By;
uniform vec3 Bz;
uniform float Size;
uniform float Mode;
uniform float Time;
uniform vec2 Ends;
uniform float Wide;

out vec3 world;
out vec2 place;

void main() {
    float t = mod(Time, 1000.0);
    float s = mix(Ends.x, Ends.y, Position.x);
    float a = Position.y;
    float back = clamp(s / Ends.x, 0.0, 1.0);
    vec2 middle = vec2(0.0);
    float r;
    if (Mode < 0.5) {
        r = Wide * mix(1.0, 0.45, back) * (1.0 + 0.08 * sin(s * 4.3 - t * 7.0));
    } else {
        middle = vec2(sin(s * 0.55 + t * 1.6), cos(s * 0.47 - t * 1.3)) * 0.35 * back;
        r = Wide * mix(1.0, 0.55, back) * (1.0 + 0.05 * sin(s * 2.4 - t * 6.0))
                * mix(1.0, 0.55, smoothstep(1.6, 3.6, s));
    }
    vec3 p = vec3(middle + vec2(cos(a), sin(a)) * r, s);
    // Along it as the Movie's 48 m ship has it, and once round it.
    place = vec2(s * 48.0, a / 6.28318);
    world = At + (Bx * p.x + By * p.y + Bz * p.z) * Size;
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}
