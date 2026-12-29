#version 150
uniform vec4 Desk;
uniform vec4 Style;
in vec4 ink;
out vec4 fragColor;
void main() {
    vec2 p = gl_FragCoord.xy * Style.x;
    vec2 q = (p - Desk.xy) / max(1.0, Desk.z);
    float motion = Style.y;
    float t = Desk.w * motion;
    vec3 light = ink.rgb;
    float alpha = ink.a;
    float falloff = smoothstep(0.06, 0.5, length(q));
    float pulse = sin(20.0 * length(q) - t * 3.14159);
    light *= vec3(0.72, 1.07, 1.14);
    alpha *= 0.72 + 0.24 * falloff + 0.04 * pulse * motion;
    vec2 tile = p / 9.0;
    vec2 period = vec2(1.73205, 1.0);
    vec2 a = mod(tile, period) - period * 0.5;
    vec2 b = mod(tile - period * 0.5, period) - period * 0.5;
    vec2 cell = abs(dot(a,a) < dot(b,b) ? a : b);
    float edge = max(cell.y, dot(cell, vec2(0.866025, 0.5)));
    float wall = smoothstep(0.405, 0.51, edge);
    light += vec3(0.20, 0.31, 0.40) * wall;
    alpha *= 0.85 + wall * 0.72;
    vec3 glow = vec3(1.0) - exp(-1.3 * light * Style.z);
    fragColor = vec4(mix(light, glow, Style.w), clamp(alpha, 0.0, 1.0));
}
