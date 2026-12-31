#version 150

// Warp space all round her: a shell round the camera whose every pixel is the Movie's sky shader, looked up in her
// frame (right, up, ahead along her bow).
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Right;
uniform vec3 Up;
uniform vec3 Ahead;

out vec3 dir;

void main() {
    dir = vec3(dot(Position, Right), dot(Position, Up), dot(Position, Ahead));
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
