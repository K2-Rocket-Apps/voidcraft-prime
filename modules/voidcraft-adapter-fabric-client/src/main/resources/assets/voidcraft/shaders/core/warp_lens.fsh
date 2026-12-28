#version 150

// The Movie's lens over the finished picture (movie.js P.bend and the last of P.quad): the picture smeared toward the
// point she goes to or is caught at, and its corners darkened. Aboard, only what is outside moves: a pixel of her own
// room (inside Half of her box) is left where it is and never smeared into the view.
uniform sampler2D Picture;
uniform sampler2D Depth;
uniform mat4 ToWorld;
uniform vec3 Center;
uniform vec3 AxisX;
uniform vec3 AxisY;
uniform vec3 AxisZ;
uniform vec3 Half;
uniform float Aboard;
uniform vec3 Bend;
uniform float Aspect;
uniform float Corners;

in vec2 uv;

out vec4 fragColor;

bool room(vec2 at) {
    float depth = texture(Depth, at).r;
    if (Aboard < 0.5 || depth >= 0.999999) {
        return false;
    }
    vec4 w = ToWorld * vec4(vec3(at, depth) * 2.0 - 1.0, 1.0);
    vec3 p = w.xyz / w.w - Center;
    return all(lessThan(abs(vec3(dot(p, AxisX), dot(p, AxisY), dot(p, AxisZ))), Half));
}

vec3 g(vec2 at, vec3 here) {
    at = clamp(at, 0.002, 0.998);
    return room(at) ? here : texture(Picture, at).rgb;
}

void main() {
    vec3 c = texture(Picture, uv).rgb;
    if (abs(Bend.z) > 0.0005 && !room(uv)) {
        vec2 v = (uv * 2.0 - 1.0) * vec2(Aspect, 1.0) - Bend.xy;
        vec2 o = v * Bend.z / vec2(Aspect, 1.0) * 0.5;
        c = c * 0.34 + g(uv + o * 0.33, c) * 0.26 + g(uv + o * 0.66, c) * 0.22 + g(uv + o, c) * 0.18;
    }
    vec2 e = (uv - 0.5) * vec2(1.5, 1.35);
    c *= 1.0 - 0.62 * Corners * smoothstep(0.25, 1.15, length(e));
    fragColor = vec4(c, 1.0);
}
