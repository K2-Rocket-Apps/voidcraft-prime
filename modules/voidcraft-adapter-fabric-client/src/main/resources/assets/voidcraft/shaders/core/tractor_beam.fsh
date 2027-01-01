#version 150

// One tractor beam, looked into: the approved film beam (tractor handoff, tb-gl.js P.beam) step for step. A soft body
// inside a bright sheath, a white thread down the middle, four strands winding round it and rings running along it.
// Blue while it holds easily, amber and shaking as the load nears its limit.
uniform sampler2D Depth;
uniform sampler2D Noise;
uniform mat4 ProjMat;
uniform vec2 Screen;
// How light the day is, 0 in space and at night.
uniform float Day;
uniform float Time;
uniform vec3 Look;

// Its two ends, seen from the camera.
uniform vec3 From;
uniform vec3 To;
// Radius at the emitter, at the grip, how far from its axis any of it reaches, looks at most along one ray.
uniform vec4 Shape;
// How much of it there is, strain 0..1, which way it runs (over 0 toward the grip), seed.
uniform vec4 State;
// Where it begins and how far it has come, 0..1 of its length; how bright its front is; 1 to leave out the shaking.
uniform vec4 Reach;
// How far its middle is bowed aside.
uniform vec3 Bow;

in vec3 at;

out vec4 fragColor;

float noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 rg = textureLod(Noise, (i.xy + vec2(37.0, 17.0) * i.z + f.xy + 0.5) / 256.0, 0.0).yx;
    return mix(rg.x, rg.y, f.z);
}

float cloud(vec3 p) {
    float sum = 0.0;
    float share = 0.5;
    for (int i = 0; i < 4; i++) {
        sum += share * noise(p);
        p = p * 2.03 + vec3(1.7, 9.2, 3.1);
        share *= 0.5;
    }
    return sum;
}

// pow() of a negative number means nothing.
float sq(float x) {
    return x * x;
}

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

float strand(float angle) {
    return mod(angle + 3.14159, 6.28318) - 3.14159;
}

// What the film's own exposure and curve make of its light, undone by the curve the light layer will put it through,
// so that what reaches the screen is the film's colour.
vec3 film(vec3 light) {
    vec3 x = light * 0.92;
    vec3 seen = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    vec3 shown = -log(1.0 - min(pow(seen, vec3(1.0 / 2.2)), vec3(0.985))) / 0.72;
    // The light layer burns bright light to white by day, for want of room above a bright world. Held back and deeper
    // in colour, the beam stands before that world instead.
    float most = max(shown.r, max(shown.g, shown.b));
    return shown * pow(max(shown / max(most, 1e-4), 1e-4), vec3(1.4 * Day)) / (1.0 + 0.5 * Day * most);
}

