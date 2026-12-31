#version 150

// See shield_flare.vsh. Hot thread, wide soft light, and clots of plasma running along it from foot to foot.
uniform sampler2D Depth;
uniform mat4 ProjMat;
uniform vec2 Screen;
uniform mat4 Hit;
uniform float Time;

in vec2 along;
in float turn;
in float strength;
in float seed;

out vec4 fragColor;

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

void main() {
    float gap = metres(texture(Depth, gl_FragCoord.xy / Screen).r) - metres(gl_FragCoord.z);
    float s = along.x;
    float lead = turn * 1.9;
    float on = (1.0 - smoothstep(lead - 0.12, lead, s)) * smoothstep(turn * 2.2 - 1.25, turn * 2.2 - 0.85, s);
    float y = along.y + 0.16 * sin(s * 37.0 + Time * 21.0 + seed * 9.0) * (0.3 + turn);
    float y2 = along.y - 0.30 * sin(s * 17.0 - Time * 13.0 + seed * 5.0) * (0.2 + turn);
    float clots = 0.55 + 0.45 * sin(s * 26.0 - Time * 24.0 + seed * 40.0) * sin(s * 11.0 - Time * 15.0);
    float cool = 1.0 - turn;
    float core = exp(-y * y * 90.0) * (0.5 + clots) + 0.55 * exp(-y2 * y2 * 130.0) * clots;
    float halo = exp(-along.y * along.y * 7.0) * (1.0 - along.y * along.y);
    float head = exp(-(s - lead) * (s - lead) * 260.0) * exp(-along.y * along.y * 24.0);
    // Hot from the weapon at its root, the shield's own colour as it goes.
    vec3 field = mix(Hit[3].rgb, Hit[2].rgb, Hit[2].w < 1.0 ? 0.0 : 0.55 * cool);
    vec3 c = field * (halo * 0.42 + core * 1.9) + (field * 0.5 + 0.5) * core * cool * cool * 1.5 + (field + 0.8) * head * 1.2;
    fragColor = vec4(c * smoothstep(0.0, 0.5, gap) * on * strength * (0.25 + 0.95 * cool), 1.0);
}
