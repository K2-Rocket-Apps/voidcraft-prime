#version 150

// One system's block, lit as the hull it sits in is, with its edges ruled bright. Behind the hull it is fainter
// and keeps its edges, so a reactor deep inside her is still found.

uniform vec4 HoloLight;
uniform vec4 PartBuild;

in vec3 cube;
in vec3 viewNormal;
in vec3 viewPosition;
flat in vec4 tint;
flat in float picked;

out vec4 fragColor;

void main() {
    vec3 q = abs(cube);
    float largest = max(q.x, max(q.y, q.z));
    vec2 uv = q.x == largest ? cube.yz : (q.y == largest ? cube.zx : cube.xy);
    float fw = max(fwidth(uv.x), fwidth(uv.y));
    vec3 n = normalize(viewNormal);
    if (dot(n, viewPosition) >= 0.0) {
        discard;
    }
    float edge = 1.0 - max(abs(uv.x), abs(uv.y));
    float line = (1.0 - smoothstep(fw * 0.4, fw * 1.5 + 0.07, edge)) * (1.0 - 0.85 * smoothstep(0.16, 0.55, fw));
    float lambert = HoloLight.w + (1.0 - HoloLight.w) * max(dot(n, HoloLight.xyz), 0.0);
    bool shown = PartBuild.w > 0.5;
    vec3 colour = tint.rgb * (0.45 + 1.25 * lambert) + (tint.rgb * 0.75 + 0.25) * line * (shown ? 0.9 : 0.5);
    colour += (tint.rgb * 0.5 + 0.5) * picked * 0.9;
    colour = vec3(1.0) - exp(-colour * 1.35);
    float alpha = tint.a * (shown ? 0.97 : 0.30 + 0.35 * line);
    alpha = max(alpha, picked * 0.9);
    fragColor = vec4(colour * alpha, alpha);
}
