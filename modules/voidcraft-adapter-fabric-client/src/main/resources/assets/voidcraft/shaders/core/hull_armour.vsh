#version 150

// The armour of a polarized ship (ADR-0148), a face of her hull at a time: which cells the server counts energised,
// how long ago the front went by, and which hits are near enough to mark them. The mesh is uploaded once a build: four
// identical vertices a face, with the face's cell, its direction and its neighbours. What a face is lit by is decided
// by its cell alone, in the very lines of dev.voidcraft.client.hullfield.HullSkinLook; what it looks like is
// hull_armour.fsh's.

in vec3 Position;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float Fade;
// Where the eye is, in blocks from the skin's origin.
uniform vec3 Eye;

// Set directly with glUniform (Minecraft's shader JSON has no arrays).
uniform int EmitterCount;
// Each emitter's cell and reach (negative for none), and how far its front has come (negative: it lights nothing).
uniform vec4 Emitters[64];
uniform vec4 Fronts[16];
uniform int RippleCount;
// A hit: where and its age in ticks; its colour and strength; its sort, its ring's radius, the ring's fade, its size.
uniform vec4 RippleA[32];
uniform vec4 RippleB[32];
uniform vec4 RippleC[32];

// Where on the hull, in blocks from the skin's origin.
out vec3 at;
flat out vec3 cell;
flat out int face;
// Which of the cell's six neighbours are hull, a bit each, in the order of OUT.
flat out int beside;
flat out int lit;
// The hits that reach this face, a bit each.
flat out int marks;
// Blocks the first front is past this point, blocks the last one is, and blocks left to the edge of what is covered.
out float since;
out float crest;
out float margin;

const vec3 OUT[6] = vec3[6](vec3(1, 0, 0), vec3(-1, 0, 0), vec3(0, 1, 0), vec3(0, -1, 0), vec3(0, 0, 1),
        vec3(0, 0, -1));

void main() {
    face = int(Color.r * 255.0 + 0.5);
    beside = int(Color.g * 255.0 + 0.5);
    cell = Position;
    int corner = gl_VertexID % 4;
    float a = corner == 1 || corner == 2 ? 1.0 : 0.0;
    float b = corner >= 2 ? 1.0 : 0.0;
    vec3 normal = OUT[face];
    vec3 offset = normal.x != 0.0 ? vec3(max(normal.x, 0.0), a, b)
            : normal.y != 0.0 ? vec3(a, max(normal.y, 0.0), b) : vec3(a, b, max(normal.z, 0.0));
    at = cell + offset;

    lit = 0;
    marks = 0;
    since = -1.0;
    crest = 1.0e4;
    margin = -1.0e4;
    if (dot(Eye - at, normal) <= 0.0) {
        // Turned away: half of her, done with before any of the work below.
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    if (Fade > 0.0) {
        for (int e = 0; e < EmitterCount; e++) {
            float front = Fronts[e / 4][e % 4];
            if (front < 0.0) {
                continue;
            }
            vec3 delta = cell - Emitters[e].xyz;
            float squared = dot(delta, delta);
            float radius = Emitters[e].w;
            if (radius >= 0.0 && squared > radius * radius) {
                continue;
            }
            float distance = sqrt(squared);
            if (front < distance) {
                continue;
            }
            lit = 1;
            // The same to this corner, so that the front is a smooth line over the plates and not a row of blocks.
            float here = length(at - 0.5 - Emitters[e].xyz);
            since = max(since, front - here);
            crest = min(crest, front - here);
            margin = max(margin, radius < 0.0 ? 1.0e3 : radius - here);
        }
    }

    for (int r = 0; r < RippleCount; r++) {
        float off = length(cell + 0.5 - RippleA[r].xyz);
        if (off < max(RippleC[r].y, RippleC[r].x > 0.5 ? 1.9 + 7.0 * RippleC[r].w : 0.0) + 2.4) {
            marks |= 1 << r;
        }
    }

    if (lit == 0 && marks == 0) {
        // Nothing on this face this frame: put it outside the clip volume, so the whole face is culled.
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    gl_Position = ProjMat * ModelViewMat * vec4(at, 1.0);
}
