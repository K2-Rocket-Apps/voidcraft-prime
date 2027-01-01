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
// 1: transwarp breaks the picture into tiles instead (movie.js P.bend, md 1); Bend.z is then how far they are thrown.
// 2: Riptide sends a ring of ripples out over it (md 2), Reach from the middle by now, bright on one side of each.
uniform float Tiles;
uniform float Reach;
uniform float Clock;
uniform float Corners;

in vec2 uv;

out vec4 fragColor;

bool room(vec2 at) {
    if (Aboard < 0.5) {
        return false;
    }
    float depth = texture(Depth, at).r;
    if (depth >= 0.999999) {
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

float chance(vec2 p) { return fract(sin(dot(p, vec2(12.99, 78.23))) * 43758.5); }

void main() {
    vec3 c = texture(Picture, uv).rgb;
    if (abs(Bend.z) > 0.0005 && !room(uv)) {
        vec2 v = (uv * 2.0 - 1.0) * vec2(Aspect, 1.0) - Bend.xy;
        if (Tiles > 1.5) {
            float d = length(v) + 1e-4;
            float ring = smoothstep(0.05, 0.4, d) * Bend.z * exp(-pow(d - Reach, 2.0) * 2.2);
            float at = d * 17.0 - Clock * 15.0;
            c = g(uv + v / d * sin(at) * ring / vec2(Aspect, 1.0) * 0.5, c) * (1.0 + clamp(cos(at) * ring, -1.0, 1.0) * 2.2);
        } else if (Tiles > 0.5) {
            vec2 tile = floor((uv * 2.0 - 1.0) * vec2(Aspect, 1.0) * 6.5);
            float d = length(v);
            vec2 o = (vec2(chance(tile), chance(tile + 31.0)) - 0.5) * Bend.z * exp(-d * d / (Reach * Reach))
                    * step(0.45, chance(tile + floor(Clock * 11.0)));
            c = g(uv + o / vec2(Aspect, 1.0) * 0.5, c);
        } else {
            vec2 o = v * Bend.z / vec2(Aspect, 1.0) * 0.5;
            // The Movie takes four copies, which run together in its small picture; across a whole screen they stand
            // apart as four ships. The same smear, its copies about seven pixels apart and each pixel's
            // shifted by a part of a step, so that no edge shows.
            vec2 size = vec2(textureSize(Picture, 0));
            int copies = int(clamp(ceil(length(o * size) / 7.0), 4.0, 18.0));
            float shift = chance(floor(gl_FragCoord.xy)) - 0.5;
            vec3 sum = vec3(0.0);
            float total = 0.0;
            for (int i = 0; i < copies; i++) {
                float along = clamp((float(i) + 0.5 + shift) / float(copies), 0.0, 1.0);
                float weight = mix(0.34, 0.18, along);
                sum += g(uv + o * along, c) * weight;
                total += weight;
            }
            c = sum / total;
        }
    }
    vec2 e = (uv - 0.5) * vec2(1.5, 1.35);
    c *= 1.0 - 0.62 * Corners * smoothstep(0.25, 1.15, length(e));
    fragColor = vec4(c, 1.0);
}
