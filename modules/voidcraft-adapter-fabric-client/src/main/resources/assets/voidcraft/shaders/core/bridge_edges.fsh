#version 150
uniform vec4 Edge;
uniform vec4 Desk;
uniform vec4 Style;
in vec4 stroke;
in float height;
out vec4 fragColor;

void main() {
    if (height > Edge.x || stroke.a < .004) discard;
    fragColor = vec4(stroke.rgb * stroke.a, stroke.a);
}
