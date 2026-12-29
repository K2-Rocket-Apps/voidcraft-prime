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
uniform vec4 Blow0;
uniform vec4 Blow1;
uniform vec4 Blow2;
uniform vec3 Power;

out vec3 dir;
out vec3 world;
out vec3 normal;

// Pushed in where it is struck, wobbling back like a drum.
float dent(vec3 d, vec4 b, float hard) {
    if (b.w < 0.0 || b.w > 2.6) {
        return 0.0;
    }
    float far = acos(clamp(dot(d, b.xyz), -1.0, 1.0));
    float in0 = exp(-far * far * 3.2) * exp(-b.w * 3.0) * cos(b.w * 11.0) * min(b.w * 20.0, 1.0) * 0.30;
    float wave = exp(-pow((far - b.w * 2.4) * 5.0, 2.0)) * exp(-b.w * 1.8) * 0.07;
    return (wave - in0) * hard;
}

void main() {
    dir = Position;
    float t = mod(Time, 1000.0);
    float k = 1.0 + 0.012 * sin(Position.y * 7.0 + t * 1.7) * sin(Position.z * 5.0 - t * 2.3)
            + dent(normalize(Position), Blow0, Power.x) + dent(normalize(Position), Blow1, Power.y) + dent(normalize(Position), Blow2, Power.z);
    world = Center + (AxisX * Position.x + AxisY * Position.y + AxisZ * Position.z) * k;
    normal = AxisX * (Position.x / max(dot(AxisX, AxisX), 1e-6)) + AxisY * (Position.y / max(dot(AxisY, AxisY), 1e-6))
            + AxisZ * (Position.z / max(dot(AxisZ, AxisZ), 1e-6));
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}
