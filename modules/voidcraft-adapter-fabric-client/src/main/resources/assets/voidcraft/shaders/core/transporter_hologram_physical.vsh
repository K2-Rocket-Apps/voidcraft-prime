#version 150

// Plan section 6.4, ADR-0152 Amendment 20: the Physical hologram's primary technique. A greedy-merged quad carries its
// position in blocks along its two axes (UV0), and its face sprite's atlas bounds in UV1 (least corner) and UV2 (size),
// each a fraction of the atlas times 32767, so the fragment shader tiles the block's own texture once a block without
// leaving its sprite.

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec4 vertexColor;
out vec2 localUv;
flat out vec4 sprite;
out vec3 viewNormal;
out vec3 viewPosition;
out float modelY;

void main() {
    vec4 view = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * view;
    vertexColor = Color;
    localUv = UV0;
    sprite = vec4(vec2(UV1) / 32767.0, vec2(UV2) / 32767.0);
    viewNormal = normalize(mat3(ModelViewMat) * Normal);
    viewPosition = view.xyz;
    modelY = Position.y;
}
