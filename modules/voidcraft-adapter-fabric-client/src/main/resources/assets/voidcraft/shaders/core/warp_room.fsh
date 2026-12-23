#version 150

// Boreshot: the bore's light on her rooms and her hull. The picture's depth gives back where each pixel is in her own
// cells and which way its surface faces; a small volume (WindowLight) says how much of the light outside reaches that
// cell, from ahead and from abeam. What is lit is brightened by its own colour, so a dark wall stays a dark wall.

in vec2 screen;

out vec4 fragColor;

uniform sampler2D Sampler0;   // the picture
uniform sampler2D Sampler1;   // its depth
uniform sampler2D Sampler2;   // the light volume, floor beside floor: red from ahead, green from abeam, square roots

uniform mat4 uUnproject;      // a point of the picture to the volume's cells
uniform vec3 uEye;            // the eye, in the volume's cells
uniform vec3 uAhead;          // the light from ahead
uniform vec3 uAbeam;          // the light from abeam
uniform vec3 uFirst;          // her own first and last corner, in the volume's cells
uniform vec3 uLast;
uniform float uBeyond;        // the light on what lies outside the volume: 1 when the eye is outside her
uniform float uGain;
uniform vec2 uTexel;          // one pixel, as a share of the picture

const vec3 BOX = vec3(48.0, 24.0, 48.0);
// Her plates are nearly black: indoors a dark colour answers the light by more, still in its own colour, up to about
// four times at DARK and below. What is bright by itself gets next to nothing of it.
const float LIFT = 0.008;
const float DARK = 0.0025;
const float ACROSS = 6.0;

vec3 cellAt(vec2 at) {
    vec4 p = uUnproject * vec4(at * 2.0 - 1.0, texture(Sampler1, at).r * 2.0 - 1.0, 1.0);
    return p.xyz / p.w;
}

vec2 onFloor(vec2 at, float level) {
    vec2 tile = vec2(mod(level, ACROSS), floor(level / ACROSS));
    return texture(Sampler2, (tile + at / BOX.xz) / vec2(ACROSS, BOX.y / ACROSS)).rg;
}

// The light in a cell, blended with its neighbours'.
vec2 lightAt(vec3 p) {
    vec2 at = clamp(p.xz, vec2(0.5), BOX.xz - 0.5);
    float level = clamp(p.y - 0.5, 0.0, BOX.y - 1.0);
    float low = floor(level);
    vec2 root = mix(onFloor(at, low), onFloor(at, min(low + 1.0, BOX.y - 1.0)), level - low);
    return root * root;
}

void main() {
    vec2 at = screen * 0.5 + 0.5;
    vec4 colour = texture(Sampler0, at);
    fragColor = colour;
    if (texture(Sampler1, at).r >= 0.99999) {
        return;
    }
    vec3 p = cellAt(at);
    if (any(lessThan(p, uFirst)) || any(greaterThan(p, uLast))) {
        return;   // not part of her
    }
    vec3 right = cellAt(at + vec2(uTexel.x, 0.0)) - p, left = p - cellAt(at - vec2(uTexel.x, 0.0));
    vec3 up = cellAt(at + vec2(0.0, uTexel.y)) - p, down = p - cellAt(at - vec2(0.0, uTexel.y));
    // Of the two neighbours on each axis, the nearer one is on the same surface.
    vec3 n = cross(dot(right, right) < dot(left, left) ? right : left, dot(up, up) < dot(down, down) ? up : down);
    float size = length(n);
    if (size < 1e-12) {
        return;
    }
    n /= size;
    if (dot(n, uEye - p) < 0.0) {
        n = -n;
    }
    // Read in the air in front of the surface, then a cell further out: the surface is lit by what it faces.
    vec3 near = p + n * 0.5, far = p + n * 1.5;
    vec3 edge = min(near, BOX - near);
    float within = smoothstep(0.0, 4.0, min(edge.x, min(edge.y, edge.z)));
    vec2 light = mix(vec2(uBeyond), lightAt(near), within);
    vec2 ahead = mix(vec2(uBeyond), lightAt(far), within);
    vec2 facing = clamp(vec2(0.62) + 2.2 * (ahead - light) / (light + 0.04), 0.16, 1.35);
    // From a window or a screen ahead: floors and desk tops take most of it, ceilings and side walls little, and what
    // faces aft next to nothing. Outside there is no nearer or further, only which way the plate faces.
    float open = smoothstep(0.90, 1.0, light.g);
    float lies = 0.42 + 1.1 * max(n.y, 0.0) - 0.28 * max(-n.y, 0.0) + 0.6 * max(n.z, 0.0) - 0.30 * max(-n.z, 0.0);
    facing.r = mix(facing.r * lies, 0.18 + max(n.z, 0.0), open);
    facing.g = mix(facing.g, 0.75 + 0.25 * (1.0 - abs(n.z)), open);
    vec3 glow = (uAhead * light.r * facing.r + uAbeam * light.g * facing.g) * uGain * (1.0 - 0.5 * open);
    // In linear light, and laid over what is there so that nothing is pushed past white.
    vec3 own = pow(colour.rgb, vec3(2.2));
    float most = max(own.r, max(own.g, own.b));
    vec3 added = own * glow * (1.0 - 0.7 * smoothstep(0.35, 0.9, most) + LIFT * (1.0 - open) / (most + DARK));
    added /= 1.0 + 0.6 * max(added.r, max(added.g, added.b));
    fragColor = vec4(pow(own + added * (1.0 - own), vec3(1.0 / 2.2)), colour.a);
}
