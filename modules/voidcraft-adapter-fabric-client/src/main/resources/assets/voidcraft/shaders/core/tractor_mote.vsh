#version 150

// Dust caught in a tractor beam, winding along it: the film's motes (tractor handoff, tb-gl.js P.mote). Every mote is
// four corners that know only which mote they belong to; where it is comes from that number and the clock.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float Time;
uniform vec3 From;
uniform vec3 To;
uniform vec4 Shape;
uniform vec4 State;
uniform vec4 Reach;
uniform vec3 Bow;
uniform vec3 Right;
uniform vec3 Up;
// How many of them there are, how big against the film's, how bright.
uniform vec3 Many;

out vec2 corner;
out vec3 light;

float hash(float n) {
    return fract(sin(n * 127.1 + 311.7) * 43758.5453);
}

void main() {
    float id = Position.z + State.w * 1000.0;
    vec4 r = vec4(hash(id), hash(id + 0.31), hash(id + 0.57), hash(id + 0.83));
    vec3 axis = To - From;
    float far = length(axis);
    axis /= far;
    vec3 side = normalize(cross(axis, abs(axis.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0)));
    vec3 up = cross(side, axis);
    float strain = State.y;
    float way = State.z;
    float pace = (0.035 + 0.07 * r.y) * (way < 0.0 ? 2.8 : 1.0);
    float u = fract(r.x + Time * pace * sign(way + 0.001));
    float middle = sin(3.14159 * u);
    float wide = mix(Shape.x, Shape.y, pow(u, 1.4));
    float turn = r.z * 6.2832 + Time * (0.5 + r.w * 0.9) * (r.y > 0.5 ? 1.0 : -1.0);
    vec3 at = mix(From, To, u) + Bow * middle
            + (side * cos(turn) + up * sin(turn)) * mix(0.12, 1.05, sqrt(r.w)) * wide;
    at += (side * sin(Time * 23.0 + r.x * 40.0) + up * cos(Time * 19.0 + r.y * 40.0))
            * strain * wide * 0.12 * (1.0 - Reach.w);
    float shown = step(u, Reach.y) * step(Reach.x, u) * step(Position.z, Many.x) * middle;
    float size = (0.12 + 0.32 * r.y * r.y) * (1.0 + strain * 0.6) * Many.y;
    corner = Position.xy;
    float twinkle = 0.5 + 0.5 * sin(Time * (3.0 + r.w * 6.0) + r.x * 50.0);
    light = mix(mix(vec3(0.55, 0.8, 1.0), vec3(1.0), r.y * r.y), vec3(1.0, 0.7, 0.35), strain)
            * shown * Many.z * mix(twinkle, 0.6, Reach.w);
    // One that does not show takes up no room.
    at += (Right * corner.x + Up * corner.y) * size * step(0.004, shown);
    gl_Position = ProjMat * ModelViewMat * vec4(at, 1.0);
}
