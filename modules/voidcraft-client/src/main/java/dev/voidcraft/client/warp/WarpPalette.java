package dev.voidcraft.client.warp;

/**
 * The warp effects' colours and the small pieces of arithmetic the sky's tunnel and the screen's layer share (Issue
 * #43's effects): the palettes, a stable hash for seeding streaks, a smoothstep and a colour mix. Pure, so it is
 * tested without a client, and the browser prototype ({@code verification/warp-visuals/prototype/index.html}) uses the
 * same numbers.
 *
 * <p>A palette is five colours, brightest first: core (white-hot heads and centres), hot, cool, deep (the corridor's
 * walls) and an accent.</p>
 */
public final class WarpPalette {

    /** The core, hot, cool, deep and accent colours of an ordinary warp: white, cyan, blue, violet and magenta. */
    static final int[][] NORMAL = {{255, 255, 255}, {140, 225, 255}, {70, 140, 255}, {120, 70, 255}, {255, 110, 230}};
    /** An emergency warp's: an unstable field burning white, amber, orange, red and crimson-pink. */
    static final int[][] EMERGENCY = {{255, 244, 225}, {255, 190, 90}, {255, 110, 40}, {210, 30, 40},
            {255, 60, 120}};
    /** The colour-safe palette: blue against orange, never red against green. */
    static final int[][] COLOR_SAFE = {{255, 255, 255}, {150, 200, 255}, {90, 150, 255}, {60, 90, 200},
            {255, 185, 100}};

    private WarpPalette() {
    }

    /**
     * @param emergency whether the warp is an emergency warp
     * @param colorSafe whether the colour-safe palette is chosen (it wins, and turbulence does not redden it)
     * @param shudder how hard turbulence is shaking the field, 0 to 1: it pulls the colours toward the emergency's
     * @return the frame's five colours, each a fresh array
     */
    public static int[][] of(boolean emergency, boolean colorSafe, double shudder) {
        int[][] base = colorSafe ? COLOR_SAFE : emergency ? EMERGENCY : NORMAL;
        int[][] out = new int[base.length][];
        double pull = colorSafe ? 0 : Math.min(0.7, Math.max(0, shudder) * 0.8);
        for (int i = 0; i < base.length; i++) {
            out[i] = mix(base[i], EMERGENCY[i], pull);
        }
        return out;
    }

    /**
     * A stable pseudo-random number in [0, 1) for an index and a channel: the same streak is the same streak every
     * frame, on every client.
     *
     * @param index what is being seeded (a streak, a ribbon)
     * @param channel which of its numbers
     * @return the number
     */
    public static double hash(int index, int channel) {
        int h = index * 0x9E3779B1 + channel * 0x85EBCA77;
        h ^= h >>> 15;
        h *= 0x2C1B3C6D;
        h ^= h >>> 12;
        h *= 0x297A2D39;
        h ^= h >>> 15;
        return (h & 0xFFFFFFFFL) / 4294967296.0;
    }

    /**
     * @param edge0 where the step starts (may be past edge1, for a step down)
     * @param edge1 where it ends
     * @param x the value
     * @return 0 before the step, 1 after it, smooth between
     */
    public static double smooth(double edge0, double edge1, double x) {
        double t = clamp01((x - edge0) / (edge1 - edge0));
        return t * t * (3 - 2 * t);
    }

    /**
     * @param a one colour
     * @param b another
     * @param t how far from a to b, 0 to 1
     * @return the mix, a fresh array
     */
    public static int[] mix(int[] a, int[] b, double t) {
        double k = clamp01(t);
        return new int[] {(int) Math.round(a[0] + (b[0] - a[0]) * k), (int) Math.round(a[1] + (b[1] - a[1]) * k),
            (int) Math.round(a[2] + (b[2] - a[2]) * k)};
    }

    /**
     * @param alpha an alpha, 0 to 1 (outside is clamped)
     * @return it as a byte's worth, 0 to 255
     */
    public static int byteOf(double alpha) {
        return (int) Math.max(0, Math.min(255, Math.round(alpha * 255)));
    }

    /**
     * @param value a value
     * @return it clamped to 0 to 1
     */
    public static double clamp01(double value) {
        return Math.max(0, Math.min(1, value));
    }
}
