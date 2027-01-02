#version 150

// One jet, looked into: light added up along the way the eye takes through it.
uniform sampler2D Scene;
uniform sampler2D Depth;
uniform sampler2D Noise;
uniform mat4 ProjMat;
uniform vec2 Screen;
uniform float Time;
uniform float Calm;
uniform float Lens;
uniform vec3 Look;
// How this sort lives, EngineLook.Act: 0 puffs of cold gas, 1 blasts, 2 a beam that builds up, 3 a heavy column.
// 4 is no flame but the dust off the ground below a column.
uniform float Act;

// Where it leaves the hull, seen from the camera, and which way it goes.
uniform vec3 Mouth;
uniform vec3 Along;
// Nozzle radius, length now, how wide the box is, how far it runs. Metres.
uniform vec4 Size;
// Thrust now 0..1, seconds since it lit, heat of the nozzle 0..1.
uniform vec3 Burn;
// Seconds since thrust last jumped, how much it jumped, how badly it runs 0..1, seed.
uniform vec4 Kick;
// What sort of engine: how straight, how many shock cells show, how torn, how fast the gas.
uniform vec4 Kind;
// What it blows against: the way out of that surface, and how far off along the jet (a large number for nothing).
uniform vec4 Wall;
// Where along the jet the box begins, the colour of the ground, and how much day there is to see it by.
uniform float From;
uniform vec3 Ground;
uniform float Day;
uniform vec3 Core;
uniform vec3 Body;
uniform vec3 Fringe;

// How far below itself, in lengths of its flame, a column still raises dust: EngineLook.DUST_REACH.
const float DUST_REACH = 1.8;

in vec3 at;

out vec4 fragColor;

float noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 rg = textureLod(Noise, (i.xy + vec2(37.0, 17.0) * i.z + f.xy + 0.5) / 256.0, 0.0).yx;
    return mix(rg.x, rg.y, f.z);
}

// pow() of a negative number means nothing.
float sq(float x) {
    return x * x;
}

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

float hash(float n) {
    return fract(sin(n * 91.7) * 43758.5);
}

// How bright it is over all: a failing one coughs.
float cough() {
    float t = floor(Time * 13.0);
    float gap = smoothstep(0.25, 0.75, hash(t + Kick.w * 71.0));
    float slow = 0.6 + 0.4 * sin(Time * 5.0 + Kick.w * 9.0);
    return 1.0 - Kick.z * (Calm > 0.5 ? 0.35 : 0.8 * (1.0 - gap * slow));
}

// Where in its beat the gas at this distance is, 0 at the front of each beat: it runs out along the jet.
float beat(float z, float gap, float rate) {
    return fract(Time * rate - z / gap + Kick.w * 7.0);
}

// What lies on the ground is blown out from under the flame in a low rolling ring, lit by it.
vec3 dust(vec3 p) {
    float R = Size.x;
    float high = dot(p - Along * Wall.w, Wall.xyz);
    if (high < -0.05) {
        return vec3(0.0);
    }
    high = max(high, 0.0);
    vec3 on = p - Along * Wall.w - Wall.xyz * high;
    float off = length(on);
    vec3 out1 = on / max(off, 0.01);
    float flow = Calm > 0.5 ? 0.35 : 1.0;
    float push = Burn.x * (1.0 - smoothstep(0.7, DUST_REACH, Wall.w / Size.y)) * smoothstep(0.1, 0.9, Burn.y);
    // It runs out from the middle as the engine lights.
    float m = off / (Size.z * 0.95 * (0.35 + 0.65 * (1.0 - exp(-1.3 * Burn.y))));
    vec2 flat1 = vec2(dot(on, normalize(cross(Wall.xyz, vec3(0.31, 0.17, 0.94)))), dot(on, normalize(cross(Wall.xyz, vec3(0.94, 0.17, 0.31)))));
    float big = noise(vec3(flat1 / R * 0.45, high / R * 0.5 - Time * 0.5 * flow) - vec3(vec2(off / R) * 0.02, 0.0) + Kick.w * 23.0);
    float round1 = noise(vec3(out1 * 3.1 + Kick.w * 11.0) + vec3(0.0, 0.0, off / R * 0.42 - Time * 2.3 * flow));
    float fine = noise(vec3(flat1 / R * 1.5, high / R * 1.2) - vec3(0.0, 0.0, Time * 2.6 * flow));
    float top = R * (0.6 + 2.6 * m);
    float cloud = smoothstep(0.40, 0.74, big * 0.35 + round1 * 0.45 + fine * 0.20 + 0.14 * (1.0 - high / top));
    cloud *= exp(-high / top) * smoothstep(0.08, 0.32, m) * (1.0 - smoothstep(0.50, 1.0, m + (big - 0.5) * 0.3));
    cloud *= 1.0 - smoothstep(0.80, 0.98, off / Size.z);
    vec3 lit = Ground * (0.10 + 0.55 * Day) + Body * (0.25 + 0.75 * Ground) * 0.9 * (1.0 - min(m, 1.0));
    return lit * cloud * push;
}

