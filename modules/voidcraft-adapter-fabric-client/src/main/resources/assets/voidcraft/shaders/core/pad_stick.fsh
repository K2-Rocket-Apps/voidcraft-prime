#version 150

// One stick as it is: its dead zone, its rim, where it is pushed, and what the game gets from that.

uniform vec2 Size;
uniform vec2 Raw;
uniform vec2 Out;
uniform float Inner;
uniform float Outer;
uniform vec3 Accent;

in vec2 uv;

out vec4 fragColor;

void main() {
    vec2 p = (uv - 0.5) * 2.0 * 1.08;
    float r = length(p);
    float aa = fwidth(r) + 1e-4;
    vec3 color = mix(vec3(0.012, 0.045, 0.070), vec3(0.030, 0.110, 0.155), clamp(r, 0.0, 1.0));
    float alpha = (1.0 - smoothstep(1.0, 1.0 + aa, r)) * 0.92;
    vec2 grid = abs(p);
    color += Accent * 0.18 * (1.0 - smoothstep(0.004, 0.004 + aa, min(grid.x, grid.y)));
    // Where nothing happens yet, and where a full push is reached.
    float dead = 1.0 - smoothstep(Inner - aa, Inner, r);
    color = mix(color, vec3(0.42, 0.12, 0.10), dead * 0.75);
    color = mix(color, vec3(1.0, 0.48, 0.34), 1.0 - smoothstep(0.008, 0.008 + aa, abs(r - Inner)));
    float full = 1.0 - Outer;
    color += Accent * 0.10 * smoothstep(full, full + aa, r);
    color = mix(color, Accent * 0.8, 1.0 - smoothstep(0.006, 0.006 + aa, abs(r - full)));
    color = mix(color, Accent, 1.0 - smoothstep(0.012, 0.012 + aa, abs(r - 1.0)));
    // A line to what the game gets, then the stick itself.
    float along = clamp(dot(p, Out) / max(dot(Out, Out), 1e-6), 0.0, 1.0);
    color = mix(color, Accent, (1.0 - smoothstep(0.014, 0.014 + aa, length(p - Out * along))) * step(0.01, length(Out)));
    color = mix(color, Accent, 1.0 - smoothstep(0.055, 0.055 + aa, length(p - Out)));
    float dot_ = length(p - Raw);
    color = mix(color, vec3(1.0), 1.0 - smoothstep(0.075, 0.075 + aa, dot_));
    color = mix(color, vec3(0.02, 0.08, 0.12), 1.0 - smoothstep(0.045, 0.045 + aa, dot_));
    alpha = max(alpha, (1.0 - smoothstep(1.012, 1.012 + aa, r)));
    if (alpha < 0.004) {
        discard;
    }
    fragColor = vec4(color, alpha);
}
