#version 150

// ADR-0148 polarization and its moments on a ship's exterior skin (Issue #600). The skin's geometry is uploaded once
// per build: four identical vertices a face, carrying the face's cell (local to the skin's origin) and its direction.
// Everything that moves is computed here, per vertex, from per-frame uniforms, with exactly the arithmetic of
// dev.voidcraft.client.hullfield.HullSkinLook, so nothing is rebuilt or uploaded a frame.

in vec3 Position;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float Now;
uniform float Fade;
uniform float Lift;

// Set directly with glUniform (Minecraft's shader JSON has no arrays).
uniform int EmitterCount;
// Each emitter's cell (local to the skin's origin) and reach (negative for none); fronts packed four to a vec4, so
// 64 emitters (the server's 63 covering slots) fit well inside GL 3.2's minimum vertex uniform budget.
uniform vec4 Emitters[64];
uniform vec4 Fronts[16];
uniform float DirBase[6];
uniform float DirFlicker[6];
uniform int RippleCount;
uniform vec4 RippleA[32];
uniform vec4 RippleB[32];
uniform vec4 RippleC[32];

out vec2 texCoord;
out vec3 light;

const vec3 BLUE = vec3(79.0, 184.0, 255.0) / 255.0;

vec3 normalOf(int d) {
    if (d == 0) return vec3(1.0, 0.0, 0.0);
    if (d == 1) return vec3(-1.0, 0.0, 0.0);
    if (d == 2) return vec3(0.0, 1.0, 0.0);
    if (d == 3) return vec3(0.0, -1.0, 0.0);
    if (d == 4) return vec3(0.0, 0.0, 1.0);
    return vec3(0.0, 0.0, -1.0);
}

// The CPU path rounds each quad's alpha to a byte and clamps it; so does this.
float quantized(float alpha) {
    return clamp(floor(alpha * 255.0 + 0.5) / 255.0, 0.0, 1.0);
}

float flicker(float now, float seed) {
    float phase = sin(now * 0.9 + seed) * sin(now * 0.37 + seed * 0.5);
    return 0.35 + 0.65 * abs(phase);
}

void main() {
    int direction = int(Color.r * 255.0 + 0.5);
    int corner = gl_VertexID % 4;
    float a = (corner == 1 || corner == 2) ? 1.0 : 0.0;
    float b = corner >= 2 ? 1.0 : 0.0;
    vec3 normal = normalOf(direction);
    vec3 offset;
    if (normal.x != 0.0) {
        offset = vec3(normal.x > 0.0 ? 1.0 : 0.0, a, b);
    } else if (normal.y != 0.0) {
        offset = vec3(a, normal.y > 0.0 ? 1.0 : 0.0, b);
    } else {
        offset = vec3(a, b, normal.z > 0.0 ? 1.0 : 0.0);
    }
    texCoord = vec2(a, b);
    vec3 cell = Position;

    vec3 sum = vec3(0.0);

    // Polarization: lit where some emitter covers the cell and its front has reached it.
    if (Fade > 0.0) {
        bool reached = false;
        float behind = 3.0e38;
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
            reached = true;
            behind = min(behind, front - distance);
        }
        if (reached) {
            float base = DirBase[direction];
            if (DirFlicker[direction] > 0.5) {
                base *= flicker(Now, cell.x * 31.0 + cell.z * 17.0);
            }
            float shimmer = 0.75 + 0.25 * sin(Now * 0.12 + (cell.x + cell.y + cell.z) * 0.6);
            float alpha = base * shimmer;
            if (behind < 2.5) {
                alpha += 0.70 * (1.0 - behind / 2.5);
            }
            sum += BLUE * quantized(alpha * Fade);
        }
    }

    // Moments: travelling rings and fading discs.
    for (int r = 0; r < RippleCount; r++) {
        vec3 delta = cell + vec3(0.5) - RippleA[r].xyz;
        float d = length(delta);
        float reach = RippleA[r].w;
        float ring = RippleC[r].x > 0.5
                ? max(0.0, 1.0 - abs(d - reach) / 1.2) * RippleC[r].y
                : max(0.0, 1.0 - d / reach);
        if (ring > 0.02) {
            sum += RippleB[r].rgb * quantized(RippleB[r].a * ring);
        }
    }

    light = sum;
    if (sum.r + sum.g + sum.b <= 0.0) {
        // Nothing on this face this frame: put it outside the clip volume, so the whole face is culled.
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    vec3 position = cell + offset + normal * Lift;
    gl_Position = ProjMat * ModelViewMat * vec4(position, 1.0);
}
