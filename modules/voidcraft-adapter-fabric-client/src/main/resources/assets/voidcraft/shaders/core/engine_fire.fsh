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

// Where it leaves the hull, seen from the camera, and which way it goes.
uniform vec3 Mouth;
uniform vec3 Along;
// Nozzle radius, length now, how wide the box is, how far it runs. Metres.
uniform vec4 Size;
// Thrust now 0..1, seconds since it lit, seconds since it was cut (under 0 while it burns), heat of the nozzle 0..1.
uniform vec4 Burn;
// Seconds since thrust last jumped, how much it jumped, how badly it runs 0..1, seed.
uniform vec4 Kick;
// What sort of engine: how straight, how many shock cells show, how torn, how fast the gas.
uniform vec4 Kind;
// What it blows against: the way out of that surface, and how far off along the jet (a large number for nothing).
uniform vec4 Wall;
uniform vec3 Core;
uniform vec3 Body;
uniform vec3 Fringe;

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

    // Lit: a front that runs out of the nozzle. Cut: the root goes first and the rest flies off.
    float front = Burn.y * 5.0 * L;
    here *= 1.0 - smoothstep(front * 0.8, front + 0.2 * R, z);
    float gone = max(Burn.z, 0.0);
    if (Burn.z >= 0.0) {
        here *= smoothstep(0.0, 1.0, (z - gone * 3.2 * L) / (0.35 * L) + 0.6 + tear) * exp(-4.0 * gone);
    }

    // The heart: a needle of white, and a bright diamond where each cell's shocks cross.
    float needle = exp(-sq(r / (0.30 * wide))) * exp(-n * 2.2) * (0.75 + 0.6 * fine);
    float mid = abs(fract(in1) - 0.5) * 2.0;
    float diamond = Kind.y * pow(clamp(1.0 - mid * 1.5 - r / (0.62 * wide), 0.0, 1.0), 1.3) * 2.0 * exp(-n * 3.2) * smoothstep(0.2, 0.5, in1);
    // Thrust jumping sends a bright slug down it.
    float far1 = z / L - Kick.x * 3.4;
    float slug = Kick.y * exp(-far1 * far1 * 40.0) * step(Kick.x, 1.0);

    float thin = 0.35 + 0.65 * thrust;
    float hot = here * (needle * 3.0 + diamond * 3.4 + slug * 1.1);
    float streak = 0.55 + 0.9 * smoothstep(0.35, 0.8, noise(vec3(c / R * 3.4, z / R * 0.16 - run * 0.8)));
    // The sheath: brighter at its skin, where it burns against what is round it, and torn into tongues.
    float skin1 = smoothstep(0.35, 0.8, edge) * (1.0 - smoothstep(0.8, 1.2, edge));
    float warm = here * (0.30 + 0.9 * big + 0.7 * skin1 * fine) * streak * (1.0 - 0.40 * n);

    vec3 light = Core * hot * (0.8 + 0.6 * thrust) + vec3(1.0) * hot * hot * 0.16;
    vec3 tint = mix(Body, Fringe, clamp(edge * 0.55 + n * 0.55 + tear * 0.3, 0.0, 1.0));
    light += tint * warm * 1.5;
    float stuff = here * (0.5 + big);

    // The throat glows with its own heat, and longer than the jet.
    float ring = exp(-sq((r - 0.62 * R) / (0.20 * R))) + 0.5 * exp(-sq(r / (0.5 * R)));
    light += (vec3(1.0, 0.36, 0.10) * 0.8 + Core * 0.7 * thrust) * ring * exp(-sq(z / (0.16 * R))) * Burn.w * 2.2;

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
        sheet *= smoothstep(Wall.w, Wall.w + 0.15 * L, front) * (Burn.z >= 0.0 ? exp(-5.0 * gone) : 1.0);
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
    vec3 a = (vec3(-Size.z, -Size.z, -Size.x) - o) * inv;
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
    int steps = Lens > 0.5 ? 5 : int(clamp(6.0 + shown * 0.35, 7.0, 20.0));
    float each = (to - from) / float(steps);
    float jitter = fract(52.9829 * fract(dot(gl_FragCoord.xy, vec2(0.06711, 0.00584))) + (Calm > 0.5 ? 0.0 : fract(Time * 7.0)));
    vec4 sum = vec4(0.0);
    for (int i = 0; i < steps; i++) {
        vec3 p = ray * (from + each * (float(i) + jitter)) - Mouth;
        sum += fire(p, side, up);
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
