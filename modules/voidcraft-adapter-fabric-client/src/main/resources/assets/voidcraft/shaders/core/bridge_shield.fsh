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
    vec3 glow = vec3(1.0) - exp(-1.3 * light * Style.z);
    fragColor = vec4(mix(light, glow, Style.w), clamp(alpha, 0.0, 1.0));
}
