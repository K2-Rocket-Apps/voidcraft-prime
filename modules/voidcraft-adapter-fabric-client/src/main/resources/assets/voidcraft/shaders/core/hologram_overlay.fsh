#version 150

// The overlays as light added to the hologram (ADR-0084).

uniform vec4 ColorModulator;

in vec4 vertexColor;

out vec4 fragColor;

void main() {
    vec4 color = vertexColor * ColorModulator;
    if (color.a < 0.004) {
        discard;
    }
    fragColor = color;
}
