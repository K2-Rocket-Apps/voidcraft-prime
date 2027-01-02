#version 150

// The hull round a burst: lit by its fire, swept by its wave, and left glowing where the plating is torn. Works on
// whatever the picture's depth says is there, so it lies on every broken edge.
uniform sampler2D Scene;
uniform sampler2D Depth;
uniform sampler2D Noise;
uniform mat4 ProjMat;
uniform vec2 Screen;
uniform vec3 Look;
uniform vec3 Hull;
uniform vec3 Way;
uniform vec3 Across;
uniform vec4 Burst;
uniform vec4 Flight;
// How light the day is: the fire lights a sunlit hull less.
uniform float Day;
// How much of the fire the eye sees past her own blocks, 0 to 1.
uniform float Seen;

in vec3 ray;

out vec4 fragColor;

float metres(float depth) {
    return ProjMat[3][2] / (depth * 2.0 - 1.0 + ProjMat[2][2]);
}

float lump(vec3 p) {
    vec3 i = floor(p);
    vec3 f = p - i;
    f = f * f * (3.0 - 2.0 * f);
    vec2 at = (i.xy + vec2(37.0, 17.0) * i.z + f.xy + 0.5) / 256.0;
    vec2 two = textureLod(Noise, at, 0.0).yx;
    return mix(two.x, two.y, f.z);
}

// The plating's own slope to one side: the least of what its two neighbours say, and what they say without this pixel,
// so neither an edge nor a crack one pixel wide is a slope.
vec3 along(vec3 p, vec3 turn, ivec2 to) {
    ivec2 here = ivec2(gl_FragCoord.xy);
    ivec2 last = textureSize(Depth, 0) - 1;
    vec3 w1 = normalize(ray + turn);
    vec3 w0 = normalize(ray - turn);
    vec3 next = w1 * metres(texelFetch(Depth, min(here + to, last), 0).r) / max(dot(w1, Look), 1e-3) - Hull - p;
    vec3 back = p + Hull - w0 * metres(texelFetch(Depth, max(here - to, ivec2(0)), 0).r) / max(dot(w0, Look), 1e-3);
    vec3 past = (next + back) * 0.5;
    vec3 least = dot(next, next) < dot(back, back) ? next : back;
    return dot(past, past) < dot(least, least) ? past : least;
}

void main() {
    vec2 uv = gl_FragCoord.xy / Screen;
    float raw = texture(Depth, uv).r;
    vec3 way = normalize(ray);
    vec3 p = way * metres(raw) / max(dot(way, Look), 1e-3) - Hull;
    vec3 right = dFdx(ray);
    vec3 up = dFdy(ray);
    if (raw >= 1.0) {
        discard;
    }
    float reach = Burst.y;
    float far = length(p) / reach;
    if (far > 4.0) {
        discard;
    }
    float age = Burst.x - Flight.x;
    vec3 local = vec3(dot(p, Across), dot(p, cross(Way, Across)), dot(p, Way));
    vec3 plate = texture(Scene, uv).rgb;
    float edge = smoothstep(4.0, 2.2, far);
    // Only what faces the burst is lit, and nothing behind the plating it struck: a wall inside her is neither.
    vec3 flat0 = cross(along(p, right, ivec2(1, 0)), along(p, up, ivec2(0, 1)));
    vec3 plane = flat0 / max(length(flat0), 1e-9);
    plane *= dot(plane, way) > 0.0 ? -1.0 : 1.0;
    float faces = mix(smoothstep(-0.12, 0.30, dot(plane, normalize(-Way * reach * 0.35 - p))), 1.0,
            smoothstep(0.55, 0.25, far));
    float beside = length(local.xy);
    faces *= 1.0 - smoothstep(0.55, 1.0, (local.z - reach * 0.35) / (beside + reach * 0.25));
    // From where her own blocks hide the fire, what is seen is her inside, which it does not light.
    float lit = smoothstep(0.0, 0.6, Seen);
    faces *= lit;
    // The fire's light on her.
    float glare = exp(-3.4 * age) * (1.0 + 2.0 * (1.0 - Flight.w) * exp(-14.0 * age));
    vec3 light = (plate + 0.035) * vec3(1.0, 0.50, 0.20) * mix(2.6, 0.9, Day) * glare / (0.35 + far * far) * edge * faces;
    // One wave over the plating.
    float front = 3.6 * (1.0 - exp(-4.2 * age));
    float ring = exp(-pow((far - front) / 0.11, 2.0)) * exp(-5.0 * age) * step(0.0, age);
    light += (plate + 0.10) * vec3(1.0, 0.72, 0.45) * ring * 1.5 * edge * faces * (1.0 - Flight.z) * (1.0 - 0.6 * Flight.w);
    // Hot metal: cracks that run out from where it is torn, and cool from their ends.
    float grain = lump(local * 1.7 + Burst.w * 31.0);
    float vein = 1.0 - abs(lump(local * 2.9 + 5.3 + Burst.w * 31.0) * 2.0 - 1.0);
    float cool = exp(-0.75 * max(age, 0.0));
    float torn = smoothstep(1.15 * (0.55 + 0.45 * cool), 0.25, far + (grain - 0.5) * 0.55);
    float heat = torn * cool * (0.45 + 0.75 * smoothstep(0.55, 0.95, vein));
    // Nor are the cracks: on a slanting strike a wall behind her plating is as near along its way as the plating is.
    heat *= lit;
    vec3 hot = mix(vec3(0.62, 0.045, 0.008), vec3(1.0, 0.42, 0.10), smoothstep(0.25, 0.85, heat));
    light += hot * heat * heat * 1.9 * smoothstep(0.0, 0.08, age) * (0.6 + 0.4 * Burst.z);
    fragColor = vec4(light * smoothstep(4.0, 3.2, Burst.x), 1.0);
}
