#version 150

// The pad's pointer: a ring open at four places, which closes round its point over a control.

uniform vec2 Size;
uniform float Time;
uniform float Snap;
uniform float Pressed;
uniform float Framed;
uniform vec3 Accent;

in vec2 uv;

out vec4 fragColor;

void main() {
    vec2 p = (uv - 0.5) * Size;
    float r = length(p);
    float aa = fwidth(r) + 1e-4;
    float radius = mix(5.6, 3.6, Snap) - 1.1 * Pressed;
    float turn = atan(p.y, p.x) + Time * mix(0.9, 2.6, Snap);
    float cut = mix(smoothstep(0.10, 0.20, abs(fract(turn / 1.5707963) - 0.5)), 1.0, Snap);
    float ring = (1.0 - smoothstep(0.6, 0.6 + aa, abs(r - radius))) * cut;
    float shade = (1.0 - smoothstep(1.4, 1.9 + aa, abs(r - radius))) * 0.55;
    float point = 1.0 - smoothstep(0.9 + Pressed, 0.9 + Pressed + aa, r);
    float pointShade = (1.0 - smoothstep(1.9, 2.4, r)) * 0.55;
    float glow = exp(-abs(r - radius) * 0.75) * 0.30;
    vec3 tint = mix(Accent, vec3(1.0, 0.80, 0.36), Pressed);
    float light = max(ring, point);
    float dark = max(shade, pointShade);
    vec3 color = mix(vec3(0.0, 0.02, 0.04), mix(tint, vec3(1.0), 0.55 * point + 0.25), light);
    color = mix(color, tint, (1.0 - light) * step(dark, glow));
    float alpha = max(light, max(dark, glow));
    // Settled on a control, its frame shows the place and the words under the pointer stay readable.
    alpha *= 1.0 - Framed * smoothstep(0.55, 0.95, Snap);
    if (alpha < 0.01) {
        discard;
    }
    fragColor = vec4(color, alpha);
}
