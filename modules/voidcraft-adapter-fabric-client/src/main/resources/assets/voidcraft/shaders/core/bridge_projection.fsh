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
    float height = clamp(0.5 - q.y, 0.0, 1.0);
    float wave = 0.5 + 0.5 * cos(p.y * 0.23 - t * 3.14159);
    light *= 0.8 + 0.2 * height + wave * 0.14 * motion;
    alpha *= 0.8 + 0.2 * height;
    vec3 glow = vec3(1.0) - exp(-1.3 * light * Style.z);
    fragColor = vec4(mix(light, glow, Style.w), clamp(alpha, 0.0, 1.0));
}
