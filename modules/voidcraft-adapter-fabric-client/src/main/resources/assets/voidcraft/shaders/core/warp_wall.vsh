#version 150

// The Movie's bubble wall (movie.js P.wall, normal warp): a unit sphere stretched onto her three axes, each as long as
// the bubble's radius on it, with the Movie's slow breathing ripple.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Center;
uniform vec3 AxisX;
uniform vec3 AxisY;
uniform vec3 AxisZ;
uniform float Time;

out vec3 dir;
out vec3 world;
out vec3 normal;

void main() {
    dir = Position;
    float t = mod(Time, 1000.0);
    float k = 1.0 + 0.012 * sin(Position.y * 7.0 + t * 1.7) * sin(Position.z * 5.0 - t * 2.3);
    world = Center + (AxisX * Position.x + AxisY * Position.y + AxisZ * Position.z) * k;
    normal = AxisX * (Position.x / max(dot(AxisX, AxisX), 1e-6)) + AxisY * (Position.y / max(dot(AxisY, AxisY), 1e-6))
            + AxisZ * (Position.z / max(dot(AxisZ, AxisZ), 1e-6));
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}
