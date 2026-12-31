#version 150

// A block of space: dark, speckled with its own stars, its edges burning magenta where it was torn out, lit by the hole.
uniform vec3 Tint;

in vec3 local;
in vec3 facing;
in float heat;
in float off;
in vec2 seed;

out vec4 fragColor;

float h3(vec3 p) { return fract(sin(dot(p, vec3(12.99, 78.23, 37.72))) * 43758.5); }

void main() {
    vec3 l = abs(local) * 2.0;
    vec3 n = normalize(facing);
    float most = max(l.x, max(l.y, l.z));
    float least = min(l.x, min(l.y, l.z));
    float edge = smoothstep(0.85, 0.92, l.x + l.y + l.z - most - least);
    float star = step(0.965, h3(floor(local * 9.0) + seed.x * 50.0));
    float grain = h3(floor(local * 4.0 + 0.01) + seed.y * 30.0);
    vec3 c = vec3(0.050, 0.040, 0.115) * (0.7 + 0.6 * grain) * (1.4 + 1.6 * max(n.y, 0.0) + 0.7 * n.x)
            + vec3(0.9, 0.95, 1.0) * star * 0.8;
    c += Tint * max(-n.x * n.x * 0.2 + 0.55 * max(n.z, 0.0) + 0.12, 0.0) * 0.26 / (1.0 + off * off * 0.8);
    c += edge * mix(Tint, vec3(1.0), 0.25) * (0.20 + 1.5 * heat) + Tint * heat * 0.30;
    fragColor = vec4(c, 1.0);
}
