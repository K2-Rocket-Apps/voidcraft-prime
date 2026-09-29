#version 150

// The hull's feature edges (ADR-0084): four vertices a segment, two at each end, each carrying the
// segment's direction as its normal. The segment is projected, and its vertices pushed a fixed number
// of pixels either side of it on the screen, so the line is crisp at any zoom. It is pulled a little
// toward the eye so it wins the depth test against the faces it lies on. The colour's red channel is
// the segment's length in blocks and its green its kind: a segment too short on screen to be told
// from its neighbours — a step of a curved hull seen from afar — fades out, and a concave fold is
// drawn fainter than a convex one.

in vec3 Position;
in vec4 Color;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
// x: half the line's width, framebuffer pixels; y: the viewport's width; z: its height; w: how far
// the line is pulled toward the eye, blocks.
uniform vec4 EdgeParams;

out float edgeAlpha;
out float meshHeight;

void main() {
    vec4 eyeA = ModelViewMat * vec4(Position, 1.0);
    vec4 eyeB = ModelViewMat * vec4(Position + Normal, 1.0);
    eyeA.xyz -= normalize(eyeA.xyz) * EdgeParams.w;
    eyeB.xyz -= normalize(eyeB.xyz) * EdgeParams.w;
    vec4 a = ProjMat * eyeA;
    vec4 b = ProjMat * eyeB;
    vec2 halfSize = EdgeParams.yz * 0.5;
    vec2 along = b.xy / b.w * halfSize - a.xy / a.w * halfSize;
    float span = length(along);
    vec2 direction = span > 0.0001 ? along / span : vec2(1.0, 0.0);
    vec2 across = vec2(-direction.y, direction.x);
    int corner = gl_VertexID % 4;
    float side = (corner == 0 || corner == 3) ? 1.0 : -1.0;
    vec2 offset = across * side * EdgeParams.x / halfSize;
    gl_Position = vec4(a.xy + offset * a.w, a.z, a.w);
    float pixels = span * Color.r * 255.0;
    int kind = int(Color.g * 255.0 + 0.5);
    edgeAlpha = smoothstep(5.0, 22.0, pixels) * (kind == 1 ? 0.55 : 1.0);
    meshHeight = Position.y;
}
