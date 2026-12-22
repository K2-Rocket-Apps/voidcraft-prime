#version 150

// Boreshot's cage of blocks, seen from outside the ship (Issue #43, ADR-0171 Amendment 8).
//
// One static buffer of cubes. Where a cube is, how it is turned and how hot it is are all worked out here, from its own
// number and the clock: nothing is uploaded for a frame but the uniforms. Everything is in the ship's frame: +z is her
// bow, +y her top, and uSize half her beam, height and length. The numbers are the prototype's.

in vec3 Position;        // the corner, -1 to 1
in vec2 UV0;             // the cube's number, and which of its faces this is

uniform float uT;        // seconds since the shot, negative before it
uniform float uBuild;    // how much of the cage is assembled
uniform float uLock;     // how many of the three beats have locked
uniform float uArr;      // 0 for a departure, 1 for an arrival
uniform float uCalm;     // 1 with reduced motion
uniform float uEmg;      // 1 in an emergency: crooked blocks and holes
uniform float uFade;
uniform vec3 uSize;
uniform vec3 uEye;
uniform vec4 uRowX;      // a point less the eye, to clip space, row by row
uniform vec4 uRowY;
uniform vec4 uRowW;
uniform vec4 uDepth;     // the depth of a distance, where far things begin to be drawn nearer, and how near

out vec3 vP;
out vec3 vN;
out vec3 vF;             // where on its face, -1 to 1
out vec3 vFs;            // the block's half sizes
out float vHeat;
flat out vec2 vId;
out float vLamp;

const int PER = 128;     // blocks to a collar
const int RINGS = 11;    // collars; what is left over is grit

uint hash(int a, int b) {
    uint h = uint(a) * 0x8da6b343u ^ uint(b) * 0xd8163841u;
    h ^= h >> 15;
    h *= 0x2c1b3c6du;
    h ^= h >> 12;
    h *= 0x297a2d39u;
    h ^= h >> 15;
    return h;
}

float part(uint h, int s) {
    return float((h >> s) & 255u) / 255.0;
}

float out3(float x) {
    x = 1.0 - clamp(x, 0.0, 1.0);
    return 1.0 - x * x * x;
}

float collar(int c) {
    float f = float(c);
    return uSize.z * (uArr < 0.5
            ? (c < 3 ? -1.06 + f * 1.06 : 1.06 + (f - 2.0) * 0.55 + (f - 2.0) * (f - 2.0) * 0.115)
            : (-4.3 + f * 0.36));
}

vec2 turned(vec2 p, float angle) {
    float c = cos(angle);
    float s = sin(angle);
    return vec2(c * p.x - s * p.y, s * p.x + c * p.y);
}

vec3 about(vec3 axis, vec3 v, float angle) {
    float c = cos(angle);
    float s = sin(angle);
    return v * c + cross(axis, v) * s + axis * dot(axis, v) * (1.0 - c);
}

