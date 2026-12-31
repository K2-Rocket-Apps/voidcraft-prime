#version 150

// Water by its light alone: dark face on, bright where it slopes, two lamps glinting off it. Colour is already
// multiplied by its alpha.
uniform vec3 Bz;
uniform float Strength;
uniform vec3 Tint;
uniform float Size;

in vec3 world;
in float edge;
in float jet;

out vec4 fragColor;

void main() {
    vec3 v = normalize(-world);
    vec3 n = normalize(cross(dFdx(world), dFdy(world)));
    // Near the middle the sheet's triangles are slivers whose slope is noise: it lies flat there.
    n = normalize(mix(Bz * sign(dot(Bz, v)), n * sign(dot(n, v)), smoothstep(0.05, 0.13, edge)));
    float rim = pow(1.0 - max(dot(n, v), 0.0), 2.5);
    float slope = 1.0 - abs(dot(n, Bz));
    float cold = pow(max(dot(reflect(-v, n), normalize(vec3(0.4, 0.8, 0.45))), 0.0), 26.0);
    float warm = pow(max(dot(reflect(-v, n), normalize(vec3(-0.6, 0.3, -0.5))), 0.0), 10.0);
    vec3 c = Tint * (0.09 + 0.30 * rim + 0.42 * slope) + vec3(0.75, 0.93, 1.0) * (cold * 1.3 + pow(slope, 3.0) * 0.22)
            + vec3(1.0, 0.62, 0.28) * warm * 0.45;
    float alpha = Strength * (1.0 - smoothstep(0.6, 1.0, edge)) * clamp(0.34 + 0.45 * rim + slope * 0.8 + cold, 0.0, 0.92);
    // The Movie sees the jet from two of her lengths off. Someone who has just climbed off her has it go past their
    // face, where one even blue would be a flat wall. Close to, and only there, it is a round column of clear water:
    // deepest through its middle, nothing at its edges, and thinner the nearer it is.
    float off = length(world) / Size;
    float near = smoothstep(0.05, 0.3, jet) * (1.0 - smoothstep(0.7, 1.6, off));
    float column = pow(max(dot(n, v), 0.0), 1.6) * (0.12 + 0.38 * smoothstep(0.1, 1.0, off));
    alpha *= mix(1.0, column, near);
    fragColor = vec4(sqrt(1.0 - exp(-c * 1.6)) * alpha, alpha);
}
