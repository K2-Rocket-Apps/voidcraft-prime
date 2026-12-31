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

// One step of the depth buffer's 24 bits. Far off it is long: a metre and more at a thousand metres, where a pixel is
// less, so that two neighbours say nothing of how a surface lies.
const float STEP = 1.0 / 16777216.0;

in vec2 uv;

out vec4 fragColor;

vec3 place(vec2 at, float depth) {
    vec4 w = ToWorld * vec4(vec3(at, depth) * 2.0 - 1.0, 1.0);
    vec3 p = w.xyz / w.w - Center;
    return vec3(dot(p, AxisX), dot(p, AxisY), dot(p, AxisZ));
}

// How the depth runs along one screen axis, for one step of it: over a plane it is the same everywhere. One pixel a side
// while the depth is fine enough for it, else four, the further off the wider apart; from the side that runs flatter, so
// that an edge against the sky or against a nearer part of her never bends it, and from both where they agree.
float run(float depth, vec2 step, int taps) {
    float a = 0.0;
    float b = 0.0;
    for (int i = 1; i <= taps; i++) {
        a += float(i) * (texture(Depth, uv + step * float(i)).r - depth);
        b += float(i) * (depth - texture(Depth, uv - step * float(i)).r);
    }
    float n = float(taps);
    float all = n * (n + 1.0) * (2.0 * n + 1.0) / 6.0;
    a /= all;
    b /= all;
    if (taps > 1 && abs(a - b) < STEP * 0.75 + 0.35 * min(abs(a), abs(b))) {
        return 0.5 * (a + b);
    }
    return abs(a) < abs(b) ? a : b;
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
    // As near together as the depth can tell apart, and no nearer: one pixel by her side, a few from far off.
    float pixel = length(place(uv + vec2(Texel.x, 0.0), depth) - p);
    float coarse = length(place(uv, depth - STEP) - p) / pixel;
    float apart = clamp(floor(coarse * 2.0 + 0.5), 1.0, 6.0);
    int taps = coarse < 0.3 ? 1 : 4;
    vec2 across = vec2(Texel.x * apart, 0.0);
    vec2 above = vec2(0.0, Texel.y * apart);
    vec3 n = normalize(cross(place(uv + across, depth + run(depth, across, taps)) - p,
            place(uv + above, depth + run(depth, above, taps)) - p) + vec3(1e-7));
    n *= dot(n, v) < 0.0 ? -1.0 : 1.0;
    // She is built of blocks: a face within a few degrees of one of their six is that face.
    vec3 m = abs(n);
    float top = max(m.x, max(m.y, m.z));
    if (top > 0.93 && apart < 1.5) {
        n = sign(n) * step(vec3(top), m);
    }
    vec3 c = texture(Picture, uv).rgb;
    float far = smoothstep(1.2, 2.4, pixel);
    if (far > 0.0) {
        // Her blocks are smaller than the pixels: the mean of those about it, of her and no further off than she is.
        vec4 sum = vec4(c, 1.0);
        float reach = pixel * (6.0 + 2.0 * coarse);
        for (int i = 0; i < 8; i++) {
            float a = float(i) * 0.7853982;
            vec2 at = uv + vec2(cos(a), sin(a)) * Texel * 1.5;
            float d = texture(Depth, at).r;
            sum += vec4(texture(Picture, at).rgb, 1.0) * step(length(place(at, d) - p), reach);
        }
        c = mix(c, sum.rgb / sum.a, far);
    }
    // Minecraft bakes a fixed shade into each face; taken out, so that only the warp's light shapes her.
    // From far off a pixel holds several faces, and their shades in the measure they are seen.
    float baked = dot(n * n, vec3(0.6, n.y > 0.0 ? 1.0 : 0.5, 0.8));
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
        j = mix(j, 0.5, far);
        // Block by block, and more so from far off, where nothing else of a block is left to tell it from the next.
        float grain = mix(0.2, 0.55, smoothstep(0.15, 0.6, pixel)) * (1.0 - far);
        float f = 1.0 - abs(dot(n, v));
        float k = max(dot(n, normalize(vec3(0.4, 0.8, 0.45))), 0.0);
        float band = pow(0.5 + 0.5 * sin(w.z * 0.07 + Time * 9.0 + floor(p.x) * 0.2), 6.0);
        vec3 li = vec3(0.05, 0.062, 0.095) + Key * k
                + Side * (0.25 * abs(n.x) + 0.2 * max(-n.y, 0.0)) * (0.35 + 0.65 * band);
        // A little of the key from where she is watched, or her side away from the light is lost against space.
        li += Key * 0.22 * max(dot(n, v), 0.0);
        vec3 d = ShockAt * Unit - w;
        float q = max(length(d), 1e-3);
        li += Shock * max(dot(n, d / q) * 0.8 + 0.2, 0.0) / (1.0 + q * q * 0.00045);
        o = al * li * (1.0 + grain * (j - 0.5)) + Rim * f * f * f * 0.55;
        o = max(o, c * c * lamp * 0.8);
        o += vec3(1.6, 0.5, 1.4) * exp(-abs(p.z - Cut.x) * Unit * 0.12) * Cut.y;
    }
    fragColor = vec4(sqrt(max(o, vec3(0.0))), Amount);
}
