#version 150

// The skin's lattice texture lit by every layer on the face (Issue #600). The vertex stage summed each layer's colour
// times its alpha; with additive ONE, ONE blending this equals drawing one SRC_ALPHA, ONE quad a layer, as the CPU
// path does.

uniform sampler2D Sampler0;

in vec2 texCoord;
in vec3 light;

out vec4 fragColor;

void main() {
    vec4 texel = texture(Sampler0, texCoord);
    vec3 color = texel.rgb * texel.a * light;
    if (color.r + color.g + color.b < 0.0005) {
        discard;
    }
    fragColor = vec4(color, 0.0);
}
