#version 150

// The hull's feature edges (ADR-0084), in the colour and strength ColorModulator gives them, gone above
// the deck cut as the hull is. They are blended by taking the brighter of the line and what is under it
// (the program's blend is "max"), so a bundle of parallel steps on a curved hull seen from afar can
// never pile up into a white bar: the colour is premultiplied here for that.

uniform vec4 ColorModulator;
// w: the deck cut's height, above which nothing is drawn; the rest is the hull's own band.
uniform vec4 HoloBand;

in float edgeAlpha;
in float meshHeight;

out vec4 fragColor;

void main() {
    if (meshHeight > HoloBand.w || edgeAlpha < 0.004) {
        discard;
    }
    float alpha = ColorModulator.a * edgeAlpha;
    fragColor = vec4(ColorModulator.rgb * alpha, alpha);
}
