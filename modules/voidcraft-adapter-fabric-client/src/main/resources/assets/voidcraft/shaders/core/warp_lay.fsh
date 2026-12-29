#version 150

// Lays a ship drawn by herself (warp_model) over the picture, where nothing stands in front of her.
uniform sampler2D Hull;
uniform sampler2D HullDepth;
uniform sampler2D Depth;
// The projection's two numbers that turn a depth back into metres.
uniform vec2 Reach;
uniform float Amount;

in vec2 uv;

out vec4 fragColor;

float metres(float depth) { return Reach.y / (depth * 2.0 - 1.0 + Reach.x); }

void main() {
    vec4 c = texture(Hull, uv);
    if (c.a < 0.01) {
        discard;
    }
    float mine = texture(HullDepth, uv).r;
    float there = texture(Depth, uv).r;
    if (mine < 1.0 && there < 1.0) {
        float d = metres(mine);
        if (metres(there) < d - 1.0 - d * d * 3e-6) {
            discard;
        }
    }
    fragColor = vec4(c.rgb / c.a, c.a * Amount);
}
