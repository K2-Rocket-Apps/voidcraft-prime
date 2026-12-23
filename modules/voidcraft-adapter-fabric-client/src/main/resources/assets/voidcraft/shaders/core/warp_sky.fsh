#version 150

// Boreshot: the whole of the warp as the crew see it (ADR-0171 Amendment 8). One sky direction in, one colour out,
// with its cover already multiplied in.
//
// The drive builds a gun barrel round the ship out of blocks of dark glass and fires her down it. The barrel is four
// flat walls. A pixel's direction falls in one of the four wedges, and in that wedge a grid march walks outwards,
// block column by block column, until it meets one. Every size, height, gap, ore and crack comes from a whole-number
// hash of the block's own address: there is no texture, nothing tiles, and everyone aboard sees the same wall.
//
// Everything that moves arrives as a uniform from WarpConductor (BoreUniforms names each one). The prototype this was
// carried over from, and the numbers it is held to, are in verification/warp-visuals/boreshot.

in vec2 screen;

out vec4 fragColor;

uniform mat3 uRays;     // screen point to direction in the bore: right, up, ahead
uniform float uPix;     // size of one pixel, radians
uniform int uSteps;     // the most wall steps a pixel may take
uniform float uFast;    // 1 for the cheaper version
uniform int uK0;        // whole rows travelled
uniform float uZf;      // and the share of one
uniform float uLz;      // length of a row, in cells: the shot stretches it
uniform float uR;       // half width of the bore, in cells
uniform float uOpen;    // walls thrown outwards, in cells
uniform vec4 uWave;     // pressure ring: row, cells driven inwards, 1 / width, light on its edge
uniform float uPlace;   // how much of the bore has been built, 0 to 1
uniform int uEnd;       // the last row that exists, counted from the ship
uniform float uGap;     // share of the wall that stands open on the Deep
uniform float uRoll;
uniform float uTime;
uniform float uCalm;    // 1 with reduced motion
uniform float uEmg;     // 1 in an emergency, up to 2 as the bore caves in
uniform float uFog;
uniform float uDeep;    // 0: real space shows through the gaps, 1: the Deep does
uniform float uVoid;    // blackens whatever lies beyond the muzzle
uniform vec3 uColF;     // light from ahead, linear
uniform vec3 uColG;     // light in the grooves
uniform vec3 uColS;     // haze abeam
uniform vec3 uColA;     // haze astern
uniform float uMuz;     // strength of the light ahead
uniform float uHalo;    // 1 once there is a light ahead, 0 as long as the muzzle shows stars
uniform float uCore;    // how solid the square itself is: 0 when it has become a way out
uniform float uMuzS;    // its half size, a tangent
uniform vec2 uAim;      // where it sits, off the bow
uniform float uGrv;     // strength of the grooves
uniform float uPulse;   // phase of the pulses in them
uniform float uLit;     // how far forward the charge has lit them
uniform float uHeat;    // hot edges after the shot
uniform float uTrace;   // tracers
uniform float uTraceT;
uniform float uFlash;   // the shot itself
uniform vec2 uFront;    // square blast front: angle off the bow, strength
uniform float uRim;     // hairline of light round the muzzle
uniform float uExpo;
uniform float uAlpha;   // the whole effect
uniform float uDebris;  // loose cubes, 0 to 1
uniform float uDebrisT;

// ---- chance: whole-number hashes, the same on every card ------------------------------------------------------

uint hash(int a, int b, int c) {
    uint h = uint(a) * 0x8da6b343u ^ uint(b) * 0xd8163841u ^ uint(c) * 0xcb1ab31fu;
    h ^= h >> 15;
    h *= 0x2c1b3c6du;
    h ^= h >> 12;
    h *= 0x297a2d39u;
    h ^= h >> 15;
    return h;
}

// Eight bits of a hash as 0 to 1.
float part(uint h, int shift) {
    return float((h >> shift) & 255u) / 255.0;
}

float dice(int x, int y, int s) {
    return part(hash(x, y, s), 8);
}

// Smooth noise; x comes round at period.
float noise(float x, float y, int period, int s) {
    float fx = floor(x), fy = floor(y);
    float a = x - fx, b = y - fy;
    a = a * a * (3.0 - 2.0 * a);
    b = b * b * (3.0 - 2.0 * b);
    int ix = int(fx), iy = int(fy);
    int x0 = ix % period, x1 = (ix + 1) % period;
    return mix(mix(dice(x0, iy, s), dice(x1, iy, s), a), mix(dice(x0, iy + 1, s), dice(x1, iy + 1, s), a), b);
}

float bump(float x) {
    return exp(-x * x);
}

// ---- the walls ------------------------------------------------------------------------------------------------

const int BLOCK = 0;
const int GROOVE = 1;
const int COLLAR = 2;
const int CORNER = 3;

// The block the last column() found: how far out its face is, its first cell, its size, its hash, how many cells the
// nearest groove is away, and what it is.
float height;
ivec2 cell;
ivec2 size;
uint id;
float grooveAway;
int kind;

