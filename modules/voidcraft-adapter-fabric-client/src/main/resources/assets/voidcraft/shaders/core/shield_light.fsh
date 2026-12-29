#version 150

// The light a hit throws on the hull and the ground, worked out from the picture's own depth.
uniform sampler2D Scene;
uniform sampler2D Depth;
uniform mat4 Back;
uniform vec3 Center;
uniform vec3 AxisX;
uniform vec3 AxisY;
uniform vec3 AxisZ;
uniform float Count;
uniform mat4 Hit0;
uniform mat4 Hit1;
uniform mat4 Hit2;
uniform mat4 Hit3;
uniform mat4 Hit4;
uniform mat4 Hit5;
uniform mat4 Hit6;
uniform mat4 Hit7;
uniform mat4 Hit8;
uniform mat4 Hit9;
uniform mat4 Hit10;
uniform mat4 Hit11;

in vec2 uv;

out vec4 fragColor;

vec3 light = vec3(0.0);

vec3 place(vec2 at) {
    vec4 p = Back * vec4(vec3(at, texture(Depth, at).r) * 2.0 - 1.0, 1.0);
    return p.xyz / p.w;
}

void shine(mat4 h, vec3 p, vec3 n) {
    float bright = h[0].w < 0.5 ? (h[2].w >= 6.0 && h[2].w < 7.0 ? step(0.8, h[1].x) * exp(-2.6 * (h[1].x - 0.8)) : exp(-2.6 * h[1].x)) * h[1].z + h[1].w * 0.8 : h[0].w < 1.5 ? 0.9 * exp(-2.0 * h[1].x) : 0.0;
    vec3 to = Center + AxisX * h[0].x + AxisY * h[0].y + AxisZ * h[0].z - p;
    float d = length(to);
    float near = d / (0.55 * max(h[1].y, 0.01));
    light += (mix(h[3].rgb, h[2].rgb, h[0].w > 0.5 || h[2].w < 1.0 ? 0.0 : 0.6) * 0.85 + 0.15) * bright * h[3].a * max(0.12, dot(n, to / max(d, 0.01))) / (0.25 + near * near)
            * (1.0 - smoothstep(2.0, 4.0, near));
}

void main() {
    if (texture(Depth, uv).r >= 1.0) {
        discard;
    }
    vec3 p = place(uv);
    vec3 n = normalize(cross(dFdx(p), dFdy(p)) + 1e-9);
    n = dot(n, p) > 0.0 ? -n : n;
    if (Count > 0.5) shine(Hit0, p, n);
    if (Count > 1.5) shine(Hit1, p, n);
    if (Count > 2.5) shine(Hit2, p, n);
    if (Count > 3.5) shine(Hit3, p, n);
    if (Count > 4.5) shine(Hit4, p, n);
    if (Count > 5.5) shine(Hit5, p, n);
    if (Count > 6.5) shine(Hit6, p, n);
    if (Count > 7.5) shine(Hit7, p, n);
    if (Count > 8.5) shine(Hit8, p, n);
    if (Count > 9.5) shine(Hit9, p, n);
    if (Count > 10.5) shine(Hit10, p, n);
    if (Count > 11.5) shine(Hit11, p, n);
    vec3 skin = texture(Scene, uv).rgb;
    // However bright, the hull keeps its own shape.
    fragColor = vec4(0.5 * (1.0 - exp(-(skin * 2.2 + 0.015) * light / 0.5)), 1.0);
}
