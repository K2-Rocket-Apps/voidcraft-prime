#version 150

// A transporter beam looked into (#1114): a soft body streaked by falling or rising light, a bright sheath round it,
// strands that wind about the passenger, the sheet of light where the body comes apart or together, and the white
// thread it closes to. What each moment shows is TransportFilm's.
uniform sampler2D Depth;
uniform sampler2D Noise;
uniform mat4 ProjMat;
uniform vec2 Screen;
// How light the day is, 0 in space and at night.
uniform float Day;
uniform float Time;
uniform vec3 Look;

// Where the passenger stands, seen from the camera, and which way is up there.
uniform vec3 Feet;
uniform vec3 Up;
// How high it reaches, its radius, how far from its axis any of it is, looks along one ray.
uniform vec4 Shape;
// How bright, where its light begins and ends as a share of its height, how bright the thread is.
uniform vec4 Light;
// The strands' brightness, how far up they have come, which way all of it runs, seed.
uniform vec4 Wind;
// The body: its height, how much of it is gone, how bright the edge is, 1 when it arrives.
uniform vec4 Body;
// The lens: how bright; 1 when an emitter hangs there. Then 1 to hold still, and 1 for torn strands.
uniform vec4 Kind;
uniform vec3 Tint;
// What the emergency's pulse is mixed with, and how much.
uniform vec4 Wave;

in vec3 at;

out vec4 fragColor;

float noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 rg = textureLod(Noise, (i.xy + vec2(37.0, 17.0) * i.z + f.xy + 0.5) / 256.0, 0.0).yx;
    return mix(rg.x, rg.y, f.z);
}

float sq(float x) {
    return x * x;
}

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

// The film's exposure and curve, undone by the light layer's: see tractor_beam.fsh.
vec3 film(vec3 light) {
    vec3 x = light * 0.92;
    vec3 seen = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    vec3 shown = -log(1.0 - min(pow(seen, vec3(1.0 / 2.2)), vec3(0.985))) / 0.72;
    float most = max(shown.r, max(shown.g, shown.b));
    return shown * pow(max(shown / max(most, 1e-4), 1e-4), vec3(1.4 * Day)) / (1.0 + 0.5 * Day * most);
}

// What the strands on one wall add: how wide the wall is, their lean and turn, how many.
vec3 strands(vec3 ray, vec3 d, vec3 w, float qa, float qb, float base, float wall, vec3 side, vec3 other, float time,
        float share, float lean, float pace, float many, vec3 bright, vec3 white) {
    float R = Shape.y * share;
    float q = qb * qb - qa * (dot(w, w) - R * R);
    if (q <= 0.0 || Wind.x <= 0.0) {
        return vec3(0.0);
    }
    q = sqrt(q);
    float top = Wind.y * (Shape.x + 0.1);
    vec3 sum = vec3(0.0);
    for (int i = -1; i <= 1; i += 2) {
        float t = (-qb + float(i) * q) / qa;
        float s = base + dot(ray, Up) * t;
        if (t < 0.02 || t > wall + 0.02 || s < 0.0 || s > min(top, Shape.x)) {
            continue;
        }
        vec3 p = w + d * t;
        float angle = atan(dot(p, other), dot(p, side));
        float turn = (angle - s * lean + time * pace * Wind.z + Wind.w) * many / 6.28318;
        float a = (fract(turn) - 0.5) * 6.28318 / many;
        // Seen along the wall it must not smear, nor be lost far off.
        float thin = 0.030 + t * 0.0016 / max(R, 0.05);
        float line = exp(-sq(a / thin)) * 1.5 + exp(-sq(a / (thin * 4.5))) * 0.20;
        float beat = 0.45 + 0.75 * noise(vec3(floor(turn) * 7.3 + 3.0, s * 2.2 - time * 2.4 * Wind.z, Wind.w));
        if (Kind.w > 0.5) {
            beat *= smoothstep(0.42, 0.54, noise(vec3(floor(turn) * 5.1, s * 4.5, floor(time * 9.0 * (1.0 - Kind.z)) * 1.7))) * 1.7;
        }
        float lead = 1.0 + 2.5 * exp(-sq((s - top + 0.1) / 0.2)) * (1.0 - step(0.999, Wind.y));
        float ends = smoothstep(0.0, 0.25, s) * (1.0 - smoothstep(Shape.x - 0.8, Shape.x - 0.15, s));
        sum += mix(bright, white, line * 0.5) * line * beat * lead * ends * smoothstep(0.25, 1.0, t);
    }
    vec3 lit = sum * Wind.x * Light.x * clamp((Shape.y - 0.05) / 0.3, 0.0, 1.0) * 0.55;
    return mix(lit, lit.g * Wave.rgb * 1.5, Wave.a * 0.5);
}

