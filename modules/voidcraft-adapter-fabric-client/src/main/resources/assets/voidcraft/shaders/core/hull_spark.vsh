#version 150

// The sparks a hit knocks out of polarized plating: one mesh of streaks, each with its own way, speed and life, thrown
// out round the face that was hit. Nothing is kept between frames: where a spark is follows from the hit's age.

// Which spark, which side of the streak (-1, 1) and which end (0 the tail, 1 the head).
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
// The hit from the camera, its outward way, its age in ticks, its size 0 to 1 and a number of its own.
uniform vec3 At;
uniform vec3 Out;
uniform float Age;
uniform float Size;
uniform float Seed;
// A screen dot's share of the distance: no streak is thinner than that, so none shimmers far away.
uniform float Dot;

out vec2 along;
out float heat;

float hash(float n) {
    vec3 q = fract(vec3(n, n * 1.37 + 0.21, n * 0.73 + 0.57) * 0.1031 + Seed * vec3(0.317, 0.731, 0.177));
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z * 7.0);
}

vec3 place(vec3 way, float speed, float age) {
    return At + way * (speed * (1.0 - exp(-max(age, 0.0) * 0.16)) / 0.16) + Out * 0.06;
}

void main() {
    float i = Position.x;
    float life = (5.0 + 17.0 * hash(i + 0.3) * hash(i + 7.9)) * (0.6 + 0.7 * Size);
    along = vec2(Position.y, Position.z);
    heat = 1.0 - Age / life;
    // A small hit throws fewer.
    if (heat <= 0.0 || hash(i + 51.0) > 0.25 + 0.75 * Size) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    vec3 side = normalize(abs(Out.y) > 0.5 ? cross(Out, vec3(1, 0, 0)) : cross(Out, vec3(0, 1, 0)));
    vec3 over = cross(Out, side);
    float turn = 6.28318 * hash(i + 13.0);
    // Most fly low over the plates, some straight out.
    float lift = 0.12 + 1.1 * pow(hash(i + 29.0), 2.0);
    vec3 way = normalize((side * cos(turn) + over * sin(turn)) * (1.0 - 0.45 * lift) + Out * lift);
    float speed = (0.10 + 0.55 * hash(i + 41.0)) * (0.45 + 1.1 * Size);
    vec3 head = place(way, speed, Age + 0.3);
    vec3 tail = place(way, speed, Age - 0.9 - 0.8 * Size);
    vec3 spot = mix(tail, head, Position.z);
    vec3 across = cross(head - tail, spot);
    across /= max(length(across), 1.0e-5);
    float width = max((0.012 + 0.022 * Size) * (0.4 + 0.6 * heat), length(spot) * Dot * 0.8);
    gl_Position = ProjMat * ModelViewMat * vec4(spot + across * Position.y * width, 1.0);
}
