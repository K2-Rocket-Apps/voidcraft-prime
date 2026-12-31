#version 150

// A box round what is marched through: the jet, or the burst. Drawn from its far side, so that it is there with the eye
// inside it.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Middle;
uniform vec3 SideX;
uniform vec3 SideY;
uniform vec3 SideZ;

out vec3 ray;

void main() {
    ray = Middle + SideX * Position.x + SideY * Position.y + SideZ * Position.z;
    gl_Position = ProjMat * ModelViewMat * vec4(ray, 1.0);
}
