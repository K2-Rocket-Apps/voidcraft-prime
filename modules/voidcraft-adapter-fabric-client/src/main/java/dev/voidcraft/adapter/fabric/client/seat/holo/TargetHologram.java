package dev.voidcraft.adapter.fabric.client.seat.holo;

/**
 * The target glass's hologram (plan §5.3, T1): a turning wireframe of a warship's <i>class</i>, sized only by the
 * size band the seat's sensors disclosed and coloured only by the relation they disclosed. It is the same shape for
 * every contact in a band: a classification, never the ship. Milestone M-E replaces it with the hull's own disclosed
 * silhouette; until then nothing here claims to know a hull it was not told.
 */
final class TargetHologram {

    /** The class shape, bow along -z, x across, y up, in units of half its length. */
    private static final double[][] POINTS = {
        // 0: the bow's point.
        {0.0, 0.0, -1.0},
        // 1-4: the forward section.
        {-0.16, 0.0, -0.45}, {0.0, 0.12, -0.45}, {0.16, 0.0, -0.45}, {0.0, -0.08, -0.45},
        // 5-8: the widest section.
        {-0.24, 0.0, 0.1}, {0.0, 0.18, 0.1}, {0.24, 0.0, 0.1}, {0.0, -0.12, 0.1},
        // 9-12: the stern.
        {-0.18, 0.0, 0.75}, {0.0, 0.14, 0.75}, {0.18, 0.0, 0.75}, {0.0, -0.1, 0.75},
        // 13-16: the wings, root to swept tip.
        {-0.24, 0.0, 0.0}, {-0.78, -0.02, 0.62}, {0.24, 0.0, 0.0}, {0.78, -0.02, 0.62},
        // 17-20: the engines' bells.
        {-0.1, 0.0, 0.95}, {0.1, 0.0, 0.95}, {0.0, 0.07, 0.95}, {0.0, -0.06, 0.95},
    };

    private static final int[][] EDGES = {
        {0, 1}, {0, 2}, {0, 3}, {0, 4},
        {1, 2}, {2, 3}, {3, 4}, {4, 1},
        {1, 5}, {2, 6}, {3, 7}, {4, 8},
        {5, 6}, {6, 7}, {7, 8}, {8, 5},
        {5, 9}, {6, 10}, {7, 11}, {8, 12},
        {9, 10}, {10, 11}, {11, 12}, {12, 9},
        {13, 14}, {14, 9}, {15, 16}, {16, 11},
        {9, 17}, {11, 18}, {10, 19}, {12, 20}, {17, 19}, {19, 18}, {18, 20}, {20, 17},
    };

    private static final double TILT = Math.toRadians(24.0);

    /** How far the class shape reaches from its vertical axis and from its middle height, in its units. */
    static final double[] REACH = reach();

    private TargetHologram() {
    }

    /**
     * Draws the class shape.
     *
     * @param ink the pen, in a line batch
     * @param cx the centre, GUI pixels
     * @param cy the centre
     * @param halfLength half the shape's length on the screen, GUI pixels
     * @param spin the turn about the vertical, radians
     * @param rgb the relation's colour
     * @param strength how bright
     */
    static void draw(HudInk ink, double cx, double cy, double halfLength, double spin, int rgb, double strength) {
        draw(ink, cx, cy, halfLength, spin, rgb, strength, HoloLook.PLAIN);
    }

    /**
     * As {@link #draw(HudInk, double, double, double, double, int, double)}, lit by a look (ADR-0134 Amendment 1).
     *
     * @param look how the edges are lit
     */
    static void draw(HudInk ink, double cx, double cy, double halfLength, double spin, int rgb, double strength,
            HoloLook look) {
        double[][] screen = new double[POINTS.length][3];
        double cos = Math.cos(spin);
        double sin = Math.sin(spin);
        double tiltCos = Math.cos(TILT);
        double tiltSin = Math.sin(TILT);
        for (int i = 0; i < POINTS.length; i++) {
            double x = POINTS[i][0] * cos - POINTS[i][2] * sin;
            double z = POINTS[i][0] * sin + POINTS[i][2] * cos;
            double y = POINTS[i][1];
            double ty = y * tiltCos - z * tiltSin;
            double tz = y * tiltSin + z * tiltCos;
            screen[i][0] = cx + x * halfLength;
            screen[i][1] = cy - ty * halfLength;
            screen[i][2] = tz;
        }
        for (int[] edge : EDGES) {
            double[] a = screen[edge[0]];
            double[] b = screen[edge[1]];
            // Nearer edges brighter, as a projection's depth reads.
            double depth = 0.65 + 0.35 * (1.0 - (a[2] + b[2] + 2.0) / 4.0);
            look.edge(ink, a[0], a[1], b[0], b[1], rgb, strength * depth);
        }
        for (int i = 17; i <= 20; i++) {
            if (look.revealed(screen[i][1])) {
                ink.dot(screen[i][0], screen[i][1], halfLength * 0.025, rgb, strength * 0.8);
            }
        }
    }

    private static double[] reach() {
        double radius = 0.0;
        double height = 0.0;
        for (double[] point : POINTS) {
            radius = Math.max(radius, Math.hypot(point[0], point[2]));
            height = Math.max(height, Math.abs(point[1]));
        }
        return new double[] {radius, height};
    }
}
