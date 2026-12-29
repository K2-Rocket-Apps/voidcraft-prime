#version 150

// ADR-0126 D6: sunlight on everything built of blocks in space.
//
// The space dimension has no sky light, and its lightmap lights every face alike, so a hull out in
// space showed no lit side and no shadowed side. This pass rebuilds each pixel's surface direction
// from the depth buffer and lights it from the star: faces toward the star warm and bright, faces
// away a deep cool shade, with a soft terminator between. The star's visible fraction comes from the
// sky (an eclipse dims it). It does nothing to the sky, fades out near the camera so the room you
// stand in keeps its own light, and fades out far away.

in vec2 texCoord;

uniform sampler2D Sampler0;   // the frame's colour
uniform sampler2D Sampler1;   // the frame's depth

uniform mat4 InverseProjection;
uniform vec3 SunView;         // toward the star, in view space
uniform vec3 SunColor;
uniform vec4 Params;          // visible fraction, near fade start, near fade end, far fade end
uniform vec2 ScreenSize;
uniform vec4 Skip;            // a warping hull's half size, and how much of her light is the warp's own
uniform vec3 SkipCenter;      // her middle, in view space
uniform vec3 SkipX;           // her axes, in view space
uniform vec3 SkipY;
uniform vec3 SkipZ;

out vec4 fragColor;

vec3 viewAt(vec2 uv) {
    float depth = texture(Sampler1, uv).r;
    vec4 clip = vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 view = InverseProjection * clip;
    return view.xyz / view.w;
}

void main() {
    vec4 colour = texture(Sampler0, texCoord);
    float depth = texture(Sampler1, texCoord).r;
    if (depth >= 0.99999) {
        fragColor = colour;
        return;
    }
    vec2 pixel = 1.0 / ScreenSize;
    vec3 p = viewAt(texCoord);
    vec3 right = viewAt(texCoord + vec2(pixel.x, 0.0));
    vec3 left = viewAt(texCoord - vec2(pixel.x, 0.0));
    vec3 up = viewAt(texCoord + vec2(0.0, pixel.y));
    vec3 down = viewAt(texCoord - vec2(0.0, pixel.y));
    // Of the two neighbours on each axis, take the one on the same surface: an edge must not bend a normal.
    vec3 dx = abs(right.z - p.z) < abs(p.z - left.z) ? right - p : p - left;
    vec3 dy = abs(up.z - p.z) < abs(p.z - down.z) ? up - p : p - down;
    vec3 n = normalize(cross(dx, dy));
    if (dot(n, -p) < 0.0) {
        n = -n;
    }

    float distance = length(p);
    float weight = smoothstep(Params.y, Params.z, distance) * (1.0 - smoothstep(Params.w * 0.7, Params.w, distance));
    if (Skip.w > 0.0) {
        vec3 o = p - SkipCenter;
        if (all(lessThan(abs(vec3(dot(o, SkipX), dot(o, SkipY), dot(o, SkipZ))), Skip.xyz))) {
            weight *= 1.0 - Skip.w;
        }
    }
    float facing = dot(n, normalize(SunView));
    float key = smoothstep(-0.06, 0.55, facing) * Params.x;
    vec3 shade = vec3(0.30, 0.34, 0.45);
    vec3 light = mix(shade, SunColor * 1.15, key);
    // Something already glowing (a lamp, a console, a beam) keeps its light.
    float glow = smoothstep(0.90, 1.0, max(colour.r, max(colour.g, colour.b))) * 0.65;
    vec3 lit = colour.rgb * light;
    fragColor = vec4(mix(colour.rgb, lit, weight * (1.0 - glow)), colour.a);
}
