#version 150

// Charged armour. Polarization lines up the grain of the hull's metal: her blocks turn to broad plates of tempered
// titanium, blue when looked at squarely, through violet to gold along the hull; a bar of light lies across the grain
// and runs along her as the eye moves; current goes round the plates in their seams, and a beat goes out from each
// emitter. Behind the front that switches her on, the grain is still a mosaic and snaps into line. A weak section
// falls back into that mosaic and its plates drop out one by one. A hit cracks the plating, white hot and cooling.
//
// Drawn twice: Layer 0 turns what is there into metal, lit as it was; Layer 1 is the light it gives off.
uniform sampler2D Scene;
uniform sampler2D Depth;
uniform sampler2D Noise;
uniform mat4 ProjMat;
uniform float Layer;
uniform vec2 Screen;
// From the picture back to the skin's own blocks, and where the eye is in them.
uniform mat4 Back;
uniform vec3 Eye;
// Keeps the plates where they are when a rebuild moves the skin's origin.
uniform vec3 Anchor;
// Seconds; 1 while polarized, to 0 as it drains; 1 near, to 0 where the idle look ends.
uniform float Time;
uniform float Fade;
uniform float Near;
// 1 for a viewer who asked for less flashing.
uniform float Calm;
// How light the day is where the viewer is, 0 in space and at night.
uniform float Day;
// 1 for a viewer who asked for less motion: the light lies still on the plates.
uniform float Still;
// 1 for a ship that is not in the picture herself, hidden by her cloak or her camouflage: only a hit shows on her.
uniform float Bare;
// How full the section is that looks out of each direction, whether hits wore it down to that, and whether it fails.
uniform float Charge[6];
uniform float Worn[6];
uniform float Failing[6];
uniform int RippleCount;
uniform vec4 RippleA[32];
uniform vec4 RippleB[32];
uniform vec4 RippleC[32];

in vec3 at;
flat in vec3 cell;
flat in int face;
flat in int beside;
flat in int lit;
flat in int marks;
in float since;
in float crest;
in float margin;

out vec4 fragColor;

const vec3 OUT[6] = vec3[6](vec3(1, 0, 0), vec3(-1, 0, 0), vec3(0, 1, 0), vec3(0, -1, 0), vec3(0, 0, 1),
        vec3(0, 0, -1));
const vec3 CURRENT = vec3(0.13, 0.46, 1.0);
const vec3 HOT = vec3(0.62, 0.86, 1.0);
const vec3 EMBER = vec3(1.0, 0.30, 0.06);

float hash(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

// A bell round nought, one wide. Not by pow: that knows no negative number.
float bell(float x) {
    return exp(-x * x);
}

// Smooth noise, one look at a picture of even noise.
float soft(vec2 p) {
    vec2 i = floor(p);
    vec2 f = p - i;
    f = f * f * (3.0 - 2.0 * f);
    return textureLod(Noise, (i + f + 0.5) / 256.0, 0.0).r;
}

// Long six-sided plates, pointed fore and aft and locked into each other, three blocks wide. How far the nearest seam
// is, which one, which way is out over it, and how near the joint of three plates is.
struct Plate {
    vec2 id;
    float edge;
    vec2 outward;
    float seam;
    float joint;
};

const vec2 STEP = vec2(6.0, 3.0);
const float TIP = 3.75;

Plate plateAt(vec2 q) {
    Plate p;
    p.edge = -9.0;
    float first = floor(q.x / STEP.x);
    for (int k = 0; k < 2; k++) {
        float i = first + float(k);
        float shift = mod(i, 2.0) * 1.5;
        float j = floor((q.y - shift) / STEP.y + 0.5);
        vec2 middle = vec2(i * STEP.x, j * STEP.y + shift);
        vec2 l = q - middle;
        vec2 d = abs(l);
        float level = 1.5 - d.y;
        float slant = (TIP - d.x - d.y) * 0.70711;
        float edge = min(level, slant);
        if (edge > p.edge) {
            p.id = vec2(i, j);
            p.edge = edge;
            p.outward = level < slant ? vec2(0.0, sign(l.y)) : sign(l) * 0.70711;
            p.seam = middle.y + sign(l.y) * (level < slant ? 1.5 : 0.75) + (level < slant ? 0.0 : 100.0);
            p.joint = min(max(level, slant), length(vec2(TIP - d.x, d.y)));
        }
    }
    return p;
}

// The colours metal takes on as it is tempered, from square on (0) to along it (1).
vec3 temper(float x) {
    vec3 c = mix(vec3(0.07, 0.27, 0.62), vec3(0.16, 0.30, 0.78), smoothstep(0.0, 0.35, x));
    c = mix(c, vec3(0.36, 0.28, 0.66), smoothstep(0.35, 0.58, x));
    c = mix(c, vec3(0.66, 0.43, 0.40), smoothstep(0.58, 0.76, x));
    return mix(c, vec3(0.95, 0.74, 0.42), smoothstep(0.74, 0.97, x));
}

// Hot metal by its heat.
vec3 glowing(float t) {
    return vec3(1.0, 0.20, 0.03) * smoothstep(0.02, 0.35, t) * 0.9 + vec3(1.0, 0.62, 0.22) * smoothstep(0.25, 0.7, t)
            * 2.2 + vec3(0.75, 0.9, 1.0) * smoothstep(0.65, 1.2, t) * 5.0;
}

// Cells of a cracked surface: the distance to the nearest crack, and which piece.
vec2 pieces(vec2 p) {
    vec2 base = floor(p);
    float first = 9.0;
    float second = 9.0;
    float id = 0.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec2 c = base + vec2(x, y);
            float h = hash(c);
            vec2 to = c + 0.15 + 0.7 * vec2(h, fract(h * 57.31)) - p;
            float d = dot(to, to);
            if (d < first) {
                second = first;
                first = d;
                id = h;
            } else if (d < second) {
                second = d;
            }
        }
    }
    return vec2(sqrt(second) - sqrt(first), id);
}

