#version 150

// The room one of the tractor's lights reaches: a ball round the line it shines from.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 From;
uniform vec3 To;
uniform float Room;

out vec3 at;

void main() {
    at = (From + To) * 0.5 + Position * Room;
    gl_Position = ProjMat * ModelViewMat * vec4(at, 1.0);
}
