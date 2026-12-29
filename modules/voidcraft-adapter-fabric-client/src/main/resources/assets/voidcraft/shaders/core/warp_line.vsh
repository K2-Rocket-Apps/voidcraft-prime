#version 150

// A strip of light or a soft dot, built on the CPU facing the camera: Color is the light (halved, so it may reach 2),
// UV0 the place across it (-1 to 1).
in vec3 Position;
in vec4 Color;
in vec2 UV0;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec4 vertexColor;
out vec2 place;

void main() {
    vertexColor = Color;
    place = UV0;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
