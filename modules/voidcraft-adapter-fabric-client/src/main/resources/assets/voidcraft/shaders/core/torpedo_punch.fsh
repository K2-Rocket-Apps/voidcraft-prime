#version 150

// What is left of a torpedo that broke a shield: its fire driven through the hole as a jet, and the burst where it meets
// the hull. Everything is from the camera, in metres and seconds. Written for this; the noise is the shield's picture.
//
// Part 0 is the jet, 1 the burst. Smoke 1 draws only what stands in the light's way, over the world; 0 the fire itself,
// into the light.
uniform sampler2D Depth;
uniform sampler2D Noise;
uniform mat4 ProjMat;
uniform vec2 Screen;
uniform vec3 Look;
uniform vec3 Strike;
uniform vec3 Hull;
// Her own axes, so that the fire's pattern turns with her: the way the round flew, and one across it.
uniform vec3 Way;
uniform vec3 Across;
// Age, the burst's reach in metres, the share of the round's power left, and a seed.
uniform vec4 Burst;
// When the jet meets the hull, seconds; its half width, metres; less motion; less flashing.
uniform vec4 Flight;
uniform float Part;
uniform float Smoke;

in vec3 ray;

out vec4 fragColor;

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

float lump(vec3 p) {
    vec3 i = floor(p);
    vec3 f = p - i;
    f = f * f * (3.0 - 2.0 * f);
    vec2 at = (i.xy + vec2(37.0, 17.0) * i.z + f.xy + 0.5) / 256.0;
    vec2 two = textureLod(Noise, at, 0.0).yx;
    return mix(two.x, two.y, f.z);
}

float boil(vec3 p, float fine) {
    float sum = 0.5 * lump(p) + 0.25 * lump(p * 2.03 + 7.1);
    return sum + fine * (0.14 * lump(p * 4.1 + 3.7) + 0.08 * lump(p * 8.3 + 1.9)) + (1.0 - fine) * 0.11;
}

// The colour of fire by its heat: ember red, orange, yellow, then white.
vec3 fire(float heat) {
    vec3 c = mix(vec3(0.55, 0.035, 0.005), vec3(1.0, 0.24, 0.03), smoothstep(0.10, 0.42, heat));
    c = mix(c, vec3(1.0, 0.62, 0.20), smoothstep(0.40, 0.75, heat));
    return mix(c, vec3(1.0, 0.93, 0.80), smoothstep(0.75, 1.15, heat));
}

// Fire's light at x, and how much stands in the way there at y.
vec2 jet(vec3 p, float fine, float along, float wide) {
    float age = Burst.x;
    float head = along * clamp(age / Flight.x, 0.0, 1.0);
    float tail = along * smoothstep(Flight.x * 0.7, Flight.x + 0.38, age);
    vec3 from = p - Strike;
    float s = dot(from, Way);
    vec3 off = from - Way * s;
    float open = wide * mix(0.55, 1.25, smoothstep(0.0, along, s));
    vec3 side = cross(Way, Across);
    vec3 q = vec3(dot(off, Across), dot(off, side), 0.0) / open;
    float run = s / wide * 0.22 - age * (Flight.z > 0.5 ? 0.0 : 9.0);
    float tear = boil(vec3(q.xy * 1.5, run) + Burst.w * 19.0, fine);
    float r = length(q.xy) + (tear - 0.5) * 1.1;
    float ends = smoothstep(tail - wide * 2.0, tail + wide * 1.5, s) * smoothstep(head + wide, head - wide, s);
    float body = smoothstep(1.0, 0.25, r) * ends;
    float core = smoothstep(0.55, 0.0, r) * ends;
    float fade = exp(-3.0 * max(0.0, age - Flight.x));
    return vec2((body * 0.55 + core * 0.9) * fade, body * 0.25);
}

