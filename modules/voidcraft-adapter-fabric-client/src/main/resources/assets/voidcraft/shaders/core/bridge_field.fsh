#version 150
uniform vec4 Field;
uniform vec4 Desk;
uniform vec4 Style;
in vec4 ink;
out vec4 fragColor;

float hash3(vec3 p) {
    return fract(sin(dot(p, vec3(12.99, 78.23, 37.72))) * 43758.5);
}

float plane(vec3 i, vec2 f) {
    return mix(mix(hash3(i), hash3(i + vec3(1, 0, 0)), f.x),
            mix(hash3(i + vec3(0, 1, 0)), hash3(i + vec3(1, 1, 0)), f.x), f.y);
}

float noise3(vec3 p) {
    vec3 i = floor(p), f = fract(p);
    f = f * f * (3. - 2. * f);
    return mix(plane(i, f.xy), plane(i + vec3(0, 0, 1), f.xy), f.z);
}

void main() {
    vec2 p = (gl_FragCoord.xy * Style.x - Field.xy) / max(1., Field.z);
    float t = Desk.w * Style.y, r = length(p);
    vec3 k = mix(vec3(.003, .011, .019), vec3(.0012, .0035, .0075), smoothstep(0., .95, r));
    k += ink.rgb * .040 * exp(-r * r * 6.) * Field.w;
    float n = noise3(vec3(p * 3.2, t * .03));
    k += vec3(.004, .014, .026) * smoothstep(.45, .9, n);
    vec2 grid = p * 46., f = fract(grid) - .5;
    float h = hash3(vec3(floor(grid), 3.));
    if (h > .975) {
        float star = (1. - smoothstep(0., .16, length(f))) * (h - .975) * 18.;
        k += vec3(.5, .8, 1.) * star * (.6 + .4 * sin(t * 1.3 + h * 900.));
    }
    float shaft = 1. - smoothstep(0., .45, abs(p.x) - .12 - p.y * .18);
    shaft *= smoothstep(-.02, .05, p.y) * exp(-p.y * 2.6);
    k += ink.rgb * shaft * .045 * Field.w;
    fragColor = vec4(sqrt(max(k, vec3(0.))), ink.a);
}
