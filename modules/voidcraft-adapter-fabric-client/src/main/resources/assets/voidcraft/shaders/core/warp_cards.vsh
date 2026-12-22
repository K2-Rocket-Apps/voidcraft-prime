#version 150

// Boreshot's flat shapes of light, seen from outside the ship: one box or one square a draw, in the ship's frame.

in vec3 Position;        // a corner, 0 to 1

uniform int uKind;       // 0 a box of light, 1 a square front across the axis, 2 a glare that faces the eye, 3 the door
uniform vec3 uB0;
uniform vec3 uB1;
uniform vec3 uRight;
uniform vec3 uUp;
uniform vec3 uEye;
uniform vec4 uRowX;
uniform vec4 uRowY;
uniform vec4 uRowW;
uniform vec4 uDepth;

out vec3 vP;
out vec2 vQ;

void main() {
    vQ = Position.xy * 2.0 - 1.0;
    if (uKind == 0) {
        vP = mix(uB0, uB1, Position);
    } else if (uKind == 2) {
        vP = uB0 + (uRight * vQ.x + uUp * vQ.y) * uB1.x;
    } else {
        vP = vec3(uB0.xy + vQ * uB1.xy, uB0.z);
    }
    vec4 q = vec4(vP - uEye, 1.0);
    float w = dot(uRowW, q);
    float shown = w <= uDepth.z ? w : uDepth.z + (uDepth.w - uDepth.z) * (w - uDepth.z) / (w - 2.0 * uDepth.z + uDepth.w);
    gl_Position = vec4(dot(uRowX, q), dot(uRowY, q), w <= uDepth.z ? uDepth.x * w + uDepth.y
            : w * (uDepth.x + uDepth.y / shown), w);
}
