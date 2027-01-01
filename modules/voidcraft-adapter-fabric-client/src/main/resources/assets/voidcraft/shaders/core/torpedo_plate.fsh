#version 150

// The metal of the plates a burst throws off, drawn over the world before their glow is added: without it they are
// frames of light with nothing in them. See torpedo_chunk.vsh.
uniform sampler2D Depth;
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
    if (piece < 0.5 || gap < 0.0 || torn(at, chance) < 0.0) {
        discard;
    }
    float solid = smoothstep(1.0, 0.8, life) * smoothstep(0.0, 0.05, gap);
    vec3 metal = vec3(0.085, 0.080, 0.078) * (0.55 + 0.7 * grain(at, chance)) * (1.0 + 0.25 * at.y);
    fragColor = vec4(metal * solid, solid);
}
