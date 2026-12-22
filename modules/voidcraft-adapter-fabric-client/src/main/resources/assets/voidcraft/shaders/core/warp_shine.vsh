#version 150

// Boreshot's light on whatever is near a ship as she goes to warp or comes out of it: one square over the picture.

in vec3 Position;        // a corner, 0 to 1

out vec2 vQ;

void main() {
    vQ = Position.xy;
    gl_Position = vec4(Position.xy * 2.0 - 1.0, 0.0, 1.0);
}