void main() {
    int id = int(UV0.x + 0.5);
    int face = int(UV0.y + 0.5);
    int c = id / PER;
    int n = id % PER;
    uint h = hash(id, 1);
    uint h2 = hash(id, 2);
    uint h3 = hash(id, 3);
    bool loose = c >= RINGS;
    float s = uSize.x * 0.215;
    float R = s * 7.5;
    float alive = 1.0;
    int layer = n / 60;
    int k = n % 60;
    int side = k / 15;
    int i = k % 15;
    if (n >= 120) {
        layer = 2;
        side = n & 3;
        i = int(h & 15u) % 15;
    }
    float along = (float(i) - 7.0) * s + s * 0.5;
    float rad = R + s * (0.5 + float(layer));
    vec3 sz = vec3(s * 0.47);
    sz.z *= 1.0 + float((h >> 4) & 3u) * 0.5;
    rad += s * float((h >> 9) & 3u) * 0.25;
    if (!loose) {
        sz *= 0.78 + 0.24 * part(h3, 16);
        if (part(h2, 26) < 0.10 && uArr < 0.5 && c > 1) {
            alive = 0.0;
        }
    }
    if (layer == 1) {
        if (part(h, 12) > 0.38) {
            alive = 0.0;
        }
        rad -= s * 0.1;
        sz.z *= 0.8;
    }
    if (layer == 2) {
        sz *= 0.5;
        rad += s * 1.1;
    }
    if (uArr > 0.5 && c >= 8 && !loose) {
        alive = 0.0;
    }
    vec3 p = vec3(rad, along, collar(c) + (float((h >> 14) & 3u) - 1.5) * s * 0.22);
    if (uEmg > 0.5) {
        p += (vec3(part(h2, 0), part(h2, 8), part(h2, 16)) - 0.5) * s * vec3(1.6, 0.8, 3.0);
        if (part(h3, 24) < 0.24) {
            alive = 0.0;
        }
    }
    if (loose) {
        p = vec3((part(h2, 0) - 0.5) * 2.0, (part(h2, 8) - 0.5) * 2.0, 0.0);
        float widest = max(abs(p.x), abs(p.y));
        p.xy *= R * (0.35 + 0.8 * part(h2, 16)) / max(widest, 0.2);
        p.z = uSize.z * (uArr < 0.5 ? mix(-1.2, 3.2, part(h2, 24)) : mix(0.6, 1.3, part(h2, 24)));
        float g = part(h3, 0);
        sz = vec3(s) * (0.05 + 0.30 * g * g * g) * vec3(1.0, 1.0, 1.0 + part(h3, 8));
    } else {
        p.xy = turned(p.xy, float(side) * 1.5707963);
        if ((side & 1) == 1) {
            sz = sz.yxz;
        }
    }
    // Assembly: out of the dark, from far off the axis, astern first.
    float order = loose ? 0.0 : (0.60 * float(c) / float(RINGS) + 0.34 * part(h, 20));
    float b = out3((uBuild - order) / 0.07);
    vec3 from = vec3(p.xy * (2.0 + 1.4 * part(h2, 4)), p.z - uSize.z * (0.25 + 0.5 * part(h2, 12)));
    float angle = (1.0 - b) * (1.5 + 3.0 * part(h3, 8));
    float sc = b;
    p = mix(from, p, b);
    // The lock: each collar turns home against the last and closes in.
    float ringTurn = 0.0;
    if (!loose) {
        float o = float(c % 3) * 0.2;
        float lk = out3(uLock - o) * 0.34 + out3(uLock - 1.0 - o) * 0.33 + out3(uLock - 2.0 - o) * 0.33;
        ringTurn = 0.105 * float(c) * (uArr < 0.5 ? 1.0 : -1.0)
                + (1.0 - lk) * 0.55 * ((c & 1) == 0 ? 1.0 : -1.0) * (1.0 - uCalm);
        p.xy = turned(p.xy, ringTurn) * mix(1.10, 1.0, lk);
    }
    // The shot goes by.
    float z0 = uArr < 0.5 ? -uSize.z : -uSize.z * 4.0;
    float passes = max(p.z - z0, 0.0) / (uSize.z * (uArr < 0.5 ? 26.0 : 32.0));
    float ta = uT - passes - (loose ? 0.02 : 0.0);
    float heat = 0.0;
    float drawn = 0.0;
    vec3 axis = normalize(vec3(0.3 + part(h3, 0), part(h3, 8) - 0.5, part(h3, 16) - 0.2));
    if (ta > 0.0) {
        if (uCalm > 0.5) {
            p.xy *= 1.0 + 0.10 * out3(ta / 3.0);
            sc *= 1.0 - smoothstep(0.4, 2.6, ta - 0.8 * part(h3, 4));
            heat = 0.45 * exp(-ta * 1.2);
        } else {
            float drag = 1.2 + part(h3, 12);
            float go = (1.0 - exp(-ta * drag)) / drag;
            vec2 off = p.xy / max(length(p.xy), 1.0);
            float a = part(h2, 0);
            float bb = part(h2, 8);
            float v = uSize.x * (0.7 + 5.5 * a * a * a);
            float f = uSize.x * (uArr < 0.5 ? (1.2 + 9.0 * bb * bb * bb) : (1.6 + 12.0 * bb * bb * bb));
            p.xy += off * v * go + (vec2(part(h2, 16), part(h2, 24)) - 0.5) * uSize.x * 1.5 * go;
            p.z += f * go;
            drawn = exp(-ta * 5.0) * f / uSize.x * 0.35;    // drawn out along the shot while it still flies fast
            angle += (1.0 + 5.0 * part(h3, 20)) * (1.0 - exp(-ta * 0.7)) / 0.7 * smoothstep(0.0, 0.5, ta);
            heat = exp(-ta * (0.38 + 0.75 * part(h3, 24)));
            sc *= 1.0 - smoothstep(2.2, 5.6, ta + 2.2 * part(h3, 4));
            if (!loose) {
                float q = part(h2, 20);                     // a few stay whole, most are shards
                sc *= mix(1.0, 0.28 + 0.72 * q * q * q, out3(ta * 5.0));
            }
        }
    } else if (loose) {
        sc *= uArr < 0.5 ? smoothstep(-2.9, -0.6, uT) : 0.0;
    }
    if (loose && uCalm > 0.5) {
        sc = 0.0;
    }
    // The rifling: two lit blocks on each side of every collar, stepping round as it goes forward.
    int lit = (i + c * 2) % 15;
    vLamp = !loose && layer == 0 && (lit == 3 || lit == 4) ? b * (1.0 - smoothstep(0.0, 0.02, ta)) : 0.0;
    if (vLamp > 0.0) {
        alive = 1.0;
    }
    sc *= alive * uFade;

    vec3 normal = vec3(0.0);
    normal[face / 2] = (face & 1) == 0 ? -1.0 : 1.0;
    vF = Position;
    vFs = sz * max(sc, 0.001);
    vec3 corner = Position * sz * sc;
    corner.xy = turned(corner.xy, ringTurn);
    normal.xy = turned(normal.xy, ringTurn);
    corner = about(axis, corner, angle);
    normal = about(axis, normal, angle);
    corner.z *= 1.0 + drawn;
    vP = p + corner;
    vN = normal;
    vId = vec2(part(h, 24), part(h2, 28));
    vHeat = heat;

    // A block that is not there is a point behind the eye.
    if (sc <= 0.0) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    vec4 q = vec4(vP - uEye, 1.0);
    float w = dot(uRowW, q);
    // What lies past the far plane is drawn just before it, in its true order.
    float shown = w <= uDepth.z ? w : uDepth.z + (uDepth.w - uDepth.z) * (w - uDepth.z) / (w - 2.0 * uDepth.z + uDepth.w);
    gl_Position = vec4(dot(uRowX, q), dot(uRowY, q), w <= uDepth.z ? uDepth.x * w + uDepth.y
            : w * (uDepth.x + uDepth.y / shown), w);
}
