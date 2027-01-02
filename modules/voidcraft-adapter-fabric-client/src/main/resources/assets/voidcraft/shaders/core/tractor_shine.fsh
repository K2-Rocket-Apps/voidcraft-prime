#version 150

// What a tractor's light does to the hulls round it: a lamp or the beam itself shining on them, and the held hull's
// block seams lit from the grip outward behind a running front of light. The film's own (tractor handoff, tb-gl.js
// light() and "the grip"), found again from the depth of the picture.
uniform sampler2D Depth;
uniform mat4 ProjMat;
uniform vec2 Screen;
// How light the day is, 0 in space and at night.
uniform float Day;
uniform float Time;
uniform vec3 Look;

// The line it shines from, seen from the camera.
uniform vec3 From;
uniform vec3 To;
// How far the ball drawn for it reaches.
uniform float Room;
// Its colour, and how strongly it shines.
uniform vec4 Lamp;
// Where the lamp is down to half; how far the seams' light has run, how bright they are and how bright its front is.
uniform vec4 Shape;
// From the camera's place to the held hull's own blocks, and the room she takes there.
uniform mat4 Hull;
uniform vec3 Low;
uniform vec3 High;
// 1 for no flicker.
uniform float Calm;

in vec3 at;

out vec4 fragColor;

float metres(vec2 pixel) {
    float depth = texelFetch(Depth, ivec2(clamp(pixel, vec2(0.0), Screen - 1.0)), 0).r;
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

float chance(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

// The film's exposure and curve, undone by the light layer's: see tractor_beam.fsh.
vec3 film(vec3 light) {
    vec3 x = light * 0.92;
    vec3 seen = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    vec3 lit = -log(1.0 - min(pow(seen, vec3(1.0 / 2.2)), vec3(0.985))) / 0.72;
    // By day held back, so that it keeps its colour: see tractor_beam.fsh.
    float most = max(lit.r, max(lit.g, lit.b));
    return lit * pow(max(lit / max(most, 1e-4), 1e-4), vec3(1.4 * Day)) / (1.0 + 1.6 * Day * most);
}

vec3 nearer(vec3 a, vec3 b) {
    return dot(a, a) < dot(b, b) ? a : b;
}

void main() {
    // On the plane one metre ahead of the eye a pixel is a step of its own size, everywhere.
    vec3 ray = at / dot(at, Look);
    vec3 right = dFdx(ray);
    vec3 up = dFdy(ray);
    vec2 pixel = gl_FragCoord.xy;
    vec3 here = ray * metres(pixel);
    vec3 middle = (From + To) * 0.5;
    if (length(here - middle) > Room) {
        discard;
    }
    // Of the two neighbours the one on the same face, so that no edge of a hull lights up by itself.
    vec3 aside = nearer((ray + right) * metres(pixel + vec2(1.0, 0.0)) - here,
            here - (ray - right) * metres(pixel - vec2(1.0, 0.0)));
    vec3 above = nearer((ray + up) * metres(pixel + vec2(0.0, 1.0)) - here,
            here - (ray - up) * metres(pixel - vec2(0.0, 1.0)));
    vec3 normal = normalize(cross(aside, above));
    vec3 eye = normalize(-here);
    normal *= dot(normal, eye) < 0.0 ? -1.0 : 1.0;

    vec3 line = To - From;
    vec3 way = From + line * clamp(dot(here - From, line) / max(dot(line, line), 1e-4), 0.0, 1.0) - here;
    float far = max(length(way), 0.3);
    float shade = 0.34 * (max(dot(normal, way / far), 0.0) * 0.85 + 0.15);
    float fades = 1.0 - smoothstep(2.0, 3.2, far / Shape.x);
    vec3 light = Lamp.rgb * Lamp.a * shade * fades / (1.0 + far * far / (Shape.x * Shape.x));

    vec3 block = (Hull * vec4(here, 1.0)).xyz;
    vec3 across = mat3(Hull) * normal;
    vec3 most = step(max(abs(across).yzx, abs(across).zxy), abs(across));
    vec3 seam = abs(fract(block) - 0.5) * (1.0 - most);
    float edge = max(seam.x, max(seam.y, seam.z));
    float fine = fwidth(edge) * 1.5;
    if (Shape.z > 0.0 && all(greaterThan(block, Low - 0.2)) && all(lessThan(block, High + 0.2))) {
        edge = smoothstep(0.42 - fine, 0.5, edge) * (1.0 - smoothstep(0.25, 0.6, fine * 6.0));
        float d = length(here - To);
        float lit = 1.0 - smoothstep(Shape.y * 0.55, Shape.y, d);
        float front = exp(-(d - Shape.y) * (d - Shape.y) / 4.84) * Shape.w;
        vec3 cell = floor(block - sign(across) * most * 0.5);
        float glint = smoothstep(0.85, 0.97, chance(cell + floor(Time * 9.0))) * 0.6 * (1.0 - Calm);
        float net = edge * (0.55 + 0.45 * sin(d * 0.9 - Time * 7.0)) + glint;
        float rim = pow(1.0 - max(dot(normal, eye), 0.0), 3.0) * 0.128 * lit;
        light += Lamp.rgb * Shape.z * (lit * (net * 0.45 + 0.02) * exp(-d * 0.045) + front * 0.8 + rim);
    }
    // What the sun already lights a lamp hardly changes: without this a whole field turns blue at noon.
    light *= mix(1.0, 0.4, Day);
    // Faint light shows less over a lit hull than over black.
    float shown = max(light.r, max(light.g, light.b));
    fragColor = vec4(film(light) * mix(0.3, 1.0, smoothstep(0.02, 0.3, shown)), 1.0);
}
