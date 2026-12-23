#version 150

// The light of the shot on hulls and rocks near it, as the prototype lights its ship: one point on her course. Each
// pixel's place in the ship's frame and the way it faces come from the depth buffer, as in space_sunlight, and its colour
// is taken for its paint. What is added comes out; the alpha takes away from the picture's own, which is how the
// sunlight pass knows to shade the place less. The room a viewer stands in keeps its own light.

in vec2 vQ;

uniform sampler2D Sampler0;  // the picture's colour
uniform sampler2D Sampler1;  // its depth

uniform vec2 uPixel;         // one pixel of the picture
uniform vec4 uRowX;
uniform vec4 uRowY;
uniform vec4 uRowW;
uniform vec4 uDepth;
uniform vec3 uBackX;         // from the screen back to a point less the eye
uniform vec3 uBackY;
uniform vec3 uBackW;
uniform vec3 uEye;
uniform vec3 uLight;
uniform vec4 uLightAt;       // where it is, and how far it reaches
uniform vec2 uNear;          // how far from the eye it begins to be seen, and is all there

out vec4 fragColor;

// A point less the eye.
vec3 at(vec2 uv, float depth) {
    float w = uDepth.y / (depth * 2.0 - 1.0 - uDepth.x);
    vec2 clip = (uv * 2.0 - 1.0) * w;
    return uBackX * (clip.x - uRowX.w) + uBackY * (clip.y - uRowY.w) + uBackW * (w - uRowW.w);
}

vec3 at(vec2 uv) {
    return at(uv, texture(Sampler1, uv).r);
}

void main() {
    float depth = texture(Sampler1, vQ).r;
    if (depth >= 0.99999) {
        discard;
    }
    vec3 p = at(vQ, depth);
    vec3 away = uLightAt.xyz - (p + uEye);
    float far = length(away);
    float reach = uLightAt.w * uLightAt.w;
    float strength = reach / (reach + far * far) * smoothstep(uNear.x, uNear.y, length(p));
    if (strength * max(uLight.r, max(uLight.g, uLight.b)) < 0.004) {
        discard;
    }
    vec3 right = at(vQ + vec2(uPixel.x, 0.0)) - p;
    vec3 left = p - at(vQ - vec2(uPixel.x, 0.0));
    vec3 up = at(vQ + vec2(0.0, uPixel.y)) - p;
    vec3 down = p - at(vQ - vec2(0.0, uPixel.y));
    // Of the two neighbours on each axis, the one on the same surface.
    vec3 dx = dot(right, right) < dot(left, left) ? right : left;
    vec3 dy = dot(up, up) < dot(down, down) ? up : down;
    vec3 n = normalize(cross(dx, dy));
    n = dot(n, p) > 0.0 ? -n : n;
    vec3 light = uLight * strength * max(dot(n, away / max(far, 0.001)) * 0.8 + 0.2, 0.0);
    vec3 shown = texture(Sampler0, vQ).rgb;
    vec3 paint = pow(shown, vec3(2.2));
    // A hull in the shade shows almost black: a little of the light comes back from it whatever its paint.
    vec3 c = paint * 0.35 + (paint + 0.035) * light;
    vec3 lit = pow(clamp(c / (1.0 + c * 0.55), 0.0, 1.0), vec3(1.0 / 2.2));
    float most = max(light.r, max(light.g, light.b));
    fragColor = vec4(max(lit - shown, 0.0), most / (most + 0.35));
}
