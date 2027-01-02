#version 150

// A ship's shield on a console's light table: her own bubble, so thin it never hides her. Each face is drawn
// from the server's figures for it alone. A charged one is a lit rim of hexagons in her field's colour, a
// collapsed one a few cells guttering where it stood, a lowered one its bare outline.

// x: GUI pixels to a framebuffer pixel; y: 0 to hold still; z: the clock, seconds; w: the whole's strength.
uniform vec4 Style;
// xyz: the eye from the bubble's centre, blocks; w: the focal length, GUI pixels.
uniform vec4 Eye;
// The view's turn and tilt: cosine and sine of each.
uniform vec4 Orbit;
// xy: where the camera's centre lands; z: the window's height, GUI pixels; w: 1 the far side, -1 the near.
uniform vec4 Viewport;
// xyz: the bubble's radii, blocks.
uniform vec4 Radii;
// The projection's two depth terms, so the bubble and the hull share one depth.
uniform vec4 Lens;
// One a face, in ShieldRegion's order. rgb: its colour; a: its charge, -1 collapsed, -2 lowered.
uniform vec4 Face0, Face1, Face2, Face3, Face4, Face5;
// xyz: a hit's direction on the unit bubble; w: its age, seconds, negative for none.
uniform vec4 Hit0, Hit1, Hit2, Hit3, Hit4, Hit5;

out vec4 fragColor;

vec4 hexagon(vec2 p) {
    vec2 s = vec2(1.0, 1.7320508);
    vec4 c = floor(vec4(p, p - vec2(0.5, 1.0)) / s.xyxy) + 0.5;
    vec4 h = vec4(p - c.xy * s, p - (c.zw + 0.5) * s);
    return dot(h.xy, h.xy) < dot(h.zw, h.zw) ? vec4(h.xy, c.xy) : vec4(h.zw, c.zw + 0.5);
}

vec3 surface(vec3 d) {
    vec3 a = abs(d);
    vec2 q;
    int face;
    if (a.z >= a.x && a.z >= a.y) {
        face = d.z >= 0.0 ? 0 : 1;
        q = d.xy / a.z;
    } else if (a.x >= a.y) {
        face = d.x >= 0.0 ? 2 : 3;
        q = d.zy / a.x;
    } else {
        face = d.y >= 0.0 ? 4 : 5;
        q = d.xz / a.y;
    }
    vec4 faces[6] = vec4[6](Face0, Face1, Face2, Face3, Face4, Face5);
    vec3 colour = faces[face].rgb;
    float charge = faces[face].a;
    vec4 h = hexagon(q * 4.2 + 20.0);
    float inside = 0.5 - max(abs(h.x), dot(abs(h.xy), vec2(0.5, 0.8660254)));
    float j = fract(sin(dot(vec3(h.zw, float(face)), vec3(12.99, 78.23, 37.72))) * 43758.5);
    float fw = (fwidth(q.x) + fwidth(q.y)) * 4.2;
    float line = 1.0 - smoothstep(0.0, 0.035 + min(fw, 1.0) * 0.5, inside);
    float f = max(0.0, 1.0 - abs(dot(normalize(d / Radii.xyz), normalize(Eye.xyz - d * Radii.xyz))));
    float seam = 1.0 - smoothstep(0.0, 0.05, 1.0 - max(abs(q.x), abs(q.y)));
    float time = Style.z * Style.y;
    float b;
    if (charge < -1.5) {
        b = seam * 0.10 * (0.3 + f);
    } else if (charge < 0.0) {
        float gutter = Style.y > 0.5 ? step(0.5, fract(j * 7.0 + time * 0.8)) : 1.0;
        b = step(0.8, j) * (0.10 + line * 0.5) * (0.25 + f) * gutter + seam * 0.22 * (0.3 + f);
    } else {
        b = (0.001 + 0.16 * pow(f, 6.0) + line * (0.022 + 0.24 * pow(f, 2.6)) + seam * 0.15 * f)
                * (0.35 + 0.65 * min(charge, 1.3));
        b *= 0.86 + 0.14 * sin(time * 1.3 + j * 6.28);
    }
    vec4 hits[6] = vec4[6](Hit0, Hit1, Hit2, Hit3, Hit4, Hit5);
    for (int i = 0; i < 6; i++) {
        vec4 hit = hits[i];
        if (hit.w < 0.0) {
            continue;
        }
        float r = acos(clamp(dot(d, hit.xyz), -1.0, 1.0));
        float front = hit.w * 1.9;
        b += (exp(-abs(r - front) * 13.0) * 0.9 + exp(-r * r * 18.0 - hit.w * 3.0) * 1.3) * exp(-hit.w * 1.9)
                * (0.35 + line * 1.5 + j * 0.35);
        colour = mix(colour, vec3(1.0), exp(-abs(r - front) * 9.0 - hit.w * 2.0) * 0.5);
    }
    return colour * b;
}

void main() {
    vec2 pixel = gl_FragCoord.xy * Style.x;
    vec2 offset = (Viewport.xy - vec2(pixel.x, Viewport.z - pixel.y)) / Eye.w;
    vec3 left = vec3(Orbit.x, 0.0, Orbit.y);
    vec3 up = vec3(-Orbit.y * Orbit.w, Orbit.z, Orbit.x * Orbit.w);
    vec3 front = vec3(-Orbit.y * Orbit.z, -Orbit.w, Orbit.x * Orbit.z);
    vec3 ray = normalize((front + offset.x * left + offset.y * up) / Radii.xyz);
    vec3 origin = Eye.xyz / Radii.xyz;
    float b = dot(origin, ray);
    float det = b * b - dot(origin, origin) + 1.0;
    vec3 point = origin - b * ray + sqrt(max(det, 0.0)) * ray * Viewport.w;
    vec3 light = surface(normalize(point));
    if (det <= 0.0 || b >= 0.0) {
        discard;
    }
    float away = dot(point * Radii.xyz - Eye.xyz, front);
    gl_FragDepth = clamp(0.5 * (Lens.y / max(away, 0.001) - Lens.x) + 0.5, 0.0, 1.0);
    fragColor = vec4(sqrt(max(light * Style.w, vec3(0.0))), 1.0);
}
