#version 150
in vec3 Position;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec4 Optics;
uniform vec2 Centre;
uniform vec3 Right;
uniform vec3 Up;
uniform vec3 Front;
out vec3 sight;
out vec2 uv;
out float opacity;

void main() {
    int i = gl_VertexID & 3;
    vec2 at = vec2(i < 2 ? 0. : 1., i == 0 || i == 3 ? 1. : 0.);
    vec2 offset = (at * 2. - 1.) * Optics.zw + Centre;
    sight = Front + Right * offset.x + Up * offset.y;
    uv = at * Optics.xy;
    opacity = Color.a;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.);
}
