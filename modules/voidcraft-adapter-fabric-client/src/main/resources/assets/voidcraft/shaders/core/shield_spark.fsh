#version 150

// See shield_spark.vsh.
uniform sampler2D Depth;
uniform mat4 ProjMat;
uniform vec2 Screen;
uniform mat4 Hit;

in vec2 at;
in float spark;
in float life;
in float strength;

out vec4 fragColor;

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

void main() {
    float gap = metres(texture(Depth, gl_FragCoord.xy / Screen).r) - metres(gl_FragCoord.z);
    float d = length(at);
    if (d >= 1.0) {
        discard;
    }
    vec3 field = mix(Hit[3].rgb, Hit[2].rgb, Hit[2].w < 1.0 ? 0.0 : 0.8);
    vec3 c;
    if (spark > 0.5) {
        float body = (1.0 - d) * (1.0 - d);
        c = mix(vec3(1.6), field * 1.8, smoothstep(0.0, 0.6, life)) * body * (1.0 - life * life) * 2.6;
    } else {
        c = (field * 0.5 + 0.35) * pow(1.0 - d, 4.0) * 1.1 + vec3(1.0) * exp(-d * 22.0) * 2.2;
    }
    // The glare is a light in the lens, so the hull behind it does not cut it.
    c *= spark > 0.5 ? smoothstep(0.0, 0.2, gap) : smoothstep(-2.0, 0.5, gap);
    fragColor = vec4(c * strength, 1.0);
}
