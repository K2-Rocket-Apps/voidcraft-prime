#version 150
in vec4 beam;
in vec2 offset;
out vec4 fragColor;

void main() {
    float g = max(0., 1. - length(offset));
    vec3 ray = beam.rgb * (1.1 * g * g + 1.4 * pow(g, 8.)) + vec3(pow(g, 14.));
    fragColor = vec4(ray * beam.a, 1.);
}
