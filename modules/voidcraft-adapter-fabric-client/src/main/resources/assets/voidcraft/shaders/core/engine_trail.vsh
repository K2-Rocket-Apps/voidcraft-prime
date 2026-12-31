#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec3 at;
out vec2 uv;
out vec3 tint;

void main() {
    at = Position;
    uv = UV0;
    tint = Color.rgb;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
