#version 150

// The field round an emitter's core, brightest where it is seen edge on: the page's own (tractor handoff, tb-gl.js P.wall).
uniform sampler2D Depth;
uniform sampler2D Noise;
uniform vec2 Screen;
// How light the day is, 0 in space and at night.
uniform float Day;
uniform float Time;
uniform vec4 Lamp;

in vec3 at;
in vec3 facing;
in vec3 way;

out vec4 fragColor;

float noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 rg = textureLod(Noise, (i.xy + vec2(37.0, 17.0) * i.z + f.xy + 0.5) / 256.0, 0.0).yx;
    return mix(rg.x, rg.y, f.z);
}

// The film's exposure and curve, undone by the light layer's: see tractor_beam.fsh.
vec3 film(vec3 light) {
    vec3 x = light * 0.92;
    vec3 seen = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    vec3 lit = -log(1.0 - min(pow(seen, vec3(1.0 / 2.2)), vec3(0.985))) / 0.72;
    // By day held back, so that it keeps its colour: see tractor_beam.fsh.
    float most = max(lit.r, max(lit.g, lit.b));
    return lit * pow(max(lit / max(most, 1e-4), 1e-4), vec3(1.4 * Day)) / (1.0 + 0.5 * Day * most);
}

void main() {
    if (texture(Depth, gl_FragCoord.xy / Screen).r < gl_FragCoord.z) {
        discard;
    }
    vec3 d = normalize(way);
    float edge = 1.0 - abs(dot(normalize(facing), normalize(at)));
    float flow = noise(vec3(d.xy * 6.0, d.z * 3.0 + Time * 1.6));
    float fine = noise(vec3(d.xy * 17.0, d.z * 5.0 + Time * 3.2));
    float light = 0.015 + 0.85 * pow(edge, 5.0) * (0.7 + 0.6 * flow) + 0.13 * edge * edge * flow
            + 0.08 * pow(fine, 4.0) * (1.0 + 2.0 * edge);
    // Faint light shows less over a lit deck than over black: without this the middle is milk, not glass.
    float shown = light * Lamp.a;
    fragColor = vec4(film(Lamp.rgb * shown * 0.9) * mix(0.3, 1.0, smoothstep(0.03, 0.45, shown)), 1.0);
}
