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
    float rim = 1.0 - smoothstep(0.0, 0.72, length(q));
    light *= 0.91 + 0.11 * rim + 0.025 * cos(p.y * 3.14159);
    light.b += 0.013 * rim;
    vec3 glow = vec3(1.0) - exp(-1.3 * light * Style.z);
    fragColor = vec4(mix(light, glow, Style.w), clamp(alpha, 0.0, 1.0));
}
