#version 150

// What the engines light up: hulls and ground near each jet.
uniform sampler2D Scene;
uniform sampler2D Depth;
// How far each engine sees before its own hull: an octahedron laid flat for each, as HullShade makes them.
uniform sampler2D Shade;
uniform mat4 Back;
uniform vec2 Screen;
uniform float Count;
// Two lamps each: where, how far it reaches, colour, how bright.
uniform mat4 Lamp0;
uniform mat4 Lamp1;
uniform mat4 Lamp2;
uniform mat4 Lamp3;
uniform mat4 Lamp4;
uniform mat4 Lamp5;
uniform mat4 Lamp6;
uniform mat4 Lamp7;
// Two lamps each: the turn from the world to its ship, then where its light comes from and which picture is its.
uniform mat4 Turn0;
uniform mat4 Turn1;
uniform mat4 Turn2;
uniform mat4 Turn3;
uniform mat4 Turn4;
uniform mat4 Turn5;
uniform mat4 Turn6;
uniform mat4 Turn7;

in vec2 uv;

out vec4 fragColor;

vec3 place(vec2 to) {
    vec4 p = Back * vec4(vec3(to, texture(Depth, to).r) * 2.0 - 1.0, 1.0);
    return p.xyz / p.w;
}

const float SIDE = 64.0;
const float ACROSS = 8.0;

// How much of a lamp's light gets past its own hull to this place.
float seen(vec4 turn, vec4 eye, vec3 p, vec3 n) {
    if (eye.w < -0.5) {
        return 1.0;
    }
    vec3 v = p - eye.xyz;
    v += n * (0.12 + 0.02 * length(v));
    float d = max(length(v), 0.01);
    v += 2.0 * cross(turn.xyz, cross(turn.xyz, v) + turn.w * v);
    v /= abs(v.x) + abs(v.y) + abs(v.z);
    vec2 o = v.xz;
    if (v.y < 0.0) {
        o = (1.0 - abs(o.yx)) * vec2(o.x < 0.0 ? -1.0 : 1.0, o.y < 0.0 ? -1.0 : 1.0);
    }
    vec2 to = (o * 0.5 + 0.5) * SIDE - 0.5;
    vec2 cell = floor(to);
    vec2 f = to - cell;
    vec2 corner = vec2(mod(eye.w, ACROSS), floor(eye.w / ACROSS)) * SIDE;
    vec4 open;
    for (int i = 0; i < 4; i++) {
        vec2 each = clamp(cell + vec2(float(i & 1), float(i >> 1)), 0.0, SIDE - 1.0);
        open[i] = step(d, texelFetch(Shade, ivec2(corner + each), 0).r + 0.35 + 0.03 * d);
    }
    return mix(mix(open.x, open.y, f.x), mix(open.z, open.w, f.x), f.y);
}

// A flame is long, so it lights a little past the edge of what faces it, and nothing that is turned away.
vec3 lamp(vec4 at, vec4 tint, vec4 turn, vec4 eye, vec3 p, vec3 n) {
    vec3 to = at.xyz - p;
    float d = length(to);
    float near = max(0.0, 1.0 - d / max(at.w, 0.01));
    if (near <= 0.0) {
        return vec3(0.0);
    }
    return seen(turn, eye, p, n) * tint.rgb * tint.w * near * near * max(0.0, (dot(n, to / max(d, 0.01)) + 0.25) / 1.25) / (0.12 + d / max(at.w, 0.01) * 1.6);
}

vec3 two(mat4 m, mat4 t, vec3 p, vec3 n) {
    return lamp(m[0], m[1], t[0], t[1], p, n) + lamp(m[2], m[3], t[2], t[3], p, n);
}

void main() {
    if (texture(Depth, uv).r >= 1.0) {
        discard;
    }
    vec3 p = place(uv);
    vec2 one = 1.0 / Screen;
    vec3 r = place(uv + vec2(one.x, 0.0)) - p;
    vec3 l = p - place(uv - vec2(one.x, 0.0));
    vec3 u = place(uv + vec2(0.0, one.y)) - p;
    vec3 d = p - place(uv - vec2(0.0, one.y));
    vec3 n = normalize(cross(dot(r, r) < dot(l, l) ? r : l, dot(u, u) < dot(d, d) ? u : d) + 1e-9);
    n *= dot(n, p) > 0.0 ? -1.0 : 1.0;
    vec3 sum = two(Lamp0, Turn0, p, n);
    if (Count > 2.5) sum += two(Lamp1, Turn1, p, n);
    if (Count > 4.5) sum += two(Lamp2, Turn2, p, n);
    if (Count > 6.5) sum += two(Lamp3, Turn3, p, n);
    if (Count > 8.5) sum += two(Lamp4, Turn4, p, n);
    if (Count > 10.5) sum += two(Lamp5, Turn5, p, n);
    if (Count > 12.5) sum += two(Lamp6, Turn6, p, n);
    if (Count > 14.5) sum += two(Lamp7, Turn7, p, n);
    vec3 there = texture(Scene, uv).rgb;
    // However bright, what it falls on keeps its own shape.
    fragColor = vec4(0.55 * (1.0 - exp(-sum * (there * 1.3 + 0.03) / 0.55)), 1.0);
}
