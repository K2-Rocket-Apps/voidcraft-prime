#version 150

// A bubble's wall while ships break in through it (movie.js P.wall, normal warp, with its holes): the unit sphere of
// warp_wall, pressed in where a ship leans on it and rippling out from there.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Center;
uniform vec3 AxisX;
uniform vec3 AxisY;
uniform vec3 AxisZ;
uniform float Time;
uniform float Holes;
// For each ship breaking in: where on the wall (a direction from the middle) and how far open the hole is
uniform vec4 At0;
uniform vec4 At1;
uniform vec4 At2;
uniform vec4 At3;
uniform vec4 At4;
// and how hard she pushes, how strong the ripples are, how big the hole gets, and the cracks: 0 to 1 as they grow, then
// 1 and the seconds since it broke.
uniform vec4 Of0;
uniform vec4 Of1;
uniform vec4 Of2;
uniform vec4 Of3;
uniform vec4 Of4;

out vec3 dir;
out vec3 world;
out vec3 normal;

void main() {
    vec4 at[5] = vec4[5](At0, At1, At2, At3, At4);
    vec4 of[5] = vec4[5](Of0, Of1, Of2, Of3, Of4);
    dir = Position;
    float t = mod(Time, 1000.0);
    float k = 1.0 + 0.012 * sin(Position.y * 7.0 + t * 1.7) * sin(Position.z * 5.0 - t * 2.3);
    float near = 9.0;
    float push = 0.0;
    for (int i = 0; i < 5; i++) {
        if (float(i) >= Holes) {
            break;
        }
        float away = acos(clamp(dot(Position, at[i].xyz), -1.0, 1.0));
        if (away < near) {
            near = away;
            push = of[i].x;
        }
        k += of[i].y * 0.030 * sin(away * 24.0 - t * 9.0) * exp(-away * 3.4) * smoothstep(0.0, 0.16, away);
    }
    k -= push * 0.24 * exp(-near * near * 20.0);
    world = Center + (AxisX * Position.x + AxisY * Position.y + AxisZ * Position.z) * k;
    normal = AxisX * (Position.x / max(dot(AxisX, AxisX), 1e-6)) + AxisY * (Position.y / max(dot(AxisY, AxisY), 1e-6))
            + AxisZ * (Position.z / max(dot(AxisZ, AxisZ), 1e-6));
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}
