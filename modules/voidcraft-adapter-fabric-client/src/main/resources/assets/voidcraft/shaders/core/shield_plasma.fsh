#version 150

// The Plasma shield behaves as the skin of a star does. A hit heats it: white, then the field's colour, then a deeper
// shade, and as it cools it does not fade but comes apart, sheet to threads to embers. The dent and the waves of the
// vertex shader are lit here by the hit itself, so they are seen as shape.
//
// A hit is one matrix: where on the bubble (a direction) and its kind; its age in seconds, its reach in metres, its
// power, and how much a beam is holding it now; its own colour and a seed; the field's colour and how much is left.
uniform sampler2D Scene;
uniform sampler2D Depth;
uniform mat4 ProjMat;
uniform vec3 AxisX;
uniform vec3 AxisY;
uniform vec3 AxisZ;
uniform vec3 Radii;
uniform float Girth;
uniform vec2 Screen;
uniform float Time;
// 0 draws the light; 1 draws what is behind it, bent.
uniform float Lens;
// 1 for a viewer who asked for less motion, and for one who asked for less flashing.
uniform float Still;
uniform float Calm;
uniform float Ground;
uniform float Count;
uniform mat4 Hit0;
uniform mat4 Hit1;
uniform mat4 Hit2;
uniform mat4 Hit3;
uniform mat4 Hit4;
uniform mat4 Hit5;
uniform mat4 Hit6;
uniform mat4 Hit7;
uniform mat4 Hit8;
uniform mat4 Hit9;
uniform mat4 Hit10;
uniform mat4 Hit11;

in vec3 around;
in vec3 eye;

out vec4 fragColor;

vec3 hash3(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.xxy + p.yxx) * p.zyx);
}

float noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = p - i;
    vec3 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    vec2 o = vec2(1.0, 0.0);
    float a = mix(dot(hash3(i) * 2.0 - 1.0, f), dot(hash3(i + o.xyy) * 2.0 - 1.0, f - o.xyy), u.x);
    float b = mix(dot(hash3(i + o.yxy) * 2.0 - 1.0, f - o.yxy), dot(hash3(i + o.xxy) * 2.0 - 1.0, f - o.xxy), u.x);
    float c = mix(dot(hash3(i + o.yyx) * 2.0 - 1.0, f - o.yyx), dot(hash3(i + o.xyx) * 2.0 - 1.0, f - o.xyx), u.x);
    float d = mix(dot(hash3(i + o.yxx) * 2.0 - 1.0, f - o.yxx), dot(hash3(i + o.xxx) * 2.0 - 1.0, f - o.xxx), u.x);
    return mix(mix(a, b, u.y), mix(c, d, u.y), u.z) * 1.6;
}

// pow() of a negative number means nothing.
float sq(float x) {
    return x * x;
}

// The bright net between the cells of a star's skin: 0 in a cell, 1 on the line between two.
float net(vec3 p, float thin) {
    vec3 i = floor(p);
    vec3 f = p - i;
    vec3 low = step(0.5, f) - 1.0;
    float near = 9.0;
    float next = 9.0;
    for (int n = 0; n < 8; n++) {
        vec3 o = low + vec3(n & 1, (n >> 1) & 1, n >> 2);
        vec3 r = o + 0.15 + 0.7 * hash3(i + o + 7.0) - f;
        float d = dot(r, r);
        if (d < near) {
            next = near;
            near = d;
        } else if (d < next) {
            next = d;
        }
    }
    float gap = sqrt(next) - sqrt(near);
    return thin / (thin + gap * gap);
}

// What struck it, as ShieldHitSource counts: 0 unknown, 1 beam, 2 phaser, 3 spinal, 4 torpedo, 5 missile, 6 Nullstar,
// 7 flak, 8 another ship.
float source(mat4 h) {
    return floor(h[2].w + 0.001);
}

