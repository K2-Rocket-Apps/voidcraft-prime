#version 150

// The Movie's lens (movie.js glow() and P.bend): Mode 0 keeps the bright parts, four taps a pixel; 1 blurs along Texel;
// 2 adds a picture times Gain; 3 copies; 4 pulls the picture toward a point (the snap's kick), Bend being its place on
// the screen (aspect-corrected), unused, and how hard.
uniform sampler2D DiffuseSampler;
uniform float Mode;
uniform vec2 Texel;
uniform float Gain;
uniform vec4 Bend;
uniform float Aspect;

in vec2 uv;

out vec4 fragColor;

vec3 g(vec2 u) {
    return texture(DiffuseSampler, clamp(u, 0.002, 0.998)).rgb;
}

void main() {
    vec3 c;
    if (Mode < 0.5) {
        c = (texture(DiffuseSampler, uv + Texel).rgb + texture(DiffuseSampler, uv - Texel).rgb
                + texture(DiffuseSampler, uv + vec2(Texel.x, -Texel.y)).rgb + texture(DiffuseSampler, uv + vec2(-Texel.x, Texel.y)).rgb) * 0.25;
        c *= smoothstep(Gain, 1.0, max(c.r, max(c.g, c.b)));
    } else if (Mode < 1.5) {
        c = texture(DiffuseSampler, uv).rgb * 0.2270;
        c += (texture(DiffuseSampler, uv + Texel * 1.385).rgb + texture(DiffuseSampler, uv - Texel * 1.385).rgb) * 0.3162;
        c += (texture(DiffuseSampler, uv + Texel * 3.231).rgb + texture(DiffuseSampler, uv - Texel * 3.231).rgb) * 0.0703;
    } else if (Mode < 2.5) {
        c = texture(DiffuseSampler, uv).rgb * Gain;
    } else if (Mode < 3.5) {
        c = texture(DiffuseSampler, uv).rgb;
    } else {
        vec2 p = (uv * 2.0 - 1.0) * vec2(Aspect, 1.0);
        vec2 v = p - Bend.xy;
        vec2 o = v * Bend.w / vec2(Aspect, 1.0) * 0.5;
        c = g(uv) * 0.34 + g(uv + o * 0.33) * 0.26 + g(uv + o * 0.66) * 0.22 + g(uv + o) * 0.18;
    }
    fragColor = vec4(c, 1.0);
}