// Wall f (0 starboard, 1 top, 2 port, 3 bottom), cell j along it, row k ahead of the ship.
void column(int f, int j, int k) {
    int kk = k + uK0, mk = kk >> 2;
    int aj = j < 0 ? -j - 1 : j;
    float fk = float(mk * 4);
    float R = uR + 1.5 * sin(fk * 0.0171 + 1.0) + 0.9 * sin(fk * 0.0437 + 2.6);
    R = floor(R * 2.0) * 0.5;
    float lowest = 8.0;
    int gp = (f * 16 + j + 8 + (kk >> 2)) & 15;
    grooveAway = float(min(gp, 16 - gp));
    kind = BLOCK;
    // Collars: one square frame every couple of dozen rows, never on a beat.
    int seg = mk >= 0 ? mk / 6 : (mk - 5) / 6;
    uint hs = hash(seg, 91, 5);
    bool collar = (mk == seg * 6 + int(hs % 6u)) && ((kk & 3) == 0);
    float chance;
    if (collar) {
        height = 8.0 + float((hs >> 8) & 1u) * 0.5;
        cell = ivec2(-8, kk);
        size = ivec2(16, 1);
        id = hs;
        kind = COLLAR;
        chance = 0.5;
        if (uEmg > 0.5) {
            uint he = hash(f * 8 + ((j + 8) >> 2), mk, 17);
            if ((he & 3u) == 0u && aj < 8) {
                height += 2.5;
            }
        }
    } else if (aj >= 8) {
        int c = (f + (j >= 0 ? 1 : 0)) & 3;
        uint h = hash(c + 40, mk, 7);
        height = max(R, 8.0) + 0.5 + float(h & 3u) * 0.5;
        cell = ivec2(j >= 0 ? 8 : -14, mk * 4);
        size = ivec2(6, 4);
        id = h;
        kind = CORNER;
        chance = part(h, 8);
    } else {
        int M = (j + 8) >> 2;
        uint hm = hash(f * 8 + M, mk, 3);
        int lv = int(hm & 7u);
        int ls = lv < 3 ? 2 : (lv < 6 ? 1 : 0);
        int sz = 1 << ls;
        int ju = (((j + 8) >> ls) << ls) - 8, ku = (kk >> ls) << ls;
        uint h = ls == 2 ? hm : hash(f * 64 + ju, ku, 11);
        height = R - 1.7 + float((hm >> 4) & 3u) * 0.75 + (ls == 2 ? 0.0 : float((h >> 6) & 3u) * 0.5);
        cell = ivec2(ju, ku);
        size = ivec2(sz, sz);
        id = h;
        chance = part(h, 8);
        lowest = (M == 0 || M == 3) ? 8.0 : 5.5;
        float open = uGap * (0.6 + 0.6 * sin(fk * 0.0113 + float(f) * 1.7));
        if (grooveAway < 0.5) {
            kind = GROOVE;
            height = R + 1.4;
            cell = ivec2(j, mk * 4);
            size = ivec2(1, 4);
            id = hash(gp + f, mk, 23);
            lowest = 8.0;
            if (uEmg > 0.5 && part(id, 16) < 0.3) {
                kind = BLOCK;
            }
        } else if (part(hm, 16) < open) {
            height = 60.0;
        }
        if (uEmg > 0.0) {
            height += uEmg * (part(h, 20) - 0.4) * 2.2 * (ls == 2 ? 0.6 : 1.0);
        }
    }
    height += uOpen * (0.35 + 1.3 * chance);
    float d = (float(k) - uZf - uWave.x) * uWave.z;
    height -= uWave.y * bump(d) * (0.35 + 0.9 * chance) * (kind == COLLAR ? 0.0 : 1.0);
    height = max(height, lowest);
    if (uPlace < 1.0) {
        // Closes round the ship first, then grows away from her both ways.
        float wait = 0.40 * chance + 0.50 * clamp((abs(float(k)) - 3.0) / 40.0, 0.0, 1.0);
        float away = 1.0 - clamp((uPlace * 1.12 - wait) * 7.0, 0.0, 1.0);
        height += away * away * away * 15.0;
    }
    if (k > uEnd) {
        height = 99.0;
    }
}

// Light arriving from a direction, and what glossy faces reflect.
vec3 haze(vec3 d) {
    float c = d.z;
    float a = exp(-(1.0 - c) * 70.0), b = exp(-(1.0 - c) * 11.0);
    vec3 rich = uColF * uColF;   // the light turns richer as it thins
    vec3 col = uMuz * (rich * a * 0.85
            + mix(rich * uColF, uColG * uColG * 0.8 + uColS, 0.55 * (1.0 - a)) * b * 0.13);
    col += uColS * (1.0 - c * c * 0.8) * 0.30 * (c > 0.0 ? 1.0 : 1.0 + c * 0.6);
    col += uColA * (1.0 - smoothstep(-1.0, 0.15, c)) * 0.35;
    return col;
}

