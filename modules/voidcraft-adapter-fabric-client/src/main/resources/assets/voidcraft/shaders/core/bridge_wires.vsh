#version 150
in vec3 Position;
in vec4 Color;
uniform mat4 Pose;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec4 Desk;
uniform vec4 Style;
out vec4 beam;
out float travel;
flat out int label;
out float side;

void main() {
    float depth = max(.01, Position.z);
    gl_Position = ProjMat * ModelViewMat * Pose * vec4(Position.xy * depth, 0., depth);
    gl_Position.z = depth - .5;
    int corner = gl_VertexID & 3;
    side = corner == 0 || corner == 3 ? 1. : -1.;
    // Two colour bytes carry distance along the conductor. The third labels the observer's bus.
    vec3 code = floor(Color.rgb * 255. + .5);
    label = int(code.b);
    travel = code.r * 256. + code.g - 1.;
    beam = vec4(0., 0., 0., Color.a);
    if (Desk.z <= 0. || Style.x <= 0.) beam.a = 0.;
}
