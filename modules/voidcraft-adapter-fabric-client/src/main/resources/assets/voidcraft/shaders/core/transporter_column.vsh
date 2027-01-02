#version 150

// The room one end of a transporter beam can fill: a box standing on the pad along the deck's own up.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Feet;
uniform vec3 Up;
uniform vec4 Shape;

out vec3 at;

void main() {
    vec3 side = normalize(cross(Up, abs(Up.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0)));
    // Keeps the box's hand, so that its far faces stay its far faces.
    vec3 other = cross(Up, side);
    at = Feet + Up * Shape.x * Position.z + (side * Position.x + other * Position.y) * Shape.z;
    gl_Position = ProjMat * ModelViewMat * vec4(at, 1.0);
}
