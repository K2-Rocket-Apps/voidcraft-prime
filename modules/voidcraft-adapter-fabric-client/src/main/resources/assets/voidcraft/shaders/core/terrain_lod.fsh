#version 150

uniform sampler2D BlockAtlas;
uniform vec4 ColorModulator;
uniform vec4 FogColor;
uniform float TerrainRadius;
uniform float TerrainSeaLevel;
uniform vec2 TerrainPatternOrigin;
uniform mat4 TerrainSpritesLow;
uniform mat4 TerrainSpritesHigh;

in vec4 materialsLow;
in vec4 materialsHigh;
in vec3 terrainTint;
in vec2 terrainPosition;
in vec3 terrainBlock;

out vec4 fragColor;

vec4 blockTexture(int material, vec2 position, vec2 dx, vec2 dy) {
    vec4 bounds = material < 4 ? TerrainSpritesLow[material] : TerrainSpritesHigh[material - 4];
    vec2 size = bounds.zw - bounds.xy;
    vec2 edge = size / 32.0;
    vec2 uv = mix(bounds.xy + edge, bounds.zw - edge, fract(position));
    return textureGrad(BlockAtlas, uv, dx * size, dy * size);
}

float cellVariation(vec2 cell) {
    vec3 value = fract(vec3(cell.xyx) * 0.1031);
    value += dot(value, value.yzx + 33.33);
    return fract((value.x + value.y) * value.z);
}

void main() {
    float distanceFromCamera = length(terrainPosition);
    vec2 blocks = terrainPosition + TerrainPatternOrigin;
    vec2 dx = dFdx(blocks);
    vec2 dy = dFdy(blocks);
    vec3 normal = normalize(cross(dFdx(terrainBlock), dFdy(terrainBlock)));
    normal *= normal.y < 0.0 ? -1.0 : 1.0;
    if (distanceFromCamera >= TerrainRadius) {
        discard;
    }

    // Use the coarse height to place shorelines, and blend the sampled surface types across triangles.
    // The small world-aligned cells keep a material transition pixelated rather than drawing a tile edge.
    float noise = cellVariation(mod(floor(blocks / 8.0), 512.0));
    float threshold = 0.42 + 0.20 * noise;
    float altitude = terrainBlock.y - TerrainSeaLevel;
    int material = 0;
    vec3 tint = mix(terrainTint, vec3(0.52, 0.68, 0.31), materialsLow.w);
    if (altitude < 0.08) {
        material = 3;
        tint = mix(vec3(0.247, 0.463, 0.894), terrainTint, materialsLow.w);
    } else if (materialsHigh.z > threshold) {
        material = 6;
        tint = vec3(1.0);
    } else if (materialsHigh.w > threshold) {
        material = 7;
        tint = vec3(1.0);
    } else if (materialsHigh.y > threshold || normal.y < 0.65) {
        material = 5;
        tint = vec3(1.0);
    } else if (materialsHigh.x > threshold || (materialsLow.w > 0.25 && altitude < 3.0)) {
        material = 4;
        tint = vec3(1.0);
    }
    float light = 0.87 + 0.13 * dot(normal, normalize(vec3(-0.4, 1.0, -0.3)));

    // At many blocks per pixel, preserve a small amount of the atlas detail on the coarse surface.
    float footprint = max(length(dx), length(dy));
    float distant = smoothstep(0.5, 3.0, footprint);
    vec3 detail = blockTexture(material, blocks, dx, dy).rgb;
    vec3 cover = blockTexture(material, blocks / 8.0, dx / 8.0, dy / 8.0).rgb;
    vec3 surface = mix(detail, cover, distant * 0.40);
    float forest = materialsLow.y + materialsLow.z;
    if (material == 0 && forest > 0.05) {
        int leaves = materialsLow.y > materialsLow.z ? 1 : 2;
        vec4 leaf = blockTexture(leaves, blocks / 4.0, dx / 4.0, dy / 4.0);
        float canopy = smoothstep(0.18, 0.60, forest * (0.4 + 0.7 * noise));
        surface = mix(surface, leaf.rgb * 0.92, canopy * max(leaf.a, distant * 0.55));
    }

    float fog = smoothstep(TerrainRadius * 0.63, TerrainRadius, distanceFromCamera);
    vec3 lit = surface * tint * ColorModulator.rgb * light;
    fragColor = vec4(mix(lit, FogColor.rgb, fog * 0.35), 1.0 - fog);
}
