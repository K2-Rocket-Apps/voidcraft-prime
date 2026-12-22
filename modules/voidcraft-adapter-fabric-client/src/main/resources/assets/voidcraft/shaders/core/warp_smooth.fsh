#version 150

// Boreshot: the bore's own picture, laid over the stars with its hard edges softened. The bore is drawn one sample a
// pixel, so a block's edge that crosses the screen on a slant is a staircase, and as the bore rolls the steps crawl.
// Where a pixel's four corners differ in brightness, this blends along the edge that runs between them.

in vec2 screen;

out vec4 fragColor;

uniform sampler2D Sampler0;   // the bore, its cover multiplied in, linear filter
uniform vec2 uTexel;          // one pixel, as a share of the picture

float bright(vec4 c) {
    return dot(c.rgb, vec3(0.299, 0.587, 0.114)) + c.a * 0.25;
}

void main() {
    vec2 at = screen * 0.5 + 0.5;
    vec4 here = texture(Sampler0, at);
    float nw = bright(texture(Sampler0, at + vec2(-0.5, 0.5) * uTexel));
    float ne = bright(texture(Sampler0, at + vec2(0.5, 0.5) * uTexel));
    float sw = bright(texture(Sampler0, at + vec2(-0.5, -0.5) * uTexel));
    float se = bright(texture(Sampler0, at + vec2(0.5, -0.5) * uTexel));
    float middle = bright(here);
    float low = min(middle, min(min(nw, ne), min(sw, se)));
    float high = max(middle, max(max(nw, ne), max(sw, se)));
    if (high - low < max(0.02, high * 0.08)) {
        fragColor = here;
        return;
    }
    // An edge runs at right angles to the change of brightness across it.
    vec2 edge = vec2((sw + se) - (nw + ne), (ne + se) - (nw + sw));
    float least = max((nw + ne + sw + se) * 0.03, 0.004);
    edge = clamp(edge / (min(abs(edge.x), abs(edge.y)) + least), -6.0, 6.0) * uTexel;
    vec4 close = 0.5 * (texture(Sampler0, at - edge / 6.0) + texture(Sampler0, at + edge / 6.0));
    vec4 wide = 0.5 * close + 0.25 * (texture(Sampler0, at - edge * 0.5) + texture(Sampler0, at + edge * 0.5));
    float both = bright(wide);
    // Reaching too far picks up something that is not this edge.
    fragColor = both < low || both > high ? close : wide;
}
