#version 150

// One part of an emitter, placed by its pose. A corner carries what it is made of: see EmitterMesh.
in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
// From the part's own measure to metres from the camera.
uniform mat4 Place;
// The game's own picture of light, and where in it this emitter stands: lamps' light and the sky's, 0 to 15.
uniform sampler2D Sky;
uniform vec2 Lit;

out vec3 at;
out vec3 facing;
out vec3 rest;
out vec4 stuff;
out vec2 finish;
out vec3 world;

void main() {
    vec4 here = Place * vec4(Position, 1.0);
    at = here.xyz;
    facing = mat3(Place) * Normal;
    rest = Position;
    stuff = Color;
    finish = UV0;
    world = textureLod(Sky, (clamp(Lit, 0.0, 15.0) + 0.5) / 16.0, 0.0).rgb;
    gl_Position = ProjMat * ModelViewMat * here;
}
