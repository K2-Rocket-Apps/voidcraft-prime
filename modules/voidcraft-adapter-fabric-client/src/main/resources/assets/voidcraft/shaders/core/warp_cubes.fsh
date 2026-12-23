#version 150

// Boreshot's blocks: dark glass with cut edges that catch the light on the ship's axis, of the door ahead of her, of the
// sun and of the shot, and that glow from white to gold to ember once they are struck. The numbers are the prototype's.
//
// They are lit here and nowhere else: an alpha of 0 tells the space sunlight pass to leave them alone.

in vec3 vP;
in vec3 vN;
in vec3 vF;
in vec3 vFs;
in float vHeat;
flat in vec2 vId;
in float vLamp;

uniform float uT;
uniform vec3 uSize;
uniform vec3 uEye;
uniform vec3 uSunD;      // toward the star
uniform vec3 uSunC;      // its light; the prototype's is white at full strength
uniform vec3 uColF;      // the light of the shot
uniform vec3 uColG;      // the light on the axis; hot metal after the shot
uniform vec3 uColS;      // the blocks' own shade
uniform vec3 uColC;      // the grooves' colour
uniform float uGlow;
uniform float uShot;
uniform float uPixW;     // the size of a pixel at a distance of 1
uniform vec4 uDoor;      // where on the axis the door is, its half size and its light

out vec4 fragColor;

void main() {
    vec3 n = normalize(vN);
    vec3 V = normalize(uEye - vP);
    if (dot(n, V) < 0.0) {
        n = -n;
    }
    float dist = length(uEye - vP);
    vec3 a = abs(vF);
    vec3 e = (1.0 - a) * vFs;
    float d1 = a.x > 0.999 ? min(e.y, e.z) : (a.y > 0.999 ? min(e.x, e.z) : min(e.x, e.y));
    float mn = min(vFs.x, min(vFs.y, vFs.z));
    float w = 0.10 * mn;
    float px = uPixW * dist * 0.8;
    float bev = smoothstep(w + px, max(w - px, 0.0), d1) * min(1.0, w * 1.4 / px) * smoothstep(1.0, 4.0, mn / px);
    vec3 alb = mix(vec3(0.020, 0.025, 0.036), vec3(0.046, 0.043, 0.056), vId.x);
    float sun = max(dot(n, uSunD), 0.0);
    // The game's star can stand right behind the viewer, where the prototype's never does: a whole face takes less of
    // its light than there, and mirrors little of it, or a hundred faces turned the same way go grey like stone.
    vec3 c = alb * (sun * uSunC * vec3(1.0, 0.94, 0.84) + vec3(0.05, 0.07, 0.12))
            + bev * (sun * 0.09 * uSunC + 0.004) * vec3(1.0, 0.96, 0.9);
    // The light on the axis.
    vec3 ax = vec3(0.0, 0.0, vP.z) - vP;
    float r = length(ax);
    ax /= max(r, 0.001);
    float inw = max(dot(n, ax), 0.0);
    float near = uSize.x * uSize.x * 4.0 / (uSize.x * uSize.x * 2.0 + r * r);
    float run = 0.30 + 0.70 * pow(0.5 + 0.5 * sin(vP.z / uSize.z * 4.0 - uT * 5.0), 6.0);
    c += (alb * 9.0 * inw * inw + bev * (0.03 + 0.45 * inw)) * uColG * uGlow * near * run;
    // The square door ahead of her, or behind.
    vec3 dl = vec3(0.0, 0.0, uDoor.x) - vP;
    float dr = length(dl);
    dl /= max(dr, 0.001);
    float df = uDoor.y * uDoor.y * 3.0 / (uDoor.y * uDoor.y * 3.0 + dr * dr * 0.12);
    vec3 f2 = uColF * uColF;
    c += (alb * 3.4 * mix(f2, uColC, 0.45) + bev * 0.16 * f2) * uDoor.z * max(dot(n, dl), 0.0) * df;
    vec3 R = reflect(-V, n);
    c += f2 * uDoor.z * pow(max(dot(R, dl), 0.0), 14.0) * df * 0.7
            + uSunC * vec3(1.0, 0.94, 0.84) * pow(max(dot(R, uSunD), 0.0), 40.0) * (0.02 + 0.14 * bev);
    c += uColS * pow(1.0 - max(dot(n, V), 0.0), 4.0) * 0.3;
    c += uColC * vLamp * uGlow * (0.20 + bev * 0.9 + 1.2 * run) * (0.35 + 0.65 * max(dot(n, ax), 0.0));
    // Struck, then cooling: white, gold, ember, black. A small piece holds a glow on the side that was hit, a large one
    // only in its edges. Never a dim orange, which would read as brown.
    float small = smoothstep(uSize.x * 0.13, uSize.x * 0.03, mn);
    float hot = vHeat * (0.45 + 0.55 * vId.y);
    vec3 g2 = uColG * uColG * uColG;
    vec3 em = mix(g2 * 1.5, mix(uColF, vec3(1.0), 0.45), smoothstep(0.40, 1.0, hot));
    float gr = pow(clamp(0.5 - 0.5 * (vF.z * 0.8 + vF.x * 0.35), 0.0, 1.0), 2.5);
    float face = smoothstep(0.42, 0.95, hot);
    c += em * (bev * (2.2 * smoothstep(0.12, 0.7, hot)) + gr * (1.9 * face + 2.2 * small * smoothstep(0.10, 0.55, hot)));
    // And as they go out the glass keeps a little of its own light.
    c += uColC * (bev * 0.55 + gr * 0.10 * small) * smoothstep(0.0, 0.10, vHeat) * smoothstep(0.62, 0.22, vHeat);
    c += (alb * 14.0 * mix(f2, vec3(0.55, 0.62, 0.80), 0.35) + bev * 0.5 * f2) * uShot * (inw * 0.9 + 0.05) * near;
    c = max(c, 0.0);
    float l = max(c.r, max(c.g, c.b));
    c = mix(c / (1.0 + l * 0.72), c / (1.0 + c * 0.72), 0.55) * 1.32;
    fragColor = vec4(pow(clamp(c, 0.0, 1.0), vec3(1.0 / 2.2)), 0.0);
}
