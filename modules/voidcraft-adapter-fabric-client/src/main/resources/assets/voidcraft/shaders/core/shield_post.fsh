#version 150

// Mode 0 blurs one way; mode 1 lays the light and its glow over the picture, brighter light burning to white.
// What is behind gives way as the light grows, so that the two together do not burn out. Before a bright sky, which
// leaves no room above it, light alone cannot be seen: there the plasma also stands in the way of what is behind it, as
// a flame does by day, and its colour is seen instead of its light.
uniform sampler2D Light;
uniform sampler2D Near;
uniform sampler2D Wide;
uniform sampler2D Scene;
uniform vec2 Step;
uniform float Mode;
// How light the day is, 0 in space and at night.
uniform float Day;

in vec2 uv;

out vec4 fragColor;

void main() {
    if (Mode < 0.5) {
        vec3 sum = texture(Light, uv).rgb * 0.227;
        sum += (texture(Light, uv + Step * 1.385).rgb + texture(Light, uv - Step * 1.385).rgb) * 0.316;
        sum += (texture(Light, uv + Step * 3.231).rgb + texture(Light, uv - Step * 3.231).rgb) * 0.070;
        fragColor = vec4(sum, 1.0);
        return;
    }
    vec3 light = texture(Light, uv).rgb + texture(Near, uv).rgb * 0.38 + texture(Wide, uv).rgb * 0.42;
    float most = max(light.r, max(light.g, light.b));
    light = mix(light, vec3(most), smoothstep(2.0, 9.0, most) * 0.5);
    float behind = dot(texture(Scene, uv).rgb, vec3(0.2126, 0.7152, 0.0722));
    float day = max(Day * smoothstep(0.02, 0.22, behind), smoothstep(0.25, 0.70, behind));
    light *= 1.0 + 0.6 * day;
    most *= 1.0 + 0.6 * day;
    vec3 shown = 1.0 - exp(-light * 0.72);
    float thick = 1.0 - exp(-most * 2.6);
    vec3 body = mix(light / max(most, 1e-4), vec3(1.0), 0.10 + 0.90 * smoothstep(0.9, 5.0, most)) * thick;
    float dark = max(shown.r, max(shown.g, shown.b));
    fragColor = vec4(mix(shown, max(shown, body), day), mix(dark, thick, day));
}
