#version 150

// The real server-committed hit supplies the shell's visibility and colour.
// Plasma gives ONLY that patch moving irregular filaments, no concentric rings.
uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform float Time;

in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;

float hash12(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float noise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash12(i), hash12(i + vec2(1.0, 0.0)), f.x),
        mix(hash12(i + vec2(0.0, 1.0)), hash12(i + vec2(1.0, 1.0)), f.x),
        f.y);
}

float fbm(vec2 p) {
    float sum = 0.0;
    float strength = 0.5;
    for (int octave = 0; octave < 3; octave++) {
        sum += strength * noise2(p);
        p = p * 2.07 + vec2(11.1, -3.7);
        strength *= 0.5;
    }
    return sum;
}

void main() {
    if (vertexColor.a <= 0.001) {
        discard;
    }
    float time = mod(Time, 4096.0);
    vec2 p = texCoord0;

    // Flow two different directions through the shield's tiled cloud/vein mask.
    // This is texture-space motion, rather than a radial impact-ring animation.
    vec2 drift = vec2(time * 0.045, -time * 0.028);
    vec2 warp = vec2(fbm(p * 1.9 + drift),
                     fbm(p * 1.9 - drift.yx + vec2(7.4, 2.1))) - vec2(0.43);
    vec2 advected = p + 0.42 * warp + drift;
    float cloud = texture(Sampler0, advected).a;
    float turbulence = fbm(advected * 3.1 + warp * 1.2);
    float threadA = exp(-125.0 * pow(turbulence - 0.48, 2.0));
    float threadB = exp(-180.0 * pow(fbm(advected * 5.2 - drift) - 0.42, 2.0));
    float threads = max(threadA, 0.75 * threadB);

    float energy = clamp(0.12 + 0.40 * cloud + 0.88 * threads, 0.0, 1.55);
    float alpha = clamp(vertexColor.a * energy * ColorModulator.a, 0.0, 0.94);
    if (alpha < 0.002) {
        discard;
    }
    float highlight = clamp(0.62 + 0.32 * cloud + 0.55 * threads, 0.0, 1.35);
    fragColor = vec4(vertexColor.rgb * ColorModulator.rgb * highlight, alpha);
}
