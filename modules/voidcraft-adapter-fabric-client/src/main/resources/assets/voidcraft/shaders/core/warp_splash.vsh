#version 150

// The crown of water thrown up round her (mode 0) and the neck of it that hangs on behind her and snaps (mode 1),
// as the Movie has them (movie.js P.crown). Position.x runs up the wall of it, Position.y is the angle.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 At;
uniform vec3 Bx;
uniform vec3 By;
uniform vec3 Bz;
uniform float Size;
uniform float Mode;
uniform float Clock;
uniform float Neck;

out vec3 world;
out vec2 place;

void main() {
    float v = Position.x;
    float a = Position.y;
    float t = max(Clock, 0.0);
    vec3 p;
    if (Mode < 0.5) {
        float tall = 3.3 * t * exp(-t * 1.75) * (0.52 + 0.48 * pow(abs(cos(a * 6.5 + 0.6 * sin(a * 3.0))), 2.5))
                * (0.8 + 0.3 * sin(a * 2.0 + 1.0));
        float r = (0.50 + 1.05 * (1.0 - exp(-t * 2.6)) + 0.14 * t) * (1.0 + 0.42 * v * v * (0.6 + t))
                - 0.12 * sin(v * 3.14) * exp(-t);
        p = vec3(cos(a) * r, sin(a) * r, -tall * v);
    } else {
        float pinch = smoothstep(0.15, 1.05, t);
        float r = 0.44 * (1.0 - 0.55 * v) * (1.0 - 0.96 * pinch * pow(max(sin(v * 3.14159), 0.0), 0.7))
                + 0.35 * pow(1.0 - v, 6.0) + 0.05 * sin(v * 19.0 - t * 9.0 + a * 2.0) * (1.0 - pinch);
        p = vec3(cos(a) * r, sin(a) * r * 0.8, Neck * v);
    }
    place = vec2(a, v);
    world = At + (Bx * p.x + By * p.y + Bz * p.z) * Size;
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}
