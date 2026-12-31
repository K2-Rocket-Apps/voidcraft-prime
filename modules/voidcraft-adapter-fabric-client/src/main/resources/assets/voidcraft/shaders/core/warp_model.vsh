#version 150

// A ship's own faces, built before she is seen: where each is from the camera, which way it looks and what shade it has.
in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 Here;

out vec3 from;
out vec3 facing;
out vec2 skin;
out vec4 shade;
out vec3 cell;

void main() {
    vec4 at = Here * vec4(Position, 1.0);
    from = at.xyz;
    facing = mat3(Here) * Normal;
    skin = UV0;
    shade = Color;
    cell = Position - Normal * 0.5;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