// What the gaps open on: light beyond a second wall, seen through its seams, and pillars in front of it.
vec3 deep(float P, float m, float q, float zt, vec3 hz) {
    float grow = 1.0 + q * q, sm = 1.0 + m * m;
    float n = noise(P * 2.0, (q * 34.0 / uLz + zt) * 0.021, 16, 61);
    if (uFast < 0.5) {
        n = n * 0.72 + 0.28 * noise(P * 6.0, (q * 34.0 / uLz + zt) * 0.06, 48, 62);
    }
    float g = smoothstep(0.22, 0.92, n);
    vec3 glow = mix(uColS * 1.1, uColG, g * 0.55) * (0.14 + 2.6 * g * g);
    vec3 c;
    {
        float w = 34.0, x = P * 4.5, z = (q * w / uLz + zt) * 0.13;
        int cx = int(floor(x)) % 36;
        z += dice(cx, 3, 75) * 7.0;
        float r = dice(cx, int(floor(z)), 71);
        vec2 e = min(fract(vec2(x, z)), 1.0 - fract(vec2(x, z))) * vec2(6.7, 7.7 * uLz * 0.6);
        float px = uPix * w * sqrt(grow) * sqrt(sm);
        float seam = (1.0 - smoothstep(0.02, 0.20 + px * 1.5, min(e.x, e.y))) * min(1.0, 0.4 / px);
        float body = r > 0.80 ? 0.85 : 0.10 + 0.22 * r;
        c = glow * mix(body, 1.35, seam * 0.8);
    }
    {
        float w = 19.0, x = P * 3.0, z = (q * w / uLz + zt) * 0.10;
        int cx = int(floor(x)) % 24;
        z += dice(cx, 9, 76) * 5.0;
        float r = dice(cx, int(floor(z)), 72);
        float hw = 0.20 + 0.24 * dice(int(floor(z)), cx, 77);
        vec2 f = abs(fract(vec2(x, z)) - 0.5);
        float px = uPix * 3.0 * 1.4 * sm, pz = uPix * w * 0.10 * grow / uLz;
        float inside = (1.0 - smoothstep(hw - px, hw + px, f.x)) * (1.0 - smoothstep(0.46 - pz, 0.46 + pz, f.y))
                * step(r, 0.42);
        float rim = (1.0 - smoothstep(0.0, 0.05 + px, hw - f.x)) * inside;
        c = mix(c, uColS * 0.05 + hz * 0.10, inside * 0.94) + uColG * rim * 0.10;
    }
    return c;
}

// A cut edge: never drawn thinner than a pixel, only fainter, so far edges do not break into dashes.
float bevel(float d, float wide, float foot) {
    float wd = max(wide, foot * 1.7);
    return (1.0 - smoothstep(wd - foot * 0.85, wd + foot * 0.85, d)) * min(1.0, wide / wd * 1.25);
}

