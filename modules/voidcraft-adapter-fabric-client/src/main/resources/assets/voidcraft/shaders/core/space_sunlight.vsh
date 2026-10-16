#version 150

// ADR-0126 D6: a full-screen pass. Position is already in clip space.

in vec3 Position;

out vec2 texCoord;

void main() {
    texCoord = Position.xy * 0.5 + 0.5;
    gl_Position = vec4(Position.xy, 0.0, 1.0);
}
