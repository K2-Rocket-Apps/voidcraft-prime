#version 150

// ADR-0126: every space-body shader draws geometry whose positions are camera-relative and in world
// axes. The fragment shader casts its own ray from that position, so the picture is exact at any
// apparent size and no vertex ever stands at a world coordinate.

in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec3 worldRay;

void main() {
    worldRay = Position;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
