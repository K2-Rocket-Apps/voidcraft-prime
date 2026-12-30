#version 150
uniform vec4 Desk;
uniform vec4 Style;
uniform vec4 Eye;
uniform vec4 Turn;
uniform vec4 Lens;
uniform vec4 Size;
uniform vec4 Reveal;
uniform vec4 Effects;
uniform vec4 Tint;
in vec3 P;
flat in vec3 N;
flat in vec4 material;
out vec4 fragColor;

float hashCell(vec3 c) {
    return fract(sin(dot(c, vec3(12.99, 78.23, 37.72))) * 43758.5);
}

void main() {
    vec3 cell = P / Size.w;
    vec3 fw = fwidth(cell);
    vec3 c = floor(P - N * .5) + .5;
    float j = hashCell(c);
    float spread = 2.5 + Size.y * .30;
    float front = Reveal.x * (Size.y + 4. + spread) - 2. - j * spread;
    if (P.y > Reveal.y + .01 || (Reveal.x < 1. && c.y > front)) discard;
    vec3 v = normalize(Eye.xyz / Eye.w + Size.xyz * .5 - P);
    float facing = dot(N, v);
    vec3 base = material.rgb;
    float a = material.a;
    if (Effects.w > .5) {
        bool emitter = Effects.w > 1.5 && distance(base, vec3(69., 200., 255.) / 255.) < .01;
        if (!emitter) {
            base = Tint.rgb;
            a = .80 * Tint.w;
        }
    }
    vec3 k;
    if (facing >= 0.) {
        float rim = pow(1. - abs(facing), 2.5) * (1. - .30 * Lens.w);
        float z = -.46 * Turn.z + .78 * Turn.w;
        vec3 sun = vec3(-.42 * Turn.x - z * Turn.y, .46 * Turn.w + .78 * Turn.z, -.42 * Turn.y + z * Turn.x);
        float lit = .3 + .7 * max(dot(N, sun), 0.);
        vec3 gap = abs(fract(cell - .5) - .5) / max(fw, vec3(.0001)) + abs(N) * 1e6;
        float line = 1. - clamp(min(gap.x, min(gap.y, gap.z)), 0., 1.);
        line *= .45 * (1. - smoothstep(.12, .30, max(fw.x, max(fw.y, fw.z))));
        k = base * lit + (base * .5 + .5) * rim + (base * .6 + .4) * line;
    } else {
        if (Reveal.y >= Size.y) discard;
        k = vec3(.55, .85, 1.) * .75;
        a = max(a, .55);
    }
    float time = Desk.w * Style.y;
    float band = -1. + fract(time * .2) * (Size.y + 2.);
    float o = (P.y - band) / max(1.4, Size.y * .02);
    k += base * .25 * exp(-o * o);
    k += vec3(1., .62, .22) * exp(-(Reveal.y - P.y) * 2.2) * step(Reveal.y, Size.y + .5) * .5;
    if (Reveal.x < 1.) {
        float e = exp(-max(front - c.y, 0.) * (6. / (Size.y + 5.)));
        k += (Tint.rgb + .35) * e * 1.5;
        a = max(a, e * .9);
    }
    float w = (P.z - Effects.x) / (1. + Size.z * .035);
    float wave = exp(-w * w) * Effects.y;
    k += (Tint.rgb * .7 + .45) * wave;
    a = max(a, wave * .6);
    k += vec3(1., .42, .12) * Reveal.z * .40 * step(.74, hashCell(c + floor(time * 14.)));
    k = 1. - exp(-k * 1.3);
    k *= 1. - .18 * (.5 + .5 * cos(gl_FragCoord.y * 3.14159 / Effects.z + time * 2.));
    a *= Reveal.w;
    fragColor = vec4(k * a, min(1., a * 1.12 + .10 * Reveal.w));
}
