#version 150

// A string's soft glow: its colour across the strip and a white-hot core, amber behind her turning blue ahead.
uniform vec3 Ca;
uniform vec3 Cb;

in float across;
in float depth;
in float glow;

out vec4 fragColor;

void main() {
    float x = 1.0 - across * across;
    vec3 c = mix(Cb, Ca, smoothstep(-1.0, 4.0, depth));
    fragColor = vec4(1.0 - exp(-(c * x * x + vec3(1.0) * pow(x, 6.0) * 0.7) * glow * 1.5), 1.0);
}
