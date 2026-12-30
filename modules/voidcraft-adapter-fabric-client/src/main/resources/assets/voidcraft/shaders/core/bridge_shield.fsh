#version 150
uniform vec4 Desk;
uniform vec4 Style;
uniform vec4 Eye;
uniform vec4 Orbit;
uniform vec4 Viewport;
uniform vec4 Radii;
uniform vec4 Faces;
uniform vec4 Poles;
uniform vec4 Impact, Impact1, Impact2, Impact3, Impact4, Impact5;
in vec4 ink;
out vec4 fragColor;

vec4 hexCell(vec2 p) {
    vec2 s = vec2(1., 1.7320508);
    vec4 c = floor(vec4(p, p - vec2(.5, 1.)) / s.xyxy) + .5;
    vec4 h = vec4(p - c.xy * s, p - (c.zw + .5) * s);
    return dot(h.xy, h.xy) < dot(h.zw, h.zw) ? vec4(h.xy, c.xy) : vec4(h.zw, c.zw + .5);
}

vec3 surface(vec3 d) {
    vec3 a = abs(d), q;
    float charge, id;
    if (a.z >= a.x && a.z >= a.y) {
        charge = d.z >= 0. ? Faces.x : Faces.y;
        id = d.z >= 0. ? 0. : 1.;
        q = vec3(d.xy / a.z, 1.);
    } else if (a.x >= a.y) {
        charge = d.x >= 0. ? Faces.z : Faces.w;
        id = d.x >= 0. ? 2. : 3.;
        q = vec3(d.zy / a.x, 2.);
    } else {
        charge = d.y >= 0. ? Poles.x : Poles.y;
        id = d.y >= 0. ? 4. : 5.;
        q = vec3(d.xz / a.y, 3.);
    }
    vec4 h = hexCell(q.xy * 4.2 + 20.);
    float e = .5 - max(abs(h.x), dot(abs(h.xy), vec2(.5, .8660254)));
    float j = fract(sin(dot(vec3(h.zw, q.z), vec3(12.99, 78.23, 37.72))) * 43758.5);
    float fw = (fwidth(q.x) + fwidth(q.y)) * 4.2;
    float line = 1. - smoothstep(0., .035 + fw * .5, e);
    float f = max(0., 1. - abs(dot(normalize(d / Radii.xyz), normalize(Eye.xyz - d * Radii.xyz))));
    float edge = 1. - smoothstep(0., .05, 1. - max(abs(q.x), abs(q.y)));
    float time = Desk.w * Style.y;
    vec3 colour = mix(vec3(1., .22, .12), ink.rgb, smoothstep(.12, .55, charge));
    float b = (.018 + .55 * pow(f, 2.6) + line * (.05 + .42 * pow(f, 1.4)) + edge * .10 * f)
            * (.35 + .65 * min(charge, 1.3));
    b *= .86 + .14 * sin(time * 1.3 + j * 6.28);
    if (charge <= .001) {
        if (j < .8) discard;
        b = (.12 + line * .5) * f * step(.5, fract(j * 7. + time * .8));
    }
    vec4 waves[6] = vec4[6](Impact, Impact1, Impact2, Impact3, Impact4, Impact5);
    for (int i = 0; i < 6; i++) {
        vec4 wave = waves[i];
        if (wave.w < 0.) break;
        float r = acos(clamp(dot(d, wave.xyz), -1., 1.)), w = wave.w * 1.9;
        b += (exp(-abs(r - w) * 13.) * .9 + exp(-r * r * 18. - wave.w * 3.) * 1.3)
                * exp(-wave.w * 1.9) * (.35 + line * 1.5 + j * .35);
        colour = mix(colour, vec3(1.), exp(-abs(r - w) * 9. - wave.w * 2.) * .5);
    }
    if (Poles.z == id) {
        b += (.10 + line * .35) * (.7 + .3 * sin(time * 6.));
    }
    return colour * b;
}

void main() {
    vec2 pixel = gl_FragCoord.xy * Style.x;
    vec2 offset = (Viewport.xy - vec2(pixel.x, Viewport.z - pixel.y)) / Eye.w;
    vec3 right = vec3(Orbit.x, 0., Orbit.y);
    vec3 up = vec3(-Orbit.y * Orbit.w, Orbit.z, Orbit.x * Orbit.w);
    vec3 front = vec3(-Orbit.y * Orbit.z, -Orbit.w, Orbit.x * Orbit.z);
    vec3 ray = normalize((front + offset.x * right + offset.y * up) / Radii.xyz);
    vec3 origin = Eye.xyz / Radii.xyz;
    float b = dot(origin, ray);
    float det = b * b - dot(origin, origin) + 1.;
    if (det <= 0. || b >= 0.) discard;
    vec3 centre = origin - b * ray;
    vec3 span = sqrt(det) * ray;
    vec3 point = centre + span * Viewport.w;
    float depth = dot(point * Radii.xyz - Eye.xyz, front);
    if (depth < .25) discard;
    gl_FragDepth = 1. - .25 / depth;
    fragColor = vec4(ink.a * sqrt(max(surface(point) * Radii.w, vec3(0.))), ink.a);
}