// How each weapon moves the skin: how wide its dent is and how deep, how strong the wave it sends, and how long it
// waits before it goes off. A beam drills, a spinal shot punches, a warhead shoves, a Nullstar pulls in and bursts.
vec4 blow(float by) {
    if (by < 0.5) return vec4(0.24, 1.0, 1.0, 0.0);
    if (by < 1.5) return vec4(0.11, 0.9, 0.35, 0.0);
    if (by < 2.5) return vec4(0.30, 0.55, 0.55, 0.0);
    if (by < 3.5) return vec4(0.13, 1.9, 1.7, 0.0);
    if (by < 4.5) return vec4(0.42, 1.35, 1.6, 0.0);
    if (by < 5.5) return vec4(0.26, 1.0, 1.0, 0.0);
    if (by < 6.5) return vec4(0.46, 2.1, 2.0, 0.8);
    if (by < 7.5) return vec4(0.40, 0.45, 0.0, 0.0);
    return vec4(0.60, 1.25, 0.5, 0.0);
}

// How far the skin stands off its rest at d metres from a hit, metres: the dent springing back, the wave it sends round
// the ship, and the ripples a beam keeps up.
float lift(mat4 h, float d) {
    float by = source(h);
    vec4 b = blow(by);
    float age = h[1].x - b.w;
    float full = max(h[1].y, 0.01);
    float power = h[1].z;
    float held = h[1].w;
    float deep = (1.0 - Still) * min(0.13 * full * b.y, 0.34 * min(Radii.x, min(Radii.y, Radii.z)));
    float t = max(age, 0.0);
    float spring = smoothstep(0.0, 0.05, t) * exp(-3.4 * t) * cos(9.0 * t);
    if (by > 5.5 && by < 6.5) {
        // Drawn in, further and further, then let go outward.
        float drawn = smoothstep(0.0, b.w, h[1].x);
        spring = age < 0.0 ? drawn * drawn : exp(-3.0 * t) * cos(10.0 * t);
    }
    if (by > 7.5) {
        // Two shields leaning on each other: no spring in it.
        spring = smoothstep(0.0, 0.25, t) * exp(-1.6 * t);
    }
    float in1 = d / (b.x * full);
    float up = -deep * exp(-in1 * in1) * (power * spring + 0.55 * held);
    float x = (d - Girth * (0.03 + 0.62 * t)) / (0.045 * Girth);
    float wave = exp(-x * x * 0.8) * cos(x * 2.6);
    if (by > 2.5 && by < 3.5) {
        // A second wave on the heels of the first.
        float y = x + 2.9;
        wave += 0.7 * exp(-y * y * 0.8) * cos(y * 2.6);
    }
    up += (1.0 - Still) * step(0.0, age) * b.z * 0.017 * Girth * power * exp(-1.9 * t) * wave;
    float fine = by > 1.5 && by < 2.5 ? 34.0 : 84.0;
    up += (1.0 - Still) * held * 0.0035 * Girth * sin(d * fine / Girth - Time * 15.0) * exp(-d / (0.4 * full));
    return up;
}

vec3 flow = vec3(0.0);

void drift(mat4 h, vec3 p) {
    if (h[0].w < 0.5) {
        vec3 from = p - h[0].xyz * Radii;
        float d = length(from);
        flow += from / max(d, 0.05) * exp(-d / (0.6 * h[1].y)) * (h[1].z * exp(-1.2 * h[1].x) + h[1].w);
    }
}

vec3 slope = vec3(0.0);
vec3 lamp = vec3(0.0);
float dark = 0.0;
// How much skin one pixel covers, metres.
float wideAt = 0.0;
vec3 light = vec3(0.0);

// Colour by heat: a deep shade, the field's own, then white.
vec3 glow(vec3 field, float heat) {
    vec3 deep = field * field * vec3(0.75, 0.7, 1.1);
    return deep * heat * 0.8 + field * heat * heat * 1.5 + vec3(0.95, 0.97, 1.0) * heat * heat * heat * heat * 1.3;
}

