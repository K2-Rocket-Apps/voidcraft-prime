#version 150

// ADR-0126 D4: a planet or moon as an oriented cube, the Voidcraft look. Everything is worked out
// per pixel from a ray, in the body's own frame, where the body is a cube of half-extent HalfExtent
// one unit from the camera: the server tells the client a direction and an apparent size, never a
// distance, and those two are all this needs.
//
// The pixel's colour is built in layers, front to back as the ray meets them: a ring in front, the
// atmosphere's glow, clouds, and the lit surface. The output is premultiplied, so a planet hides
// the stars behind it and its thin outer glow only tints them.

in vec3 worldRay;

uniform sampler2D Sampler0;

uniform mat4 WorldToBody;
uniform vec3 BodyCentre;
uniform float HalfExtent;
uniform vec4 SunDir;          // xyz: from the body to its star, world axes; w: 1 when there is one
uniform vec3 SunColor;        // the star's light, already dimmed by any eclipse of it
uniform vec4 Atmosphere;      // rgb, density 0..1
uniform float AtmosphereReach;// the atmosphere's top, as a fraction of the half-extent above the surface
uniform vec2 Clouds;          // cover 0..1, the cloud deck's own turn in radians
uniform vec4 Ring;            // inner and outer edge in half-extents, 1 when there is a ring, unused
uniform vec3 RingColor;
uniform vec4 Texel;           // atlas width, height, 1 to sample whole texels, unused
uniform vec4 DayNight;       // the night side's light, the terminator's start and end (cosines), 1 for full detail
uniform float Opacity;

out vec4 fragColor;

const float BIG = 1.0e9;

vec2 boxHits(vec3 origin, vec3 dir, float extent) {
    vec3 inv = 1.0 / dir;
    vec3 a = (-extent - origin) * inv;
    vec3 b = (extent - origin) * inv;
    vec3 lo = min(a, b);
    vec3 hi = max(a, b);
    return vec2(max(max(lo.x, lo.y), lo.z), min(min(hi.x, hi.y), hi.z));
}

float maxAbs(vec3 p) {
    vec3 q = abs(p);
    return max(q.x, max(q.y, q.z));
}

// The least Chebyshev distance from the cube's centre that the ray reaches between t0 and t1. The
// distance along a line is piecewise linear and convex, so the least value is at an end of the
// interval or where two of its coordinates' magnitudes cross.
float closestBoxDistance(vec3 o, vec3 d, float t0, float t1, out float tAt) {
    float best = maxAbs(o + d * t0);
    tAt = t0;
    float e = maxAbs(o + d * t1);
    if (e < best) { best = e; tAt = t1; }
    for (int i = 0; i < 3; i++) {
        for (int j = i + 1; j < 3; j++) {
            float den1 = d[i] - d[j];
            if (abs(den1) > 1.0e-6) {
                float t = clamp((o[j] - o[i]) / den1, t0, t1);
                float v = maxAbs(o + d * t);
                if (v < best) { best = v; tAt = t; }
            }
            float den2 = d[i] + d[j];
            if (abs(den2) > 1.0e-6) {
                float t = clamp(-(o[i] + o[j]) / den2, t0, t1);
                float v = maxAbs(o + d * t);
                if (v < best) { best = v; tAt = t; }
            }
        }
    }
    return best;
}

float hash3(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.x + p.y) * p.z);
}

// Which face a point on the cube is on, and where on it, in the layout CelestialTextures paints.
// Smooth value noise, so clouds form banks and swirls rather than static.
float valueNoise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = mix(hash3(i), hash3(i + vec3(1.0, 0.0, 0.0)), f.x);
    float b = mix(hash3(i + vec3(0.0, 1.0, 0.0)), hash3(i + vec3(1.0, 1.0, 0.0)), f.x);
    float c = mix(hash3(i + vec3(0.0, 0.0, 1.0)), hash3(i + vec3(1.0, 0.0, 1.0)), f.x);
    float e = mix(hash3(i + vec3(0.0, 1.0, 1.0)), hash3(i + vec3(1.0, 1.0, 1.0)), f.x);
    return mix(mix(a, b, f.y), mix(c, e, f.y), f.z);
}

