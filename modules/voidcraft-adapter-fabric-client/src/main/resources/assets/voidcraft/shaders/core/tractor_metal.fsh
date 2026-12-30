#version 150

// Painted steel, bare metal, black mirror and lamps: the approved page's metal (tractor handoff, tb-gl.js P.mesh), lit by
// the world it stands in and by its own field.
uniform sampler2D Noise;
// How the world stood before the light: only the lamps' light is held against it.
uniform sampler2D Depth;
uniform vec2 Screen;
// Where the sun is, unit, and how strong.
uniform vec4 Sun;
// The light of the moment, and how much of its lamps' light this part gives.
uniform vec4 Lamp;
// The middle of the field, metres from the camera, and how far its light reaches.
uniform vec4 Core;
// How strongly the field lights the metal round it.
uniform float Glow;
// 1 to draw the lamps' light alone.
uniform float Only;

in vec3 at;
in vec3 facing;
in vec3 rest;
in vec4 stuff;
in vec2 finish;
// The light the world throws on it, as the game shows it.
in vec3 world;

out vec4 fragColor;

float noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 rg = textureLod(Noise, (i.xy + vec2(37.0, 17.0) * i.z + f.xy + 0.5) / 256.0, 0.0).yx;
    return mix(rg.x, rg.y, f.z);
}

vec3 seen(vec3 light) {
    vec3 x = light * 0.92;
    return pow(clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0), vec3(1.0 / 2.2));
}

// What a mirror there would show: dark below, a cold sky, and the sun.
vec3 around(vec3 r, vec3 world) {
    vec3 sky = mix(vec3(0.012, 0.014, 0.02), vec3(0.09, 0.12, 0.19), smoothstep(-0.4, 0.9, r.y));
    sky += vec3(0.25, 0.18, 0.35) * pow(max(0.0, 1.0 - abs(r.y - 0.15) * 2.0), 3.0) * 0.25;
    sky += world * mix(0.18, 0.75, smoothstep(-0.3, 0.7, r.y));
    return sky + vec3(1.0, 0.95, 0.85) * pow(max(dot(r, Sun.xyz), 0.0), 220.0) * 7.0 * Sun.w;
}

void main() {
    bool lamp = finish.y > 0.0;
    vec3 shine = lamp ? mix(stuff.rgb, Lamp.rgb, stuff.a) * finish.y * Lamp.a * 0.3 : vec3(0.0);
    if (Only > 0.5) {
        if (!lamp || texture(Depth, gl_FragCoord.xy / Screen).r < gl_FragCoord.z - 0.000002) {
            discard;
        }
        vec3 bright = min(seen(shine), vec3(0.985));
        fragColor = vec4(-log(1.0 - bright) / 0.72 * 0.45, 1.0);
        return;
    }
    vec3 n = normalize(facing);
    vec3 v = normalize(-at);
    n = dot(n, v) < 0.0 ? -n : n;
    float metal = lamp ? 0.0 : stuff.a;
    float gloss = 1.0 - finish.x;
    vec3 own = lamp ? vec3(0.03) : stuff.rgb * stuff.rgb;
    vec3 colour = own * (0.88 + 0.24 * (noise(rest * 90.0) * 0.5 + noise(rest * 22.0) * 0.5));
    vec3 around_ = world * world;
    vec3 flat_ = colour * (1.0 - metal * 0.85);

    float day = max(dot(n, Sun.xyz), 0.0);
    float spark = pow(max(dot(n, normalize(Sun.xyz + v)), 0.0), 56.0) * gloss * (1.0 + metal * 2.0);
    vec3 light = (flat_ * vec3(1.0, 0.93, 0.84) * day + vec3(1.0, 0.95, 0.88) * spark * day * 0.4) * Sun.w;
    light += flat_ * (mix(vec3(0.018, 0.026, 0.055), vec3(0.05, 0.06, 0.09), n.y * 0.5 + 0.5)
            + around_ * (0.62 + 0.38 * n.y));
    light += vec3(0.25, 0.4, 0.75) * pow(1.0 - max(dot(n, v), 0.0), 5.0) * 0.07;
    vec3 to = Core.xyz - at;
    float far = max(length(to), Core.w * 0.05);
    light += Lamp.rgb * Glow / (1.0 + far * far / (Core.w * Core.w) * 9.0)
            * (flat_ * (max(dot(n, to / far), 0.0) * 0.85 + 0.15)
            + pow(max(dot(n, normalize(to / far + v)), 0.0), 24.0) * 0.25 * gloss);

    float graze = pow(1.0 - max(dot(n, v), 0.0), 5.0);
    vec3 mirror = mix(vec3(0.04), colour, metal);
    light += around(reflect(-v, n), around_) * (mirror + (1.0 - mirror) * graze) * (0.25 + 0.75 * gloss * gloss);
    fragColor = vec4(seen(light + shine), 1.0);
}