void strike(mat4 h, vec3 p, vec3 lie, float cloud, float mesh, float thread, float edgeOn) {
    float kind = h[0].w;
    float age = h[1].x;
    float full = max(h[1].y, 0.01);
    float power = h[1].z;
    float held = h[1].w;
    vec3 field = h[3].rgb;
    float left = h[3].a;
    if (kind > 2.5) {
        // Strain: the net shows through over the face under fire, and shivers.
        float over = 1.0 - smoothstep(0.3 * full, full, length(p - h[0].xyz * Radii));
        light += glow(mix(field, h[2].rgb, 0.5), power * over * (0.25 + 0.9 * mesh * (0.7 + 0.3 * (1.0 - Calm) * sin(Time * 9.0 + cloud * 12.0)) + 0.5 * thread));
        return;
    }
    if (kind > 0.5) {
        return;
    }
    vec3 from = p - h[0].xyz * Radii;
    float d = length(from);
    vec3 out1 = from / max(d, 0.05);
    float step1 = 0.004 * Girth;
    slope += out1 * (lift(h, d + step1) - lift(h, max(d - step1, 0.0))) / (2.0 * step1);

    float by = source(h);
    vec4 b = blow(by);
    vec3 own = h[2].rgb;
    float seed = fract(h[2].w + 0.001);
    float went = age - b.w;
    float t = max(went, 0.0);
    float on = step(0.0, went);
    bool beam = by > 0.5 && by < 1.5;
    bool phaser = by > 1.5 && by < 2.5;
    bool spinal = by > 2.5 && by < 3.5;
    bool blast = by > 3.5 && by < 5.5;
    bool star = by > 5.5 && by < 6.5;
    bool flak = by > 6.5 && by < 7.5;
    bool ram = by > 7.5;
    float r = d / full;

    // Heat: a pool that spreads as it cools, and a wound that stays white while a beam holds it.
    float wide = full * (0.20 + 0.42 * (1.0 - exp(-2.6 * t))) * (phaser ? 1.3 : blast ? 1.25 : flak ? 1.5 : 1.0);
    float pool = on * exp(-d * d / (wide * wide)) * power * exp(-(flak ? 4.5 : blast ? 0.95 : 1.15) * t);
    float ray = noise(out1 * 3.6 + seed * 9.0) + 0.5 * noise(out1 * 8.0 + Time * 2.0);
    float thick = full * (0.045 + 0.05 * power * exp(-9.0 * t)) * (1.0 + 0.9 * ray)
            * (beam ? 0.55 : phaser ? 0.8 : spinal ? 0.8 : blast ? 0.9 : 1.0);
    float wound = on * (exp(-d / max(thick, 0.02)) * 1.5 + exp(-d * d / (0.0016 * full * full)))
            * (power * exp(-3.4 * t) + held) * (1.0 - 0.6 * Calm) * (flak ? 0.6 : 1.0);
    float beat1 = 0.85 + 0.15 * (1.0 - Calm) * sin(Time * 11.0 - r * 40.0);
    pool = max(pool, held * 0.95 * exp(-r * r / (beam ? 0.12 : 0.30)) * beat1);
    // It comes apart as it cools: the less heat, the more of the skin has gone dark, and the net goes last.
    float stuff = 0.55 * cloud + 0.55 * mesh + 0.45 * thread;
    float keep = smoothstep(0.98 - 1.25 * pool, 1.25 - 1.05 * pool, stuff);
    float heat = pool * (0.20 + 0.65 * cloud) * keep + pool * keep * (0.85 * mesh + 1.15 * thread);
    heat *= phaser ? 0.55 : blast ? 0.45 : star ? 0.6 : 1.0;

    // The weapon's own mark, in the weapon's own colour.
    float mark = 0.0;
    if (beam) {
        // Rings running out of the drill, and the skin round it red with heat.
        float ring = pow(0.5 + 0.5 * sin(r * 62.0 - Time * 26.0 * (1.0 - Still)), 7.0);
        float going = held + power * exp(-3.0 * t);
        mark = going * (ring * exp(-r * 4.5) * 0.9 + exp(-r * r * 40.0) * (0.5 + 0.8 * thread));
    } else if (phaser) {
        // Sheets that lick outward, tongue by tongue.
        float tongue = 0.55 + 0.9 * noise(vec3(out1 * 2.6 + seed * 5.0) - vec3(0.0, Time * 0.8, 0.0));
        float sheet = sq(clamp(0.5 + 0.8 * noise(p / full * 7.0 - out1 * Time * 1.6 + seed), 0.0, 1.0));
        mark = (held + power * exp(-1.7 * t)) * (1.0 - smoothstep(0.25 * tongue, 0.75 * tongue, r)) * sheet
                * (1.5 + 2.2 * thread);
    } else if (spinal) {
        // Cracks, thrown out faster than the eye follows, glowing long after.
        vec3 n = normalize(h[0].xyz / Radii);
        vec3 e1 = normalize(cross(n, abs(n.y) < 0.8 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0)));
        float turn = atan(dot(from, cross(n, e1)), dot(from, e1)) / 6.2832 + 0.5;
        float crack = 0.0;
        for (int i = 0; i < 2; i++) {
            // Straight rays, each at its own angle and length, kinked as glass breaks; the second set starts further out.
            float many = i == 0 ? 13.0 : 29.0;
            float ray1 = floor(turn * many);
            vec3 own1 = hash3(vec3(ray1, seed * 57.0, float(i)));
            float kink = 0.22 * noise(vec3(r * 11.0, ray1 * 3.7, seed * 9.0)) + 0.10 * noise(vec3(r * 31.0, ray1, 4.0));
            float off = abs(fract(turn * many) - 0.32 - 0.36 * own1.x - kink) / many * 6.2832 * r;
            float reach = min(1.3, 7.0 * t + 0.1) * (0.45 + 0.75 * own1.y) * (i == 0 ? 1.0 : 0.7);
            float thin = 0.0030 + wideAt / full * 0.6;
            float line = thin * thin / (off * off + thin * thin) * min(1.0, 0.0030 * 3.0 / thin);
            crack += line * (1.0 - smoothstep(0.7 * reach, reach, r)) * (i == 0 ? 1.0 : 0.6 * smoothstep(0.16, 0.24, r));
        }
        mark = power * crack * exp(-1.35 * t) * 2.4 * smoothstep(0.02, 0.10, r) * (0.45 + 1.1 * exp(-1.6 * r));
    } else if (blast) {
        // A fireball flattened on the glass: it rolls outward, dark smoke in bright fire, then embers.
        float ball = 0.62 * (1.0 - exp(-4.0 * t)) + 0.08;
        float roll = noise(vec3(p / full * 5.5 - out1 * t * 1.9 + seed * 13.0))
                + 0.5 * noise(vec3(p / full * 12.0 - out1 * t * 2.6));
        float shell = 1.0 - smoothstep(ball * (0.8 + 0.35 * roll), ball * (1.0 + 0.35 * roll), r);
        float rim = exp(-sq((r - ball) / 0.07));
        float fire = sq(clamp(0.38 + 1.15 * roll, 0.0, 1.2));
        mark = power * exp(-1.9 * t) * (shell * (0.05 + 1.35 * fire) + 0.7 * rim * clamp(0.5 + 1.2 * roll, 0.0, 1.2))
                + power * exp(-1.2 * t) * shell * keep * (0.5 * mesh + 0.6 * thread);
    } else if (star) {
        // A dark well with a bright lip, its light wound round it and going down; then everything comes back out.
        float well = 0.10 + 0.24 * smoothstep(0.0, b.w, age);
        float lip = exp(-sq((r - well) / 0.035));
        vec3 side = normalize(cross(lie, vec3(0.31, 0.83, 0.46)));
        float angle = atan(dot(out1, side), dot(out1, cross(lie, side)));
        float arm = pow(0.5 + 0.5 * sin(angle * 3.0 + log(r + 0.02) * 7.0 + Time * 9.0 * (1.0 - Still)), 3.0);
        float before = (1.0 - on) * smoothstep(0.0, 0.2, age) * power;
        mark = before * (lip * 1.6 + arm * smoothstep(well * 0.8, well * 1.3, r) * exp(-2.6 * r) * (0.8 + thread));
        mark += on * power * exp(-2.2 * t) * exp(-r * r * 3.0) * (0.10 + 1.0 * mesh + 1.5 * thread);
    } else if (flak) {
        float ring = exp(-sq((r - 0.25 - 1.6 * t) / 0.10));
        mark = power * exp(-7.0 * t) * ring * 1.6;
    } else if (ram) {
        // Pressed together, the net shows and grinds.
        float grind = 0.7 + 0.5 * (1.0 - Calm) * noise(vec3(p / full * 9.0) + Time * 3.0);
        mark = (held + power * exp(-1.3 * t)) * (1.0 - smoothstep(0.35, 0.95, r)) * (0.03 + 0.85 * mesh * mesh + 0.25 * mesh) * grind;
        wound = 0.0;
        heat *= 0.12;
    } else {
        mark = 0.0;
    }

    // The wave: a hard bright lip, torn by the skin it runs over, lighting the net behind it as it passes.
    float front = Girth * (0.03 + 0.62 * t);
    float x = (d - front) / (0.018 * Girth);
    float strength = on * (1.0 - Still) * power * b.z * exp(-1.45 * t);
    float torn = 0.18 + 0.55 * cloud + 0.9 * mesh + 0.8 * thread;
    float lip = exp(-x * x) * strength * torn;
    if (spinal) {
        lip += 0.6 * exp(-(x + 7.2) * (x + 7.2)) * strength * torn;
    }
    float wake = (x < 0.0 ? exp(x * 0.15) : 0.0) * strength * (mesh * 0.85 + thread * 0.75);
    // The instant of the hit, the whole shield is there.
    float flash = on * (1.0 - Calm) * exp(-t * 16.0) * power * power * (flak || ram ? 0.0 : beam ? 0.5 : 1.0)
            * (0.20 + 0.45 * mesh + 0.9 * edgeOn);
    // Near the hit the weapon's colour, further out the ship's own.
    vec3 near = mix(field, own, by < 0.5 ? 0.0 : 0.75 * exp(-r * r * 5.0) * exp(-0.5 * t));
    light += (glow(near, heat * 1.25 * (0.8 + 0.8 * edgeOn))
            + glow(field, (lip * 0.85 + wake * 0.75 + flash * 0.6) * (0.8 + 0.8 * edgeOn))) * left;
    light += (own * mark * 1.7 + own * own * mark + vec3(0.8, 0.75, 0.7) * mark * mark * 0.55) * left;
    light += (mix(field, own, 0.7) * 1.7 + 1.3) * wound * (0.75 + 0.5 * cloud) * left;
    // What lights the shape of the skin: the wound itself.
    lamp += (mix(field, own, by < 0.5 ? 0.0 : 0.35) + 0.25) * power * (on * exp(-1.7 * t) + held) / (0.35 + r * 1.6) * left;
    // A Nullstar swallows the light of what is behind it until it bursts.
    if (star) {
        float well = 0.10 + 0.24 * smoothstep(0.0, b.w, age);
        float gone = (1.0 - on) * smoothstep(0.05, 0.4, age) + on * exp(-9.0 * t);
        dark = max(dark, power * gone * (1.0 - smoothstep(well * 0.7, well * 1.6, r)));
    }
}

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

