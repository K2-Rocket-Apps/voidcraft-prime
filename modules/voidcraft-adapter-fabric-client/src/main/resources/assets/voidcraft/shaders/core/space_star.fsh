#version 150

// ADR-0126 D4: a star as a cube of light. The same ray-and-cube frame as space_body; brightness comes
// from how close the ray passes to the cube's centre in Chebyshev distance, so the core is a square of
// white heat that softens through the star's colour into a corona, and a wide, faint glare surrounds
// it at any distance. Drawn additively: a star only adds light.

in vec3 worldRay;

uniform sampler2D Sampler0;

uniform mat4 WorldToBody;
uniform vec3 BodyCentre;
uniform float HalfExtent;
uniform vec3 CoreColor;
uniform vec4 CoronaColor;   // rgb, reach in half-extents beyond the surface
uniform vec2 Glare;         // strength, the smallest glare radius in radians
uniform vec4 Texel;           // atlas width, height, 1 to sample whole texels, the drawn square's reach in radians
uniform float Opacity;

out vec4 fragColor;

float maxAbs(vec3 p) {
    vec3 q = abs(p);
    return max(q.x, max(q.y, q.z));
}

// The middle of three magnitudes: on a face, how far toward the face's edge a point is.
float secondLargest(vec3 q) {
    return max(min(q.x, q.y), min(max(q.x, q.y), q.z));
}

vec2 boxHits(vec3 origin, vec3 dir, float extent) {
    vec3 inv = 1.0 / dir;
    vec3 a = (-extent - origin) * inv;
    vec3 b = (extent - origin) * inv;
    vec3 lo = min(a, b);
    vec3 hi = max(a, b);
    return vec2(max(max(lo.x, lo.y), lo.z), min(min(hi.x, hi.y), hi.z));
}

float closestBoxDistance(vec3 o, vec3 d, float t0, float t1) {
    float best = min(maxAbs(o + d * t0), maxAbs(o + d * t1));
    for (int i = 0; i < 3; i++) {
        for (int j = i + 1; j < 3; j++) {
            float den1 = d[i] - d[j];
            if (abs(den1) > 1.0e-6) {
                best = min(best, maxAbs(o + d * clamp((o[j] - o[i]) / den1, t0, t1)));
            }
            float den2 = d[i] + d[j];
            if (abs(den2) > 1.0e-6) {
                best = min(best, maxAbs(o + d * clamp(-(o[i] + o[j]) / den2, t0, t1)));
            }
        }
    }
    return best;
}

vec2 atlasUv(vec3 p, float extent) {
    vec3 q = abs(p);
    int face;
    vec2 ab;
    if (q.x >= q.y && q.x >= q.z) {
        face = p.x > 0.0 ? 0 : 1;
        ab = vec2(p.z, p.y);
    } else if (q.y >= q.z) {
        face = p.y > 0.0 ? 2 : 3;
        ab = vec2(p.x, p.z);
    } else {
        face = p.z > 0.0 ? 4 : 5;
        ab = vec2(p.x, p.y);
    }
    vec2 uv = clamp(ab / extent * 0.5 + 0.5, 0.0005, 0.9995);
    float column = float(face - (face / 3) * 3);
    float row = float(face / 3);
    vec2 atlas = vec2((column + uv.x) / 3.0, (row + 1.0 - uv.y) / 2.0);
    if (Texel.z > 0.5) {
        atlas = (floor(atlas * Texel.xy) + 0.5) / Texel.xy;
    }
    return atlas;
}

void main() {
    float h = HalfExtent;
    vec3 rayW = normalize(worldRay);
    vec3 o = (WorldToBody * vec4(-BodyCentre, 0.0)).xyz;
    vec3 d = normalize((WorldToBody * vec4(rayW, 0.0)).xyz);

    float far = length(o) * 4.0 + h * 8.0;
    float closest = closestBoxDistance(o, d, 0.0, far) / h;

    vec3 light = vec3(0.0);
    float alpha = 0.0;
    vec2 hit = boxHits(o, d, h);
    if (hit.x <= hit.y && hit.y > 0.0) {
        // The photosphere: the face's granulation, brightening to white toward the cube's heart.
        vec3 p = o + d * max(hit.x, 0.0);
        // Only the very heart goes white, and the face darkens toward its edges (limb darkening), so the face keeps
        // its granulation and its cube shape instead of blowing out to a flat white square.
        vec3 granules = texture(Sampler0, atlasUv(p, h)).rgb;
        float core = 1.0 - clamp(closest, 0.0, 1.0);
        float edgeOf = maxAbs(p) > 0.0 ? 1.0 - smoothstep(0.55, 1.0, secondLargest(abs(p)) / h) : 1.0;
        light = mix(granules * CoreColor, vec3(1.0), smoothstep(0.55, 1.0, core) * 0.55) * (0.78 + 0.22 * edgeOf);
        alpha = 1.0;
    } else {
        // The corona: a falloff with angle from the star's centre, so it is round whatever way the cube is turned,
        // in the star's own colours. It starts at the cube's inscribed size, inside its corners.
        float apparent = atan(h);
        float fromCentre = acos(clamp(dot(rayW, normalize(BodyCentre)), -1.0, 1.0));
        float beyond = max(fromCentre / max(apparent, 1.0e-6) - 1.0, 0.0);
        float corona = exp(-beyond / max(CoronaColor.a, 0.02) * 2.2);
        light = CoronaColor.rgb * corona * 0.95 + CoreColor * corona * corona * 0.6;
        alpha = corona;
    }

    // Glare: a soft halo by angle from the star's centre, never smaller than a few pixels, so a star far off is
    // still a bright point with a glow and not a sub-pixel speck.
    float angle = acos(clamp(dot(rayW, normalize(BodyCentre)), -1.0, 1.0));
    // Two layers: a bright near halo about the star's own size, and a wide faint bloom a few times larger.
    float size = max(atan(h), Glare.y);
    float near = size * size / (angle * angle + size * size * 0.35);
    float wide = exp(-angle / (size * 4.5));
    // Fade every layer to nothing before the edge of the square it is drawn on (Texel.w, its reach in radians),
    // so no edge of that square ever shows.
    float edge = 1.0 - smoothstep(Texel.w * 0.55, Texel.w * 0.95, angle);
    light += mix(CoronaColor.rgb, CoreColor, 0.55) * Glare.x * (near * 0.55 + wide * 0.35);
    light *= edge;

    vec3 colour = light * Opacity;
    if (max(colour.r, max(colour.g, colour.b)) < 0.002) {
        discard;
    }
    fragColor = vec4(colour, 1.0);
}
