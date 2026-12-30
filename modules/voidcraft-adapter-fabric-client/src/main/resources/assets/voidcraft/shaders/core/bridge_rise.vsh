#version 150
in vec3 Position;
in vec4 Color;
uniform mat4 Pose;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec4 Desk;
uniform vec4 Style;
out vec4 beam;
out vec2 offset;

void main() {
    float depth = max(.01, abs(Position.z));
    gl_Position = ProjMat * ModelViewMat * Pose * vec4(Position.xy * depth, 0., depth);
    gl_Position.z = depth - .5;
    int corner = gl_VertexID & 3;
    // Rays vary only across their width. Round lights also vary along the quad.
    offset = vec2(Position.z < 0. ? (corner < 2 ? -1. : 1.) : 0.,
                  corner == 0 || corner == 3 ? 1. : -1.);
    beam = Color;
    if (Desk.z <= 0. || Style.x <= 0.) beam.a = 0.;
}
