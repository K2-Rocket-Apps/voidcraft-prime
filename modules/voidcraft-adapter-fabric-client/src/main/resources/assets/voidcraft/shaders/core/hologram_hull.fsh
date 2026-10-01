#version 150

// The hull as projected light (ADR-0084): lit by its normal against a key light fixed to the viewer,
// a fresnel rim where it is seen edge-on, panel lines ruled across its plates, a scan band climbing
// through it and soft scanlines across the screen. Only the nearest surface reaches this pass (a depth
// pre-pass wrote it), so it is never the additive wash of every plate at once. Above the deck cut
// nothing is drawn; a back face the cut has exposed is the inside of solid plate, drawn flat as the
// section's cap.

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
    if (gl_FrontFacing) {
        vec3 n = normalize(viewNormal);
        vec3 toEye = normalize(-viewPosition);
        float lambert = HoloLight.w + (1.0 - HoloLight.w) * max(dot(n, HoloLight.xyz), 0.0);
        float grazing = 1.0 - clamp(abs(dot(n, toEye)), 0.0, 1.0);
        float rim = pow(grazing, 2.5) * HoloShade.x;
        // A panel line where a grid plane crosses the face, one pixel wide; the axis along the normal
        // is never a line. Lines closer than a few pixels fade rather than crowd.
        vec3 gap = abs(fract(cells - 0.5) - 0.5) / max(spread, vec3(0.0001)) + abs(meshNormal) * 1000000.0;
        float line = 1.0 - clamp(min(gap.x, min(gap.y, gap.z)), 0.0, 1.0);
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
    // An exposure curve: light piles up toward white without clipping, so a grazing side and the band
    // stay the hull's colour rather than washing out.
    color = vec3(1.0) - exp(-color * 1.3);
    float scan = 0.5 + 0.5 * cos(6.2831853 * (gl_FragCoord.y + HoloShade.w) / max(HoloShade.z, 1.0));
    color *= 1.0 - HoloShade.y * scan;
    fragColor = vec4(color, alpha) * ColorModulator;
}