// One pixel's surface on the walls. rd is the direction, f the wall, m and q its slopes along and ahead, k the row the
// march stopped in, face which side of the block it met (0 its face, 1 along the wall, 2 ahead or astern).
vec3 wall(vec3 rd, int f, float m, float q, float qr, float len, float cw, float before, int face, int k, int sj,
        int sk, vec3 hz) {
    float t = cw * len;
    vec3 V = vec3(1.0, m, q) / len;   // outwards, along the wall, ahead
    float lu = m * cw - float(cell.x), lz = qr * cw + uZf - float(cell.y - uK0);
    float su = float(size.x), sz = float(size.y);
    float du = min(lu, su - lu), dz = min(lz, sz - lz) * uLz, dt = cw - height;
    float foot = uPix * t;
    float wide = min(0.075 + 0.045 * su * (kind == COLLAR ? 0.0 : 1.0), 0.24);
    vec3 N;
    vec3 T = vec3(0.0);
    float e;
    vec2 fp;
    if (face == 0) {
        N = vec3(-1.0, 0.0, 0.0);
        float bu = bevel(du, wide, foot / max(length(V.xz), 0.2));
        float bz = bevel(dz, wide, foot / max(abs(V.x), 0.05));
        T.y = (lu < su * 0.5 ? -1.0 : 1.0) * bu * (dz < du ? 1.0 - bz : 1.0);
        T.z = (lz < sz * 0.5 ? -1.0 : 1.0) * bz * (du < dz ? 1.0 - bu : 1.0);
        e = min(du, dz);
        fp = vec2(lu, lz * uLz);
    } else if (face == 1) {
        N = vec3(0.0, -float(sj), 0.0);
        float bt = bevel(dt, wide, foot), bz = bevel(dz, wide, foot / max(abs(V.y), 0.05));
        T.x = -bt;
        T.z = (lz < sz * 0.5 ? -1.0 : 1.0) * bz * (1.0 - bt);
        e = min(dt, dz);
        fp = vec2(dt, lz * uLz);
    } else {
        N = vec3(0.0, 0.0, -float(sk));
        float bt = bevel(dt, wide, foot), bu = bevel(du, wide, foot);
        T.x = -bt;
        T.y = (lu < su * 0.5 ? -1.0 : 1.0) * bu * (1.0 - bt);
        e = min(dt, du);
        fp = vec2(lu, dt);
    }
    float bev = clamp(abs(T.x) + abs(T.y) + abs(T.z), 0.0, 1.0);
    // Crystalline cut: every face is two planes meeting on a diagonal, and every block tilts a little.
    float r1 = part(id, 8), r2 = part(id, 16), r3 = part(id, 24);
    float cut = 0.0;
    if (su < 4.0) {
        cut = (r3 > 0.5 ? sign(lu / su - lz / sz) : sign(lu / su + lz / sz - 1.0)) * (1.0 - bev) * step(0.45, r1);
    }
    vec3 J = vec3(r1 - 0.5, r2 - 0.5, r3 - 0.5) * 0.10 + cut * vec3(0.0, 0.030, 0.030) * (face == 0 ? 1.0 : 0.6);
    // Chiselled: a square cut into the big blocks.
    float chisel = 0.0;
    if (face == 0 && su > 1.5 && kind == BLOCK && r2 > 0.35) {
        float at = su * 0.16 + 0.06;
        float fi = foot / max(abs(V.x), 0.05);
        chisel = (1.0 - smoothstep(0.02, 0.055 + fi, abs(e - at))) * (1.0 - smoothstep(0.05, 0.16, fi));
        T.z += (lz < sz * 0.5 ? 1.0 : -1.0) * chisel * 0.6 * step(dz, du);
        J *= 1.0 + step(at, e) * 0.6;
    }
    vec3 n = normalize(N + T * 0.85 + J);
    // Pixels on the blocks, only as long as a pixel of texture is bigger than a pixel of screen.
    float tx = 0.0;
    float vis = 1.0 - smoothstep(0.03, 0.09, foot / max(abs(dot(V, N)), 0.08));
    if (uFast < 0.5 && vis > 0.0) {
        ivec2 px = ivec2(floor(fp * vec2(8.0, face == 2 ? 8.0 : 1.5)));
        tx = (dice(px.x + int(id & 255u), px.y, face + 31) - 0.5) * vis * (face == 2 ? 0.26 : 0.55);
    }
    float ore = 0.0;
    if (kind == BLOCK && uFast < 0.5 && vis > 0.0 && part(id, 12) < 0.11) {
        vec2 ext = face == 0 ? vec2(su, sz * uLz) : (face == 1 ? vec2(3.0, sz * uLz) : vec2(su, 3.0));
        vec2 oc = floor(fp * 8.0), ce = ext * vec2(0.25 + 0.5 * r1, 0.25 + 0.5 * r2);
        vec2 of = abs(fract(fp * 8.0) - 0.5);
        float o = dice(int(oc.x), int(oc.y) + int(id & 63u), face + 43);
        float dd = length((oc / 8.0 - ce) * vec2(1.0, 0.55));
        ore = step(dd * 0.9 + 0.12, o) * o * o * (1.0 - smoothstep(0.38, 0.5, max(of.x, of.y))) * vis * (1.0 - bev);
    }
    float ndv = max(-dot(V, n), 0.0);
    float fres = 0.045 + 0.955 * pow(1.0 - ndv, 5.0);
    vec3 r = reflect(V, n);
    float zz = q * cw;   // cells ahead, or astern when negative
    float fade = zz < 0.0 ? exp(zz * 0.045) : 1.0;
    // Deep places and the foot of every step are dark.
    float ao = face == 0 ? exp(-max(height - uR + 1.2 - uOpen, 0.0) * 0.42)
            : exp(-dt * 0.55) * (0.35 + 0.65 * smoothstep(0.0, 1.6, before - cw));
    vec3 alb = mix(vec3(0.030, 0.036, 0.050), vec3(0.055, 0.050, 0.062), r2) * (1.0 + tx * 0.9);
    if (r1 > 0.9) {
        alb *= 1.8;
    }
    // The light ahead, raking down the bore. Broad faces take the bore's own colour; only the edges are gold.
    float key = max(n.z, 0.0) * 0.75 + max(T.z, 0.0) * 1.15 + max(n.z + 0.25, 0.0) * 0.04;
    vec3 gold = uColF * uColF * mix(vec3(1.0), uColF, 0.5);
    vec3 body = mix(gold, uColG * 0.38 + uColS * 1.4, (1.0 - bev) * 0.75);
    vec3 col = alb * body * uMuz * key * 4.4 * fade * mix(ao, 1.0, 0.3);
    alb *= 1.0 - 0.45 * chisel;
    // The grooves light their neighbours.
    float lit = 1.0 - smoothstep(uLit - 3.0, uLit + 3.0, float(k));
    float gl = exp(-grooveAway * 0.62) * (face == 0 ? 0.8 : 1.0) * uGrv * lit;
    col += alb * uColG * gl * gl * 9.5 * mix(ao, 1.0, 0.35) * (1.0 + bev * 1.6);
    // Light from the open bore.
    col += alb * (uColS * 0.85 + uColA * 0.3) * ao * (0.5 + 0.5 * max(-n.x, 0.0));
    // Gloss.
    vec3 env = haze(normalize(r + vec3(0.0, 0.0, 1e-4)));
    float sp = pow(max(r.z, 0.0), 60.0) * (1.0 + tx * 1.5);
    col += env * fres * ao * (1.0 + tx * 0.8) * fade * 1.5 * (1.0 - chisel * 0.7);
    col += uColF * uMuz * sp * fres * 1.7 * ao * fade;
    // Cut edges catch the light ahead, and glow after the shot.
    float eg = bev * (max(T.z, 0.0) * 0.9 + 0.05 + 0.34 * r1 * r1 * r1);
    col += gold * uMuz * eg * 0.17 * (0.35 + 0.65 * ao) * fade * (face == 0 ? 1.0 : 0.45);
    float along = clamp(abs(T.x) + abs(T.y), 0.0, 1.0);
    col += mix(uColG * uColG, uColF * mix(uColF, vec3(1.0), r1 * r1 * 0.5), smoothstep(0.25, 0.75, r1))
            * (along * 0.95 + 0.05 * bev) * uHeat * (0.05 + 2.8 * r1 * r1 * r1) * mix(ao, 1.0, 0.4);
    if (uWave.w > 0.0) {
        // The pressure ring: a bright crest, and a shadow that rides behind it.
        float wd = (float(k) - uZf - uWave.x) * uWave.z;
        col *= 1.0 - min(uWave.w * 0.5, 0.8) * bump((wd - 1.9) * 0.75);
        float wb = bump(wd) * uWave.w;
        float wc = wb * wb * wb;
        col += (alb * (uColG * uColG * 5.0 + uColG * uColF * 2.5 * wc) * (face == 0 ? 0.35 + 0.65 * r2 : 0.30)
                + (uColG * 0.45 + uColG * uColF * wc * 0.6) * bev * (0.04 + 0.96 * r1 * r1 * r1))
                * wb * (0.2 + 0.8 * ao);
    }
    col += uColG * ore * 0.75 * uGrv * lit;
    if (kind == BLOCK && r3 > 0.86) {
        float rim = pow(1.0 - ndv, 2.0);
        col += uColG * (0.035 + 0.16 * rim) * (0.35 + 0.65 * gl) * uGrv * lit * (1.0 - 0.5 * chisel);
    }
    if (kind == GROOVE) {
        float ph = (float(k + uK0) + uPulse) * 0.022;
        float p1 = fract(ph + float(f) * 0.25), p2 = fract(ph * 0.41 + 0.3);
        float pu = 0.30 + 1.5 * pow(1.0 - p1, 5.0) * smoothstep(0.0, 0.03, p1)
                + 0.7 * pow(1.0 - p2, 7.0) * smoothstep(0.0, 0.03, p2);
        float core = face == 0 ? 1.0 - smoothstep(0.10, 0.5, abs(lu - 0.5)) : 0.30 * exp(-dt * 1.4);
        if (uEmg > 0.5) {
            pu *= 0.4 + 0.9 * step(0.35, dice(cell.y, int(uTime * 5.0 * (1.0 - uCalm)), 3));
        }
        col += (uColG * core * 1.5 + mix(uColG, vec3(1.0), 0.6) * pow(core, 3.0) * 0.9 * pu) * pu * uGrv * lit
                * (face == 0 ? 1.0 : 0.6);
    }
    if (kind == COLLAR) {
        // Light let into the lip of a collar.
        float on = (id & 3u) < 2u ? 1.0 : 0.22;
        float fi = foot / max(abs(V.x), 0.05);
        float ln = 0.0;
        if (face == 0) {
            float inner = max(0.10 - fi, -0.02);
            ln = (1.0 - smoothstep(inner, 0.10 + fi, abs(lz - 0.5) * uLz)) * min(1.0, 0.26 / fi);
        }
        col += uColG * ln * on * 1.6 * uGrv * lit;
        col += uColG * (face == 2 ? exp(-dt * 1.7) * 0.05 : 0.0) * on * uGrv * lit;
    }
    if (uEmg > 0.0 && kind != GROOVE) {
        // Cracks, drawn in block pixels, wide where the block is failing.
        vec2 cp = floor(fp * 8.0) / 8.0;
        float n1 = noise(cp.x * 1.1 + r1 * 40.0 + 64.0, cp.y * 1.1 + r2 * 40.0 + 64.0, 4096, 81);
        float n2 = noise(cp.x * 2.7 + 64.0, cp.y * 2.7 + r3 * 30.0 + 64.0, 4096, 82);
        float c0 = abs(n1 - 0.5) + 0.35 * abs(n2 - 0.5);
        float failing = step(0.35, r2);
        float crack = (1.0 - smoothstep(0.02, 0.055, c0)) * failing * vis;
        float heart = (1.0 - smoothstep(0.0, 0.022, c0)) * failing * vis;
        col = mix(col, uColG * (1.0 + 0.8 * r1), crack * min(uEmg, 1.0) * 0.9);
        col = mix(col, mix(uColF, vec3(1.0), 0.3) * 1.6, heart * min(uEmg, 1.0) * 0.85);
        col += uColG * uColG * exp(-c0 * 16.0) * 0.16 * uEmg * failing;
    }
    // A row that is thinner than a pixel is one dull colour, not a flicker.
    float seen = face == 0 ? sz * uLz * abs(V.x) : (face == 1 ? sz * uLz * abs(V.y) : 1e3 * foot);
    float cov = clamp(seen / foot * 0.45 - 0.25, 0.0, 1.0);
    col = mix(min(col, alb * 0.6), col, cov * cov);
    // Haze takes the far walls.
    return mix(col, hz, 1.0 - exp(-uFog * t * (zz < 0.0 ? 1.35 : 1.0)));
}

