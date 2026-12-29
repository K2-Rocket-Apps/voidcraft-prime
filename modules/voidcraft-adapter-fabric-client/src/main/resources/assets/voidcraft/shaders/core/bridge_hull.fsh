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
    float grain = 0.97 + 0.03 * cos(p.y * 2.0944);
    float core = 1.0 - smoothstep(0.18, 0.7, length(q));
    light = (light * vec3(1.03, 1.19, 1.27) + vec3(0.04, 0.08, 0.09) * core) * grain;
    alpha *= 0.84 + 0.12 * core;
    vec3 glow = vec3(1.0) - exp(-1.3 * light * Style.z);
    fragColor = vec4(mix(light, glow, Style.w), clamp(alpha, 0.0, 1.0));
}
