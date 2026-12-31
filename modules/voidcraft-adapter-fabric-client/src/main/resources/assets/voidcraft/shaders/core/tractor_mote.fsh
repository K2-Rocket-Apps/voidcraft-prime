#version 150

// One mote: a small round light, dropped where something stands before it.
uniform sampler2D Depth;
uniform vec2 Screen;
// How light the day is, 0 in space and at night.
uniform float Day;

in vec2 corner;
in vec3 light;

out vec4 fragColor;

// The film's exposure and curve, undone by the light layer's: see tractor_beam.fsh.
vec3 film(vec3 light) {
    vec3 x = light * 0.92;
    vec3 seen = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    vec3 shown = -log(1.0 - min(pow(seen, vec3(1.0 / 2.2)), vec3(0.985))) / 0.72;
    // By day held back and deeper in colour: see tractor_beam.fsh.
    float most = max(shown.r, max(shown.g, shown.b));
    return shown * pow(max(shown / max(most, 1e-4), 1e-4), vec3(2.6 * Day)) / (1.0 + 0.9 * Day * most);
}

void main() {
    float d = dot(corner, corner);
    if (d > 1.0 || texture(Depth, gl_FragCoord.xy / Screen).r < gl_FragCoord.z) {
        discard;
    }
    fragColor = vec4(film(light * exp(-d * 4.0) * 1.1 * smoothstep(1.0, 0.6, d)), 1.0);
}
