#version 150

// Plan section 6.4's holographic finish over the real textures: a fresnel rim, a scanline band climbing the hull every
// 4 s, and a one-pixel projection dither at the silhouette. It lightens and edges; it never hides what the hull is made
// of. Hull: x the hull's height in model units, y the clock in seconds, z unused, w the whole's opacity. Finish: x the
// rim's strength, y the scanline's, z 1 for the dither, w 1 when drawn as the emissive glow pass (step 5: two taps a
// texel apart, added over the lit surface). Blending is the caller's: the JSON names none, so the glow pass can add.

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform vec4 Hull;
uniform vec4 Finish;

in vec4 vertexColor;
in vec2 localUv;
flat in vec4 sprite;
in vec3 viewNormal;
in vec3 viewPosition;
in float modelY;

out vec4 fragColor;

vec4 tap(vec2 local, vec2 dx, vec2 dy) {
    // The gradients are the unwrapped position's, so the seam fract() makes between two blocks picks no coarser mip.
    return textureGrad(Sampler0, sprite.xy + fract(local) * sprite.zw, dx, dy);
}

void main() {
    vec2 dx = dFdx(localUv) * sprite.zw;
    vec2 dy = dFdy(localUv) * sprite.zw;
    vec4 tex = tap(localUv, dx, dy);
    if (Finish.w > 0.5) {
        vec4 other = tap(localUv + vec2(1.0 / 16.0), dx, dy);
        vec4 glow = (tex + other) * 0.5 * vertexColor * ColorModulator;
        if (glow.a < 0.1) {
            discard;
        }
        fragColor = vec4(glow.rgb * 0.55, glow.a * Hull.w);
        return;
    }
    if (tex.a < 0.1) {
        discard;
    }
    vec4 color = tex * vertexColor * ColorModulator;
    float facing = abs(dot(normalize(-viewPosition), normalize(viewNormal)));
    float rim = pow(1.0 - facing, 3.0) * Finish.x;
    color.rgb += vec3(0.35, 0.8, 1.0) * rim;
    float band = fract(modelY / max(Hull.x, 1.0) - Hull.y / 4.0);
    float scan = smoothstep(0.0, 0.02, band) * (1.0 - smoothstep(0.02, 0.07, band));
    color.rgb += vec3(0.3, 0.75, 1.0) * scan * Finish.y;
    if (Finish.z > 0.5 && facing < 0.22) {
        float noise = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
        if (noise > facing * 4.5) {
            discard;
        }
    }
    fragColor = vec4(color.rgb, color.a * Hull.w);
}
