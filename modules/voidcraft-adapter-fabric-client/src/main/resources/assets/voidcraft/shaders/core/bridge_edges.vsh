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
uniform vec4 Edge;
uniform vec4 Tint;
out vec4 stroke;
out float height;

vec4 project(vec3 point) {
    vec3 origin = point + normalize(Eye.xyz - point) * Eye.w * .16;
    vec3 v = origin - Eye.xyz;
    float left = dot(v.xz, Turn.xy);
    float fwd = dot(v.xz, vec2(-Turn.y, Turn.x));
    float up = v.y * Turn.z + fwd * Turn.w;
    float depth = fwd * Turn.z - v.y * Turn.w;
    vec2 xy = Lens.xy * depth - Lens.z * vec2(left, up);
    vec4 clip = ProjMat * ModelViewMat * Pose * vec4(xy, 0., depth);
    clip.z = depth - .5;
    return clip;
}

void main() {
    ivec3 data = ivec3(Color.rgb * 255. + .5);
    vec3 delta = vec3(0.);
    delta[data.x] = float(data.y) * Eye.w;
    vec4 a = project(Position), b = project(Position + delta);
    int corner = gl_VertexID & 3;
    vec2 size = vec2(2. / ProjMat[0][0], -2. / ProjMat[1][1]) * .5 / Lens.w;
    vec2 direction = (b.xy / b.w - a.xy / a.w) * size;
    float extent = length(direction);
    vec2 n = vec2(-direction.y, direction.x) / max(.0001, extent);
    float side = corner == 0 || corner == 3 ? 1. : -1.;
    gl_Position = corner < 2 ? a : b;
    gl_Position.xy += n * side * max(.5, Edge.y / Style.x * .25) / size * gl_Position.w;
    height = Position.y + (corner < 2 ? 0. : delta.y);
    float alpha = Edge.z * smoothstep(5., min(22., Desk.z), extent) * (data.z == 0 ? 1. : .55);
    stroke = vec4(.55 + .45 * Tint.rgb, alpha);
}
