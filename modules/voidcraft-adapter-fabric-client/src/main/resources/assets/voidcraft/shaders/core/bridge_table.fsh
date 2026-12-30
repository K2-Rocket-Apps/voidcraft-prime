#version 150
uniform vec4 Desk;
uniform vec4 Style;
uniform vec4 Eye;
uniform vec4 Orbit;
uniform vec4 Viewport;
uniform vec4 Table;
in vec4 ink;
out vec4 fragColor;
float ring(float r, float radius, float width) {
    float d = abs(r - radius), feather = max(fwidth(r), .00001);
    return 1. - smoothstep(width - feather * .2, width + feather, d) + .35 * exp(-d * 38.);
}
void main() {
    vec2 pixel = gl_FragCoord.xy * Style.x;
    vec2 offset = (Viewport.xy - vec2(pixel.x, Viewport.z - pixel.y)) / Eye.w;
    vec3 right = vec3(Orbit.x, 0., Orbit.y);
    vec3 up = vec3(-Orbit.y * Orbit.w, Orbit.z, Orbit.x * Orbit.w);
    vec3 front = vec3(-Orbit.y * Orbit.z, -Orbit.w, Orbit.x * Orbit.z);
    vec3 ray = front + offset.x * right + offset.y * up;
    float dist = (Table.x - Eye.y) / ray.y;
    if (dist <= 0.) discard;
    vec2 uv = (Eye.xz + dist * ray.xz) / Table.y;
    float r = length(uv), angle = atan(uv.y, uv.x) / 6.2831853 + .5;
    if (r > 1.14) discard;
    float t = Desk.w * Style.y;
    float k = ring(r, 1., .005) * .70 + ring(r, .965, .002) * .4;
    k += step(.42, abs(fract(angle * 72.) - .5)) * step(1.01, r) * step(r, 1.045) * .75;
    k += step(.445, abs(fract(angle * 12.) - .5)) * step(1.01, r) * step(r, 1.075) * .9;
    k += ring(r, 1.105, .004) * step(.30, fract(angle * 4. + t * .018)) * .6;
    k += ring(r, .90, .010) * step(.62, fract(angle * 6. - t * .03)) * .20;
    vec2 gap = abs(fract(uv * 9.) - .5), width = max(fwidth(uv * 9.), vec2(.00001));
    vec2 grid = 1. - smoothstep(vec2(0.), width * 1.3, .5 - gap);
    k += max(grid.x, grid.y) * .10 * (1. - smoothstep(.1, .97, r));
    k += .07 * exp(-r * r * 3.2);
    k += pow(fract(angle - t * .06), 14.) * .12 * step(r, .97) * Table.z;
    float pulse = fract(t * .22);
    k += exp(-abs(r - pulse) * 34.) * (1. - pulse) * .28 * Table.z;
    // The target card and rim fill the same number of disclosed hull bands.
    if (Viewport.w >= 0.) {
        float fraction = fract(.75 - angle + 1.);
        k += step(1.055, r) * step(r, 1.092) * step(fraction, Viewport.w) * 1.1;
    }
    if (Table.w > 0.) k += exp(-abs(r - Table.w * 1.3) * 16.) * (1. - Table.w) * 1.5;
    fragColor = vec4(sqrt(max(ink.rgb * k, vec3(0.))), ink.a);
}
