#version 150

// A ship seen from kilometres off: her outer surface, in metres along her own axes.
in vec3 Position;
in vec4 Color;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec3 hull;
out vec3 at;
out vec3 facing;
out vec3 side;
out vec3 paint;
out float lamp;

void main() {
    vec4 seen = ModelViewMat * vec4(Position, 1.0);
    hull = Position;
    at = seen.xyz;
    facing = mat3(ModelViewMat) * Normal;
    side = Normal;
    paint = Color.rgb;
    lamp = Color.a;
    gl_Position = ProjMat * seen;
}