// The light and the stuff at one place. rgb light a metre gives, w how much is there.
vec4 fire(vec3 p, vec3 side, vec3 up) {
    float R = Size.x;
    float L = Size.y;
    float z = dot(p, Along);
    vec2 c = vec2(dot(p, side), dot(p, up));
    float r = length(c);
    float thrust = Burn.x;
    float n = z / L;

    // Against a wall it turns and runs out over it.
    float high = dot(p - Along * Wall.w, Wall.xyz);
    float room = L - Wall.w;
    float run = Time * Kind.w;
    vec3 roll = vec3(c / R * 0.9, z / R * 0.42 - run + Kick.w * 40.0);
    float big = noise(roll);
    float fine = noise(roll * vec3(2.6, 2.6, 2.1) + 7.0);
    float tear = (big - 0.5) * 1.1 + (fine - 0.5) * 0.95;

    // The column: bulging and pinching from cell to cell, looser and more torn the further it goes.
    float open = 1.0 + 0.9 * exp(-9.0 * Burn.y) + 0.35 * Kick.y * exp(-5.0 * Kick.x);
    // What each sort does with its gas: how much is here, how hot its heart is, how fast its first front runs.
    float soft = Calm > 0.5 ? 0.0 : 1.0;
    float gas = 1.0;
    float heart = 1.0;
    float rush = 5.0;
    if (Act < 0.5) {
        // One puff after the other, sharp in front, each opening and thinning as it goes.
        float f = beat(z, L * 0.62, 7.0);
        float puff = smoothstep(0.0, 0.10, f) * (1.0 - smoothstep(0.22, 0.80, f));
        gas = mix(0.45, 0.06 + 1.45 * puff, soft);
        open *= 0.72 + 0.55 * f + 0.35 * n;
        heart = 0.30;
        rush = 9.0;
    } else if (Act < 1.5) {
        // Hammering: every beat starts at once and sags.
        float f = beat(z, L * 0.50, 11.0);
        gas = mix(0.85, 0.48 + 0.85 * (1.0 - f) * smoothstep(0.0, 0.06, f), soft);
        open *= 1.0 + 0.16 * soft * (1.0 - f);
        heart = 0.8 + 0.5 * gas;
        rush = 12.0;
    } else if (Act < 2.5) {
        // A needle that opens into the beam, with long pulses running out along it.
        float build = 1.0 - exp(-1.9 * Burn.y);
        float f = 0.5 + 0.5 * cos(6.2832 * beat(z, L * 0.46, 1.9));
        open = mix(0.34, 1.0, build) * (1.0 + 0.10 * soft * f * build) + 0.20 * Kick.y * exp(-3.0 * Kick.x) * build;
        gas = mix(0.55, 1.0, build) * (1.0 + 0.42 * soft * (f - 0.35));
        heart = 1.25 + 0.55 * soft * f * f;
        rush = 1.5;
    } else {
        // Thick rings of pressure that roll down a heavy column.
        float f = 0.5 + 0.5 * cos(6.2832 * beat(z, R * 3.4, 2.4));
        gas = 1.05 + 0.40 * soft * (f * f * f - 0.3);
        open *= 1.06 + 0.13 * soft * f * f;
        heart = 0.75;
        rush = 2.6;
    }
    float cell = R * (2.9 + 1.5 * thrust) * (1.0 - 0.10 * n);
    float in1 = z / cell;
    float steady = exp(-n * 2.4);
    float pinch = 1.0 - 0.13 * Kind.y * steady * cos(6.2832 * in1);
    float wide = R * open * pinch * (0.80 + Kind.x * n * (1.0 + n)) * (1.0 - 0.45 * smoothstep(0.55, 1.1, n));
    float edge = r / max(wide, 0.01);
    float loose = Kind.z * (0.12 + 1.2 * n);
    float body = 1.0 - smoothstep(0.45 - 0.35 * loose, 1.05 + 0.25 * loose, edge + tear * loose * 1.7);
    float tip = 1.0 - smoothstep(0.35, 1.0, n + tear * 0.35 * Kind.z);
    float start = smoothstep(-0.35 * R, 0.1 * R, z);
    float here = body * tip * start;

    // Lit: a front that runs out of the nozzle.
    float front = Burn.y * rush * L;
    here *= 1.0 - smoothstep(front * 0.8, front + 0.2 * R, z);
    here *= gas;

    // The heart: a needle of white, and a bright diamond where each cell's shocks cross.
    float needle = exp(-sq(r / (0.30 * wide))) * exp(-n * 2.2) * (0.75 + 0.6 * fine);
    float mid = abs(fract(in1) - 0.5) * 2.0;
    float diamond = Kind.y * pow(clamp(1.0 - mid * 1.5 - r / (0.62 * wide), 0.0, 1.0), 1.3) * 2.0 * exp(-n * 3.2) * smoothstep(0.2, 0.5, in1);
    // Thrust jumping sends a bright slug down it.
    float far1 = z / L - Kick.x * 3.4;
    float slug = Kick.y * exp(-far1 * far1 * 40.0) * step(Kick.x, 1.0);

    float thin = 0.35 + 0.65 * thrust;
    float hot = here * (needle * 3.0 * heart + diamond * 3.4 * heart + slug * 1.1);
    float streak = 0.55 + 0.9 * smoothstep(0.35, 0.8, noise(vec3(c / R * 3.4, z / R * 0.16 - run * 0.8)));
    // The sheath: brighter at its skin, where it burns against what is round it, and torn into tongues.
    float skin1 = smoothstep(0.35, 0.8, edge) * (1.0 - smoothstep(0.8, 1.2, edge));
    float warm = here * (0.30 + 0.9 * big + 0.7 * skin1 * fine) * streak * (1.0 - 0.40 * n);

    vec3 light = Core * hot * (0.8 + 0.6 * thrust) + vec3(1.0) * hot * hot * 0.16;
    if (Act < 0.5) {
        // Cold gas is a pale mist, not a flame.
        light *= 0.55;
        warm *= 0.75;
    }
    vec3 tint = mix(Act < 0.5 ? mix(Body, vec3(0.75, 0.92, 1.0), 0.55) : Body, Fringe, clamp(edge * 0.55 + n * 0.55 + tear * 0.3, 0.0, 1.0));
    light += tint * warm * 1.5;
    if (Act > 0.5 && Act < 1.5) {
        // Snapping on: a flash in the mouth and a ring of pressure thrown out round it.
        float ring1 = R * (0.7 + 15.0 * Kick.x);
        float shock = exp(-sq((r - ring1) / (0.22 * R))) * exp(-sq((z - 0.45 * R) / (0.30 * R)));
        float flash = exp(-sq(r / (1.1 * R)) - sq((z - 0.5 * R) / (0.9 * R)));
        light += (Core * shock * 2.2 * exp(-13.0 * Kick.x) + (Core + 0.4) * flash * 2.6 * exp(-20.0 * Kick.x)) 
                * Kick.y * soft * (1.0 - smoothstep(0.60, 0.95, r / Size.z));
    }
    float stuff = here * (0.5 + big);

    // The throat glows with its own heat.
    float ring = exp(-sq((r - 0.62 * R) / (0.20 * R))) + 0.5 * exp(-sq(r / (0.5 * R)));
    light += (vec3(1.0, 0.36, 0.10) * 0.8 + Core * 0.7 * thrust) * ring * exp(-sq(z / (0.16 * R))) * Burn.z * (Act < 0.5 ? 0.25 : 2.2);

    if (room > 0.0 && high > -0.05) {
        vec3 flat1 = p - Along * Wall.w - Wall.xyz * high;
        float out1 = length(flat1);
        float spread = room * 0.95 + R;
        float m = out1 / spread;
        vec3 way = flat1 / max(out1, 0.01);
        float licks = noise(vec3(way * 3.4 + Kick.w * 11.0) + vec3(0.0, 0.0, out1 / R * 0.35 - run * 0.55));
        float lick2 = noise(vec3(flat1.xz + flat1.yy, high) / R * 1.4 - way * run * 0.6);
        float thick = R * (0.35 + 0.75 * m + 0.9 * m * m) * (0.6 + 0.9 * licks);
        float sheet = exp(-sq(high / thick)) * (1.0 - smoothstep(0.25, 0.95, m + (licks - 0.5) * 0.7 + (lick2 - 0.5) * 0.4));
        sheet *= smoothstep(Wall.w, Wall.w + 0.15 * L, front);
        light += (mix(Body, Fringe, clamp(m * 1.3, 0.0, 1.0)) * (0.4 + 1.6 * licks * lick2 * 1.6)
                + Core * 2.2 * exp(-sq(out1 / (1.3 * R)))) * sheet * 1.2;
        stuff += sheet;
        // Nothing of the column goes on behind the wall.
    }
    light *= step(-0.05, high);
    return vec4(light * thin, stuff);
}