// ---- what is laid over the walls ------------------------------------------------------------------------------

// The light ahead: a square, with square light round it.
void muzzle(vec3 rd, float P, float q, inout vec3 col, inout float cover) {
    vec2 s = rd.xy / rd.z - uAim, sc = s;
    if (uEmg > 0.5) {
        // Chipped along its own pixels.
        vec2 g = floor(s / uMuzS * 4.0) / 4.0;
        float cz = dice(int(g.x * 4.0) + 9, int(g.y * 4.0) + 9, int(uTime * 3.0 * (1.0 - uCalm)) + 5);
        sc *= 1.0 + 0.55 * step(0.62, cz) * step(0.5, max(abs(g.x), abs(g.y)));
    }
    float dm = max(abs(sc.x), abs(sc.y)), d = mix(max(abs(s.x), abs(s.y)), length(s), 0.35);
    float px = uPix * 1.2;
    float core = 1.0 - smoothstep(uMuzS - px, uMuzS + px, dm);
    float x = max(d - uMuzS * 0.6, 0.0) / uMuzS;
    float gl = 1.0 / (1.0 + x * x * 0.55) + 0.35 * exp(-x * 0.33);
    // Shafts, pinned to the bore so that they turn with it.
    float sh = noise(P * 5.0, uTime * 0.11 * (1.0 - uCalm) + q * 0.02, 40, 51) * 0.65
            + noise(P * 13.0, uTime * 0.17 * (1.0 - uCalm), 104, 52) * 0.35;
    sh = mix(1.0, 0.45 + 1.25 * sh * sh * 1.6, smoothstep(0.5, 5.0, x) * (1.0 - uFast));
    col += mix(uColF, uColF * uColF, clamp(x * 0.2, 0.0, 1.0)) * uMuz * gl * 0.42 * sh * uHalo;
    float st = 0.62 + 0.38 * (1.0 - smoothstep(uMuzS * 0.66 - px, uMuzS * 0.66 + px, dm))
            + 0.45 * (1.0 - smoothstep(uMuzS * 0.34 - px, uMuzS * 0.34 + px, dm));
    vec3 pale = uColF * mix(uColF, vec3(1.0), 0.35);
    float whiter = 0.30 + 0.45 * (1.0 - smoothstep(0.2, 1.0, dm / uMuzS));
    col = mix(col, mix(pale, vec3(1.0), whiter) * (1.25 + uMuz * 1.7) * st, core * uCore);
    cover = max(cover, core * uCore);
    if (uRim > 0.0) {
        float ed = abs(dm - uMuzS);
        float ln = 1.0 - smoothstep(0.0, px * 1.6, ed) + 0.22 * exp(-ed * 60.0) + 0.05 * exp(-ed * 16.0);
        col += mix(uColG, vec3(1.0), 0.3) * ln * uRim;
    }
}

