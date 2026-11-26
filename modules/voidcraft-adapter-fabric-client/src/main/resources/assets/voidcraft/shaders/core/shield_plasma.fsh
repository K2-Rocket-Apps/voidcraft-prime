#version 150

// The committed impact supplies the visible patch and its colour. Undamaged
// shield surface has zero alpha. This fragment pass animates only that patch.
// There are deliberately no circular wavefronts or permanent sphere outlines.
uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform float Time;

in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;

void main() {
    if (vertexColor.a <= 0.001) {
        discard;
    }
    float time = mod(Time, 4096.0);
    vec2 p = texCoord0;
    vec2 drift = vec2(time * 0.045, -time * 0.028);

    // Warp the seamless 128x128 cloud/vein tile using four bounded texture
    // samples instead of expensive procedural noise per pixel. Integer tile
    // multiples keep the repeating atlas continuous. The flows evolve
    // independently so the result never looks like an expanding target ring.
    float flowX = texture(Sampler0, p + drift).a;
    float flowY = texture(Sampler0, p * 2.0 - drift.yx + vec2(0.31, 0.57)).a;
    vec2 warped = p + vec2(flowX - 0.43, flowY - 0.43) * 0.56;
    float cloud = texture(Sampler0, warped + 0.5 * drift).a;
    float vein = texture(Sampler0, warped * 3.0 - drift * 0.38).a;
    float filaments = smoothstep(0.38, 0.82, vein);
    filaments *= filaments;

    float energy = clamp(0.09 + 0.35 * cloud + 1.18 * filaments, 0.0, 1.8);
    float alpha = clamp(vertexColor.a * energy * ColorModulator.a, 0.0, 0.94);
    if (alpha < 0.002) {
        discard;
    }
    float highlight = clamp(0.50 + 0.35 * cloud + 0.95 * filaments, 0.0, 1.5);
    fragColor = vec4(vertexColor.rgb * ColorModulator.rgb * highlight, alpha);
}
