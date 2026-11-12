#version 150

// The hull as projected light (ADR-0084): lit by its normal against a key light fixed to the viewer,
// a fresnel rim where it is seen edge-on, panel lines ruled across its plates, a scan band climbing
// through it and soft scanlines across the screen. Only the nearest surface reaches this pass (a depth
// pre-pass wrote it), so it is never the additive wash of every plate at once. Above the deck cut
// nothing is drawn; a back face the cut has exposed is the inside of solid plate, drawn flat as the
// section's cap.
//
// ADR-0158: while her stealth field hides her the hull is veiled. Under the cloak the body of the plates
// fades, leaving the rim and the panel lines as a glass ghost; under camouflage the plates take the field's
// tint in slow shifting bands. A ripple runs along the hull while the field engages or drops, and an
// unstable field tears whole rows of the image.

uniform vec4 ColorModulator;
// xyz: the key light's direction in view space, toward the light; w: the ambient share.
uniform vec4 HoloLight;
// x: rim strength; y: scanline depth; z: scanline period, framebuffer pixels; w: scanline phase.
uniform vec4 HoloShade;
// x: the scan band's height (blocks from the hull's lowest); y: its half-width; z: its strength;
// w: the deck cut's height, above which nothing is drawn.
uniform vec4 HoloBand;
// rgb: the section cap's colour; a: its strength.
uniform vec4 HoloCut;
// x: the panel lines' spacing, blocks; y: their strength.
uniform vec4 HoloGrid;
// x: how far the hull is veiled, 0 to 1; y: 1 for the cloak, 0 for camouflage; z: the ripple's strength;
// w: how much an unstable field tears the image.
uniform vec4 HoloVeil;
// rgb: camouflage's tint; w: the display's clock, seconds (held still under reduced motion).
uniform vec4 HoloVeilTint;

in vec4 familyColor;
in vec3 viewNormal;
in vec3 viewPosition;
in vec3 meshPosition;
in vec3 meshNormal;

out vec4 fragColor;

void main() {
    // Derivatives first, while every fragment of the quad is still running.
    vec3 cells = meshPosition / max(HoloGrid.x, 0.001);
    vec3 spread = fwidth(cells);
    if (meshPosition.y > HoloBand.w) {
        discard;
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
        // A panel line where a grid plane crosses the face, one pixel wide; the axis along the normal
        // is never a line. Lines closer than a few pixels fade rather than crowd.
        vec3 gap = abs(fract(cells - 0.5) - 0.5) / max(spread, vec3(0.0001)) + abs(meshNormal) * 1000000.0;
        line = 1.0 - clamp(min(gap.x, min(gap.y, gap.z)), 0.0, 1.0);
        float crowd = max(spread.x, max(spread.y, spread.z));
        line *= HoloGrid.y * (1.0 - smoothstep(0.12, 0.3, crowd));
        color = base * lambert + (base * 0.5 + vec3(0.5)) * rim + (base * 0.6 + vec3(0.4)) * line;
        alpha = familyColor.a;
    } else {
        color = HoloCut.rgb;
        alpha = HoloCut.a;
    }
    float offset = (meshPosition.y - HoloBand.x) / max(HoloBand.y, 0.001);
    color += base * HoloBand.z * exp(-offset * offset);
    float veil = HoloVeil.x;
    if (veil > 0.001) {
        float t = HoloVeilTint.w;
        // A ripple travelling along her length and up her sides.
        float wave = sin((meshPosition.x + meshPosition.z) * 0.35 - meshPosition.y * 0.2 - t * 3.2);
        float ripple = pow(max(wave, 0.0), 6.0) * HoloVeil.z;
        // Tearing: rows of the image drop out, changing a dozen times a second.
        float row = floor(gl_FragCoord.y / 3.0);
        float noise = fract(sin(row * 12.9898 + floor(t * 12.0) * 78.233) * 43758.5453);
        float torn = step(1.0 - 0.35 * HoloVeil.w, noise) * step(0.001, HoloVeil.w);
        if (HoloVeil.y > 0.5) {
            vec3 ghost = (base * 0.4 + vec3(0.35, 0.3, 0.55)) * (rim * 1.6 + line * 1.2 + 0.05)
                    + vec3(0.55, 0.45, 1.0) * ripple;
            color = mix(color, ghost, veil);
            alpha *= mix(1.0, 0.6, veil);
        } else {
            float band = 0.5 + 0.5 * sin(meshPosition.y * 1.7 + (meshPosition.x - meshPosition.z) * 0.6 + t * 1.3);
            vec3 tint = HoloVeilTint.rgb * (0.35 + 0.65 * band);
            color = mix(color, color * 0.35 + tint * 0.55 + HoloVeilTint.rgb * ripple * 0.6, veil);
            alpha *= mix(1.0, 0.75, veil);
        }
        color *= 1.0 - torn * 0.75 * veil;
    }
    // An exposure curve: light piles up toward white without clipping, so a grazing side and the band
    // stay the hull's colour rather than washing out.
    color = vec3(1.0) - exp(-color * 1.3);
    float scan = 0.5 + 0.5 * cos(6.2831853 * (gl_FragCoord.y + HoloShade.w) / max(HoloShade.z, 1.0));
    color *= 1.0 - HoloShade.y * scan;
    fragColor = vec4(color, alpha) * ColorModulator;
}
