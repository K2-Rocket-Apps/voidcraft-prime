#version 150

// The Movie's soft lights (movie.js P.dot): engines, the charge, the far flash. Alpha is how hot the core is.
in vec4 vertexColor;
in vec2 place;

out vec4 fragColor;

void main() {
    vec3 c = vertexColor.rgb * 2.0;
    float core = vertexColor.a * 2.0;
    float r = min(1.0, length(place));
    float g = pow(1.0 - r, 2.4) + pow(1.0 - r, 9.0) * 1.5 * core;
    fragColor = vec4(1.0 - exp(-c * g), 1.0);
}
