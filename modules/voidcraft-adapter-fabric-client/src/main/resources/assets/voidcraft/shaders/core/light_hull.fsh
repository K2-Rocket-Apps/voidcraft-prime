#version 150

// A ship on a console's light table (ADR-0084's hull, standing solid): the same light, rim, panel lines,
// scan band, deck cut and stealth veil as hologram_hull, but it covers what is behind it instead of adding
// to it, and it rises block by block out of the table when the console opens.

uniform vec4 ColorModulator;
// xyz: the key light's direction in view space, toward the light; w: the ambient share.
uniform vec4 HoloLight;
// x: rim strength; y: scanline depth; z: scanline period, framebuffer pixels; w: scanline phase.
uniform vec4 HoloShade;
// x: the scan band's height; y: its half-width; z: its strength; w: the deck cut's height.
uniform vec4 HoloBand;
// rgb: the section cap's colour; a: its strength.
uniform vec4 HoloCut;
// x: the panel lines' spacing, blocks; y: their strength.
uniform vec4 HoloGrid;
// x: how far she is veiled; y: 1 for the cloak, 0 for camouflage; z: the ripple; w: the tearing.
uniform vec4 HoloVeil;
// rgb: camouflage's tint; w: the clock, seconds.
uniform vec4 HoloVeilTint;
// x: how far she has risen, 0 to 1; y: her height, blocks; z: 1 while a deck cut is open.
uniform vec4 LightBuild;
// rgb: the light new blocks arrive in; a: how bright.
uniform vec4 LightRise;

in vec4 familyColor;
in vec3 viewNormal;
in vec3 viewPosition;
in vec3 meshPosition;
in vec3 meshNormal;

out vec4 fragColor;

float scatter(vec3 cell) {
    return fract(sin(dot(cell, vec3(12.99, 78.23, 37.72))) * 43758.5);
}

void main() {
    vec3 cells = meshPosition / max(HoloGrid.x, 0.001);
    vec3 spread = fwidth(cells);
    if (meshPosition.y > HoloBand.w) {
        discard;
    }
    // Each block arrives a little before or after its neighbours, so the edge she grows from is ragged.
    float arriving = 0.0;
    if (LightBuild.x < 1.0) {
        vec3 cell = floor(meshPosition - meshNormal * 0.5) + 0.5;
        float ragged = 2.5 + LightBuild.y * 0.30;
        float front = LightBuild.x * (LightBuild.y + 4.0 + ragged) - 2.0 - scatter(cell) * ragged;
        if (cell.y > front) {
            discard;
        }
        arriving = exp(-max(front - cell.y, 0.0) * 6.0 / (LightBuild.y + 5.0));
    }
    vec3 base = familyColor.rgb;
    vec3 color;
    float alpha;
    float rim = 0.0;
    float line = 0.0;
    if (gl_FrontFacing) {
        vec3 n = normalize(viewNormal);
        vec3 toEye = normalize(-viewPosition);
        float lambert = HoloLight.w + (1.0 - HoloLight.w) * max(dot(n, HoloLight.xyz), 0.0);
        float grazing = 1.0 - clamp(abs(dot(n, toEye)), 0.0, 1.0);
        rim = pow(grazing, 2.5) * HoloShade.x;
        vec3 gap = abs(fract(cells - 0.5) - 0.5) / max(spread, vec3(0.0001)) + abs(meshNormal) * 1000000.0;
        line = 1.0 - clamp(min(gap.x, min(gap.y, gap.z)), 0.0, 1.0);
        float crowd = max(spread.x, max(spread.y, spread.z));
        line *= HoloGrid.y * (1.0 - smoothstep(0.12, 0.3, crowd));
        color = base * lambert * 1.95 + (base * 0.5 + vec3(0.5)) * rim + (base * 0.6 + vec3(0.4)) * line;
        alpha = familyColor.a;
    } else {
        color = HoloCut.rgb * 0.75;
        alpha = max(HoloCut.a, familyColor.a);
    }
    float offset = (meshPosition.y - HoloBand.x) / max(HoloBand.y, 0.001);
    color += base * HoloBand.z * exp(-offset * offset);
    // The lip of an open deck glows, so the eye finds which deck it is looking down on.
    color += vec3(1.0, 0.62, 0.22) * 0.5 * LightBuild.z * exp(-(HoloBand.w - meshPosition.y) * 2.2);
    float veil = HoloVeil.x;
    if (veil > 0.001) {
        float t = HoloVeilTint.w;
        float wave = sin((meshPosition.x + meshPosition.z) * 0.35 - meshPosition.y * 0.2 - t * 3.2);
        float ripple = pow(max(wave, 0.0), 6.0) * HoloVeil.z;
        float row = floor(gl_FragCoord.y / 3.0);
        float noise = fract(sin(row * 12.9898 + floor(t * 12.0) * 78.233) * 43758.5453);
        float torn = step(1.0 - 0.35 * HoloVeil.w, noise) * step(0.001, HoloVeil.w);
        if (HoloVeil.y > 0.5) {
            vec3 ghost = (base * 0.4 + vec3(0.35, 0.3, 0.55)) * (rim * 1.6 + line * 1.2 + 0.05)
                    + vec3(0.55, 0.45, 1.0) * ripple;
            color = mix(color, ghost, veil);
            alpha *= mix(1.0, 0.35, veil);
        } else {
            float band = 0.5 + 0.5 * sin(meshPosition.y * 1.7 + (meshPosition.x - meshPosition.z) * 0.6 + t * 1.3);
            vec3 tint = HoloVeilTint.rgb * (0.35 + 0.65 * band);
            color = mix(color, color * 0.35 + tint * 0.55 + HoloVeilTint.rgb * ripple * 0.6, veil);
            alpha *= mix(1.0, 0.75, veil);
        }
        color *= 1.0 - torn * 0.75 * veil;
    }
    color += (LightRise.rgb + 0.35) * arriving * LightRise.a;
    alpha = max(alpha, arriving * 0.9);
    color = vec3(1.0) - exp(-color * 1.3);
    float scan = 0.5 + 0.5 * cos(6.2831853 * (gl_FragCoord.y + HoloShade.w) / max(HoloShade.z, 1.0));
    color *= 1.0 - HoloShade.y * scan;
    float seen = alpha * ColorModulator.a;
    fragColor = vec4(color * ColorModulator.rgb * seen, min(1.0, seen * 1.2 + 0.14 * ColorModulator.a));
}