void main() {
    vec3 dir = normalize(around);
    vec3 p = dir * Radii;
    // Read before any pixel is dropped: after that a derivative means nothing.
    float wide = length(fwidth(p));
    wideAt = min(wide, 4.0);
    vec2 uv = gl_FragCoord.xy / Screen;
    float gap = metres(texture(Depth, uv).r) - metres(gl_FragCoord.z);
    float lifted = smoothstep(0.1, 1.6, eye.y - Ground);
    if (lifted <= 0.0 || gap <= 0.0) {
        discard;
    }
    vec3 lie = normalize(dir / Radii);
    vec3 x1 = AxisX / Radii.x;
    vec3 y1 = AxisY / Radii.y;
    vec3 z1 = AxisZ / Radii.z;
    float away = length(eye);
    vec3 view = eye / max(away, 0.001);
    vec3 n0 = x1 * lie.x + y1 * lie.y + z1 * lie.z;
    float edgeOn = pow(max(0.0, 1.0 - abs(dot(n0, view))), 3.0);

    if (Count > 0.5) drift(Hit0, p);
    if (Count > 1.5) drift(Hit1, p);
    if (Count > 2.5) drift(Hit2, p);
    if (Count > 3.5) drift(Hit3, p);
    if (Count > 4.5) drift(Hit4, p);
    if (Count > 5.5) drift(Hit5, p);
    if (Count > 6.5) drift(Hit6, p);
    if (Count > 7.5) drift(Hit7, p);
    if (Count > 8.5) drift(Hit8, p);
    if (Count > 9.5) drift(Hit9, p);
    if (Count > 10.5) drift(Hit10, p);
    if (Count > 11.5) drift(Hit11, p);

    // The skin's own pattern, once for every hit: it streams away from them in two overlapping turns, so that it can
    // flow for ever without wearing thin.
    float cell = clamp(Girth * 0.030, 1.1, 9.0);
    float pixel = min(wide * 0.6, 6.0) / cell;
    vec3 q = p / cell;
    vec3 w = vec3(noise(q * 0.45 + Time * 0.19), noise(q * 0.45 + 17.0), noise(q * 0.45 - Time * 0.16 + 41.0));
    q += w * 1.5;
    vec3 run = flow / max(1.0, length(flow)) * 1.9;
    float beat = Time * 0.62;
    float one = fract(beat);
    float two = fract(beat + 0.5);
    float turn = abs(one * 2.0 - 1.0);
    vec3 qa = q - run * one + floor(beat) * 5.7;
    vec3 qb = q - run * two + floor(beat + 0.5) * 5.7 + 23.0;
    float thin = 0.010 + pixel * pixel * 0.5;
    float mesh = mix(net(qa, thin), net(qb, thin), turn);
    float big = mix(noise(qa * 0.7), noise(qb * 0.7), turn);
    float mid = mix(noise(qa * 1.9), noise(qb * 1.9), turn);
    float cloud = clamp(0.5 + 0.7 * big + 0.35 * mid, 0.0, 1.3);
    float line = big + 0.22 * mid;
    float w1 = 0.030 + pixel * 0.7;
    float thread = 0.030 / w1 * w1 * w1 / (line * line + w1 * w1);
    float line2 = mid + 0.3 * w.x;
    thread += 0.35 * 0.03 / w1 * w1 * w1 / (line2 * line2 + w1 * w1);

    if (Count > 0.5) strike(Hit0, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 1.5) strike(Hit1, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 2.5) strike(Hit2, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 3.5) strike(Hit3, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 4.5) strike(Hit4, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 5.5) strike(Hit5, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 6.5) strike(Hit6, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 7.5) strike(Hit7, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 8.5) strike(Hit8, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 9.5) strike(Hit9, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 10.5) strike(Hit10, p, lie, cloud, mesh, thread, edgeOn);
    if (Count > 11.5) strike(Hit11, p, lie, cloud, mesh, thread, edgeOn);

    // The bent skin: its slope tips the normal, and the wound's light runs along the crests.
    slope -= lie * dot(slope, lie);
    vec3 n = lie - slope * 1.6;
    vec3 bent = normalize(x1 * n.x + y1 * n.y + z1 * n.z);
    float steep = clamp(length(slope), 0.0, 1.2);
    float gloss = pow(max(0.0, 1.0 - abs(dot(bent, view))), 4.0);
    // A film as thin as this splits light: a little of the neighbouring hues on the steepest parts.
    vec3 film = 0.75 + 0.25 * cos(6.283 * (steep * 1.3 + edgeOn * 0.7 + vec3(0.0, 0.33, 0.67)));
    light += lamp * film * (steep * steep * 2.4 + steep * gloss * 2.2);

    float soft = smoothstep(0.0, 1.1, gap);
    if (Lens > 0.5) {
        vec3 side = normalize(cross(view, vec3(0.0, 1.0, 0.013)));
        vec3 push = bent - n0;
        vec2 off = clamp(vec2(dot(push, side), dot(push, cross(side, view))), -1.0, 1.0)
                * 0.075 * soft * lifted * min(1.0, 30.0 / away + 0.1);
        vec2 to = clamp(uv + off * vec2(Screen.y / Screen.x, 1.0), 0.001, 0.999);
        bool still = length(off) < 0.0006 || metres(texture(Depth, to).r) < metres(gl_FragCoord.z);
        if (still && dark < 0.01) {
            discard;
        }
        to = still ? uv : to;
        vec2 split = (to - uv) * 0.12;
        fragColor = vec4(texture(Scene, to + split).r, texture(Scene, to).g, texture(Scene, to - split).b, 1.0);
        fragColor.rgb *= 1.0 - 0.97 * dark;
        return;
    }
    // The far side is seen through the near one, and through the ship's own air: dimmer.
    float side = dot(n0, view) > 0.0 ? 0.5 : 1.0;
    light *= (0.2 + 0.8 * soft) * (1.0 + 0.8 * exp(-gap * 1.4)) * lifted * side * smoothstep(0.0, 0.15, abs(dot(n0, view)));
    fragColor = vec4(min(light, 12.0), 1.0);
}