// Tracers: thin square bars of light, nearer and faster than the walls.
void tracers(vec3 rd, float P, float q, float away, inout vec3 col, inout float cover) {
    for (int i = 0; i < 3; i++) {
        if (uFast > 0.5 && i > 0) {
            break;
        }
        float rr = 3.0 + float(i) * 1.7, L = float(9 + i * 4);
        float x = P * L;
        int ln = int(floor(x)) % (int(L) * 8);
        uint h = hash(ln, i, 201);
        float dl = 16.0 + 34.0 * part(h, 0);
        float Z = (q * rr + uTraceT * (1.0 + 0.5 * part(h, 8))) / dl + part(h, 16) * 7.0;
        float fz = fract(Z);
        if (part(hash(ln, int(floor(Z)), 202 + i), 8) > 0.055) {
            continue;
        }
        float px = uPix * L * 1.4 / away * 0.6, wd = 0.018 + 0.026 * part(h, 24);
        float c = (1.0 - smoothstep(max(wd - px, 0.0), wd + px, abs(fract(x) - 0.5))) * min(1.0, wd / px * 1.4);
        float env = smoothstep(0.0, 0.03, fz) * pow(1.0 - fz, 3.5);
        vec3 tc = mix(uColG, uColF, 0.35 + 0.5 * max(rd.z, 0.0));
        float k1 = c * env * smoothstep(0.05, 0.22, away) * uTrace * (1.0 - 0.4 * float(i) / 2.0);
        col += (tc + vec3(0.5) * env * env * env) * k1 * 2.4;
        cover = max(cover, min(k1, 1.0) * 0.6);
    }
}

