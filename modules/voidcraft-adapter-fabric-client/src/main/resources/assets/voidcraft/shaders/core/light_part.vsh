#version 150

// A ship's systems on a console's light table: one block a system, where it is fitted and as large as it is,
// grown only as far as it takes to be seen on a ship too large for its blocks to show. Twenty-four vertices
// a block, all at its centre; which corner each one is follows from its number.

in vec3 Position;
// r: the family's ordinal; g: the condition's ordinal; b: where in its pulse it starts.
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 FamilyLow;
uniform mat4 FamilyHigh;
// x: half a block's drawn size; y: the clock, seconds; z: 0 to hold still; w: 0 to hold flashes steady.
uniform vec4 PartLook;
// x: how far the ship has risen; y: her height; z: the deck cut's height; w: 1 in front of the hull, 0 behind.
uniform vec4 PartBuild;
// xyz: the system pointed at, its centre; w: how strongly it is lit.
uniform vec4 PartPick;

out vec3 cube;
out vec3 viewNormal;
out vec3 viewPosition;
flat out vec4 tint;
flat out float picked;

void main() {
    int vertex = gl_VertexID % 24;
    int side = vertex / 4;
    int corner = vertex % 4;
    float a = corner == 1 || corner == 2 ? 1.0 : -1.0;
    float b = corner >= 2 ? 1.0 : -1.0;
    float s = side % 2 == 0 ? 1.0 : -1.0;
    int axis = side / 2;
    cube = axis == 0 ? vec3(s, a, b) : (axis == 1 ? vec3(a, s, b) : vec3(a, b, s));
    vec3 normal = axis == 0 ? vec3(s, 0.0, 0.0) : (axis == 1 ? vec3(0.0, s, 0.0) : vec3(0.0, 0.0, s));

    int family = clamp(int(Color.r * 255.0 + 0.5), 0, 7);
    int condition = int(Color.g * 255.0 + 0.5);
    mat4 table = family < 4 ? FamilyLow : FamilyHigh;
    int column = family % 4;
    tint = column == 0 ? table[0] : (column == 1 ? table[1] : (column == 2 ? table[2] : table[3]));
    float wave = PartLook.z > 0.5 ? 0.5 + 0.5 * sin(PartLook.y * 7.5398 + Color.b * 6.2832) : 1.0;
    float flash = PartLook.w > 0.5 ? wave : 1.0;
    // The same five states, in the same colours and pulses, as the systems display's own marks.
    if (condition == 1) {
        tint = vec4(mix(tint.rgb, vec3(1.0, 0.69, 0.19), 0.85) * (0.7 + 0.3 * wave), max(tint.a, 0.8));
    } else if (condition == 2) {
        tint = vec4(tint.rgb * (0.3 + 0.35 * wave), max(tint.a, 0.6));
    } else if (condition == 3) {
        tint = vec4(0.44, 0.47, 0.52, max(tint.a, 0.8));
    } else if (condition == 4) {
        tint = vec4(vec3(1.0, 0.16, 0.16) * (0.45 + 0.75 * flash), 1.0);
    }
    picked = distance(Position, PartPick.xyz) < 0.1 ? PartPick.w : 0.0;

    float ragged = 2.5 + PartBuild.y * 0.30;
    float front = PartBuild.x * (PartBuild.y + 4.0 + ragged) - 2.0 - Color.b * ragged;
    float risen = PartBuild.x >= 1.0 ? 1.0 : smoothstep(0.0, 1.5, front - Position.y);
    float size = PartLook.x * risen * (1.0 + 0.35 * picked);
    vec4 eye = ModelViewMat * vec4(Position + cube * size, 1.0);
    viewNormal = mat3(ModelViewMat) * normal;
    viewPosition = eye.xyz;
    gl_Position = Position.y > PartBuild.z || risen <= 0.0 ? vec4(2.0, 2.0, 2.0, 1.0) : ProjMat * eye;
}
