#version 150

// The room a transporter beam's light reaches: a ball round its middle.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Feet;
uniform vec3 Up;
uniform vec4 Shape;

out vec3 at;

void main() {
    at = Feet + Up * Shape.x * 0.5 + Position * Shape.z;
    gl_Position = ProjMat * ModelViewMat * vec4(at, 1.0);
}
