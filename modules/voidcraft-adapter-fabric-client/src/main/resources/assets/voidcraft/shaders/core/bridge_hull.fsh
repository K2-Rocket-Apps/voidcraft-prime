#version 150
uniform vec4 Desk;
uniform vec4 Style;
in vec4 ink;
in vec2 tile;
out vec4 fragColor;
void main() {
    vec2 width = max(fwidth(tile), vec2(0.0001));
    vec2 gap = min(tile, 1.0 - tile) / width;
    float edge = 1.0 - clamp(min(gap.x, gap.y), 0.0, 1.0);
    edge *= 0.45 * (1.0 - smoothstep(0.12, 0.30, max(width.x, width.y)));
    vec3 light = ink.rgb * 2.0;
    light += (light * 0.6 + 0.4) * edge;
    vec3 lit = 1.0 - exp(-light * 1.3);
    float lines = cos(gl_FragCoord.y * 3.14159265 * Style.x + Desk.w * Style.y * 2.0);
    lit *= 1.0 - 0.18 * (0.5 + 0.5 * lines);
    fragColor = vec4(lit, min(1.0, ink.a * 1.12 + 0.10 * ink.a));
}
