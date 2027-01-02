#version 150

// One spark: white hot while it is young, then gold, then a dull red, brightest at its head.
uniform sampler2D Depth;
uniform vec2 Screen;

in vec2 along;
in float heat;

out vec4 fragColor;

void main() {
    if (gl_FragCoord.z > texture(Depth, gl_FragCoord.xy / Screen).r + 1.0e-6) {
        discard;
    }
    float body = (1.0 - along.x * along.x) * along.y * along.y;
    vec3 tint = mix(vec3(1.0, 0.22, 0.04), vec3(1.0, 0.66, 0.26), smoothstep(0.15, 0.55, heat));
    tint = mix(tint, vec3(0.85, 0.94, 1.0), smoothstep(0.6, 0.95, heat));
    vec3 light = tint * body * smoothstep(0.0, 0.25, heat) * (1.5 + 7.0 * heat * heat);
    fragColor = vec4(light, 0.0);
}
