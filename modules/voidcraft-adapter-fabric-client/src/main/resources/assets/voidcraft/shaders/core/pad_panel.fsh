#version 150

// Dark glass behind the controller's pages: cut corners, a faint honeycomb, one slow band of light.

uniform vec2 Size;
uniform float Time;
uniform float Alpha;
uniform float Grid;
uniform vec3 Accent;

in vec2 uv;

out vec4 fragColor;

float comb(vec2 p) {
    const vec2 s = vec2(1.0, 1.7320508);
    vec4 cell = floor(vec4(p, p - vec2(0.5, 1.0)) / s.xyxy) + 0.5;
    vec4 h = vec4(p - cell.xy * s, p - (cell.zw + 0.5) * s);
    vec2 q = abs(dot(h.xy, h.xy) < dot(h.zw, h.zw) ? h.xy : h.zw);
    return 0.5 - max(dot(q, s * 0.5), q.x);
}

void main() {
    vec2 p = (uv - 0.5) * Size;
    vec2 box = Size * 0.5 - 1.0;
    float cut = min(7.0, min(box.x, box.y) * 0.6);
    vec2 a = abs(p);
    float d = max(max(a.x - box.x, a.y - box.y), (a.x + a.y - box.x - box.y + cut) * 0.7071);
    // Only two corners are cut, as the consoles' plates are.
    if (p.x * p.y < 0.0) {
        d = max(a.x - box.x, a.y - box.y);
    }
    float aa = fwidth(d) + 1e-4;
    float inside = 1.0 - smoothstep(-aa, 0.0, d);
    float edge = 1.0 - smoothstep(0.55, 0.55 + aa, abs(d + 0.55));
    float cells = 1.0 - smoothstep(0.015, 0.06, comb(p / 11.0));
    float from = (uv.x * 0.7 + uv.y * 0.3 - fract(Time * 0.045) * 1.6 + 0.3) * 7.0;
    float band = exp(-from * from);
    vec3 color = mix(vec3(0.022, 0.088, 0.130), vec3(0.006, 0.030, 0.052), uv.y);
    color += Accent * (cells * Grid * (0.030 + 0.10 * band) + band * 0.022);
    color += Accent * exp(d * 0.30) * 0.10;
    color = mix(color, Accent * (0.62 + 0.38 * band), edge);
    float alpha = inside * max(Alpha, edge * 0.9);
    if (alpha < 0.004) {
        discard;
    }
    fragColor = vec4(color, alpha);
}
