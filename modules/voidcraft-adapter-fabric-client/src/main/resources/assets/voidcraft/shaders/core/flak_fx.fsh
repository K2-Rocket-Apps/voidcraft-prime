#version 150

// Minecraft's position_tex_color, without its alpha cut: that shader discards every fragment under 0.1
// alpha, which turns a soft glow or smoke puff into a hard-edged disc. Here only a fully clear texel is
// dropped, so the flak effects fade all the way out.

uniform sampler2D Sampler0;

uniform vec4 ColorModulator;

in vec2 texCoord0;
in vec4 vertexColor;

out vec4 fragColor;

void main() {
    vec4 color = texture(Sampler0, texCoord0) * vertexColor;
    if (color.a < 0.002) {
        discard;
    }
    fragColor = color * ColorModulator;
}
