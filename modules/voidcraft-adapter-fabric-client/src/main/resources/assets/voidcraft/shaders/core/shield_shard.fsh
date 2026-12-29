#version 150

// See shield_shard.vsh: plates of plasma gone to glass, lit along their broken rims.
uniform sampler2D Depth;
uniform mat4 ProjMat;
uniform vec2 Screen;
uniform mat4 Hit;
uniform float Time;
uniform float Calm;
uniform float Ground;

in vec3 eye;
in float inward;
in float local;
in float chance;

out vec4 fragColor;

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

void main() {
    vec3 field = Hit[3].rgb;
    vec3 own = Hit[2].rgb;
    vec3 n = normalize(cross(dFdx(eye), dFdy(eye)));
    float facing = abs(dot(n, normalize(eye)));
    float edgeOn = pow(max(0.0, 1.0 - facing), 3.0);
    // One plate in the light at a time: they glint as they turn.
    float glint = pow(max(0.0, dot(reflect(normalize(eye), n), normalize(vec3(0.5, 0.75, 0.35)))), 24.0);
    float fine = fwidth(inward);
    float rim = 0.05 / (0.05 + max(inward, 0.0));
    float seam = exp(-inward * inward / (0.0007 + fine * fine * 0.9));
    vec3 c;
    if (Hit[0].w < 1.5) {
        float t = max(local, 0.0);
        // Cracks run ahead of the break, white; then the plate goes, its rim burning down through the warning colour.
        float crack = smoothstep(-0.32, -0.02, local) * exp(-t * 2.2);
        float whole = (local < 0.0 ? 1.0 : 0.0) * exp(-Hit[1].x * 1.2);
        float burn = exp(-t * 1.35) * (local > 0.0 ? 1.0 : 0.0) * (0.75 + 0.25 * (1.0 - Calm) * sin(Time * 31.0 + chance * 60.0));
        c = field * whole * (0.05 + 0.45 * edgeOn);
        c += (own * vec3(1.0, 1.0, 0.4) + vec3(0.1, 0.22, 0.0) * own.r + 0.5 * smoothstep(-0.12, 0.0, local)) * seam * crack * 1.5;
        // The break itself: each shard flares as it lets go.
        c += (field * 0.8 + 0.4) * exp(-t * 11.0) * step(0.0, local) * 0.55 * (1.0 - Calm);
        // It cools as metal does: through the warning colour's own fire to a dull ember.
        vec3 fire = mix(own * vec3(1.0, 1.0, 0.35) + vec3(0.15, 0.34, 0.0) * own.r, own * own * vec3(0.9, 0.5, 0.35), smoothstep(0.25, 1.3, t));
        c += mix(field, fire, smoothstep(0.0, 0.45, t)) * burn * 1.25 * (0.16 + 0.10 * chance + 0.55 * rim * rim + 0.75 * edgeOn);
        c += mix(field * 0.5 + 0.6, own * 0.6 + vec3(0.5, 0.35, 0.2), smoothstep(0.0, 0.5, t)) * glint * burn * 3.4;
    } else {
        float flying = clamp(-local / 0.42, 0.0, 1.0);
        float shown = local > -0.42 ? 1.0 - flying : 0.0;
        float lock = exp(-max(local, 0.0) * 6.0) * step(0.0, local);
        float hold = step(0.0, local) * exp(-max(local, 0.0) * 1.5);
        c = field * shown * (0.06 + 0.5 * rim * (flying > 0.0 ? 1.0 : 0.35) + 0.7 * edgeOn) * (flying > 0.0 ? 1.0 : hold);
        c += (mix(field, own, 0.55) + 0.6) * (seam * lock * 2.2 + lock * 0.10);
        c += vec3(0.8) * glint * shown * flying;
    }
    float gap = metres(texture(Depth, gl_FragCoord.xy / Screen).r) - metres(gl_FragCoord.z);
    c *= smoothstep(0.0, 0.8, gap) * smoothstep(0.0, 1.0, eye.y - Ground) * Hit[3].a;
    fragColor = vec4(c, 1.0);
}
