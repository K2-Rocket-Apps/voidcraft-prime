#version 150

// Round the control under the cursor: bright corners, a thin side, a glint that runs along it, light outside.

uniform vec2 Size;
uniform float Margin;
uniform float Time;
uniform float Pressed;
uniform float Alpha;
uniform vec3 Accent;

in vec2 uv;

out vec4 fragColor;

void main() {
    vec2 p = (uv - 0.5) * Size;
    vec2 box = Size * 0.5 - Margin;
    float corner = min(3.0, min(box.x, box.y));
    vec2 q = abs(p) - box + corner;
    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner;
    float aa = fwidth(d) + 1e-4;
    float side = 1.0 - smoothstep(0.45, 0.45 + aa, abs(d));
    float arm = clamp(min(box.x, box.y) * 0.7, 3.0, 9.0);
    float corners = (1.0 - smoothstep(0.9, 0.9 + aa, abs(d)))
            * step(box.x - arm, abs(p.x)) * step(box.y - arm, abs(p.y));
    float run = fract(atan(p.y / max(box.y, 1.0), p.x / max(box.x, 1.0)) / 6.2831853 - Time * 0.28);
    float glint = exp(-run * 14.0) + exp(-(1.0 - run) * 60.0);
    float glow = exp(-max(d, 0.0) * 0.62) * step(0.0, d) * (0.26 + 0.22 * Pressed);
    float fill = (1.0 - smoothstep(-aa, 0.0, d)) * (0.07 + 0.20 * Pressed);
    vec3 tint = mix(Accent, vec3(1.0, 0.80, 0.36), Pressed);
    vec3 color = mix(tint, vec3(1.0), clamp(corners * 0.6 + glint * side * 0.7, 0.0, 1.0));
    float alpha = max(max(side * (0.45 + 0.55 * glint), corners), max(glow, fill)) * Alpha;
    if (alpha < 0.004) {
        discard;
    }
    fragColor = vec4(color, alpha);
}
