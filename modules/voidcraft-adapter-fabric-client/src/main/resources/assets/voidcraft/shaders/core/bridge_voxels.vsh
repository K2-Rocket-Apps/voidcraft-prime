#version 150
in vec3 Position;
in vec4 Color;
uniform mat4 Pose;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec4 Eye;
uniform vec3 ViewLeft;
uniform vec3 ViewUp;
uniform vec4 Lens;
uniform vec4 Size;
uniform vec4 Tint;
uniform vec4 Glow0;
uniform vec4 Glow1;
uniform vec4 Glow2;
uniform vec4 Glow3;
uniform vec4 Glow4;
uniform vec4 Glow5;
uniform vec4 Glow6;
uniform vec4 Glow7;
out vec3 P;
flat out vec3 N;
flat out vec4 material;

void main() {
    vec3 v = Position - Eye.xyz;
    float left = dot(v, ViewLeft);
    float up = dot(v, ViewUp);
    float depth = dot(v, cross(ViewLeft, ViewUp));
    vec2 xy = Lens.xy * depth - Lens.z * vec2(left, up);
    gl_Position = ProjMat * ModelViewMat * Pose * vec4(xy, 0., depth);
    gl_Position.z = depth - .5;
    P = Position / Eye.w + Size.xyz * .5;
    int face = int(Color.a * 255. + .5);
    N = vec3(0.);
    N[(face % 6) / 2] = face % 2 == 0 ? 1. : -1.;
    int slot = face / 6;
    vec4 slots[8] = vec4[8](Glow0, Glow1, Glow2, Glow3, Glow4, Glow5, Glow6, Glow7);
    vec4 glow = slot == 0 ? vec4(0.) : slots[slot - 1];
    float light = .80 + .40 * dot(Color.rgb, vec3(.30, .55, .15));
    material = vec4(mix(Tint.rgb * light, glow.rgb, glow.a), mix(Lens.w, .98, glow.a));
}
