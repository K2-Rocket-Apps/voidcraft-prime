#version 150

// The Movie's light on a warping ship (movie.js P.ship), laid on her real blocks after the world is drawn. Each pixel
// is put back where it stands from its depth; the ones inside her box are lit in her own frame (x right, y up, z her
// bow, metres scaled so one of her lengths is the Movie's 48): a key light over her shoulder, a side light running
// along her in bands under warp, a hot rim, and the flash of the snap or the net. Room 1 is the Movie's bridge instead
// (P.room): the light of the windows falling on the room about her crew, fading with distance from them.
uniform sampler2D Picture;
uniform sampler2D Depth;
uniform mat4 ToWorld;
uniform vec2 Texel;
uniform vec3 Center;
uniform vec3 AxisX;
uniform vec3 AxisY;
uniform vec3 AxisZ;
uniform vec3 Half;
uniform float Unit;
uniform float Time;
uniform float Amount;
uniform vec3 Key;
uniform vec3 Side;
uniform vec3 Rim;
uniform vec3 ShockAt;
uniform vec3 Shock;
uniform float Dark;
uniform float Room;
// Where a hole's plane cuts her, metres ahead of her middle, and how hot the cut is (movie.js pc).
uniform vec2 Cut;
uniform vec3 Sky;
uniform vec3 Flash;
// The viewscreens in the room, which shine by themselves.
uniform vec3 ScreenLow0;
uniform vec3 ScreenHigh0;
uniform vec3 ScreenLow1;
uniform vec3 ScreenHigh1;

in vec2 uv;

out vec4 fragColor;

vec3 place(vec2 at, float depth) {
    vec4 w = ToWorld * vec4(vec3(at, depth) * 2.0 - 1.0, 1.0);
    vec3 p = w.xyz / w.w - Center;
    return vec3(dot(p, AxisX), dot(p, AxisY), dot(p, AxisZ));
}

// The slope of the surface along one screen axis, from whichever neighbour lies nearer in depth, so that an edge
// against the sky never bends it.
vec3 slope(vec3 here, float depth, vec2 step) {
    float a = texture(Depth, uv + step).r;
    float b = texture(Depth, uv - step).r;
    return abs(a - depth) <= abs(b - depth) ? place(uv + step, a) - here : here - place(uv - step, b);
}

void main() {
    float depth = texture(Depth, uv).r;
    if (depth >= 0.999999) {
        discard;
    }
    vec3 p = place(uv, depth);
    if (any(greaterThan(abs(p), Half))) {
        discard;
    }
    if (Room > 0.5 && (all(greaterThan(p, ScreenLow0)) && all(lessThan(p, ScreenHigh0))
            || all(greaterThan(p, ScreenLow1)) && all(lessThan(p, ScreenHigh1)))) {
        discard;
    }
    vec3 eye = vec3(dot(-Center, AxisX), dot(-Center, AxisY), dot(-Center, AxisZ));
    vec3 v = normalize(eye - p);
    vec3 n = normalize(cross(slope(p, depth, vec2(Texel.x, 0.0)), slope(p, depth, vec2(0.0, Texel.y))) + vec3(1e-7));
    n *= dot(n, v) < 0.0 ? -1.0 : 1.0;
    // She is built of blocks: a face within a few degrees of one of their six is that face.
    vec3 m = abs(n);
    float top = max(m.x, max(m.y, m.z));
    if (top > 0.93) {
        n = sign(n) * step(vec3(top), m);
    }
    vec3 c = texture(Picture, uv).rgb;
    // Minecraft bakes a fixed shade into each face; taken out, so that only the warp's light shapes her.
    float baked = n.y > 0.5 ? 1.0 : n.y < -0.5 ? 0.5 : m.z > m.x ? 0.8 : 0.6;
    float lamp = smoothstep(0.88, 1.0, max(c.r, max(c.g, c.b)));
    vec3 o;
    if (Room > 0.5) {
        vec3 d = ShockAt - p;
        float q = length(d);
        float wl = max(dot(n, d / max(q, 1e-3)), 0.0) / (1.0 + q * q * 0.045);
        vec3 al = c * c / baked;
        o = c * c * Key + al * (Sky * wl * 3.2 + Flash * wl * 5.0);
    } else {
        // Her blocks' own colours, out of the dark that space draws them in, and a little up: the Movie paints each
        // block one flat colour, where these have seams and rivets that darken them from a distance.
        vec3 al = min(c * 1.3 / (baked * Dark), vec3(1.0));
        al *= al;
        vec3 w = p * Unit;
        float j = fract(sin(dot(floor(p) + 0.5, vec3(12.99, 78.23, 37.72))) * 43758.5);
        float f = 1.0 - abs(dot(n, v));
        float k = max(dot(n, normalize(vec3(0.4, 0.8, 0.45))), 0.0);
        float band = pow(0.5 + 0.5 * sin(w.z * 0.07 + Time * 9.0 + floor(p.x) * 0.2), 6.0);
        vec3 li = vec3(0.05, 0.062, 0.095) + Key * k
                + Side * (0.25 * abs(n.x) + 0.2 * max(-n.y, 0.0)) * (0.35 + 0.65 * band);
        vec3 d = ShockAt * Unit - w;
        float q = max(length(d), 1e-3);
        li += Shock * max(dot(n, d / q) * 0.8 + 0.2, 0.0) / (1.0 + q * q * 0.00045);
        o = al * li * (0.9 + 0.2 * j) + Rim * f * f * f * 0.55;
        o = max(o, c * c * lamp * 0.8);
        o += vec3(1.6, 0.5, 1.4) * exp(-abs(p.z - Cut.x) * Unit * 0.12) * Cut.y;
    }
    fragColor = vec4(sqrt(max(o, vec3(0.0))), Amount);
}
