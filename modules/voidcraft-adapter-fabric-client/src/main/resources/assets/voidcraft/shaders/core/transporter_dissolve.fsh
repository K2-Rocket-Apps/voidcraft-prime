#version 150

// ADR-0152, plan section 14.4: a fragment is kept while its threshold is at least the dissolve's progress. The
// threshold mixes noise with the fragment's height on the body: leaving, from the feet upward; arriving, from the head
// and feet toward the middle. Each texel of the skin goes as one, so a swinging arm does not boil. Just above the cut
// it burns; where it is gone a shape of light is left for a moment, and arriving that shape stands there first.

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
// Which way is up the body, in the axes its position is in.
uniform vec3 Up;
// x: the beam's light on it; y: how bright the edge is; z: how bright the shape is where it is not yet.
uniform vec3 Glow;

in float vertexDistance;
in vec4 vertexColor;
in vec4 lightMapColor;
in vec4 overlayColor;
in vec2 texCoord0;
in vec3 bodyPosition;
in vec3 seenAt;
in vec3 facing;

out vec4 fragColor;

vec4 linear_fog(vec4 inColor, float distance, float fogStart, float fogEnd, vec4 fogColor) {
    if (distance <= fogStart) {
        return inColor;
    }
    float fogValue = distance < fogEnd ? smoothstep(fogStart, fogEnd, distance) : 1.0;
    return vec4(mix(inColor.rgb, fogColor.rgb, fogValue * fogColor.a), inColor.a);
}

float hash(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

void main() {
    float progress = Dissolve.x;
    if (progress >= 0.999 && Glow.z <= 0.0) {
        discard;
    }
    vec4 color = texture(Sampler0, texCoord0);
    if (color.a < 0.1) {
        discard;
    }
    float height = clamp(dot(bodyPosition, Up) / max(Body.w, 0.1), 0.0, 1.0);
    vec2 texel = floor(texCoord0 * vec2(textureSize(Sampler0, 0)));
    vec3 cell = bodyPosition * 6.0 + Dissolve.y;
    float cloud = 0.5 * (texture(Sampler3, cell.xy / 64.0).r + texture(Sampler3, cell.zy / 64.0 + 0.37).r);
    float noise = mix(cloud, hash(texel + floor(Dissolve.y * 7.0)), 0.7);
    float shape = Dissolve.z > 0.5 ? height : abs(2.0 * height - 1.0);
    // TransportFilm.SWEEP: the beam's sheet of light and its motes go by the same share.
    float rest = 0.3 * noise + 0.7 * shape - progress;
    float side = 1.0 - abs(dot(normalize(facing), normalize(seenAt)));
    if (progress > 0.0 && rest < 0.0) {
        // Gone, or not here yet: what is left is light.
        float trail = Dissolve.z > 0.5 ? exp(rest * 16.0) * Glow.y * 0.8 : Glow.z * (0.55 + 0.45 * noise);
        float seen = trail * (0.22 + 0.55 * side * side + 0.35 * exp(rest * 30.0));
        if (seen < 0.03) {
            discard;
        }
        fragColor = vec4(mix(EdgeColor.rgb, vec3(1.0), 0.25 + 0.5 * exp(rest * 30.0)), min(seen, 0.9));
        return;
    }
    color *= vertexColor * ColorModulator;
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
    color *= lightMapColor;
    // The beam's light soaks in before the body goes, most where it goes next.
    float soon = progress > 0.0 ? exp(-rest * 7.0) : 0.0;
    float grey = dot(color.rgb, vec3(0.2126, 0.7152, 0.0722));
    color.rgb = mix(color.rgb, EdgeColor.rgb * (0.16 + 1.05 * grey), Glow.x * (0.14 + 0.5 * soon));
    color.rgb += EdgeColor.rgb * Glow.x * side * side * 0.22;
    float edge = progress > 0.0 ? 1.0 - smoothstep(0.0, Dissolve.w, rest) : 0.0;
    color.rgb = mix(color.rgb, mix(EdgeColor.rgb, vec3(1.0), 0.75 * edge), edge * EdgeColor.a * min(Glow.y, 1.0));
    fragColor = linear_fog(color, vertexDistance, FogStart, FogEnd, FogColor);
}
