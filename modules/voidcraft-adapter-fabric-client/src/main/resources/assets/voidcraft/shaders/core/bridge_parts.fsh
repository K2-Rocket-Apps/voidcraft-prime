#version 150
uniform vec4 Desk;
uniform vec4 Style;
in vec4 ink;
in vec2 tile;
out vec4 fragColor;

void main() {
    vec2 uv = tile * 2. - 1.;
    float fw = max(fwidth(uv.x), fwidth(uv.y));
    float edge = 1. - max(abs(uv.x), abs(uv.y));
    float line = (1. - smoothstep(fw * .4, fw * 1.5 + .07, edge))
            * (1. - .85 * smoothstep(.16, .55, fw));
    // Three consecutive quads per part, in upper, side and end order.
    float face = floor(ink.a * 255. + .5);
    float side = floor(face / 64.);
    float alpha = mod(face, 64.) / 63.;
    float shade = side < .5 ? .84 : side < 1.5 ? .62 : .42;
    float light = 1. + .06 * sin(Desk.w * 4. + gl_FragCoord.x * Style.x * .002) * Style.y;
    vec3 colour = ink.rgb * (1. - exp(-shade * light * 2.1))
            + (ink.rgb * .75 + .25) * (1. - exp(-line * light * .75));
    fragColor = vec4(min(colour, vec3(.96)), alpha);
}
