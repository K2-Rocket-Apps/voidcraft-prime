#version 150

// See torpedo_chunk.vsh.
uniform sampler2D Depth;
// Its last: less of a flash is asked for.
uniform vec4 Flight;
uniform mat4 ProjMat;
uniform vec2 Screen;

in vec2 at;
in float piece;
in float life;
in float chance;

out vec4 fragColor;

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

void main() {
    float gap = metres(texture(Depth, gl_FragCoord.xy / Screen).r) - metres(gl_FragCoord.z);
    if (gap < 0.0) {
        discard;
    }
    float left = clamp(1.0 - life, 0.0, 1.0);
    vec3 c;
    if (piece > 0.5) {
        // A plate with hot edges, not a dot: square in Minecraft's way, one corner torn off.
        float rim = max(abs(at.x), abs(at.y));
        if (at.x + at.y > 1.0 + 0.7 * chance) {
            discard;
        }
        float heat = left * left * (0.35 + 0.9 * smoothstep(0.35, 1.0, rim));
        c = mix(vec3(0.75, 0.07, 0.01), vec3(1.0, 0.55, 0.18), smoothstep(0.25, 0.95, heat)) * heat * 2.6;
    } else {
        float d = length(at);
        if (d >= 1.0) {
            discard;
        }
        float body = (1.0 - d) * (1.0 - d);
        c = mix(vec3(1.0, 0.30, 0.05), vec3(1.0, 0.85, 0.60), left) * body * left * 5.0 * (1.0 - 0.6 * Flight.w);
    }
    fragColor = vec4(c * smoothstep(0.0, 0.15, gap), 1.0);
}
