#version 150

// The room one jet can fill: a box from its nozzle to its tip, wide enough for what it does against a wall.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Mouth;
uniform vec3 Along;
uniform vec4 Size;
// Where along the jet the room begins, metres from the nozzle.
uniform float From;

out vec3 at;

void main() {
    vec3 side = normalize(cross(Along, abs(Along.y) < 0.8 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0)));
    vec3 up = cross(Along, side);
    at = Mouth + (side * Position.x + up * Position.y) * Size.z + Along * mix(From, Size.w, Position.z);
    gl_Position = ProjMat * ModelViewMat * vec4(at, 1.0);
}
