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
    float band = abs(fract(q.y * 1.8 + t * 0.25) - 0.5);
    float rule = 1.0 - smoothstep(0.0, 0.05, band);
    light.g += 0.14 * rule;
    alpha *= 0.85 + 0.15 * cos((p.x + p.y) * 1.5708);
    vec3 glow = vec3(1.0) - exp(-1.3 * light * Style.z);
    fragColor = vec4(mix(light, glow, Style.w), clamp(alpha, 0.0, 1.0));
}