void main() {
    vec3 normal = OUT[face];
    vec2 uv = gl_FragCoord.xy / Screen;
    float deep = texture(Depth, uv).r;
    vec4 back = Back * vec4(vec3(uv, deep) * 2.0 - 1.0, 1.0);
    vec3 there = back.xyz / back.w;
    vec3 slope = cross(dFdx(there), dFdy(there));
    vec3 p = at;
    vec3 ray = at - Eye;
    float away = length(ray);
    ray /= max(away, 1.0e-3);
    float gap = dot(there - at, ray);
    float slack = 0.06 + 0.003 * away;
    if (dot(ray, normal) > 0.0 || deep < 1.0 && gap < -slack) {
        discard;
    }
    if (Bare < 0.5 && (deep >= 1.0 || gap > slack)) {
        // A stair, a slab, a rail: less than a whole block. What is painted is what is there, not the air round it.
        // Or what is in the cell straight behind, if that is hull: it has no face of its own towards this one.
        vec3 far = (cell + step(0.0, ray) - at) / (abs(ray) + 1.0e-5) * sign(ray + 1.0e-9);
        vec3 next = far.x < far.y && far.x < far.z ? vec3(sign(ray.x), 0, 0)
                : far.y < far.z ? vec3(0, sign(ray.y), 0) : vec3(0, 0, sign(ray.z));
        vec3 here = there - cell;
        vec3 beyond = here - next;
        int way = next.x != 0.0 ? (next.x > 0.0 ? 0 : 1) : next.y != 0.0 ? (next.y > 0.0 ? 2 : 3)
                : next.z > 0.0 ? 4 : 5;
        bool hull = (beside >> way & 1) == 1;
        bool mine = all(greaterThan(here, vec3(-0.03))) && all(lessThan(here, vec3(1.03)));
        bool nexts = all(greaterThan(beyond, vec3(-0.03))) && all(lessThan(beyond, vec3(1.03)));
        // Along a row of slabs at a low angle it is one a little further on: as deep in the layer as a slab can be and
        // facing as this face does. So not somebody's legs, nor a wall or a floor, which has a face of its own.
        float under = 0.5 - dot(here - 0.5, normal);
        vec3 aside = abs(here - 0.5) * (1.0 - abs(normal));
        bool row = under > 0.05 && under < 0.95 && max(aside.x, max(aside.y, aside.z)) < 2.5
                && abs(dot(slope, normal)) > 0.95 * length(slope);
        if (deep >= 1.0 || !mine && !(hull && (nexts || row))) {
            discard;
        }
        p = there;
        vec3 s = abs(slope);
        vec3 flat_ = s.x > s.y && s.x > s.z ? vec3(1, 0, 0) : s.y > s.z ? vec3(0, 1, 0) : vec3(0, 0, 1);
        normal = flat_ * (dot(flat_, ray) > 0.0 ? -1.0 : 1.0);
    }

    // The plates run fore and aft, on her ends from side to side.
    vec3 ahead = abs(normal.z) > 0.5 ? vec3(1, 0, 0) : vec3(0, 0, 1);
    vec3 over = abs(normal.y) > 0.5 ? vec3(1, 0, 0) : vec3(0, 1, 0);
    vec3 whole = p + Anchor;
    vec2 q = vec2(dot(whole, ahead), dot(whole, over));
    vec3 eye = -ray;
    vec2 lean = vec2(dot(eye, ahead), dot(eye, over));
    float square = abs(dot(eye, normal));
    // A picture's dot in blocks: what is finer than that is left out.
    float dot_ = away * 2.0 / (ProjMat[1][1] * Screen.y) / max(square, 0.25);
    float fine = 1.0 - smoothstep(0.02, 0.10, dot_);
    float seen = 1.0 - smoothstep(0.10, 0.50, dot_);

    Plate plate = plateAt(q);
    float own = hash(plate.id * 1.7 + 11.0);
    float wide = 0.020 + 0.5 * dot_;
    float seam = (1.0 - smoothstep(wide, wide + 0.02 + dot_, plate.edge)) * mix(0.10 / (0.10 + dot_), 1.0, seen);
    float halo = exp(-plate.edge * 8.0);
    // A second, finer line inside each plate.
    float inner = (1.0 - smoothstep(0.012 + 0.5 * dot_, 0.03 + 1.2 * dot_, abs(plate.edge - 0.34))) * fine;
    float joint = (1.0 - smoothstep(0.10, 0.16 + dot_, plate.joint)) * seen;

    vec3 light = vec3(0.0);
    float hurt = 0.0;
    float burnt = 0.0;
    vec3 shocked = vec3(0.0);
    for (int r = 0; r < RippleCount; r++) {
        if ((marks >> r & 1) == 0) {
            continue;
        }
        vec3 from = p - RippleA[r].xyz;
        float d = length(from);
        float age = RippleA[r].w;
        float strong = RippleB[r].a;
        if (RippleC[r].x < 0.5) {
            light += RippleB[r].rgb * strong * max(0.0, 1.0 - d / RippleC[r].y) * (0.25 + 1.4 * seam + 0.5 * halo);
            continue;
        }
        float size = RippleC[r].w;
        float reach = 1.4 + 5.5 * size;
        vec2 rel = vec2(dot(from, ahead), dot(from, over));
        float ring = bell((d - RippleC[r].y) / (0.5 + 0.5 * size)) * RippleC[r].z * strong;
        shocked += RippleB[r].rgb * ring;
        // How far out of its reach, torn at the edge.
        float worn = d / reach + (soft(rel * 2.3 + 5.0) - 0.5) * 0.5;
        if (worn > 1.0) {
            continue;
        }
        float last = 1.0 - smoothstep(20.0, 30.0, age);
        hurt = max(hurt, (1.0 - smoothstep(0.25, 1.0, worn)) * last * strong);
        burnt = max(burnt, (1.0 - smoothstep(0.1, 0.9, worn)) * last * strong);
        if (Layer < 0.5) {
            continue;
        }
        // The plating is broken in pieces, smaller towards the middle, and the cracks run out from it.
        float turn = atan(rel.y, rel.x + 1.0e-5);
        float spokes = 6.0 + floor(5.0 * size);
        float bend = (soft(rel * 1.7 + 31.0 * float(r)) - 0.5) * 1.1;
        float spoke = abs(fract(turn / 6.28318 * spokes + bend * min(d, 1.5) + 0.37 * float(r)) - 0.5) / spokes
                * 6.28318 * max(d, 0.08);
        vec2 broken = pieces(rel * (1.7 - 1.0 * size) + 17.0 * float(r) + bend * 0.3);
        float crack = max(1.0 - smoothstep(0.0, 0.035 + 0.05 * size * (1.0 - worn) + dot_, spoke),
                (1.0 - smoothstep(0.0, 0.07 + dot_, broken.x)) * 0.75) * (1.0 - smoothstep(0.55, 1.0, worn));
        float cool = exp(-age / (3.5 + 7.0 * size));
        light += glowing((1.35 - 0.9 * worn) * cool * 1.25) * crack * strong * last * 1.5;
        // The pieces nearest the middle glow through, each cooling in its own time.
        light += glowing((0.95 - 1.5 * worn) * cool * (0.5 + 0.8 * broken.y)) * 0.35 * strong * last;
        float burst = exp(-d * d / (0.10 + 0.9 * size * size)) * exp(-age / 1.6);
        light += HOT * burst * (Calm > 0.5 ? 1.2 : 9.0) * strong;
    }

    float on = 0.0;
    float brushed = 0.5;
    float sheen = 0.0;
    vec3 film = vec3(0.0);
    if (lit == 1) {
        float full = Charge[face];
        float failing = Failing[face];
        float weak = 1.0 - smoothstep(0.30, 0.95, full);
        // Low because she still fills up is cold; worn down by hits it runs hot.
        float sore = clamp(max(weak * Worn[face], failing), 0.0, 1.0);
        // The grain: needles of the metal, longer than they are wide, each lying its own way until it is lined up.
        vec2 domain = pieces(q * vec2(1.7, 6.2) + vec2(q.y * 1.1, 0.0));
        float unrest = soft(vec2(own * 91.0, Time * 2.3)) * 0.5 + soft(vec2(Time * 5.1, own * 47.0)) * 0.5;
        unrest = mix(unrest, 0.5, Calm);
        float line = smoothstep(0.9, 5.5, since - 2.6 * domain.y) * (1.0 - 0.9 * hurt)
                * (1.0 - 0.10 * weak * smoothstep(0.35, 0.75, domain.y * 0.55 + unrest * 0.6));
        // Which plates still hold: with little charge left they drop out, and as it drains one after another goes.
        float hold = smoothstep(own - 0.16, own + 0.04, full * 1.35 - 0.02 + (unrest - 0.5) * 0.5 * weak);
        float drain = smoothstep(own * 0.72, own * 0.72 + 0.16, Fade);
        float going = drain * (1.0 - drain) * 4.0 * step(Fade, 0.999);
        on = hold * drain * smoothstep(0.87, 2.2, since) * mix(1.0, 0.55, failing);

        float mosaic = mix(1.0, 0.62 + 0.76 * domain.y, 1.0 - line);
        brushed = 0.5 + 0.34 * (soft(vec2(q.x * 0.5, q.y * 11.0)) - 0.5) * (1.0 - smoothstep(0.03, 0.09, dot_))
                + 0.55 * (soft(vec2(q.x * 1.1, q.y * 42.0)) - 0.5) * (1.0 - smoothstep(0.008, 0.024, dot_))
                + 0.40 * (soft(vec2(q.x * 3.7, q.y * 97.0)) - 0.5) * (1.0 - smoothstep(0.003, 0.010, dot_));
        // No plate lies quite as the next does, so each catches the light at its own place. What it catches: two bars
        // of light across the grain, and one that runs down the ship.
        float lie = (domain.y - 0.5) * 1.6 * (1.0 - line);
        vec3 set = normalize(normal + ahead * ((own - 0.5) * 0.16 + lie) + over * (fract(own * 7.3) - 0.5) * 0.12
                + over * (brushed - 0.5) * 0.10);
        vec3 seenIn = reflect(ray, set);
        float fore = dot(seenIn, ahead);
        float run = (fract((q.x - Time * 9.0) / 130.0) - 0.5) * 130.0;
        sheen = bell((fore + 0.10) * 5.0) * 0.9 + bell((fore - 0.62) * 8.0) * 0.8
                + bell((fore + 0.72) * 8.0) * 0.5 + 0.6 * exp(-run * run * 0.035) * line;
        sheen *= (0.55 + 0.9 * brushed) * mosaic;
        film = temper(clamp(1.06 - square * 1.1 + (own - 0.5) * 0.26 + (brushed - 0.5) * 0.10, 0.0, 1.0));
        film = mix(film, EMBER * 0.8, 0.75 * sore);
        light += film * on * (0.018 + 0.17 * sheen + 0.10 * inner) * Near * (1.0 - 0.8 * Day);

        if (Layer > 0.5) {
            // Current in the seams: short runs with a tail, two to a seam, one each way.
            float pick = hash(vec2(plate.seam, 3.0));
            float one = fract((q.x - Time * (6.0 + 6.0 * pick)) / 31.0 + pick * 7.0);
            float two = fract((-q.x - Time * (9.0 - 4.0 * pick)) / 43.0 + pick * 13.0);
            float pulse = pow(one, 12.0) + 0.7 * pow(two, 16.0);
            // The beat that goes out from the emitters along the plates.
            float beat = bell((mod(since, 90.0) - 4.0) / 2.2) * smoothstep(8.0, 20.0, since)
                    * (1.0 - Still);
            float spit = sore * weak * step(0.80, soft(vec2(q.x * 1.9, Time * 9.0 + pick * 40.0))) * (1.0 - Calm);
            vec3 flow = mix(CURRENT, EMBER, sore);
            vec3 quick = mix(HOT, vec3(1.0, 0.72, 0.38), sore);
            float holds = smoothstep(0.87, 1.6, since) * mix(0.25, 1.0, hold) * smoothstep(0.0, 0.25, Fade) * Near;
            light += holds * (flow * (seam * 0.40 + halo * 0.05) + quick * (pulse * 2.4 + beat * 1.2 + spit * 2.2)
                    * (seam + 0.12 * halo));
            light += holds * quick * joint * (0.35 + 1.8 * beat + 1.2 * pulse);
            light += going * (flow * 0.5 + HOT * (seam * 3.0 + halo * 0.6)) * Near * mix(1.0, 0.3, Calm);

            // The front: a white line; behind it the domains flash over as they are lined up, and arcs still crawl.
            // A later front running on over plates that already hold dies out in a few blocks, or the many emitters of
            // a big ship would scribble over her.
            float fresh = 1.0 - 0.97 * smoothstep(1.0, 9.0, since - crest);
            float line_ = crest - 0.9;
            float lead = bell(line_ / (0.16 + dot_)) + 0.16 * exp(-max(line_, 0.0) * 1.3) * step(0.0, line_);
            float ahead_ = exp(-max(-line_, 0.0) * 3.0) * step(line_, 0.0) * 0.25;
            float arc = 0.0;
            if (line_ > 0.6 && line_ < 18.0) {
                float path = abs(soft(q * 1.3 + vec2(0.0, Time * 1.7)) + 0.5 * soft(q * 2.9 - vec2(Time * 2.3, 0.0))
                        + 0.25 * soft(q * 6.1) - 0.875);
                arc = (1.0 - smoothstep(0.012, 0.045 + dot_ * 0.5, path)) * (exp(-line_ * 0.26) - 0.009)
                        * smoothstep(0.6, 1.8, line_) * step(0.35, soft(vec2(q.x * 0.35, Time * 7.0)));
            }
            float flip = pow(max(0.0, 1.0 - abs(line_ - 1.0 - 5.0 * domain.y) / 1.1), 2.0);
            light += Near * Fade * fresh * (mix(HOT, vec3(1.0, 0.84, 0.58), 0.75) * lead
                    * (0.5 + 1.8 * domain.y + 2.5 * seam) * mix(3.0, 1.0, Calm)
                    + CURRENT * ahead_ + temper(0.15 + 0.8 * domain.y) * flip * 1.1 + HOT * arc * mix(3.2, 0.6, Calm));
            // Where the emitters' reach ends the plates fray.
            light += Near * flow * holds * exp(-max(margin, 0.0) * 1.5) * 0.35;
        }
    }
    light += shocked * (0.10 + 2.4 * seam + 0.5 * halo) * mix(2.2, 1.0, Calm);

    if (Layer < 0.5) {
        // The metal: what is there, its own light and dark kept, turned to dark steel with a worked edge.
        float cover = max(on * Near * 0.88, burnt * 0.85);
        if (cover < 0.004) {
            discard;
        }
        vec3 was = textureLod(Scene, uv, 0.0).rgb;
        float bright = dot(was, vec3(0.2126, 0.7152, 0.0722));
        float lip = (1.0 - smoothstep(0.06, 0.15 + dot_, plate.edge)) * seen;
        float worked = 1.0 + lip * 0.55 * dot(plate.outward, vec2(-0.5, 0.85)) + (own - 0.5) * 0.24 + (brushed - 0.5)
                * 0.34 - 0.20 * inner;
        // A white hull by day would come out as white metal: the lighter it is, the more the steel holds back.
        float held = 1.0 - 0.45 * Day * smoothstep(0.35, 0.95, bright);
        vec3 steel = mix(was, vec3(bright), 0.85) * held * worked * (mix(vec3(0.30, 0.35, 0.43), film,
                0.30 + 0.25 * Day) + (0.30 * (1.0 - 0.75 * Day) + 1.15 * film) * sheen * 1.25);
        steel *= 1.0 - 0.8 * (1.0 - smoothstep(wide * 0.5, wide + 0.05, plate.edge)) * seen;
        steel = mix(steel, was * 0.18, burnt);
        fragColor = vec4(steel * cover, cover);
        return;
    }
    light = min(light, vec3(24.0));
    if (light.r + light.g + light.b < 0.002) {
        discard;
    }
    fragColor = vec4(light, 0.0);
}
