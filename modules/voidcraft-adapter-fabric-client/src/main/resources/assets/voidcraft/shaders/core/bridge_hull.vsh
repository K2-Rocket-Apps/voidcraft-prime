#version 150
in vec3 Position;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
out vec4 ink;
out vec2 tile;
void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    ink = Color;
    int corner = gl_VertexID & 3;
    tile = vec2(corner == 1 || corner == 2 ? 1.0 : 0.0, corner >= 2 ? 1.0 : 0.0);
}
