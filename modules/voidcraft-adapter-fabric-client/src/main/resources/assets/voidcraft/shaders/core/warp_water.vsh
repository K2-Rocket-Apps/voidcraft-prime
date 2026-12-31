#version 150

// Space as still water that she dives into (mode 0) or comes up out of (mode 1), as the Movie has it (movie.js P.liq):
// a round sheet on her path, its rings, the dent she makes and the jet that leaps back out of the middle.
// Position.x runs out from the middle, Position.y is the angle.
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
uniform float Reach;

out vec3 world;
out float edge;
// How much of the sheet here is the jet that leaps back out of the middle.
out float jet;

// The sheet's height at a distance from the middle, one of her lengths.
float height(float r) {
    float q = Clock;
    float since = max(q, 0.0);
    float h = 0.17 * sin(r * 6.5 - q * 10.0) * exp(-pow(r - since * 1.9, 2.0) * 0.55) * exp(-since * 0.55) * step(0.0, q);
    if (Mode < 0.5) {
        h += -1.25 * exp(-pow((q - 0.32) * 3.2, 2.0)) * exp(-r * r * 2.4);
        h += 2.4 * exp(-pow((q - 1.02) * 3.4, 2.0)) * exp(-r * r * 26.0);
        h += 0.5 * exp(-pow((q - 1.02) * 3.4, 2.0)) * exp(-r * r * 3.0);
        h -= 0.22 * smoothstep(-0.7, 0.0, q) * exp(-since * 6.0) * exp(-r * r * 1.8);
    } else {
        h += 1.35 * smoothstep(-0.75, -0.02, q) * exp(-max(q + 0.02, 0.0) * 7.0) * exp(-r * r * 1.7);
        h -= 0.8 * exp(-pow((q - 0.75) * 2.8, 2.0)) * exp(-r * r * 2.2);
        h += 1.2 * exp(-pow((q - 1.35) * 3.2, 2.0)) * exp(-r * r * 20.0);
    }
    return h;
}

void main() {
    float r = Position.x * Position.x * Reach;
    float a = Position.y;
    float before = Clock < 0.2 ? 0.028 * sin(r * 8.0 + Clock * 5.0) * smoothstep(-2.2, -1.0, Clock)
            * (1.0 - smoothstep(-0.1, 0.2, Clock)) : 0.0;
    float h = height(r) + 0.012 * sin(r * 3.0 + a * 5.0 + Clock * 2.0) + before;
    edge = Position.x;
    jet = Mode < 0.5 ? exp(-pow((Clock - 1.02) * 3.4, 2.0)) * exp(-r * r * 26.0) : 0.0;
    world = At + (Bx * cos(a) * r + By * sin(a) * r + Bz * (Mode < 0.5 ? -h : h)) * Size;
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}
