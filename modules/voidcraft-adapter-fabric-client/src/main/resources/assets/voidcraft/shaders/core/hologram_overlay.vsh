#version 150

// The Master Systems Display's overlays (ADR-0084): marks already placed on the screen with the
// hologram's own camera, carrying their depth, so they are depth-tested against the hull.

in vec3 Position;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec4 vertexColor;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    vertexColor = Color;
}
