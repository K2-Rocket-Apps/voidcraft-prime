#version 150
in vec4 ink;
in vec3 surface;
flat in vec4 state;
out vec4 fragColor;

void main() {
    vec3 q = abs(surface);
    float largest = max(q.x, max(q.y, q.z));
    vec2 uv = q.x == largest ? surface.yz : q.y == largest ? surface.zx : surface.xy;
    float fw = max(fwidth(uv.x), fwidth(uv.y));
    float edge = 1. - max(abs(uv.x), abs(uv.y));
    float line = (1. - smoothstep(fw * .4, fw * 1.5 + .07, edge))
            * (1. - .85 * smoothstep(.16, .55, fw));
    float light = state.x, shade = state.y, hidden = state.w;
    vec3 colour;
    if (state.z == 3.) {
        float cinder = fract(sin(dot(floor(surface * 2.5), vec3(3.1, 7.7, 1.3))) * 41.);
        colour = vec3(.17, .14, .13) * (.6 + .4 * shade) + vec3(.80, .30, .08) * step(.86, cinder) + line * .10;
    } else {
        colour = ink.rgb * (1. - exp(-shade * light * mix(2.1, 1., hidden)))
                + (ink.rgb * .75 + .25) * (1. - exp(-line * light * mix(.75, .45, hidden)));
    }
    fragColor = vec4(min(colour, vec3(.96)) * ink.a, ink.a);
}