vec2 burst(vec3 p, float fine) {
    float age = Burst.x - Flight.x;
    float reach = Burst.y;
    vec3 from = (p - Hull) / reach;
    // It is thrown back the way the round came, and rolls out over the plating.
    float back = -dot(from, Way);
    vec3 side = cross(Way, Across);
    vec3 q = vec3(dot(from, Across), dot(from, side), back);
    float grown = 1.0 - exp(-7.5 * age);
    float size = 0.25 + 0.85 * grown + 0.16 * age;
    vec3 shape = vec3(q.xy, (q.z - 0.30 * grown) * 1.12);
    float r = length(shape) / size;
    vec3 roll = normalize(shape + 1e-4) * (Flight.z > 0.5 ? 0.2 : 1.0) * (0.9 * grown + 0.35 * age);
    float lumps = boil(shape * 2.3 - roll + Burst.w * 23.0, fine);
    float skin = r + (lumps - 0.47) * 1.9;
    // It thins out before the ball it is marched in ends.
    float body = smoothstep(1.0, 0.72, skin) * smoothstep(1.72, 1.25, length(from));
    // It cools from the outside in, and the deep folds glow longest.
    float cool = exp(-1.55 * age / (0.55 + 0.6 * Burst.z));
    float fold = smoothstep(0.62, 0.36, lumps);
    float heat = cool * (1.25 - 0.55 * r) * mix(0.42, 1.18, fold) - (1.0 - cool) * 0.16;
    float gone = smoothstep(1.0, 0.35, age / (1.9 + 1.2 * Burst.z));
    return vec2(body * max(0.0, heat) * gone, body * gone * (1.0 + 0.9 * smoothstep(0.1, 0.5, age)));
}

void main() {
    vec3 way = normalize(ray);
    float far = metres(texture(Depth, gl_FragCoord.xy / Screen).r) / max(dot(way, Look), 1e-3);
    float in0;
    float out0;
    float along = distance(Strike, Hull);
    float wide = Flight.y;
    if (Part > 0.5) {
        float size = Burst.y * 1.75;
        float b = dot(way, Hull);
        float c = dot(Hull, Hull) - size * size;
        float h = b * b - c;
        if (h <= 0.0) {
            discard;
        }
        in0 = b - sqrt(h);
        out0 = b + sqrt(h);
    } else {
        // A tube from the hole to the hull.
        vec3 o = -Strike;
        float dv = dot(way, Way);
        float ov = dot(o, Way);
        vec3 d1 = way - Way * dv;
        vec3 o1 = o - Way * ov;
        float size = wide * 1.7;
        float a = max(dot(d1, d1), 1e-6);
        float b = dot(o1, d1);
        float h = b * b - a * (dot(o1, o1) - size * size);
        if (h <= 0.0) {
            discard;
        }
        in0 = (-b - sqrt(h)) / a;
        out0 = (-b + sqrt(h)) / a;
        float t0 = (-wide - ov) / (abs(dv) < 1e-5 ? 1e-5 : dv);
        float t1 = (along + wide - ov) / (abs(dv) < 1e-5 ? 1e-5 : dv);
        in0 = max(in0, min(t0, t1));
        out0 = min(out0, max(t0, t1));
    }
    in0 = max(in0, 0.0);
    float stop = min(out0, far);
    if (stop <= in0) {
        discard;
    }
    float steps = Smoke > 0.5 ? 14.0 : 24.0;
    float size = Part > 0.5 ? Burst.y : wide;
    float step1 = (stop - in0) / steps;
    float t = in0 + step1 * fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    // Far off the finest folds are smaller than a pixel.
    float fine = smoothstep(90.0, 30.0, in0 / size);
    vec3 light = vec3(0.0);
    float clear = 1.0;
    for (int i = 0; i < 24; i++) {
        if (float(i) >= steps || clear < 0.02) {
            break;
        }
        vec3 p = way * t;
        vec2 here = Part > 0.5 ? burst(p, fine) : jet(p, fine, along, wide);
        // Nothing is cut off flat where it meets the plating.
        float thick = step1 / size * smoothstep(0.0, 0.12 * size, far - t);
        float stood = exp(-here.y * thick * 3.4);
        light += clear * fire(here.x) * here.x * here.x * thick * (Part > 0.5 ? 11.0 : 5.0);
        clear *= stood;
        t += step1;
    }
    if (Smoke > 0.5) {
        // Soot, a little lighter than black, so that it is seen against space too.
        float soot = (1.0 - clear) * smoothstep(0.05, 0.45, Burst.x - Flight.x);
        fragColor = vec4(vec3(0.050, 0.043, 0.040) * soot, soot * 0.85);
        return;
    }
    float flash = Part > 0.5 ? 1.0 + 1.6 * (1.0 - Flight.w) * exp(-16.0 * (Burst.x - Flight.x)) : 1.0;
    light *= flash * (1.0 - 0.45 * Flight.w);
    // The hottest of it stays fire and does not burn out to a white hole, close up least of all.
    fragColor = vec4(light / (1.0 + 0.42 * max(light.r, max(light.g, light.b))), 1.0);
}
