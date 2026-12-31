#version 150

// Ends her hull at a hole's plane: what of her is past it is in the tunnel. Those pixels of her, found from their depth,
// are given back the sky that was there before she was drawn, and its depth.
uniform sampler2D Picture;
uniform sampler2D Depth;
uniform mat4 ToWorld;
uniform vec3 Center;
uniform vec3 AxisX;
uniform vec3 AxisY;
uniform vec3 AxisZ;
uniform vec3 Half;
uniform vec2 Cut;

in vec2 uv;

out vec4 fragColor;

void main() {
    float depth = texture(Depth, uv).r;
    if (depth >= 0.999999) {
        discard;
    }
    vec4 w = ToWorld * vec4(vec3(uv, depth) * 2.0 - 1.0, 1.0);
    vec3 p = w.xyz / w.w - Center;
    p = vec3(dot(p, AxisX), dot(p, AxisY), dot(p, AxisZ));
    if (any(greaterThan(abs(p), Half)) || (p.z - Cut.x) * Cut.y < 0.0) {
        discard;
    }
    fragColor = vec4(texture(Picture, uv).rgb, 1.0);
    gl_FragDepth = 1.0;
}
