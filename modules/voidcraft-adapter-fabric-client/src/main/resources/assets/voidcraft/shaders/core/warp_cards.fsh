#version 150

// Boreshot's light, seen from outside the ship: the square beam, the square fronts, the glares and the door. All of it is
// added to what is behind it (an alpha of 0 under a blend of one and one less alpha); only the door covers a little. The
// numbers are the prototype's.

in vec3 vP;
in vec2 vQ;

uniform int uKind;
uniform vec3 uB0;
uniform vec3 uB1;
uniform vec3 uEye;
uniform vec3 uCol;
uniform vec4 uA;         // how bright it is first, then what the kind makes of the rest
uniform vec4 uRowW;
uniform vec4 uDepth;
uniform int uSteps;      // samples through a box of light, 12 at most

out vec4 fragColor;

const vec3 WHITE = vec3(1.0);

float hash(ivec2 p, int s) {
    uint h = uint(p.x) * 0x8da6b343u ^ uint(p.y) * 0xd8163841u ^ uint(s) * 0xcb1ab31fu;
    h ^= h >> 15;
    h *= 0x2c1b3c6du;
    h ^= h >> 12;
    h *= 0x297a2d39u;
    h ^= h >> 15;
    return float(h & 255u) / 255.0;
}

vec3 shownAs(vec3 c) {
    return pow(clamp(c, 0.0, 1.0), vec3(1.0 / 2.2));
}

// uA: strength, how tight, tail (0 even, 1 bright at its head, below 0 round both ends), white core.
vec3 beam() {
    vec3 d = normalize(vP - uEye);
    vec3 iv = 1.0 / mix(d, vec3(1e-6), lessThan(abs(d), vec3(1e-6)));
    vec3 t0 = (uB0 - uEye) * iv;
    vec3 t1 = (uB1 - uEye) * iv;
    vec3 a = min(t0, t1);
    vec3 b = max(t0, t1);
    float tn = max(max(max(a.x, a.y), a.z), 0.0);
    float tf = min(min(b.x, b.y), b.z);
    if (tf <= tn) {
        return vec3(0.0);
    }
    vec3 m = (uB0 + uB1) * 0.5;
    vec3 h = (uB1 - uB0) * 0.5;
    float s = 0.0;
    float k = 0.0;
    int steps = clamp(uSteps, 1, 12);
    for (int i = 0; i < 12; i++) {
        if (i >= steps) {
            break;
        }
        vec3 p = (uEye + d * mix(tn, tf, (float(i) + 0.5) / float(steps)) - m) / h;
        float q = max(abs(p.x), abs(p.y));
        float zz = p.z * 0.5 + 0.5;
        float tail = uA.z < 0.0 ? smoothstep(0.0, 0.32, zz) * smoothstep(1.0, 0.68, zz)
                : mix(smoothstep(0.0, 0.14, zz) * smoothstep(1.0, 0.88, zz),
                        pow(clamp(zz, 0.0, 1.0), 2.2) * smoothstep(1.0, 0.93, zz), uA.z);
        tail *= tail;
        float w = smoothstep(1.0, 0.15, q);
        float e = exp(-q * uA.y) * w * w * 1.35 * tail;
        s += e;
        k += e * exp(-q * uA.y * 2.0);
    }
    float len = (tf - tn) / (h.x * 2.0) / 12.0;
    return (uCol * s + WHITE * k * uA.w) * (12.0 / float(steps)) * min(len, 0.6) * uA.x;
}

void main() {
    // The box is drawn by its far side, and everything past the far plane just before it.
    float w = dot(uRowW, vec4(vP - uEye, 1.0));
    float shown = w <= uDepth.z ? w : uDepth.z + (uDepth.w - uDepth.z) * (w - uDepth.z) / (w - 2.0 * uDepth.z + uDepth.w);
    gl_FragDepth = clamp((uDepth.x + uDepth.y / max(shown, 0.001)) * 0.5 + 0.5, 0.0, 1.0);
    vec3 c = vec3(0.0);
    float cover = 0.0;
    if (uKind == 0) {
        c = beam();
    } else if (uKind == 1) {
        // Strength, thickness, chips, block size: a soft front with cubes of light in it, never a drawn line.
        vec2 g = (floor(vQ / uA.w) + 0.5) * uA.w;
        float q = max(abs(vQ.x), abs(vQ.y));
        float qb = max(abs(g.x), abs(g.y));
        float r = hash(ivec2(floor(vQ / uA.w)), 7);
        float r2 = hash(ivec2(floor(vQ / uA.w * 0.2 + 40.0)), 9);
        float r3 = hash(ivec2(floor(vQ / uA.w * 0.5 + 40.0)), 11);
        float d = (q - 0.80) / uA.y;
        float ring = exp(-d * d * (d > 0.0 ? 9.0 : 0.8));
        float db = (qb - 0.80) / uA.y;
        float chip = exp(-db * db * (db > 0.0 ? 3.0 : 0.25)) * step(0.72, r) * r;
        c = (uCol * ring * (0.12 + r2 * r3) * 0.8 + mix(uCol, WHITE, 0.3) * chip * uA.z) * uA.x
                * smoothstep(1.0, 0.93, q);
        fragColor = vec4(shownAs(c / (1.0 + c * 0.5)) * smoothstep(0.0, 0.05, max(c.r, c.g)), 0.0);
        return;
    } else if (uKind == 2) {
        // Strength, squareness, tightness: soft light, square at its heart. It has no hard rim.
        float far = length(vQ);
        float q = mix(far, max(abs(vQ.x), abs(vQ.y)), uA.y * exp(-far * 4.0));
        float win = 1.0 - smoothstep(0.0, 1.0, far);
        float g = (exp(-q * uA.z) * 0.6 + 0.8 * exp(-q * uA.z * 3.5)) * win * win * uA.x;
        fragColor = vec4(min(pow(uCol, vec3(0.6 + 0.9 * far)) * g, WHITE), 0.0);
        return;
    } else {
        // Strength, rim, nothing, turn. Seen into: square courses run away to a white heart, so it is a way down a bore
        // and not a lit panel.
        float q = max(abs(vQ.x), abs(vQ.y));
        float px = fwidth(q);
        float inside = smoothstep(0.62 + px, 0.62 - px, q);
        float ed = abs(q - 0.62);
        float z = log(0.62 / max(q, 0.012)) * 3.2 + uA.w * 1.4;
        float fz = fract(z);
        float sd = abs(vQ.x) > abs(vQ.y) ? vQ.y / max(q, 1e-5) : vQ.x / max(q, 1e-5);
        float br = hash(ivec2(int(floor(sd * 4.0 + 4.0)), int(floor(z)) + 64), 5);
        float heart = exp(-q * 4.2);
        float course = smoothstep(0.0, 0.10 + px * 4.0, fz) * smoothstep(1.0, 0.90 - px * 4.0, fz)
                * smoothstep(0.02, 0.35, q);
        c = (mix(uCol * uCol, uCol, heart) * (0.30 + 1.3 * heart + 0.35 * course * br) + WHITE * exp(-q * 9.0) * 1.6)
                * inside * uA.x;
        c += mix(uCol, WHITE, 0.5) * (smoothstep(px * 1.8 + 0.006, 0.0, ed)
                + 0.35 * exp(-ed * 26.0) * smoothstep(1.0, 0.75, q)) * uA.y;
        cover = inside * clamp(uA.x * 2.0, 0.0, 0.92);
    }
    float l = max(c.r, max(c.g, c.b));
    c = c / (1.0 + l * 0.55);
    fragColor = vec4(shownAs(c) * smoothstep(0.0, 0.004, l), cover);
}
