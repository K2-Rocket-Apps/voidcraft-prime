#version 150

// The command wheel: eight glass keys round a hub. The key pointed at rises, lights and throws its light on the hub.

uniform vec2 Size;
uniform float Time;
uniform float Open;
uniform float Hold;
uniform float Pointer;
uniform float Push;
uniform vec4 LitA;
uniform vec4 LitB;
uniform vec3 Accent;

in vec2 uv;

out vec4 fragColor;

const float TAU = 6.2831853;

float line(float d, float half_width, float aa) {
    return 1.0 - smoothstep(half_width, half_width + aa, abs(d));
}

// Distance to the nearest edge of a honeycomb.
float comb(vec2 p) {
    const vec2 s = vec2(1.0, 1.7320508);
    vec4 cell = floor(vec4(p, p - vec2(0.5, 1.0)) / s.xyxy) + 0.5;
    vec4 h = vec4(p - cell.xy * s, p - (cell.zw + 0.5) * s);
    vec2 q = abs(dot(h.xy, h.xy) < dot(h.zw, h.zw) ? h.xy : h.zw);
    return 0.5 - max(dot(q, s * 0.5), q.x);
}

void main() {
    vec2 p = (uv - 0.5) * Size;
    float radius = min(Size.x, Size.y) * 0.5 * 0.9;
    vec2 q = p / (radius * mix(0.72, 1.0, Open));
    float r = length(q);
    float aa = fwidth(r) * 1.2 + 1e-5;
    float turn = atan(q.x, -q.y) / TAU;
    float place = fract(turn + 1.0 / 16.0) * 8.0;
    int key = int(min(7.0, floor(place)));
    float off = abs(fract(place) - 0.5);
    float lit = key < 4 ? LitA[key] : LitB[key - 4];

    vec3 color = vec3(0.0);
    float alpha = 0.0;

    // The keys.
    float outer = 0.90 + 0.045 * lit;
    float inner = 0.43;
    float gap = (0.5 - off) * TAU / 8.0 * r;
    float body = smoothstep(0.011, 0.011 + aa, gap) * smoothstep(inner, inner + aa, r)
            * (1.0 - smoothstep(outer - aa, outer, r));
    float rise = clamp((r - inner) / (outer - inner), 0.0, 1.0);
    float cells = 1.0 - smoothstep(0.02, 0.07, comb(q * 15.0));
    vec3 glass = mix(vec3(0.010, 0.050, 0.085), vec3(0.030, 0.125, 0.185), rise * rise);
    glass += Accent * cells * 0.05 * rise;
    vec3 hot = mix(Accent * 0.20, Accent * 0.78, rise) + cells * Accent * 0.12;
    float from = (fract(Time * 0.55) * 1.5 - 0.25 - rise) * 5.0;
    float sweep = exp(-from * from);
    hot += Accent * sweep * 0.25;
    float edge = min(min(r - inner, outer - r), gap - 0.011);
    float rim = 1.0 - smoothstep(0.0, 0.012 + aa, edge);
    float halo = exp(-max(edge, 0.0) * 26.0);
    vec3 face = mix(glass, hot, lit);
    face += Accent * (rim * mix(0.35, 1.3, lit) + halo * mix(0.05, 0.35, lit));
    color = face;
    alpha = body * mix(0.80, 0.93, lit);

    // What the lit key throws outside itself.
    float spill = lit * (1.0 - body) * exp(-max(r - outer, 0.0) * 22.0) * step(inner, r) * smoothstep(0.0, 0.03, gap);
    color = mix(color, Accent, step(alpha, 0.001));
    alpha = max(alpha, spill * 0.55);

    // The hub.
    float hub = 1.0 - smoothstep(0.385 - aa, 0.385, r);
    vec3 well = mix(vec3(0.020, 0.075, 0.115), vec3(0.004, 0.022, 0.040), 1.0 - r / 0.385);
    color = mix(color, well, hub);
    alpha = max(alpha, hub * 0.90);
    float ring = line(r - 0.385, 0.004, aa);
    color = mix(color, Accent * 0.85, ring);
    alpha = max(alpha, ring * 0.9);

    // The way the stick points.
    float way = abs(fract(turn - Pointer / TAU + 0.5) - 0.5) * TAU;
    float notch = Push * (1.0 - smoothstep(0.10, 0.34, way)) * smoothstep(0.30, 0.385, r) * hub;
    color += Accent * notch * 1.1;

    // A hold, filling round the hub.
    float fill = step(fract(turn + 1.0), Hold) * line(r - 0.408, 0.010, aa) * step(0.001, Hold);
    color = mix(color, vec3(1.0, 0.80, 0.38), fill);
    alpha = max(alpha, fill);

    // The outer scale, turning slowly.
    float marks = fract((turn + Time * 0.006) * 96.0);
    float scale = line(r - 0.975, 0.008, aa) * step(0.5, marks) * 0.5 + line(r - 0.99, 0.0015, aa) * 0.55;
    color = mix(color, Accent, scale * (1.0 - body));
    alpha = max(alpha, scale * 0.8);

    alpha *= smoothstep(0.0, 0.8, Open);
    if (alpha < 0.004) {
        discard;
    }
    fragColor = vec4(color, alpha);
}
