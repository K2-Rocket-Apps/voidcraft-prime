#version 150

// Turbulence in Riptide: rapids. The stream's walls rise into real water round her, swells run down it, and a wave that
// all but closes it comes at her, breaks over her and leaves the view full of spray. Drawn over the Movie's sky and
// stream; its colour is already multiplied by its alpha.
uniform float Time;
uniform float Alpha;
uniform vec3 Eye;
uniform vec2 Bend;
uniform float Storm;
uniform float Front;
uniform float Clear;
// Seconds since the last wave broke over her, and how hard it did.
uniform vec2 Broke;
// How far off the next wave is, the stream's radii.
uniform float Next;

in vec3 dir;

out vec4 fragColor;

float hs(float n) { return fract(sin(n * 127.1) * 43758.5453); }
float h3(vec3 p) { p = fract(p * 0.1031); p += dot(p, p.yzx + 33.33); return fract((p.x + p.y) * p.z); }
float ns(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(mix(h3(i), h3(i + vec3(1, 0, 0)), f.x), mix(h3(i + vec3(0, 1, 0)), h3(i + vec3(1, 1, 0)), f.x), f.y),
               mix(mix(h3(i + vec3(0, 0, 1)), h3(i + vec3(1, 0, 1)), f.x), mix(h3(i + vec3(0, 1, 1)), h3(i + vec3(1, 1, 1)), f.x), f.y), f.z);
}
float sst(float a, float b, float x) { float t = clamp((x - a) / (b - a), 0.0, 1.0); return t * t * (3.0 - 2.0 * t); }
float cloud(vec3 p) { return ns(p) * 0.5 + ns(p * 2.03 + 11.0) * 0.27 + ns(p * 4.1 + 5.0) * 0.15 + ns(p * 8.3) * 0.08; }

float swell(vec2 c, float z, float t) {
    float v = z + t * 7.0;
    float h = 0.11 * sin(v * 0.9 + c.x * 1.7) + 0.08 * sin(v * 1.7 - c.y * 2.6 + 1.3);
    h += 0.20 * (ns(vec3(c * 1.5, v * 0.55)) - 0.5) + 0.11 * (ns(vec3(c * 3.4, v * 1.3 + 7.0)) - 0.5);
    return h;
}

// How far the water stands from the middle there: the swells, and the wave closing it.
float wall(vec2 c, float z, float t) {
    float calm = 1.75 - 0.75 * Storm;
    float w = calm + swell(c, z, t) * (0.45 + 0.75 * Storm);
    float lip = Next + 0.35 * (ns(vec3(c * 2.2, t * 1.5)) - 0.5) + c.y * 0.35;
    float k = z - lip;
    // Steep on the side that faces her, long behind.
    float wave = k < 0.0 ? exp(-k * k * 2.6) : exp(-k * k * 0.10);
    w -= wave * 0.80 * smoothstep(26.0, 12.0, Next);
    return max(w, 0.10);
}

vec2 middle(float z, float t) {
    float a = max(z, 0.0);
    return Bend * a * a * 0.02 + vec2(sin(z * 0.30 + t * 1.9), cos(z * 0.24 - t * 1.5)) * 0.05 * a * Storm;
}

float gap(vec3 p, float t) {
    vec2 o = p.xy - middle(p.z, t);
    float l = max(length(o), 1e-4);
    return wall(o / l, p.z, t) - l;
}

