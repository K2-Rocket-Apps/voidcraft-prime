#version 150

// Lit as space_sunlight.fsh lights the ships near by, so that one does not change its look on the way in. That pass
// lights less and less of what is farther off; Share says from where to where this takes over from it, in metres,
// whether it works on this picture at all, and 1 when all of the lighting falls to this at every distance.
uniform vec3 Sun;
uniform vec3 SunColor;
// How much of the sun shows, how light the day is, 1 in space.
uniform vec3 Light;
uniform vec4 Share;
uniform vec3 Haze;
// In a warp: the plane of the hole or the water she goes through, past which she is not here, and the light that falls
// on her from it.
uniform vec4 Cut;
uniform vec3 Lamp;
uniform vec3 LampColor;

in vec3 hull;
in vec3 at;
in vec3 facing;
in vec3 side;
in vec3 paint;
in float lamp;

out vec4 fragColor;

float hash(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

// How much of a pattern this many metres wide can be told apart from here.
float told(float metres, float pixel) {
    return 1.0 - smoothstep(0.25, 0.7, pixel / metres);
}

void main() {
    float away = length(at);
    vec3 n = normalize(facing);
    vec3 eye = at / max(away, 0.01);
    float pixel = max(length(fwidth(hull)), 1e-4);
    if (dot(Cut.xyz, at) + Cut.w > 0.0) {
        discard;
    }

    // Blocks, then plates of four and of sixteen, each gone before it would shimmer.
    vec3 into = hull - side * 0.5;
    vec3 seam = abs(fract(hull) - 0.5) * (1.0 - abs(side));
    float line = smoothstep(0.40, 0.5, max(seam.x, max(seam.y, seam.z)));
    float plate = 1.0 - 0.22 * line * told(1.0, pixel);
    plate *= 1.0 + (hash(floor(into)) - 0.5) * 0.10 * told(1.0, pixel);
    plate *= 1.0 + (hash(floor(into / 4.0) + 7.0) - 0.5) * 0.12 * told(4.0, pixel);
    plate *= 1.0 + (hash(floor(into / 16.0) + 19.0) - 0.5) * 0.10 * told(16.0, pixel);
    // In space the ships near by keep the game's own shade on every face of a block, by the way it points on the ship.
    float block = side.y > 0.5 ? 1.0 : side.y < -0.5 ? 0.5 : abs(side.z) > 0.5 ? 0.8 : 0.6;
    vec3 skin = paint * plate * mix(1.0, block, Light.z);

    float toSun = dot(n, Sun);
    float key = smoothstep(-0.06, 0.55, toSun) * Light.x;
    vec3 lit;
    if (Light.z > 0.5) {
        float own = max(Share.w, smoothstep(Share.x, Share.y, away));
        vec3 light = mix(vec3(0.30, 0.34, 0.45), SunColor * 1.15, key);
        // A hull of whole blocks is all small steps, which turn some of a lit side away from the sun and some of a dark
        // side toward it. These cells have lost them: measured on a Tempest at the handover (1 January 2027).
        vec3 soft = mix(vec3(0.40, 0.41, 0.46), SunColor * 0.89, key);
        // Where that pass still lights her a little, this leaves out just what it will add.
        lit = skin * (Share.z > 0.5 ? soft / mix(light, vec3(1.0), own) : mix(vec3(1.0), soft, own));
        // Metal: the sun runs along her where it is thrown toward the eye, and her edge shows against the dark. It
        // comes with distance, whoever lights her, for the ships near by have none; and each plate throws it a little
        // otherwise, so that a whole flat side does not flash white at once.
        float far = smoothstep(Share.x, Share.y * 2.0, away);
        vec3 tilt = vec3(hash(floor(into / 4.0) + 31.0), hash(floor(into / 4.0) + 47.0), hash(floor(into / 4.0) + 61.0));
        vec3 bent = normalize(n + (tilt - 0.5) * 0.16 * told(4.0, pixel));
        float glint = pow(max(dot(reflect(eye, bent), Sun), 0.0), 48.0) * step(0.0, toSun) * Light.x;
        lit += SunColor * glint * 0.14 * far * (0.4 + dot(skin, vec3(0.5)));
        lit += vec3(0.05, 0.07, 0.11) * pow(max(0.0, 1.0 - abs(dot(n, eye))), 4.0) * far;
    } else {
        lit = skin * (0.72 + 0.38 * key) * Light.y;
        lit += SunColor * pow(max(dot(reflect(eye, n), Sun), 0.0), 20.0) * step(0.0, toSun) * 0.14 * Light.x;
    }
    lit += (skin + 0.06) * LampColor * (0.3 + 0.7 * max(dot(n, normalize(Lamp - at + vec3(1e-4))), 0.0));
    // Lamps, windows and engines hold their own light, and more of it is seen in the dark.
    // At the handover they are as bright as the blocks themselves.
    float carry = Light.z > 0.5 ? smoothstep(600.0, 3000.0, away) : 1.0;
    vec3 glow = paint * mix(0.85, 1.35, carry) + 0.10 * carry;
    lit = mix(lit, glow, lamp);
    if (Light.z < 0.5) {
        // Air: she pales into the sky a little at a time, and a lamp later than the hull.
        float air = 1.0 - exp(-away / (lamp > 0.5 ? 26000.0 : 11000.0));
        lit = mix(lit, Haze, min(air, 0.88));
    }
    fragColor = vec4(lit, 1.0);
}
