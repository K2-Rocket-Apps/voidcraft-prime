#version 150

// A hole in space seen where it stands: a square on its plane, 3.6 of its radii each way so that the blocks round it
// are drawn too.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 At;
uniform vec3 Bx;
uniform vec3 By;
uniform vec3 Bz;
uniform float Size;

out vec2 place;
out vec3 view;

void main() {
    place = Position.xy * 3.6;
    vec3 w = At + (Bx * place.x + By * place.y) * Size;
    view = vec3(dot(w, Bx), dot(w, By), dot(w, Bz));
    gl_Position = ProjMat * ModelViewMat * vec4(w, 1.0);
}
