#version 150
uniform vec4 Desk;
uniform vec4 Style;
in vec4 beam;
in float side;
in float travel;
flat in int label;
out vec4 fragColor;

void main() {
    vec3 colours[8] = vec3[8](vec3(53,230,207), vec3(255,127,194), vec3(134,170,255), vec3(245,185,58),
        vec3(185,238,95), vec3(210,165,255), vec3(79,227,255), vec3(255,75,87));
    float g = max(0., 1. - side * side);
    float t = Desk.w * Style.y;
    vec3 rgb = colours[clamp((label & 15) - 1, 0, 7)] / 255.;
    if (travel < -.5) {
        float flicker = step(.93, fract(sin(floor(t * 9.) * 7.1 + floor(-travel)) * 91.));
        fragColor = vec4((vec3(.10,.03,.02) + vec3(.8,.3,.1) * flicker * .5) * g * beam.a, 1.);
    } else if (label > 15) {
        float behind = max(0., travel);
        vec3 head = rgb * (.35 + 1.1 * exp(-behind * .16)) + vec3(exp(-behind * .55));
        fragColor = vec4(head * beam.a * g, 1.);
    } else {
        float pulse = pow(fract(travel * .045 - t * 1.15), 7.);
        fragColor = vec4((rgb * (.26 + 1.5 * pulse) + vec3(pulse * g * .5)) * beam.a * g, 1.);
    }
}