void main() {
    vec2 uv = gl_FragCoord.xy / Screen;
    vec3 ray = normalize(at);
    vec3 side = normalize(cross(Along, abs(Along.y) < 0.8 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0)));
    vec3 up = cross(side, Along);
    // Into the box and out of it, and no further than what stands in the way.
    vec3 o = vec3(dot(-Mouth, side), dot(-Mouth, up), dot(-Mouth, Along));
    vec3 v = vec3(dot(ray, side), dot(ray, up), dot(ray, Along));
    vec3 inv = 1.0 / (v + vec3(1e-6) * (step(vec3(0.0), v) * 2.0 - 1.0));
    vec3 a = (vec3(-Size.z, -Size.z, From) - o) * inv;
    vec3 b = (vec3(Size.z, Size.z, Size.w) - o) * inv;
    vec3 lo = min(a, b);
    vec3 hi = max(a, b);
    float from = max(max(lo.x, lo.y), max(lo.z, 0.0));
    float to = min(hi.x, min(hi.y, hi.z));
    if (Wall.w > Size.w) {
        // With nothing in its way it fills a pipe, not the corners of the box.
        float A = dot(v.xy, v.xy);
        float B = dot(o.xy, v.xy);
        float q = B * B - A * (dot(o.xy, o.xy) - Size.z * Size.z);
        if (q <= 0.0) {
            discard;
        }
        q = sqrt(q);
        from = max(from, (-B - q) / max(A, 1e-6));
        to = min(to, (-B + q) / max(A, 1e-6));
    }
    to = min(to, metres(texture(Depth, uv).r) / max(dot(ray, Look), 0.05));
    if (to <= from) {
        discard;
    }
    // Fewer looks where it is small on the screen.
    float shown = Size.x / max(length(at), 0.5) * Screen.y;
    int steps = Lens > 0.5 ? 5 : int(clamp(6.0 + shown * 0.35, Act > 3.5 ? 10.0 : 7.0, 20.0));
    float each = (to - from) / float(steps);
    float jitter = fract(52.9829 * fract(dot(gl_FragCoord.xy, vec2(0.06711, 0.00584))) + (Calm > 0.5 ? 0.0 : fract(Time * 7.0)));
    vec4 sum = vec4(0.0);
    for (int i = 0; i < steps; i++) {
        vec3 p = ray * (from + each * (float(i) + jitter)) - Mouth;
        sum += Act > 3.5 ? vec4(dust(p), 0.0) : fire(p, side, up);
    }
    sum *= each;
    if (Lens > 0.5) {
        // Hot gas bends what is seen through it.
        float bend = min(sum.w / Size.x, 1.6) * 0.0035 * min(1.0, shown / 14.0);
        if (bend < 0.0002) {
            discard;
        }
        vec2 wave = vec2(noise(vec3(gl_FragCoord.xy * 0.045, Time * 6.0)), noise(vec3(gl_FragCoord.yx * 0.045 + 9.0, Time * 6.0))) - 0.5;
        vec2 there = uv + wave * bend * 3.0;
        if (metres(texture(Depth, there).r) < from * dot(ray, Look)) {
            discard;
        }
        fragColor = vec4(texture(Scene, there).rgb, 1.0);
        return;
    }
    vec3 light = sum.rgb / Size.x * 0.72 * cough();
    fragColor = vec4(light * (1.0 - 0.4 * Calm * step(6.0, max(light.r, light.g))), 1.0);
}
