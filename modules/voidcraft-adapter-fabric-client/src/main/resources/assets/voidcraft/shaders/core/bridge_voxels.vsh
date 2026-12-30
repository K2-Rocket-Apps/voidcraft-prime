#version 150
in vec3 Position;
in vec4 Color;
uniform mat4 Pose;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec4 Eye;
uniform vec4 Turn;
uniform vec4 Lens;
uniform vec4 Size;
out vec3 P;
flat out vec3 N;
flat out vec4 material;

void main() {
    vec3 v = Position - Eye.xyz;
    float left = dot(v.xz, Turn.xy);
    float fwd = dot(v.xz, vec2(-Turn.y, Turn.x));
    float up = v.y * Turn.z + fwd * Turn.w;
    float depth = fwd * Turn.z - v.y * Turn.w;
    vec2 xy = Lens.xy * depth - Lens.z * vec2(left, up);
    gl_Position = ProjMat * ModelViewMat * Pose * vec4(xy, 0., depth);
    gl_Position.z = depth - .5;
    P = Position / Eye.w + Size.xyz * .5;
    int face = int(Color.a * 255. + .5);
    N = vec3(0.);
    N[(face % 6) / 2] = face % 2 == 0 ? 1. : -1.;
    material = vec4(Color.rgb, face >= 6 ? .98 : .80 * (1. - .26 * Lens.w));
}
