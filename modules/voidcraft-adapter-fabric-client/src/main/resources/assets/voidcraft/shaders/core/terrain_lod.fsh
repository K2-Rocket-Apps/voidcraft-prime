#version 150

uniform vec4 ColorModulator;
uniform vec4 FogColor;
uniform float TerrainRadius;

in vec4 terrainColor;
in vec2 terrainPosition;
in float terrainHeight;

out vec4 fragColor;

void main() {
    float distanceFromCamera = max(abs(terrainPosition.x), abs(terrainPosition.y));
    if (distanceFromCamera > TerrainRadius) {
        discard;
    }
    vec3 across = vec3(dFdx(terrainPosition.x), dFdx(terrainHeight), dFdx(terrainPosition.y));
    vec3 down = vec3(dFdy(terrainPosition.x), dFdy(terrainHeight), dFdy(terrainPosition.y));
    vec3 normal = normalize(cross(across, down));
    normal *= normal.y < 0.0 ? -1.0 : 1.0;
    float light = 0.86 + 0.14 * dot(normal, normalize(vec3(-0.4, 1.0, -0.3)));
    float fog = smoothstep(TerrainRadius * 0.72, TerrainRadius, distanceFromCamera);
    fragColor = vec4(mix(terrainColor.rgb * ColorModulator.rgb * light, FogColor.rgb, fog), 1.0);
}
