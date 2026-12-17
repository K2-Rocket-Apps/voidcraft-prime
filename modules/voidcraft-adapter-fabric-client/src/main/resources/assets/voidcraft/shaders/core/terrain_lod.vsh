#version 150

in vec3 Position;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec2 TerrainOffset;

out vec4 terrainColor;
out vec2 terrainPosition;
out float terrainHeight;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    terrainColor = Color;
    terrainPosition = Position.xz + TerrainOffset;
    terrainHeight = Position.y;
}
