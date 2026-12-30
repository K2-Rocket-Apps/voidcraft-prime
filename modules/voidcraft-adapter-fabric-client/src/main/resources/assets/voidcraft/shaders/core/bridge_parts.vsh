#version 150
in vec3 Position;
in vec4 Color;
uniform mat4 Pose;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec4 Eye;
uniform vec4 Turn;
uniform vec4 Lens;
uniform vec4 Desk;
uniform vec4 Style;
uniform vec2 Pass;
out vec4 ink;
out vec3 surface;
flat out vec4 state;

void main() {
    vec3 v = Position - Eye.xyz;
    float left = dot(v.xz, Turn.xy);
    float fwd = dot(v.xz, vec2(-Turn.y, Turn.x));
    float up = v.y * Turn.z + fwd * Turn.w;
    float depth = fwd * Turn.z - v.y * Turn.w;
    vec2 xy = Lens.xy * depth - Lens.z * vec2(left, up);
    gl_Position = ProjMat * ModelViewMat * Pose * vec4(xy, 0., depth);
    gl_Position.z = depth - .5;
    int corner = gl_VertexID & 3;
    int side = (gl_VertexID / 4) % 3;
    float a = corner == 1 || corner == 2 ? 1. : -1.;
    float b = corner >= 2 ? 1. : -1.;
    float wall = gl_VertexID % 24 < 12 ? 1. : -1.;
    surface = side == 0 ? vec3(a, wall, b) : side == 1 ? vec3(wall, b, a) : vec3(a, b, wall);
    int flags = int(Color.a * 255. + .5);
    int kind = flags / 32;
    float phase = float(((gl_VertexID / 24) * 37) & 255) * (6.2832 / 255.);
    float light = 1.;
    if (kind == 1) light = 1.05 + .22 * sin(Desk.w * 4. + phase * .2);
    if (kind == 2) light = .30 + .55 * step(.62, fract(sin(floor(Desk.w * 13.) + phase * 9.) * 437.5));
    if (kind == 4) light = 1.6 + .5 * sin(Desk.w * 31.);
    state = vec4(mix(1., light, Style.y), side == 0 ? .84 : side == 1 ? .62 : .42, float(kind), Pass.y);
    float strength = kind > 1 ? max(Pass.x, .9) : Pass.x;
    ink = vec4(Color.rgb, float(flags % 32) / 31. * strength * Lens.w);
}