// The cloud deck at a point of the deck's own frame (already snapped to the surface's pixel grid and turned by the
// deck's drift): banks of cloud stretched along the turn.
float cloudCover(vec3 cell, float cover) {
    vec3 stretched = vec3(cell.x * 2.2, cell.y * 5.5, cell.z * 2.2);
    float n = valueNoise(stretched + 3.1) * 0.55 + valueNoise(stretched * 2.3 + 17.0) * 0.3
            + valueNoise(stretched * 5.1 + 41.0) * 0.15;
    return smoothstep(1.0 - cover - 0.05, 1.0 - cover + 0.05, n * (0.75 + 0.5 * cover));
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

vec3 faceNormal(vec3 p) {
    vec3 q = abs(p);
    if (q.x >= q.y && q.x >= q.z) return vec3(sign(p.x), 0.0, 0.0);
    if (q.y >= q.z) return vec3(0.0, sign(p.y), 0.0);
    return vec3(0.0, 0.0, sign(p.z));
}

// The light a lit point receives: a terminator as wide as the atmosphere makes it, and the night side's own light
// (starlight, and the light of nearer bodies, which the sky does not trace) so a night side reads as a dark shape
// against black space, never a hole in it. Both come from the body's data (Issue #40: DayNightLook).
float lightAt(vec3 normal, vec3 light) {
    float facing = dot(normal, light);
    float lit = smoothstep(DayNight.y, DayNight.z, facing);
    // Full day is 1.075 whatever the night side keeps (the default keeps 0.075, so the default is what it always was).
    return DayNight.x + (1.075 - DayNight.x) * lit;
}

// The atmosphere's colour where the sun stands at `sunDot` over the point: day, sunset, night.
vec3 airColour(float sunDot) {
    vec3 day = Atmosphere.rgb;
    vec3 sunset = mix(Atmosphere.rgb, vec3(1.0, 0.42, 0.14), 0.72);
    vec3 night = Atmosphere.rgb * 0.05;
    vec3 c = mix(sunset, day, smoothstep(0.02, 0.38, sunDot));
    return mix(night, c, smoothstep(-0.28, 0.04, sunDot));
}

void main() {
    float h = HalfExtent;
    vec3 rayW = normalize(worldRay);
    vec3 o = (WorldToBody * vec4(-BodyCentre, 0.0)).xyz;
    vec3 d = normalize((WorldToBody * vec4(rayW, 0.0)).xyz);
    vec3 light = SunDir.w > 0.5 ? normalize((WorldToBody * vec4(SunDir.xyz, 0.0)).xyz) : vec3(0.0, 1.0, 0.0);
    float hasLight = SunDir.w;
    bool full = DayNight.w > 0.5;   // FULL detail: grain, the cloud deck and the ring's bands (BodyDetail)

    float reach = 1.0 + AtmosphereReach;
    vec2 surface = boxHits(o, d, h);
    bool insideSurface = maxAbs(o) < h;
    bool hitsSurface = !insideSurface && surface.x <= surface.y && surface.x > 0.0;
    vec2 air = boxHits(o, d, h * reach);
    bool insideAir = maxAbs(o) < h * reach;

    if (insideSurface) {
        // Below the cloud deck: there is no surface to stand on (Issues #39 and #41), so say so plainly with an
        // overcast fill rather than draw the inside of a cube.
        vec3 overcast = mix(vec3(0.04), Atmosphere.rgb * 0.35, Atmosphere.a);
        fragColor = vec4(overcast, 1.0) * Opacity;
        return;
    }

    vec4 colour = vec4(0.0);   // premultiplied, accumulated front to back

    // A ring in front of everything else.
    float tRing = BIG;
    vec4 ring = vec4(0.0);
    if (Ring.z > 0.5 && abs(d.y) > 1.0e-5) {
        float t = -o.y / d.y;
        if (t > 0.0) {
            vec3 at = o + d * t;
            float r = length(at.xz) / h;
            if (r > Ring.x && r < Ring.y) {
                float band = full ? hash3(vec3(floor(r * 28.0), 3.0, 7.0)) : 0.5;
                float gap = full ? step(0.12, band) : 1.0;
                float edge = smoothstep(Ring.x, Ring.x + 0.05, r) * (1.0 - smoothstep(Ring.y - 0.08, Ring.y, r));
                float alpha = (0.35 + 0.5 * band) * gap * edge;
                // The planet's shadow across the ring, cast from the star.
                vec2 shadowHit = boxHits(at, light, h);
                float shade = hasLight > 0.5 && shadowHit.x <= shadowHit.y && shadowHit.y > 0.0 ? 0.12 : 1.0;
                float lit = hasLight > 0.5 ? (0.25 + 0.75 * abs(light.y) + 0.3) * shade : 0.6;
                vec3 c = RingColor * (0.75 + 0.5 * band) * lit * SunColor;
                ring = vec4(c * alpha, alpha);
                tRing = t;
            }
        }
    }

    float tSurface = hitsSurface ? surface.x : BIG;
    if (tRing < tSurface) {
        colour = ring;
    }

    // The atmosphere: how close to the surface the ray passes, between where it enters the air (or the camera,
    // inside it) and where it meets the ground or leaves the air.
    if (Atmosphere.a > 0.0 && AtmosphereReach > 0.0 && (insideAir || (air.x <= air.y && air.y > 0.0))) {
        float t0 = insideAir ? 0.0 : max(air.x, 0.0);
        float t1 = hitsSurface ? surface.x : air.y;
        float tClosest;
        float closest = closestBoxDistance(o, d, t0, t1, tClosest);
        float height = clamp((closest / h - 1.0) / AtmosphereReach, 0.0, 1.0);
        vec3 at = o + d * tClosest;
        float sunDot = hasLight > 0.5 ? dot(normalize(at), light) : 1.0;
        float thickness;
        if (insideAir) {
            // From inside the air, the haze is the air the ray crosses: its length to the ground, or out of the air,
            // against the air's own depth. Straight down from high up is nearly clear, toward the horizon it thickens
            // to a glow, and straight up from high up the sky is already nearly space.
            float path = (hitsSurface ? surface.x : air.y) / (h * AtmosphereReach);
            thickness = 1.0 - exp(-0.9 * path);
            sunDot = hasLight > 0.5 ? dot(normalize(o), light) : 1.0;
        } else if (hitsSurface) {
            // Over the ground the haze thickens toward the limb.
            vec3 n = normalize(o + d * surface.x);
            thickness = pow(1.0 - clamp(dot(n, -d), 0.0, 1.0), 1.8) * 1.05 + 0.10;
        } else {
            // Beyond the ground the air is a glowing limb: brightest where the ray grazes the surface, fading out to
            // the air's top, so a planet with air reads as a ball with a halo rather than a bare cube.
            thickness = pow(1.0 - height, 1.7) * 1.35;
        }
        vec3 tint = airColour(sunDot) * SunColor;
        // Light scattered forward when looking through the air toward the star: the ring of fire of an eclipse.
        float forward = hasLight > 0.5 ? pow(max(dot(d, light), 0.0), 10.0) : 0.0;
        tint += vec3(1.0, 0.55, 0.25) * forward * 0.9 * (1.0 - smoothstep(0.0, 0.25, sunDot));
        float alpha = clamp(thickness * Atmosphere.a * mix(0.25, 1.0, smoothstep(-0.3, 0.1, sunDot) + forward), 0.0,
                0.95);
        if (insideAir && !hitsSurface) {
            alpha = clamp(Atmosphere.a * thickness * smoothstep(-0.3, 0.15, sunDot), 0.0, 0.92);
        }
        colour += (1.0 - colour.a) * vec4(tint * alpha, alpha);
    }

    if (hitsSurface) {
        vec3 p = o + d * surface.x;
        vec4 texel = texture(Sampler0, atlasUv(p, h));
        vec3 fn = faceNormal(p);
        // Mostly the face's own normal, so each face of the cube is lit as a face and the cube reads as a solid block
        // rather than a flat card; a little of the sphere's keeps the terminator from being a hard line along an edge.
        vec3 n = normalize(mix(fn, normalize(p), 0.35));
        float lit = hasLight > 0.5 ? lightAt(n, light) : 1.0;
        // The cube's edges, shaded a little, as a Minecraft block's are: what shows its depth face-on.
        vec3 pa = abs(p) / h;
        float toEdge = 1.0 - max(min(pa.x, pa.y), min(max(pa.x, pa.y), pa.z));
        float bevel = mix(0.72, 1.0, smoothstep(0.0, 0.07, toEdge));
        // A faint per-pixel grain at four times the map's resolution, so a near face is not flat.
        float grain = full ? 0.94 + 0.12 * hash3(floor(p / h * Texel.x * 0.666) + 0.5) : 1.0;
        vec3 ground = texel.rgb * grain * lit * bevel * SunColor + texel.rgb * texel.a * 1.4;

        if (Clouds.x > 0.0 && !full) {
            // Too small on screen to show a bank's edge: the deck as an even veil over the surface.
            vec3 veilColour = mix(vec3(0.94, 0.95, 0.97), mix(Atmosphere.rgb, vec3(1.0), 0.45),
                    smoothstep(0.6, 0.95, Clouds.x));
            float veil = hasLight > 0.5 ? lightAt(n, light) : 1.0;
            ground = mix(ground, veilColour * veil * SunColor, Clouds.x * 0.62);
        } else if (Clouds.x > 0.0) {
            float c = cos(Clouds.y);
            float s = sin(Clouds.y);
            // Snap to the face's own grid first (cells of two map texels), then turn into the deck's frame: the
            // cloud pixels stay square on the face and the deck drifts across them rather than its grid turning.
            float cells = Texel.x / 12.0;
            // Only the two axes in the face are snapped: the third is the face's own +-1, which a float sits either
            // side of from pixel to pixel, and snapping it too would speckle every cloud bank's edge.
            vec3 onFace = faceNormal(p);
            vec3 g = (floor(p / h * cells) + 0.5) / cells;
            g = mix(g, onFace, abs(onFace));
            vec3 q = vec3(c * g.x - s * g.z, g.y, s * g.x + c * g.z);
            float cover = cloudCover(q, Clouds.x);
            float cloudLit = (hasLight > 0.5 ? lightAt(n, light) : 1.0) * bevel;
            if (hasLight > 0.5) {
                // The deck's shadow: the cloud a little toward the star from this point darkens the ground under it, so
                // the deck reads as floating above the surface.
                vec3 toward = (g - light * 0.05) * cells;
                vec3 sg = (floor(toward) + 0.5) / cells;
                sg = mix(sg, onFace, abs(onFace));
                vec3 sq = vec3(c * sg.x - s * sg.z, sg.y, s * sg.x + c * sg.z);
                ground *= 1.0 - 0.45 * cloudCover(sq, Clouds.x) * (1.0 - cover);
            }
            // Thick decks (Venus) take the atmosphere's tint; thin ones are white.
            vec3 deck = mix(vec3(0.94, 0.95, 0.97), mix(Atmosphere.rgb, vec3(1.0), 0.45), smoothstep(0.6, 0.95, Clouds.x));
            float shade = 0.82 + 0.18 * valueNoise(q * 18.0);
            ground = mix(ground, deck * shade * cloudLit * SunColor, cover * 0.94);
        }
        colour += (1.0 - colour.a) * vec4(ground, 1.0);
    }

    if (colour.a <= 0.002) {
        discard;
    }
    fragColor = colour * Opacity;
}
