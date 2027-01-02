#version 150

// What a transporter beam's light does to what is round it, found from the depth of the picture: the deck, the walls
// and the ceiling lit in their own colours, the ring that runs out over the deck, and the light on the passenger's
// outline. Where the body has holes each hole has an outline, so the edge it comes apart along burns by itself.
uniform sampler2D Depth;
uniform sampler2D Scene;
uniform mat4 ProjMat;
uniform vec2 Screen;
// How light the day is, 0 in space and at night.
uniform float Day;
uniform float Time;
uniform vec3 Look;

uniform vec3 Feet;
uniform vec3 Up;
// How high the beam is, its radius, how far the ball drawn for it reaches, how far its light is down to half.
uniform vec4 Shape;
// The lamp's brightness, the ring's radius and its brightness, 1 to hold still.
uniform vec4 Lamp;
// The passenger's height, how bright their outline is, where the beam's light begins and ends.
uniform vec4 Body;
uniform vec3 Tint;

in vec3 at;

out vec4 fragColor;

float metres(vec2 pixel) {
    float depth = texelFetch(Depth, ivec2(clamp(pixel, vec2(0.0), Screen - 1.0)), 0).r;
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

float sq(float x) {
    return x * x;
}

// The film's exposure and curve, undone by the light layer's: see tractor_beam.fsh.
vec3 film(vec3 light) {
    vec3 x = light * 0.92;
    vec3 seen = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    vec3 lit = -log(1.0 - min(pow(seen, vec3(1.0 / 2.2)), vec3(0.985))) / 0.72;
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
    vec3 above = dFdy(ray);
    vec2 pixel = gl_FragCoord.xy;
    float deep = metres(pixel);
    vec3 here = ray * deep;
    vec3 from = here - Feet;
    float s = dot(from, Up);
    vec3 across = from - Up * s;
    float r = length(across);
    // The deck below and the deck above are other rooms.
    if (r > Shape.z || s < -0.75 || s > Shape.x + 0.6) {
        discard;
    }
    // Of the two neighbours the one on the same face, so that no edge lights up by itself.
    vec3 aside = nearer((ray + right) * metres(pixel + vec2(1.0, 0.0)) - here,
            here - (ray - right) * metres(pixel - vec2(1.0, 0.0)));
    vec3 over = nearer((ray + above) * metres(pixel + vec2(0.0, 1.0)) - here,
            here - (ray - above) * metres(pixel - vec2(0.0, 1.0)));
    vec3 normal = normalize(cross(aside, over));
    vec3 eye = normalize(-here);
    normal *= dot(normal, eye) < 0.0 ? -1.0 : 1.0;

    // The beam is a line of light; three places on it stand for the whole.
    float lit = 0.0;
    for (int i = 0; i < 3; i++) {
        float h = mix(Body.z, Body.w, 0.1 + 0.4 * float(i)) * Shape.x;
        vec3 way = Feet + Up * h - here;
        // The passenger stands in the beam: what is that near is lit from all round it.
        float far = max(length(way), 0.55);
        float shade = max(dot(normal, way / far), 0.0) * 0.85 + 0.15;
        lit += shade / (1.0 + far * far / (Shape.w * Shape.w)) / 3.0;
    }
    float fades = 1.0 - smoothstep(Shape.z * 0.55, Shape.z * 0.95, length(vec2(r, max(abs(s - Shape.x * 0.5) - Shape.x * 0.5, 0.0))));
    vec3 own = texelFetch(Scene, ivec2(pixel), 0).rgb;
    float grey = dot(own, vec3(0.2126, 0.7152, 0.0722));
    // Its own colour where the picture shows it, and half the light plain where the room is black.
    vec3 skin = mix(vec3(0.5), mix(vec3(1.0), own / max(grey, 0.06), 0.6) * 0.5, smoothstep(0.01, 0.1, grey)) * (0.45 + 1.1 * grey);
    // The streaks in the beam stir the light on the deck.
    // On the beam's own line there is no angle, and what atan makes of none is the driver's affair.
    float angle = r < 1e-4 ? 0.0 : atan(dot(across, normalize(cross(Up, vec3(0.31, 0.2, 0.93)))), dot(across, normalize(cross(Up, cross(Up, vec3(0.31, 0.2, 0.93))))));
    float stir = 1.0 + 0.22 * (1.0 - Lamp.w) * sin(angle * 7.0 + Time * 3.1) * sin(angle * 4.0 - Time * 2.3) * smoothstep(0.5, 1.4, r);
    // Bluer than the beam looks: on a warm wall its own colour turns green.
    vec3 cool = pow(Tint, vec3(2.4)) * vec3(1.25, 0.80, 1.05);
    vec3 light = cool * skin * lit * stir * fades * Lamp.x * 1.5;

    // The pool on the pad, and the ring over the deck: it takes steps and sills with it.
    float low = exp(-sq(s / 0.16)) * max(dot(normal, Up), 0.25);
    light += pow(Tint, vec3(1.5)) * exp(-sq(r / (Shape.y * 0.95))) * low * Lamp.x * 0.14;
    float gap = r - Lamp.y;
    float thin = 0.022 + Lamp.y * 0.006;
    // Sharp before, and a wake behind it.
    light += (mix(Tint, vec3(1.0), 0.4) * exp(-sq(gap / thin)) * 1.1
            + cool * exp(min(gap, 0.0) / (0.10 + 0.14 * Lamp.y)) * 0.16 * step(gap, thin)) * low * Lamp.z;

    // The passenger: what stands in the beam with nothing close behind it.
    if (Body.y > 0.0 && r < 0.75 && s > 0.03 && s < Body.x + 0.3) {
        float reach = clamp(0.020 / max(length(right) * deep, 1e-5), 1.0, 14.0);
        float edge = 0.0;
        for (int i = 0; i < 8; i++) {
            float a = float(i) * 0.785398 + 0.3;
            float behind = metres(pixel + vec2(cos(a), sin(a)) * reach) - deep;
            edge += smoothstep(0.10, 0.35, behind);
        }
        edge = smoothstep(0.5, 4.0, edge);
        float rim = pow(1.0 - max(dot(normal, eye), 0.0), 3.0) * 0.3;
        light += (mix(Tint, vec3(1.0), 0.2) * edge * 0.9 + cool * rim) * Body.y;
    }
    light *= mix(1.0, 0.45, Day);
    if (max(light.r, max(light.g, light.b)) < 0.002) {
        discard;
    }
    float shown = max(light.r, max(light.g, light.b));
    fragColor = vec4(film(light) * mix(0.3, 1.0, smoothstep(0.02, 0.3, shown)), 1.0);
}
