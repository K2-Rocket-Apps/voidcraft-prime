#version 150

// The Movie's light on a warping ship (movie.js P.ship), as warp_hull lays it on the picture of her, but on her own
// faces: their true direction, their own texture and the shade of the blocks about them, so that it is as sharp at a
// thousand metres as beside her.
uniform sampler2D Sampler0;
uniform vec3 Center;
uniform vec3 AxisX;
uniform vec3 AxisY;
uniform vec3 AxisZ;
uniform float Unit;
uniform float Time;
uniform vec3 Key;
uniform vec3 Side;
uniform vec3 Rim;
uniform vec3 ShockAt;
uniform vec3 Shock;
// Where a hole's plane cuts her, metres ahead of her middle; how hot the cut is; and which side of it has gone, 1 what
// is ahead of it, -1 what is behind it, 0 when nothing cuts her.
uniform vec2 Cut;
uniform float Gone;

in vec3 from;
in vec3 facing;
in vec2 skin;
in vec4 shade;
in vec3 cell;

out vec4 fragColor;

void main() {
    vec3 p = from - Center;
    p = vec3(dot(p, AxisX), dot(p, AxisY), dot(p, AxisZ));
    if (Gone != 0.0 && (p.z - Cut.x) * Gone >= 0.0) {
        discard;
    }
    vec4 own = texture(Sampler0, skin);
    if (own.a < 0.4) {
        discard;
    }
    vec3 eye = vec3(dot(-Center, AxisX), dot(-Center, AxisY), dot(-Center, AxisZ));
    vec3 v = normalize(eye - p);
    vec3 n = normalize(vec3(dot(facing, AxisX), dot(facing, AxisY), dot(facing, AxisZ)));
    n *= dot(n, v) < 0.0 ? -1.0 : 1.0;
    vec3 c = own.rgb * shade.rgb;
    vec3 al = min(c * 1.3, vec3(1.0));
    al *= al;
    vec3 w = p * Unit;
    vec3 block = floor(cell);
    float j = fract(sin(dot(mod(block, 251.0) + 0.5, vec3(12.99, 78.23, 37.72))) * 43758.5);
    float f = 1.0 - abs(dot(n, v));
    float k = max(dot(n, normalize(vec3(0.4, 0.8, 0.45))), 0.0);
    float band = pow(0.5 + 0.5 * sin(w.z * 0.07 + Time * 9.0 + floor(p.x) * 0.2), 6.0);
    vec3 li = vec3(0.05, 0.062, 0.095) + Key * k
            + Side * (0.25 * abs(n.x) + 0.2 * max(-n.y, 0.0)) * (0.35 + 0.65 * band);
    li += Key * 0.22 * max(dot(n, v), 0.0);
    vec3 d = ShockAt * Unit - w;
    float q = max(length(d), 1e-3);
    li += Shock * max(dot(n, d / q) * 0.8 + 0.2, 0.0) / (1.0 + q * q * 0.00045);
    vec3 o = al * li * (0.84 + 0.32 * j) + Rim * f * f * f * 0.55;
    // Her lit windows and lamps shine by themselves.
    o = mix(o, own.rgb * own.rgb * 1.5, step(0.5, shade.a));
    o += vec3(1.6, 0.5, 1.4) * exp(-abs(p.z - Cut.x) * Unit * 0.12) * Cut.y;
    fragColor = vec4(sqrt(max(o, vec3(0.0))), 1.0);
}
