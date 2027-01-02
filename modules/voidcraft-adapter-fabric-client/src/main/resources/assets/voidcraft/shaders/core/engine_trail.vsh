#version 150

in vec3 Position;
// Which side, -1 or 1, and seconds since it was left.
in vec2 UV0;
// The engine's colour, and how much of its light it has.
in vec4 Color;
// Metres along it, and the sort of engine.
in vec2 Run;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec3 at;
out vec2 uv;
out vec4 tint;
out vec2 run;

void main() {
    at = Position;
    uv = UV0;
    tint = Color;
    run = Run;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
