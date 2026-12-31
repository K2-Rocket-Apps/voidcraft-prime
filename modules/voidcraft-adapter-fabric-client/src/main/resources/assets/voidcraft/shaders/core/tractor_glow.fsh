#version 150

// A glow, a streak, a ripple, a shock ring or a lens flare: the page's own shapes (tractor handoff, tb-gl.js P.spr).
uniform sampler2D Depth;
uniform vec2 Screen;
// How light the day is, 0 in space and at night.
uniform float Day;

in vec2 corner;
in vec3 light;
flat in int kind;

out vec4 fragColor;

// The film's exposure and curve, undone by the light layer's: see tractor_beam.fsh.
vec3 film(vec3 light) {
    vec3 x = light * 0.92;
    vec3 seen = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    vec3 shown = -log(1.0 - min(pow(seen, vec3(1.0 / 2.2)), vec3(0.985))) / 0.72;
    // By day held back and deeper in colour: see tractor_beam.fsh.
    float most = max(shown.r, max(shown.g, shown.b));
    return shown * pow(max(shown / max(most, 1e-4), 1e-4), vec3(1.4 * Day)) / (1.0 + 0.5 * Day * most);
}

void main() {
    bool hidden = texture(Depth, gl_FragCoord.xy / Screen).r < gl_FragCoord.z;
    if (hidden && (kind < 2 || kind == 4)) {
        discard;
    }
    float r = length(corner);
    float a;
    if (kind == 0) {
        a = (exp(-r * r * 5.0) + exp(-r * r * 28.0) * 1.5) * smoothstep(1.0, 0.7, r);
    } else if (kind == 1) {
        vec2 u = abs(corner);
        a = exp(-u.y * u.y * 9.0) * smoothstep(1.0, 0.6, u.x) + exp(-u.y * u.y * 60.0) * 0.8 * smoothstep(1.0, 0.85, u.x);
    } else if (kind == 2) {
        float x = r - 0.82;
        a = (exp(-x * x * 900.0) * 1.2 + exp(-x * x * 70.0) * 0.35) * smoothstep(1.0, 0.95, r);
    } else if (kind == 4) {
        vec2 u = corner * corner;
        a = (exp(-u.y * 260.0) * exp(-u.x * 3.0) + exp(-(u.x + u.y) * 14.0) * 0.4) * smoothstep(1.0, 0.7, abs(corner.x));
    } else {
        float x = r - 0.7;
        a = exp(-x * x * 500.0) * smoothstep(1.0, 0.9, r) * 0.5 + exp(-r * r * 3.0) * 0.03 * smoothstep(1.0, 0.8, r);
    }
    // A ring is far wider than what it leaves: it runs over the deck instead of being cut off by it.
    fragColor = vec4(film(light * a * (hidden ? 0.35 : 1.0)), 1.0);
}