void main() {
    vec3 ray = normalize(at);
    vec3 axis = To - From;
    float far = length(axis);
    axis /= far;
    vec3 side = normalize(cross(axis, abs(axis.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0)));
    vec3 up = cross(side, axis);
    float strain = State.y;
    float way = State.z;
    float seed = State.w;
    float first = far * Reach.x;
    float last = far * Reach.y;

    // Into the pipe it can fill and out of it, and no further than what stands in the way.
    vec3 d = ray - axis * dot(ray, axis);
    vec3 w = -From + axis * dot(From, axis);
    float qa = max(dot(d, d), 1e-7);
    float qb = dot(d, w);
    float q = qb * qb - qa * (dot(w, w) - Shape.z * Shape.z);
    if (q <= 0.0) {
        discard;
    }
    q = sqrt(q);
    float from = max((-qb - q) / qa, 0.0);
    float to = (-qb + q) / qa;
    float turn = dot(ray, axis);
    turn = abs(turn) < 1e-5 ? 1e-5 : turn;
    float base = -dot(From, axis);
    float ta = (first - base) / turn;
    float tb = (last - base) / turn;
    from = max(from, min(ta, tb));
    to = min(to, max(ta, tb));
    to = min(to, metres(textureLod(Depth, gl_FragCoord.xy / Screen, 0.0).r) / max(dot(ray, Look), 0.05));
    if (to <= from) {
        discard;
    }

    int steps = int(Shape.w);
    float each = (to - from) / float(steps);
    float calm = Reach.w;
    float jitter = fract(52.9829 * fract(dot(gl_FragCoord.xy, vec2(0.06711, 0.00584)))
            + (calm > 0.5 ? 0.0 : fract(Time * 7.0)));
    vec3 edge = mix(vec3(0.18, 0.45, 1.0), vec3(1.0, 0.42, 0.1), strain);
    vec3 wound = mix(vec3(0.5, 0.42, 1.0), vec3(1.0, 0.66, 0.25), strain);
    vec3 white = mix(vec3(0.78, 0.9, 1.0), vec3(1.0, 0.9, 0.7), strain);
    float shake = strain * strain * Shape.y * 0.28 * (1.0 - calm);
    vec3 sum = vec3(0.0);
    for (int i = 0; i < steps; i++) {
        float off = from + (float(i) + jitter) * each;
        vec3 p = ray * off - From;
        float s = dot(p, axis);
        float u = clamp(s / far, 0.0, 1.0);
        float middle = sin(3.14159 * u);
        p -= axis * s + Bow * middle
                + (side * sin(s * 0.23 + Time * 11.0 + seed) + up * cos(s * 0.17 - Time * 9.0 + seed * 2.0))
                * shake * middle;
        p -= axis * dot(p, axis);
        float R = mix(Shape.x, Shape.y, pow(u, 1.4)) * (1.0 + 0.7 * exp(-u * far / Shape.x * 0.35))
                * (1.0 + 0.12 * sin(s * 0.5 - Time * 3.0 * way) * strain);
        vec2 c = vec2(dot(p, side), dot(p, up)) / R;
        float x = length(c);
        if (x > 1.5) {
            continue;
        }
        float round = atan(c.y, c.x + 1e-6);
        float n = cloud(vec3(c * 1.3, s * 0.07 - Time * 1.9 * way) + seed);
        float body = exp(-x * x * 2.2) * (0.35 + 0.9 * n);
        float sheath = exp(-sq((x - 0.88) * 7.0)) * (0.55 + 0.6 * n);
        float core = exp(-x * x * 22.0);
        float wind = 0.0;
        for (int k = 0; k < 3; k++) {
            float a = strand(round - s / R * 0.42 * (1.0 + 0.6 * strain) + Time * 1.7 * way + float(k) * 2.0944 + seed);
            wind += exp(-a * a * 14.0);
        }
        wind *= exp(-sq((x - 0.6) * 5.0));
        float back = strand(-round - s / R * 0.27 + Time * 1.1 * way + seed * 3.0);
        wind += exp(-back * back * 24.0) * exp(-sq((x - 0.36) * 6.0)) * 0.6;
        float ring = exp(-sq((fract((s / R * 0.5 - Time * 2.6 * way) * 0.32) - 0.5) * 7.0)) * exp(-sq((x - 0.8) * 3.0));
        float front = exp(-sq((s - last) / (R * 0.55))) * Reach.z * exp(-x * x * 1.5);
        // Only its middle comes straight out of the emitter: the wider, the further out it begins, or a flat start shows from aside.
        float root = exp(-sq((s - first) / (R * 0.7))) * 0.9;
        float inside = smoothstep(1.5, 1.1, x) * smoothstep(0.0, R * 0.7, s - first + R * (0.3 - 0.9 * x * x));
        float flicker = 1.0 + (1.0 - calm) * strain * 0.25 * sin(Time * 37.0 + s * 0.3 + seed) * n;
        // The film is never this near. From a few metres its light would hide the emitter, the hull and the beam itself.
        // So close up its haze thins, and what is left is the bright line down its middle and the strands round it.
        float haze = mix(0.12, 1.0, smoothstep(3.0, 26.0, off));
        core *= mix(1.8, 1.0, smoothstep(3.0, 26.0, off));
        wind *= mix(3.0, 1.0, smoothstep(3.0, 26.0, off));
        root *= mix(0.25, 1.0, smoothstep(8.0, 40.0, off));
        sum += (edge * (body * 0.1 + sheath * 0.5 + ring * 0.55) * haze + wound * wind * 1.1 * haze
                + white * (core * 0.7 + front * 4.0 + root * 1.6)) * inside * flicker;
    }
    fragColor = vec4(film(sum * State.x * each * 0.11), 1.0);
}
