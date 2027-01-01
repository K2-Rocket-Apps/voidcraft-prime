#version 150

// The player's own controller, live: sticks lean, triggers fill and buttons light as they are used.
// Measures are in hundredths of its width, from its middle, down positive: PadBody has the same ones in Java.

uniform vec2 Size;
uniform float Time;
uniform vec4 Sticks;
uniform vec2 Pulls;
uniform vec4 DownA;
uniform vec4 DownB;
uniform vec4 DownC;
uniform vec4 DownD;
uniform float Hot;
uniform vec4 Left;
uniform vec4 Right;
uniform vec3 Accent;

in vec2 uv;

out vec4 fragColor;

vec3 color = vec3(0.0);
float alpha = 0.0;
float aa;

float box(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

float capsule(vec2 p, vec2 a, vec2 b, float r0, float r1) {
    vec2 ab = b - a;
    float h = clamp(dot(p - a, ab) / dot(ab, ab), 0.0, 1.0);
    return length(p - a - ab * h) - mix(r0, r1, h);
}

float join(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}

float down(int i) {
    return i < 4 ? DownA[i] : i < 8 ? DownB[i - 4] : i < 12 ? DownC[i - 8] : DownD[i - 12];
}

float wanted(int i) {
    return abs(Hot - float(i)) < 0.5 ? 0.55 + 0.45 * sin(Time * 7.0) : 0.0;
}

void lay(vec3 c, float a) {
    color = mix(color, c, a);
    alpha = max(alpha, a);
}

// A control: its plate, its rim and the light in it.
void key(float d, int i, vec3 tint) {
    float on = max(down(i), wanted(i));
    float in_ = 1.0 - smoothstep(-aa, aa, d);
    lay(mix(vec3(0.030, 0.095, 0.135), tint * 0.95, on), in_);
    float rim = 1.0 - smoothstep(0.35, 0.35 + aa, abs(d));
    lay(mix(tint * 0.75, vec3(1.0), on * 0.6), rim);
    float glow = exp(-max(d, 0.0) * 0.55) * on * 0.6 * step(0.0, d);
    color += tint * glow;
    alpha = max(alpha, glow * 0.8);
}

void stick(vec2 p, vec2 lean, int i) {
    float on = max(down(i), wanted(i));
    float well = length(p) - 8.0;
    lay(vec3(0.008, 0.030, 0.050), 1.0 - smoothstep(-aa, aa, well));
    lay(Accent * 0.65, 1.0 - smoothstep(0.3, 0.3 + aa, abs(well)));
    vec2 c = p - lean * 2.6;
    float cap = length(c) - 5.6;
    float push = min(1.0, length(lean));
    vec3 top = mix(vec3(0.045, 0.130, 0.180), Accent * 0.9, max(on, push * 0.35));
    top += Accent * 0.12 * clamp(-c.y / 5.6, 0.0, 1.0);
    lay(top, 1.0 - smoothstep(-aa, aa, cap));
    lay(mix(Accent, vec3(1.0), on), 1.0 - smoothstep(0.3, 0.3 + aa, abs(cap)));
    lay(Accent * 0.5, (1.0 - smoothstep(0.2, 0.2 + aa, abs(length(c) - 3.6))) * 0.8);
}

void main() {
    vec2 p = (uv - 0.5) * Size * (100.0 / Size.x);
    aa = fwidth(p.x) * 0.9 + 1e-4;
    vec2 m = vec2(abs(p.x), p.y);

    float body = box(p - vec2(0.0, -3.0), vec2(33.0, 14.0), 11.0);
    body = join(body, capsule(m, vec2(30.0, -2.0), vec2(38.5, 23.0), 13.5, 7.5), 7.0);

    // Triggers and bumpers stand behind the body and follow its shoulders: across, and out from its edge.
    if (p.y < -4.0) {
        int side = p.x < 0.0 ? 0 : 1;
        float trigger = box(vec2(m.x - 27.0 + 0.10 * (body - 9.0), body - 9.2), vec2(7.6, 5.4), 4.2);
        lay(mix(vec3(0.020, 0.070, 0.100), vec3(0.050, 0.150, 0.205), clamp((body - 4.0) / 10.0, 0.0, 1.0)),
                1.0 - smoothstep(-aa, aa, trigger));
        float pull = max(side == 0 ? Pulls.x : Pulls.y, wanted(15 + side));
        float level = (1.0 - smoothstep(-aa, aa, body - 5.0 - 9.6 * pull)) * step(0.01, pull);
        lay(Accent * 0.9, (1.0 - smoothstep(-aa, aa, trigger + 0.9)) * level);
        lay(mix(Accent * 0.75, vec3(1.0), pull * 0.6), 1.0 - smoothstep(0.35, 0.35 + aa, abs(trigger)));
        key(box(vec2(m.x - 27.5, body - 2.4), vec2(11.5, 2.2), 2.0), 4 + side, Accent);
    }

    float in_ = 1.0 - smoothstep(-aa, aa, body);
    float lightFrom = clamp(0.5 - p.y / 50.0, 0.0, 1.0);
    vec3 shell = mix(vec3(0.010, 0.040, 0.065), vec3(0.045, 0.145, 0.200), lightFrom);
    shell += Accent * exp(body * 0.45) * 0.22;
    lay(shell, in_);
    lay(mix(Accent, vec3(1.0), 0.15), 1.0 - smoothstep(0.38, 0.38 + aa, abs(body)));
    float halo = exp(-max(body, 0.0) * 0.28) * 0.20 * step(0.0, body);
    vec2 edge = min(uv, 1.0 - uv);
    halo *= smoothstep(0.0, 0.07, min(edge.x, edge.y));
    color = mix(color, Accent, step(alpha, 0.001));
    alpha = max(alpha, halo);

    stick(p - Left.xy, Sticks.xy, 9);
    stick(p - Right.xy, Sticks.zw, 10);

    // The D-pad.
    vec2 c = p - Left.zw;
    lay(vec3(0.008, 0.030, 0.050), 1.0 - smoothstep(-aa, aa, length(c) - 8.2));
    key(box(c - vec2(0.0, -4.4), vec2(1.9, 2.4), 0.7), 11, Accent);
    key(box(c - vec2(4.4, 0.0), vec2(2.4, 1.9), 0.7), 12, Accent);
    key(box(c - vec2(0.0, 4.4), vec2(1.9, 2.4), 0.7), 13, Accent);
    key(box(c - vec2(-4.4, 0.0), vec2(2.4, 1.9), 0.7), 14, Accent);

    // The four face buttons, in their own colours.
    vec2 f = p - Right.zw;
    key(length(f - vec2(0.0, 6.2)) - 2.9, 0, vec3(0.42, 0.95, 0.55));
    key(length(f - vec2(6.2, 0.0)) - 2.9, 1, vec3(1.0, 0.42, 0.45));
    key(length(f - vec2(-6.2, 0.0)) - 2.9, 2, vec3(0.40, 0.68, 1.0));
    key(length(f - vec2(0.0, -6.2)) - 2.9, 3, vec3(1.0, 0.82, 0.36));

    key(length(p - vec2(-7.0, -8.5)) - 1.7, 6, Accent);
    key(length(p - vec2(7.0, -8.5)) - 1.7, 7, Accent);
    float heart = length(p - vec2(0.0, -11.0)) - 3.2;
    lay(Accent * (0.55 + 0.15 * sin(Time * 1.7)), 1.0 - smoothstep(-aa, aa, heart + 0.9));
    lay(Accent, 1.0 - smoothstep(0.3, 0.3 + aa, abs(heart)));

    if (alpha < 0.004) {
        discard;
    }
    fragColor = vec4(color, alpha);
}
