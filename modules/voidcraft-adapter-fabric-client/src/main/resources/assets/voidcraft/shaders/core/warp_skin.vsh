#version 150

// Light wrapped tight round her hull and streaming off behind her like a comet (movie.js P.skin). It follows her own
// outline: sixteen slices of her from the bow back, each its middle (x, y) and its half width and height.
// Position.x runs from ahead of the bow to the end of the tail, Position.y is the angle.
in vec3 Position;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 At;
uniform vec3 Bx;
uniform vec3 By;
uniform vec3 Bz;
// Four slices a matrix, a column each.
uniform mat4 SlicesA;
uniform mat4 SlicesB;
uniform mat4 SlicesC;
uniform mat4 SlicesD;
uniform vec3 Hull;
uniform float Time;
uniform float Tail;

out vec3 world;
out vec3 place;

const float BOW = 0.10;
const float STERN = 0.54;

vec4 slice(int i) {
    return i < 4 ? SlicesA[i] : i < 8 ? SlicesB[i - 4] : i < 12 ? SlicesC[i - 8] : SlicesD[i - 12];
}

void main() {
    float t = mod(Time, 1000.0);
    float v = Position.x;
    float a = Position.y;
    float along = clamp((v - BOW) / (STERN - BOW), 0.0, 1.0) * 15.0;
    int i = min(int(along), 14);
    vec4 q = mix(slice(i), slice(i + 1), along - float(i));
    float z;
    float k = 1.0;
    if (v < BOW) {
        float f = v / BOW;
        z = Hull.z * 0.5 + Hull.y * 0.35 * (1.0 - f) * (1.0 - f);
        k = 0.55 + 0.45 * sqrt(f);
    } else if (v < STERN) {
        z = Hull.z * (0.5 - (v - BOW) / (STERN - BOW));
    } else {
        float f = (v - STERN) / (1.0 - STERN);
        z = -Hull.z * 0.5 - Tail * f * f * (0.35 + 0.65 * f) - Tail * 0.05 * f;
        k = mix(1.0, 0.16, pow(f, 0.55));
        q.xy *= 1.0 - f;
        q.xy += vec2(sin(f * 5.0 - t * 3.1), cos(f * 4.3 - t * 2.6)) * Hull.x * 0.10 * f * (1.0 - 0.4 * f);
        float round = max(q.z, q.w) * 0.72 + min(q.z, q.w) * 0.28;
        q.zw = mix(q.zw, vec2(round), smoothstep(0.0, 0.55, f));
    }
    float boxy = mix(0.34, 0.8, smoothstep(0.5, 0.8, v));
    vec2 c = vec2(sign(cos(a)) * pow(abs(cos(a)) + 1e-4, boxy), sign(sin(a)) * pow(abs(sin(a)) + 1e-4, boxy));
    k *= 1.0 + (0.012 + 0.10 * smoothstep(0.5, 1.0, v)) * (sin(a * 5.0 + z * 0.21 + t * 9.0) + sin(a * 3.0 - z * 0.13 + t * 13.0));
    vec2 p = q.xy + q.zw * c * k;
    place = vec3(v, a, z);
    world = At + Bx * p.x + By * p.y + Bz * z;
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}
