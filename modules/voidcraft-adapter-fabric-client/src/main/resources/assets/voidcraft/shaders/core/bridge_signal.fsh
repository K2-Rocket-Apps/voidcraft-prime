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
    vec2 block = floor(p / 3.0);
    float signal = fract(sin(dot(block, vec2(17.73, 41.55))) * 684.75);
    light *= 0.94 + signal * 0.06 - 0.08 * smoothstep(0.4, 1.0, length(q));
    vec3 glow = vec3(1.0) - exp(-1.3 * light * Style.z);
    fragColor = vec4(mix(light, glow, Style.w), clamp(alpha, 0.0, 1.0));
}
