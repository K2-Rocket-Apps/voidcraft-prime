#version 150

// The Master Systems Display's hull (ADR-0084): one greedy-meshed quad of the ship's skin per four
// vertices. The colour's alpha carries the family (255 - ordinal); its colour and emphasis come from
// the mode's palette in FamilyLow (families 0-3) and FamilyHigh (4-7), one column a family.

in vec3 Position;
in vec4 Color;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 FamilyLow;
uniform mat4 FamilyHigh;

out vec4 familyColor;
out vec3 viewNormal;
out vec3 viewPosition;
out vec3 meshPosition;
out vec3 meshNormal;

void main() {
    vec4 eye = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * eye;
    int family = clamp(255 - int(Color.a * 255.0 + 0.5), 0, 7);
    mat4 table = family < 4 ? FamilyLow : FamilyHigh;
    int column = family < 4 ? family : family - 4;
    familyColor = column == 0 ? table[0] : (column == 1 ? table[1] : (column == 2 ? table[2] : table[3]));
    viewNormal = mat3(ModelViewMat) * Normal;
    viewPosition = eye.xyz;
    meshPosition = Position;
    meshNormal = Normal;
}
