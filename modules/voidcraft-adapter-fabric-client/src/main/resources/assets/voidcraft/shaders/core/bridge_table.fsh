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
    float angle = atan(q.y, q.x + 0.00001);
    float sweep = pow(max(0.0, cos(angle - t * 0.785398)), 32.0);
    light *= 0.84 + 0.42 * sweep * motion;
    light.gb += 0.06 * smoothstep(0.12, 0.52, length(q));
    vec3 glow = vec3(1.0) - exp(-1.3 * light * Style.z);
    fragColor = vec4(mix(light, glow, Style.w), clamp(alpha, 0.0, 1.0));
}