void main() {
    float t = mod(Time, 1000.0);
    vec3 d = normalize(dir);
    float seen = max(Storm, smoothstep(1.0, 0.75, Front) * step(0.0, Front));
    float s = 0.02;
    float g = 0.0;
    vec3 p = vec3(Eye.xy, 0.0);
    for (int i = 0; i < 64; i++) {
        p = vec3(Eye.xy, 0.0) + d * s;
        g = gap(p, t);
        if (g < 0.006) {
            break;
        }
        s += clamp(g * 0.62, 0.012, 1.3);
        if (s > 30.0) {
            break;
        }
    }
    vec3 col = vec3(0.0);
    float alpha = 0.0;
    {
        float e = 0.03 + s * 0.012;
        vec3 n = normalize(vec3(gap(p + vec3(e, 0, 0), t) - gap(p - vec3(e, 0, 0), t),
                gap(p + vec3(0, e, 0), t) - gap(p - vec3(0, e, 0), t), gap(p + vec3(0, 0, e), t) - gap(p - vec3(0, 0, e), t)));
        vec2 o = p.xy - middle(p.z, t);
        vec2 c = normalize(o + 1e-5);
        float v = p.z + t * 7.0;
        // Small ripples the shape does not hold, drawn out down the stream, and gone with distance before they shimmer.
        float near = exp(-s * 0.16);
        vec3 fine = vec3(c * 6.0, v * 1.1);
        float h0 = cloud(fine);
        vec3 round = vec3(-c.y, c.x, 0.0);
        n = normalize(n + (round * (cloud(fine + vec3(-c.y, c.x, 0.0) * 0.35) - h0) + vec3(0, 0, 1) * (cloud(fine + vec3(0, 0, 0.35)) - h0)) * 2.6 * near);
        float face = max(dot(n, -d), 0.0);
        float rim = pow(1.0 - face, 4.0);
        vec3 back = reflect(d, n);
        float cold = pow(max(dot(back, normalize(vec3(0.35, 0.8, 0.45))), 0.0), 22.0);
        float warm = pow(max(dot(back, normalize(vec3(-0.4, 0.1, 0.9))), 0.0), 40.0);
        float far = exp(-s * 0.075);
        float crest = exp(-pow((p.z - Next) * 0.9, 2.0)) * smoothstep(26.0, 12.0, Next);
        float thick = wall(c, p.z, t);
        float thin = crest * smoothstep(0.80, 0.30, thick);
        // Deep blue in the troughs, lit green-blue through the tops.
        float top = smoothstep(-0.06, 0.24, -swell(c, p.z, t));
        vec3 water = mix(vec3(0.001, 0.020, 0.060), vec3(0.006, 0.17, 0.32), 0.25 + 0.75 * top) * (0.35 + 0.9 * face)
                + vec3(0.02, 0.42, 0.50) * top * top * 0.45 * Storm + vec3(0.05, 0.72, 0.74) * thin * 0.9;
        water += vec3(0.12, 0.40, 0.62) * rim * 0.5 + vec3(0.80, 0.94, 1.0) * cold * 0.9 + vec3(1.0, 0.48, 0.14) * warm * 0.30;
        // Foam in torn sheets: thick on the breaking lip, ragged and stretched behind it, spat out in flecks.
        float sheet = cloud(vec3(c * 3.2 + h0 * 0.5, v * 0.75));
        float grain = cloud(vec3(c * 15.0, v * 5.0));
        float much = clamp(top * 0.60 * Storm + crest * 0.62 + thin * 0.35, 0.0, 1.0);
        float foam = smoothstep(0.80 - much * 0.52, 0.95 - much * 0.42, sheet * 0.72 + grain * 0.42);
        foam *= 0.55 + 0.75 * grain;
        float flecks = smoothstep(0.70, 0.78, grain) * much * 0.8;
        foam = clamp(foam + flecks, 0.0, 1.0);
        vec3 white = mix(vec3(0.26, 0.56, 0.72), vec3(1.25, 1.38, 1.45), smoothstep(0.35, 0.95, foam * (0.55 + 0.6 * max(n.y, 0.0) + 0.35 * grain)));
        water = mix(water, white, foam * 0.94);
        col = mix(vec3(0.004, 0.040, 0.095), water, far);
        alpha = seen * clamp(0.86 + 0.1 * rim + foam, 0.0, 0.98) ;
    }
    // It has broken over her: white, then sheets running off, then spray.
    float q = Broke.x;
    if (q >= 0.0 && q < 2.2) {
        vec2 u = d.xy / max(1.0 + d.z, 0.15);
        float burst = exp(-q * 4.2) * Broke.y;
        float out0 = length(u) + 1e-3;
        vec2 ur = u / out0;
        float run = cloud(vec3(ur * 3.0, out0 * 1.6 - q * 5.0));
        float sheet = smoothstep(0.62 - 0.34 * exp(-q * 1.6) * Broke.y, 0.80, run + 0.10) * exp(-q * 1.5);
        float streak = pow(ns(vec3(ur * 40.0, out0 * 1.3 - q * 8.0)), 11.0) * 7.0 * exp(-q * 1.3) * smoothstep(0.02, 0.25, out0);
        float white = clamp(burst * (0.45 + 0.9 * run) + sheet * 0.55 + streak * 0.55 * Broke.y, 0.0, 1.0);
        vec3 spray = mix(vec3(0.10, 0.46, 0.66), vec3(1.25, 1.35, 1.4), clamp(burst + streak, 0.0, 1.0));
        col = mix(col, spray, white * 0.9);
        alpha = max(alpha, white * 0.94);
    }
    float fw = max(d.z, 0.0);
    col += vec3(1.0, 0.72, 0.40) * (pow(fw, 40.0) * 1.3 + pow(fw, 5.0) * 0.35) * Clear;
    alpha = clamp(alpha, 0.0, 1.0) * Alpha;
    fragColor = vec4((1.0 - exp(-col * 1.5)) * alpha, alpha);
}
