#version 150

// The Movie's trails and streaks (movie.js P.line): bright along the middle of the strip, a white core where it is hot.
in vec4 vertexColor;
in vec2 place;

out vec4 fragColor;

void main() {
    vec3 c = vertexColor.rgb * 2.0;
    float x = 1.0 - place.x * place.x;
    fragColor = vec4(c * x * x + vec3(1.0) * pow(x, 9.0) * 0.8 * max(c.r, c.b), 1.0);
}
