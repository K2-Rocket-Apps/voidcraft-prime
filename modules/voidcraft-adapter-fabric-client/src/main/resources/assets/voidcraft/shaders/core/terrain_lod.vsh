#version 150

in vec3 Position;
in vec4 Color;
in vec2 UV0;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec2 TerrainOffset;

out vec4 materialsLow;
out vec4 materialsHigh;
out vec3 terrainTint;
out vec2 terrainPosition;
out vec3 terrainBlock;

vec4 decodeWeights(float value) {
    int weights = int(value);
    return vec4(weights & 63, (weights >> 6) & 63, (weights >> 12) & 63, (weights >> 18) & 63);
}

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    materialsLow = decodeWeights(UV0.x);
    materialsHigh = decodeWeights(UV0.y);
    float total = dot(materialsLow + materialsHigh, vec4(1.0));
    materialsLow /= total;
    materialsHigh /= total;
    terrainTint = Color.rgb;
    terrainPosition = Position.xz + TerrainOffset;
    terrainBlock = Position;
}
