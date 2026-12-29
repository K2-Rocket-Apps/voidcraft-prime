#version 150

// The gas an engine leaves behind it, hanging where it was left: a soft thread that swells, cools and comes apart.
uniform sampler2D Depth;
uniform sampler2D Noise;
uniform mat4 ProjMat;
uniform vec2 Screen;
uniform float Time;
uniform vec3 Camera;

in vec3 at;
in vec2 uv;
in vec3 tint;

out vec4 fragColor;

float noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 rg = textureLod(Noise, (i.xy + vec2(37.0, 17.0) * i.z + f.xy + 0.5) / 256.0, 0.0).yx;
    return mix(rg.x, rg.y, f.z);
}

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

void main() {
    float off = metres(texture(Depth, gl_FragCoord.xy / Screen).r) - metres(gl_FragCoord.z);
    if (off <= 0.0) {
        discard;
    }
    float left = uv.y;
    vec3 p = at + Camera;
    float big = noise(p * 1.0 + vec3(0.0, Time * 0.15, 0.0));
    float fine = noise(p * 3.0 - vec3(0.0, Time * 0.3, 0.0));
    float across = abs(uv.x);
    float body = exp(-across * across * 3.5) - 0.03;
    float torn = smoothstep(0.75 - 0.95 * left, 1.15 - 0.6 * left, 0.6 * big + 0.55 * fine);
    float thread = exp(-across * across * 22.0) * left * left;
    vec3 light = tint * max(body, 0.0) * torn * left * left * 0.40 + (tint * 0.8 + 0.2) * thread * torn * left * 0.18;
    fragColor = vec4(light * min(1.0, off / 0.5), 1.0);
}