// Loose cubes tumbling past, only when something is breaking.
void debris(vec3 rd, vec3 hz, inout vec3 col, inout float cover) {
    float best = 1e9, edge = 0.0;
    vec3 bn = vec3(0.0), bp = vec3(0.0);
    for (int i = 0; i < 12; i++) {
        uint h = hash(i, int(uEmg * 7.0) + 3, 301), h2 = hash(i, 5, 302);
        float tt = uDebrisT * (0.7 + 0.6 * part(h, 0)) + part(h, 8) * 0.35;
        vec3 c = vec3((part(h, 16) - 0.5) * 2.0, (part(h, 24) - 0.5) * 2.0, 0.0);
        c.xy *= (4.2 + 5.0 * part(h2, 0)) / max(max(abs(c.x), abs(c.y)), 0.2);
        c.z = 34.0 * (1.0 - tt * 2.1);
        float r = part(h2, 8);
        float s = 0.07 + 0.46 * r * r * r;
        float an = uDebrisT * (1.0 + 3.0 * part(h2, 16)) + part(h2, 24) * 6.0;
        float cs = cos(an), sn = sin(an);
        mat2 there = mat2(cs, -sn, sn, cs), back = mat2(cs, sn, -sn, cs);
        vec3 ro = -c, d = rd;
        ro.xz = there * ro.xz;
        d.xz = there * d.xz;
        ro.yz = back * ro.yz;
        d.yz = back * d.yz;
        vec3 iv = 1.0 / (abs(d) + 1e-5) * sign(d + 1e-7);
        vec3 t0 = -ro * iv - abs(iv) * s, t1 = -ro * iv + abs(iv) * s;
        float tn = max(max(t0.x, t0.y), t0.z), tf = min(min(t1.x, t1.y), t1.z);
        if (tn < tf && tn > 1.0 && tn < best) {
            best = tn;
            bn = -sign(d) * step(vec3(tn), t0);
            bn.yz = there * bn.yz;
            bn.xz = back * bn.xz;
            bp = (ro + d * tn) / s;
            vec3 ap = abs(bp);
            edge = smoothstep(0.84, 0.95, max(max(min(ap.x, ap.y), min(ap.y, ap.z)), min(ap.x, ap.z)));
        }
    }
    if (best < 1e8) {
        vec3 r = reflect(rd, normalize(bn + vec3(0.0, 0.0, 1e-3)));
        float hot = pow(clamp(0.5 + 0.35 * bp.x - 0.35 * bp.z, 0.0, 1.0), 4.0);
        vec3 c = vec3(0.035, 0.040, 0.055) * (uColF * uMuz * max(bn.z, 0.0) * 4.0 + uColS * 2.0 + uColG * 0.5)
                + haze(r) * 0.30 + uColF * uMuz * pow(max(r.z, 0.0), 30.0) * 0.5;
        c += uColG * edge * 0.10 + uColF * uColF * uHeat * (hot * 0.9 + edge * 0.5 * hot);
        float o = uDebris * (1.0 - smoothstep(24.0, 34.0, best));
        col = mix(col, mix(hz, c, exp(-uFog * best)), o);
        cover = mix(cover, 1.0, o);
    }
}

// The shot: a flat square front made of blocks, and the flash.
void shot(vec3 rd, float P, float w, inout vec3 col, inout float cover) {
    if (uFront.y > 0.0) {
        float ang = atan(w, rd.z);
        vec2 bc = floor(vec2(P * 11.0, ang * 26.0));
        float br = dice(int(bc.x), int(bc.y), 211);
        float d0 = ang - uFront.x, dq = (bc.y + 0.5) / 26.0 - uFront.x;
        float edge = exp(-max(d0, 0.0) * 70.0) * exp(min(d0, 0.0) * 34.0);
        float tail = step(dq, 0.0) * exp(dq * 8.0) * smoothstep(1.0 - exp(dq * 7.0) * 1.05, 1.02, br + 0.02);
        float fr = edge + tail * 0.55 * (0.3 + 0.7 * br) * step(d0, 0.0);
        col += (mix(uColF, vec3(1.0), 0.35) * edge + uColF * uColF * (fr - edge)) * uFront.y;
        cover = max(cover, min(fr * uFront.y, 1.0));
    }
    if (uFlash > 0.0) {
        // White down the bore, gold abeam, never a flat white card.
        float fs = clamp(uFlash * 1.4, 0.0, 1.0), fz = exp(-(1.0 - rd.z) * mix(15.0, 2.6, fs));
        float g = 0.10 * fs + 1.55 * fz;
        col += mix(uColF * uColF, vec3(1.0), 0.75 * fz) * g * uFlash * 2.6;
        cover = max(cover, clamp(uFlash * g, 0.0, 1.0));
    }
}

// ---- one pixel ------------------------------------------------------------------------------------------------

