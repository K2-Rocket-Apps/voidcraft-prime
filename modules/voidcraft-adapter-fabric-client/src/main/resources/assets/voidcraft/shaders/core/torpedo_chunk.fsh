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

// A torn plate: a square with its corners broken off, each differently. Below 0 is past its edge.
float torn(vec2 at, float chance) {
    vec2 a = abs(at);
    float cut = 1.0 + 0.75 * fract(chance * (at.x > 0.0 ? 7.3 : 3.1) + (at.y > 0.0 ? 0.37 : 0.81));
    float lean = 0.75 + 0.5 * fract(chance * 5.7);
    return min(1.0 - max(a.x, a.y), (cut - a.x * lean - a.y / lean) * 0.7);
}

// The plate's own texture, in the game's coarse pixels, 0 to 1.
float grain(vec2 at, float chance) {
    vec2 cell = floor((at + 1.0) * 4.0) + floor(chance * 97.0);
    return fract(sin(dot(cell, vec2(12.9898, 78.233))) * 43758.5453);
}

void main() {
    float gap = metres(texture(Depth, gl_FragCoord.xy / Screen).r) - metres(gl_FragCoord.z);
    if (gap < 0.0) {
        discard;
    }
    float left = clamp(1.0 - life, 0.0, 1.0);
    vec3 c;
    if (piece > 0.5) {
        // Hot through at first, then only where it broke. The metal itself is torpedo_plate.fsh's.
        float in0 = torn(at, chance);
        if (in0 < 0.0) {
            discard;
        }
        float rim = smoothstep(mix(0.75, 0.22, sqrt(clamp(life, 0.0, 1.0))), 0.0, in0);
        float heat = left * left * (0.85 * left * left + 0.9 * rim * smoothstep(0.12, 0.5, life));
        heat *= mix(1.0, 0.25 + 0.95 * grain(at, chance), smoothstep(0.0, 0.25, life));
        c = mix(vec3(0.70, 0.06, 0.01), vec3(1.0, 0.50, 0.15), smoothstep(0.25, 1.0, heat)) * heat * 1.7;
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
