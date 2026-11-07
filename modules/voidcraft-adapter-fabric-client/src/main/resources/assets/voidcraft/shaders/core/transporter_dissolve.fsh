#version 150

// ADR-0152, plan section 14.4: a fragment is kept while its threshold is at least the dissolve's progress. The
// threshold mixes the blue-noise texture (Sampler3) with the fragment's height on the body: leaving, from the feet
// upward; arriving, from the head and feet toward the middle. Just above the cut an edge band glows.

uniform sampler2D Sampler0;
uniform sampler2D Sampler3;

uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
// x: progress, 0 solid to 1 gone; y: the noise offset; z: 1 leaving (feet upward), 0 arriving; w: the edge width.
uniform vec4 Dissolve;
// xyz: the feet, relative to the camera; w: the body's height.
uniform vec4 Body;
uniform vec4 EdgeColor;

in float vertexDistance;
in vec4 vertexColor;
in vec4 lightMapColor;
in vec4 overlayColor;
in vec2 texCoord0;
in vec3 bodyPosition;

out vec4 fragColor;

vec4 linear_fog(vec4 inColor, float distance, float fogStart, float fogEnd, vec4 fogColor) {
    if (distance <= fogStart) {
        return inColor;
    }
    float fogValue = distance < fogEnd ? smoothstep(fogStart, fogEnd, distance) : 1.0;
    return vec4(mix(inColor.rgb, fogColor.rgb, fogValue * fogColor.a), inColor.a);
}

void main() {
    float progress = Dissolve.x;
    if (progress >= 0.999) {
        discard;
    }
    vec4 color = texture(Sampler0, texCoord0);
    if (color.a < 0.1) {
        discard;
    }
    float height = clamp(bodyPosition.y / max(Body.w, 0.1), 0.0, 1.0);
    vec2 cell = vec2(bodyPosition.x + bodyPosition.z, bodyPosition.y) * 8.0 + vec2(Dissolve.y);
    float noise = texture(Sampler3, fract(cell / 64.0)).r;
    float shape = Dissolve.z > 0.5 ? height : abs(2.0 * height - 1.0);
    float threshold = 0.55 * noise + 0.45 * shape;
    if (threshold < progress) {
        discard;
    }
    color *= vertexColor * ColorModulator;
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
    color *= lightMapColor;
    float edge = progress > 0.0 ? 1.0 - smoothstep(progress, progress + Dissolve.w, threshold) : 0.0;
    color.rgb = mix(color.rgb, EdgeColor.rgb, edge * EdgeColor.a);
    fragColor = linear_fog(color, vertexDistance, FogStart, FogEnd, FogColor);
}
