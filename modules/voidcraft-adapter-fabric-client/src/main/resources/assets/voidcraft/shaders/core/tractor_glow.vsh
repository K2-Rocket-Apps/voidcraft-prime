#version 150

// The small lights of the tractor: a square each that already faces the eye. See EmitterSparks.mesh.
in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec2 corner;
out vec3 light;
flat out int kind;

void main() {
    kind = int(floor((UV0.x + 1.5) / 4.0));
    corner = vec2(UV0.x - 4.0 * float(kind), UV0.y);
    light = Color.rgb * Color.a * Color.a * 8.0;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
