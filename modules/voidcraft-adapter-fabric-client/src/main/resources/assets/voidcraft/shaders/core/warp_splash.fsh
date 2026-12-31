#version 150

// The splash's light: clear water, streaked up its wall, white along its lip. Colour is multiplied by its alpha.
uniform float Mode;
uniform float Strength;
uniform vec3 Tint;

in vec3 world;
in vec2 place;

out vec4 fragColor;

void main() {
    vec3 v = normalize(-world);
    vec3 n = normalize(cross(dFdx(world), dFdy(world)));
    if (dot(n, v) < 0.0) {
        n = -n;
    }
    float rim = pow(1.0 - dot(n, v), 2.0);
    float glint = pow(max(dot(reflect(-v, n), normalize(vec3(0.4, 0.8, 0.45))), 0.0), 22.0);
    float lip = Mode < 0.5 ? smoothstep(0.86, 1.0, place.y) : 0.0;
    float streak = 0.5 + 0.5 * sin(place.x * 39.0 + sin(place.y * 7.0) * 2.0);
    vec3 c = Tint * (0.10 + 0.7 * rim + 0.22 * streak) + vec3(0.8, 0.95, 1.0) * (glint * 1.6 + lip * 0.9)
            + vec3(1.0, 0.62, 0.28) * rim * rim * 0.5;
    float alpha = Strength * clamp(0.26 + 0.75 * rim + glint + lip * 0.6, 0.0, 0.97);
    fragColor = vec4(sqrt(1.0 - exp(-c * 1.5)) * alpha, alpha);
}
