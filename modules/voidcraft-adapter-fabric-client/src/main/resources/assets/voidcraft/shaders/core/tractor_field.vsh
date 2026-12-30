#version 150

// The field round an emitter's core: a unit ball stretched along the emitter's own axes, slowly breathing.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 Place;
uniform float Time;

out vec3 at;
out vec3 facing;
out vec3 way;

void main() {
    way = Position;
    float breath = 1.0 + 0.012 * sin(Position.y * 7.0 + Time * 1.7) * sin(Position.z * 5.0 - Time * 2.3);
    vec4 here = Place * vec4(Position * breath, 1.0);
    at = here.xyz;
    facing = transpose(inverse(mat3(Place))) * Position;
    gl_Position = ProjMat * ModelViewMat * here;
}
