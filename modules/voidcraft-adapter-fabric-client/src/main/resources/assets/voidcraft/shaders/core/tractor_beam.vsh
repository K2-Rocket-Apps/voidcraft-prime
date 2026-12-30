#version 150

// The room one tractor beam can fill: a box from its emitter to its grip, as wide as it can bulge and sway.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 From;
uniform vec3 To;
uniform vec4 Shape;

out vec3 at;

void main() {
    vec3 along = normalize(To - From);
    vec3 side = normalize(cross(along, abs(along.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0)));
    vec3 up = cross(side, along);
    at = mix(From, To, Position.z) + (side * Position.x + up * Position.y) * Shape.z;
    gl_Position = ProjMat * ModelViewMat * vec4(at, 1.0);
}
