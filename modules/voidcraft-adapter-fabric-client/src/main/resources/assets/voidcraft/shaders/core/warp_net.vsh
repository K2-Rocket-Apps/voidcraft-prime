#version 150

// The Movie's strings (movie.js P.net), built in the shader from a fixed mesh of spokes and rings: Md 0 the drawn bow
// round her, 1 the net that catches her, 2 the wake she leaves. Position is (s along the string, angle round, side of
// the strip); UV0.x is 0 for a spoke, 1 for a ring. Each strip is turned to face the camera at a fixed angular width.
in vec3 Position;
in vec2 UV0;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 At;
uniform vec3 Bx;
uniform vec3 By;
uniform vec3 Bz;
uniform float Sc;
uniform float Q;
uniform float Md;
uniform float Ten;
uniform float Push;
uniform float Ga;
uniform float Width;

out float across;
out float depth;
out float glow;

float sst(float a, float b, float x) { float t = clamp((x - a) / (b - a), 0.0, 1.0); return t * t * (3.0 - 2.0 * t); }

vec3 F(float s, float an) {
    if (Md < 0.5) {
        float z = -2.6 + s * 14.6;
        z = z > 0.0 ? 12.0 * pow(z / 12.0, 1.0 + 1.5 * max(Ten, 0.0)) : z * (1.0 + 0.7 * Ten);
        float f = z > 0.0 ? mix(1.0, pow(clamp(1.0 - z / 12.0, 0.0, 1.0), 1.15), Ten) : 1.0 + Ten * 0.10 * z * z * 0.4;
        float w = Q > 0.0 ? exp(-Q * 1.7) * 0.42 * sin(z * 1.7 - Q * 24.0 + an * 3.0) * sst(-2.6, 0.0, z) * sst(12.0, 7.0, z) : 0.0;
        return vec3(cos(an) * (0.92 * f + w), sin(an) * (0.80 * f + w), z);
    }
    if (Md < 1.5) {
        float rr = 0.05 + s * 3.4;
        float b = Push * (0.55 + 0.45 / (1.0 + rr * rr * 1.6)) - rr * rr * (0.34 + 0.30 * exp(-max(Q, 0.0) * 1.6));
        float w = Q > 0.0 ? 0.26 * exp(-Q * 1.5) * sin(rr * 5.2 - Q * 19.0) * sst(0.0, 0.6, rr) : 0.0;
        return vec3(cos(an) * rr, sin(an) * rr, b + w);
    }
    float z = Q * 58.0 - s * (6.0 + Q * 40.0);
    return vec3(cos(an), sin(an), 0.0) * (0.05 + s * (0.5 + Q * 7.0)) + vec3(0.0, 0.0, min(z, 60.0));
}

vec3 wo(vec3 p) {
    return At + (Bx * p.x + By * p.y + Bz * p.z) * Sc;
}

void main() {
    float s = Position.x;
    float an = Position.y;
    float side = Position.z;
    float ring = UV0.x;
    vec3 p = F(s, an);
    vec3 p2 = ring < 0.5 ? F(s + 0.012, an) : F(s, an + 0.03);
    vec3 w = wo(p);
    vec3 tangent = wo(p2) - w;
    float d = length(w);
    w += normalize(cross(tangent, w) + 1e-5) * side * d * (ring < 0.5 ? 0.0052 : 0.0040) * (1.0 + 1.2 * exp(-abs(Q) * 4.0)) * Width;
    across = side;
    depth = p.z;
    float g = 1.0;
    if (Md < 0.5) {
        float rv = sst(-2.7, -1.1, Q) * 15.0;
        g = sst(rv, rv - 3.0, abs(p.z)) * (0.26 + 0.50 * Ten * Ten);
        if (Q > 0.0) {
            g = 0.95 * exp(-Q * 1.9) + 2.2 * exp(-abs(p.z - Q * 34.0) * 0.55) * exp(-Q * 1.2);
        }
        g *= sst(12.2, 10.0, p.z) * sst(-3.6, -1.6, p.z);
        if (ring > 0.5) {
            g *= 0.75;
        }
    } else if (Md < 1.5) {
        g = sst(-0.5, -0.05, Q) * exp(-max(Q, 0.0) * 1.5) * sst(1.0, 0.35, s) * (0.38 + 1.5 * exp(-abs(s * 3.4 - Q * 4.6) * 1.6))
                * (ring > 0.5 ? 1.25 : 0.55);
    } else {
        g = exp(-Q * 3.2) * sst(1.0, 0.1, s) * step(ring, 0.5);
    }
    glow = g * Ga;
    gl_Position = ProjMat * ModelViewMat * vec4(w, 1.0);
}
