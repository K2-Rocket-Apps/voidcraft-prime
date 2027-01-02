#version 150

// What the passenger sees of it over their own view: light that gathers at the edges and streams past, and the white
// of the transfer. The middle stays clear until the last.
uniform sampler2D Noise;
uniform vec2 Screen;
uniform float Time;
uniform vec3 Tint;
// How strong the veil is, how white the flash, which way it runs, seed.
uniform vec4 Veil;

in vec2 uv;

out vec4 fragColor;

float grain(vec2 p) {
    return textureLod(Noise, p / 256.0, 0.0).r;
}

void main() {
    vec2 p = (uv - 0.5) * vec2(Screen.x / Screen.y, 1.0);
    float wide = length(p * vec2(0.82, 1.0));
    float run = Time * Veil.z;
    // Curtains that hang across the view, each at its own pace.
    float coarse = grain(vec2(p.x * 26.0 + Veil.w * 9.0, uv.y * 1.6 - run * 5.0));
    float fine = grain(vec2(p.x * 120.0 + Veil.w * 31.0, uv.y * 3.0 - run * 14.0));
    float streak = coarse * 0.6 + pow(fine, 5.0) * 1.5;
    float edge = smoothstep(0.30 - 0.12 * Veil.x, 0.86, wide + (coarse - 0.5) * 0.10);
    vec3 light = Tint * edge * (0.16 + 0.55 * streak) + mix(Tint, vec3(1.0), 0.6) * pow(fine, 9.0) * 0.9 * smoothstep(0.1, 0.6, wide);
    light *= Veil.x;
    light += mix(Tint, vec3(1.0), 0.8) * Veil.y * (0.62 - 0.30 * smoothstep(0.0, 0.9, wide));
    fragColor = vec4(light, 1.0);
}