vec4 warp(vec3 rd) {
    float cr = cos(uRoll), sr = sin(uRoll);
    rd.xy = mat2(cr, -sr, sr, cr) * rd.xy;
    vec3 a = abs(rd);
    int f;
    float u, w = max(max(a.x, a.y), 1e-4);
    if (a.x >= a.y) {
        f = rd.x > 0.0 ? 0 : 2;
        u = rd.x > 0.0 ? rd.y : -rd.y;
    } else {
        f = rd.y > 0.0 ? 1 : 3;
        u = rd.y > 0.0 ? -rd.x : rd.x;
    }
    float m = u / w, q = rd.z / w, P = float(f) * 2.0 + 1.0 + m;
    float qr = q / uLz, len = sqrt(1.0 + m * m + q * q), away = sqrt(max(1.0 - rd.z * rd.z, 1e-6));
    vec3 hz = haze(rd);

    // Walk outwards through the wedge's columns.
    float cw = 5.5, last = uR + 9.0 + uOpen, before = 60.0;
    int j = int(floor(m * cw)), k = int(floor(qr * cw + uZf));
    int sj = m > 0.0 ? 1 : -1, sk = qr > 0.0 ? 1 : -1;
    float im = abs(m) > 1e-5 ? 1.0 / m : 1e9, iq = abs(qr) > 1e-5 ? 1.0 / qr : 1e9;
    float nu = abs(m) > 1e-5 ? (float(j) + (m > 0.0 ? 1.0 : 0.0)) * im : 1e9;
    float nk = abs(qr) > 1e-5 ? (float(k) + (qr > 0.0 ? 1.0 : 0.0) - uZf) * iq : 1e9;
    int face = -1, side = 0;
    for (int i = 0; i < 64; i++) {
        if (i >= uSteps || cw > last) {
            break;
        }
        column(f, j, k);
        if (cw >= height) {
            face = side;
            break;
        }
        float next = min(nu, nk);
        if (next >= height) {
            cw = height;
            face = 0;
            break;
        }
        before = height;
        cw = next;
        if (nu < nk) {
            j += sj;
            nu += abs(im);
            side = 1;
        } else {
            k += sk;
            nk += abs(iq);
            side = 2;
        }
    }

    vec3 col;
    float cover;
    if (face >= 0 && cw <= last) {
        col = wall(rd, f, m, q, qr, len, cw, before, face, k, sj, sk, hz);
        // While it is being built, far ends of the blocks are still coming out of the dark.
        cover = mix(1.0 - smoothstep(last - 5.0, last, cw), 1.0, uDeep);
        if (uDeep < 0.5) {
            col *= 1.0 - smoothstep(60.0, 90.0, abs(q * cw)) * 0.85;
        }
    } else {
        // Open: the Deep, or real space.
        float fg = 1.0 - exp(-uFog * (uR + 9.0) * len * (rd.z < 0.0 ? 1.35 : 1.0));
        vec3 beyond = uDeep > 0.0 ? deep(P, m, q, float(uK0 & 0xffff) + uZf, hz) : vec3(0.0);
        bool ranOut = cw <= last;   // out of steps, down the bore's own axis
        float past = (qr > 0.0 && uEnd < 200 && (k > uEnd || ranOut)) ? 1.0 : 0.0;   // through the muzzle: real sky
        cover = max(uDeep * (1.0 - past), uVoid * (qr > 0.0 ? 1.0 : 0.0));
        if (qr <= 0.0 && ranOut) {
            cover = max(cover, clamp(uPlace * 5.0, 0.0, 1.0));   // the breech behind her is shut
        }
        col = mix(beyond, hz, fg) * uDeep * (1.0 - past);
        if (rd.z < 0.0 && uEnd < 0) {
            float here = k > uEnd ? 0.0 : 1.0;   // past the end: neither cover nor colour, only real sky
            cover = uDeep * here;
            col *= here;
        }
    }

    if (rd.z > 0.0) {
        muzzle(rd, P, q, col, cover);
    }
    if (uTrace > 0.0) {
        tracers(rd, P, q, away, col, cover);
    }
    if (uDebris > 0.0) {
        debris(rd, hz, col, cover);
    }
    shot(rd, P, w, col, cover);
    return vec4(col * uExpo, cover);
}

// A soft shoulder that keeps the hue, then the screen's own curve.
vec3 grade(vec3 x) {
    x = max(x, 0.0);
    float l = max(x.r, max(x.g, x.b));
    vec3 y = mix(x / (1.0 + l * 0.72), x / (1.0 + x * 0.72), 0.55) * 1.32;
    return pow(clamp(y, 0.0, 1.0), vec3(1.0 / 2.2));
}

// Less than one step of colour either way, so slow gradients do not show bands.
float dither() {
    uint h = hash(int(gl_FragCoord.x), int(gl_FragCoord.y), 0);
    return (part(h, 0) + part(h, 8) - 1.0) / 255.0;
}

void main() {
    vec4 sky = warp(normalize(uRays * vec3(screen, 1.0)));
    fragColor = vec4((grade(sky.rgb) + dither()) * uAlpha, sky.a * uAlpha);
}
