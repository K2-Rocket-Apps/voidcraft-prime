#version 150
uniform sampler2D Sampler0;
uniform vec4 Style;
uniform vec4 Desk;
in vec2 uv;
in vec3 sight;
in float opacity;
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
    vec3 d = normalize(sight);
    float n = noise3(d * 2.3) * .6 + noise3(d * 5.1) * .3 + noise3(d * 11.) * .1;
    vec3 sky = vec3(.006, .010, .022) + vec3(.02, .045, .10) * smoothstep(.45, .9, n);
    sky += vec3(.035, .016, .05) * smoothstep(.55, .95, noise3(d * 1.7 + 4.));
    for (int layer = 0; layer < 2; layer++) {
        vec3 grid = d * (layer == 0 ? 70. : 140.);
        vec3 cell = floor(grid);
        float h = hash3(cell + float(layer) * 17.);
        if (h > .965) {
            float radius = length(fract(grid) - .5);
            vec3 tint = mix(vec3(.7, .85, 1.), vec3(1., .85, .65), hash3(cell + 5.));
            sky += tint * (1. - smoothstep(0., .3, radius)) * (h - .965) * 26.;
        }
    }
    vec3 source = texture(Sampler0, uv).rgb;
    float value = max(source.r, max(source.g, source.b));
    vec3 exposed = 1. - pow(max(1. - source, vec3(0.)), vec3(2.55 + .55 * Style.y));
    float background = 1. - smoothstep(.01, .13, value);
    // The feed already includes the world's lighting. Recover its midtones and use the
    // bridge camera's exponential shoulder and .86 linear ceiling on pale plating.
    vec3 linear = exposed * exposed;
    vec3 radiance = 1.39 * linear / (1. - .68 * linear);
    vec3 plating = sqrt((1. - exp(-radiance)) * .86);
    vec3 lit = mix(plating, exposed + sqrt(sky) * (1. - exposed), background);
    fragColor = vec4(lit, Desk.z > 0. ? opacity : 0.);
}
