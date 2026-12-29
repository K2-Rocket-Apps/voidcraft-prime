#version 150

// What the engines light up: hulls and ground near each jet.
uniform sampler2D Scene;
uniform sampler2D Depth;
uniform mat4 Back;
uniform vec2 Screen;
uniform float Count;
// Two lamps each: where, how far it reaches, colour, how bright.
uniform mat4 Lamp0;
uniform mat4 Lamp1;
uniform mat4 Lamp2;
uniform mat4 Lamp3;
uniform mat4 Lamp4;
uniform mat4 Lamp5;
uniform mat4 Lamp6;
uniform mat4 Lamp7;

in vec2 uv;

out vec4 fragColor;

vec3 place(vec2 to) {
    vec4 p = Back * vec4(vec3(to, texture(Depth, to).r) * 2.0 - 1.0, 1.0);
    return p.xyz / p.w;
}

vec3 lamp(vec4 at, vec4 tint, vec3 p, vec3 n) {
    vec3 to = at.xyz - p;
    float d = length(to);
    float near = max(0.0, 1.0 - d / max(at.w, 0.01));
    return tint.rgb * tint.w * near * near * (0.25 + 0.75 * max(0.0, dot(n, to / max(d, 0.01)))) / (0.12 + d / max(at.w, 0.01) * 1.6);
}

vec3 two(mat4 m, vec3 p, vec3 n) {
    return lamp(m[0], m[1], p, n) + lamp(m[2], m[3], p, n);
}

void main() {
    if (texture(Depth, uv).r >= 1.0) {
        discard;
    }
    vec3 p = place(uv);
    vec2 one = 1.0 / Screen;
    vec3 r = place(uv + vec2(one.x, 0.0)) - p;
    vec3 l = p - place(uv - vec2(one.x, 0.0));
    vec3 u = place(uv + vec2(0.0, one.y)) - p;
    vec3 d = p - place(uv - vec2(0.0, one.y));
    vec3 n = normalize(cross(dot(r, r) < dot(l, l) ? r : l, dot(u, u) < dot(d, d) ? u : d) + 1e-9);
    n *= dot(n, p) > 0.0 ? -1.0 : 1.0;
    vec3 sum = two(Lamp0, p, n);
    if (Count > 2.5) sum += two(Lamp1, p, n);
    if (Count > 4.5) sum += two(Lamp2, p, n);
    if (Count > 6.5) sum += two(Lamp3, p, n);
    if (Count > 8.5) sum += two(Lamp4, p, n);
    if (Count > 10.5) sum += two(Lamp5, p, n);
    if (Count > 12.5) sum += two(Lamp6, p, n);
    if (Count > 14.5) sum += two(Lamp7, p, n);
    vec3 there = texture(Scene, uv).rgb;
    // However bright, what it falls on keeps its own shape.
    fragColor = vec4(0.55 * (1.0 - exp(-sum * (there * 1.3 + 0.03) / 0.55)), 1.0);
}