void main() {
    vec3 ray = normalize(at);
    float high = Shape.x;
    vec3 side = normalize(cross(Up, abs(Up.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0)));
    vec3 other = cross(Up, side);
    float calm = Kind.z;
    float torn = Kind.w;
    float run = Wind.z;
    float seed = Wind.w;
    float time = Time + seed * 3.7;

    // Into the pipe it can fill and out of it, and no further than what stands in the way.
    vec3 d = ray - Up * dot(ray, Up);
    vec3 w = -Feet + Up * dot(Feet, Up);
    float qa = max(dot(d, d), 1e-7);
    float qb = dot(d, w);
    float q = qb * qb - qa * (dot(w, w) - Shape.z * Shape.z);
    if (q <= 0.0) {
        discard;
    }
    q = sqrt(q);
    float from = max((-qb - q) / qa, 0.0);
    float to = (-qb + q) / qa;
    float turn = dot(ray, Up);
    turn = abs(turn) < 1e-5 ? 1e-5 : turn;
    float base = -dot(Feet, Up);
    float first = high * Light.y;
    float last = high * Light.z;
    float ta = (0.0 - base) / turn;
    float tb = (high - base) / turn;
    from = max(from, min(ta, tb));
    to = min(to, max(ta, tb));
    float wall = metres(textureLod(Depth, gl_FragCoord.xy / Screen, 0.0).r) / max(dot(ray, Look), 0.05);
    to = min(to, wall);
    if (to <= from) {
        discard;
    }

    vec3 deep = pow(Tint, vec3(3.2));
    vec3 bright = pow(Tint, vec3(1.7));
    vec3 white = mix(Tint, vec3(1.0), 0.6);
    int steps = int(Shape.w);
    float each = (to - from) / float(steps);
    float jitter = fract(52.9829 * fract(dot(gl_FragCoord.xy, vec2(0.06711, 0.00584)))
            + (calm > 0.5 ? 0.0 : fract(Time * 7.0)));
    float inside = 1.0 - smoothstep(0.0, 1.0, length(w) / Shape.y - 0.6);
    // Seen from in it the light would hide everything: what is near thins.
    float closed = clamp((Shape.y - 0.05) / 0.3, 0.0, 1.0);
    vec3 sum = vec3(0.0);
    for (int i = 0; i < steps; i++) {
        float off = from + (float(i) + jitter) * each;
        vec3 p = ray * off - Feet;
        float s = dot(p, Up);
        p -= Up * s;
        vec2 across = vec2(dot(p, side), dot(p, other));
        // Light pours from the lens into it; its own walls thin away up there.
        float neck = Kind.y * smoothstep(high - 1.0, high - 0.05, s);
        float R = Shape.y * (1.0 - 0.10 * neck);
        float r = length(across);
        float x = r / R;
        if (x > 1.45) {
            continue;
        }
        vec2 dir = across / max(r, 1e-4);
        float angle = atan(dir.y, dir.x);
        float fall = time * 2.6 * run;
        // Long streaks that run with the beam, coarse and fine.
        float veil = noise(vec3(dir * 2.3, s * 0.55 - fall * 0.5) + seed);
        float fine = noise(vec3(dir * 8.5, s * 0.42 - fall) + seed * 2.0);
        fine = fine * fine * fine * 2.6;
        float body = exp(-x * x * 1.5) * (0.25 + 0.9 * veil);
        float sheath = exp(-sq((x - 0.90) * 7.0)) * (0.06 + 1.5 * fine + 0.26 * veil) * (1.0 - 0.92 * neck);
        float down = high - s;
        float pour = Kind.y * exp(-sq(r / (0.09 + 0.42 * down)) * 2.2) * exp(-down * 1.5) * 1.6;
        float pulse = exp(-sq((fract(s * 0.62 - fall * 0.34) - 0.5) * 7.0)) * exp(-sq((x - 0.85) * 3.2));

        if (torn > 0.5) {
            float rip = noise(vec3(dir * 3.0, s * 3.1 + floor(time * (calm > 0.5 ? 0.0 : 9.0)) * 1.7));
            sheath *= 0.45 + 0.9 * smoothstep(0.35, 0.7, rip);
        }

        // The sheet where the body comes apart; arriving there are two, and they close on its middle.
        float edge = (Body.y - 0.15) / 0.7;
        float share = s / Body.x;
        float away = (Body.w > 0.5 ? abs(abs(2.0 * share - 1.0) - edge) * 0.5 : abs(share - edge)) * Body.x;
        float sheet = (exp(-sq(away / 0.035)) * 1.5 + exp(-sq(away / 0.16)) * 0.35) * smoothstep(1.06, 0.9, x)
                * (0.16 + 0.9 * smoothstep(0.45, 0.95, x)) * step(-0.05, share) * step(share, 1.08);

        float shown = smoothstep(first - 0.12, first + 0.12, s + 0.13) * (1.0 - smoothstep(last - 0.45, last, s) * step(Light.z, 0.999));
        // With no emitter over it, it thins away above the head.
        shown *= mix(1.0 - smoothstep(Body.x + 0.25, high, s), 1.0, Kind.y);
        float root = exp(-s * 3.2) * exp(-x * x * 1.3);
        float near = mix(mix(1.0, 0.16, inside), 1.0, smoothstep(0.3, 1.1, off));
        // What the lens throws is brightest at the lens.
        vec3 light = deep * (body * 0.30 * (1.0 - 0.5 * neck) + pulse * 0.34) * near
                + bright * (sheath * 0.42 + root * 0.12 + pour * (0.6 + 0.8 * veil)) * near;
        light = mix(light, light.g * Wave.rgb * 1.5, Wave.a * smoothstep(0.35, 0.9, 0.5 + 0.5 * sin(s * 2.4 - time * 6.28318 * 2.0 * (1.0 - calm))));
        sum += (light * Light.x * closed + mix(bright, white, 0.6) * sheet * Body.z * 0.85) * shown;
    }
    sum *= each * 1.25 * (1.0 - 0.45 * inside);
    // The strands are thinner than a step: where the ray goes in through the wall they run on, and where it comes out.
    sum += strands(ray, d, w, qa, qb, base, wall, side, other, time, 0.80, 2.5, 2.3, 3.0, bright, white);
    sum += strands(ray, d, w, qa, qb, base, wall, side, other, time, 0.97, -1.7, -1.6, 2.0, bright, white) * 0.55;

    // The thread is thinner than a look along the ray: the nearest the ray comes to the middle says it all.
    float t0 = -qb / qa;
    float along = base + dot(ray, Up) * t0;
    float apart = length(w + d * t0);
    float seen = step(0.0, t0) * smoothstep(wall + 0.05, wall - 0.05, t0)
            * smoothstep(first - 0.05, first + 0.25, along) * smoothstep(last + 0.02, last - 0.02, along)
            * mix(1.0 - smoothstep(Body.x + 0.1, high, along), 1.0, Kind.y) * step(0.0, along);
    // From in it the thread would be a wall of white.
    seen *= smoothstep(0.25, 0.8, length(w));
    sum += white * seen * Light.w * (exp(-sq(apart / 0.022)) * 5.0 + exp(-sq(apart / 0.075)) * 0.9)
            + bright * seen * Light.w * exp(-sq(apart / 0.24)) * 0.28;

    // The lens over it.
    vec3 eye = Feet + Up * (high - 0.03);
    float off = dot(eye, ray);
    float miss = length(eye - ray * off);
    float clear = Kind.y * step(0.0, off) * smoothstep(wall + 0.25, wall - 0.05, off);
    sum += clear * Kind.x * (white * exp(-sq(miss / 0.07)) * 2.2 + bright * exp(-sq(miss / 0.22)) * 0.5);

    fragColor = vec4(film(sum), 1.0);
}
