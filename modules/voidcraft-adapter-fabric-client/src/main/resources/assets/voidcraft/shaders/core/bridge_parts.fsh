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
    float hot = smoothstep(0.45, 1.0, max(light.r, max(light.g, light.b)));
    light += 0.18 * hot * light;
    alpha *= 0.94 + 0.06 * sin(t * 3.14159 + q.x * 3.0) * motion;
    vec3 glow = vec3(1.0) - exp(-1.3 * light * Style.z);
    fragColor = vec4(mix(light, glow, Style.w), clamp(alpha, 0.0, 1.0));
}
