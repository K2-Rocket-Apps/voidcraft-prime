package dev.voidcraft.bootstrap.scenario;

/**
 * The USS Strake's outer volume, as pure geometry: which cells of ship-local space are inside her
 * envelope, and which part of her each belongs to. No blocks, no systems, no state.
 *
 * <p>She is four lofted bodies: a spear-nosed primary hull whose cross-section is a rounded
 * lozenge (a superellipse), a raised command blister over the bridge, two swept delta wings and a
 * blade nacelle at each wingtip, and a swept dorsal fin. Every function is symmetric about
 * {@code x = 0}; {@code +Z} is the bow and {@code +Y} up (ADR-0062).
 */
final class StrakeShape {

    /** The parts of her envelope. A cell belongs to the first part, in this order, that contains it. */
    enum Part { HULL, BLISTER, WING, NACELLE, FIN }

    /** The bow tip cell's z. */
    static final int BOW = 52;
    /** The primary hull's last z. */
    static final int STERN = -46;
    /** The most aft cell of the nacelle engine bells. */
    static final int ENGINE_FACE = -48;

    /** Centreline of each nacelle, in cells from her own centreline. */
    static final int NACELLE_X = 17;
    /** The nacelles' (and wings') own axis height. */
    static final double NACELLE_Y = 4.0;

    private static final int[] HULL_Z = {-46, -42, -36, -26, -12, 4, 16, 24, 30, 35, 40, 44, 48, 52};
    private static final double[] HULL_HX = {2.8, 4.6, 6.4, 7.4, 8.0, 8.2, 8.0, 7.8, 7.5, 6.6, 5.0, 3.4, 2.0, 1.1};

    private static final int[] BOTTOM_Z = {-46, 36, 42, 46, 50, 52};
    private static final double[] BOTTOM_Y = {0, 0, 1.2, 2.4, 3.2, 3.5};

    private static final int[] TOP_Z = {-46, -40, -32, 18, 40, 44, 48, 52};
    private static final double[] TOP_Y = {6.2, 7.4, 8, 8, 7.4, 6.6, 5.6, 4.6};

    private static final double EXPONENT = 2.7;

    private StrakeShape() {
    }

    /**
     * Which part of her, if any, a cell is inside.
     *
     * @param x ship-local x
     * @param y ship-local y
     * @param z ship-local z
     * @return the part, or {@code null} for open space
     */
    static Part part(int x, int y, int z) {
        if (hull(x, y, z)) {
            return Part.HULL;
        }
        if (blister(x, y, z)) {
            return Part.BLISTER;
        }
        if (nacelle(x, y, z)) {
            return Part.NACELLE;
        }
        if (wing(x, y, z)) {
            return Part.WING;
        }
        if (fin(x, y, z)) {
            return Part.FIN;
        }
        return null;
    }

    /**
     * Whether a cell is inside any part of her.
     *
     * @param x ship-local x
     * @param y ship-local y
     * @param z ship-local z
     * @return true inside
     */
    static boolean solid(int x, int y, int z) {
        return part(x, y, z) != null;
    }

    /** Half-width of the primary hull's widest row at {@code z}, in cells; 0 outside her length. */
    static double hullHalfWidth(int z) {
        if (z < STERN || z > BOW) {
            return -1;
        }
        return lerp(HULL_Z, HULL_HX, z);
    }

    /** The lowest y of the primary hull's centreline at {@code z}. */
    static double hullBottom(int z) {
        return lerp(BOTTOM_Z, BOTTOM_Y, z);
    }

    /** The highest y of the primary hull's centreline at {@code z}, before the command blister. */
    static double hullTop(int z) {
        return lerp(TOP_Z, TOP_Y, z);
    }

    private static boolean hull(int x, int y, int z) {
        double hx = hullHalfWidth(z);
        if (hx < 0) {
            return false;
        }
        double bottom = hullBottom(z);
        double top = hullTop(z);
        double centre = (top + bottom) / 2;
        double half = (top - bottom) / 2 + 0.55;
        return superellipse(Math.abs(x) / hx, Math.abs(y - centre) / half);
    }

    /** The command blister: a sculpted swelling over the bridge that carries the main viewscreen. */
    private static boolean blister(int x, int y, int z) {
        if (z < 16 || z > 40) {
            return false;
        }
        double rise = z < 24 ? (z - 16) / 8.0 : z > 34 ? (40 - z) / 6.0 : 1.0;
        double top = 8 + 3.2 * smooth(Math.min(1, Math.max(0, rise)));
        double hx = Math.min(hullHalfWidth(z) - 0.8, 5.8);
        if (hx <= 0 || y < 7) {
            return false;
        }
        double centre = (7 + top) / 2;
        double half = (top - 7) / 2 + 0.6;
        return Math.pow(Math.abs(x) / hx, 2.2) + Math.pow(Math.abs(y - centre) / half, 2.2) <= 1.0;
    }

    /** One swept delta wing, root to tip: a planform polygon with a lens-section thickness. */
    private static boolean wing(int x, int y, int z) {
        double ax = Math.abs(x);
        if (ax < 6 || ax > NACELLE_X) {
            return false;
        }
        // Leading edge: root (6, 14) to tip (NACELLE_X, -12). Trailing edge: (NACELLE_X, -38) to (6, -34).
        double lead = 14 + (ax - 8) * (-14 - 14) / (NACELLE_X - 8.0);
        double trail = -38 + (ax - 8) * (-42 + 38) / (NACELLE_X - 8.0);
        if (z > lead || z < trail) {
            return false;
        }
        double span = Math.min(1, Math.max(0, (ax - 8) / (NACELLE_X - 8.0)));
        double rootHalf = 3.4 - 2.2 * span;
        double aheadOfTrail = Math.min(lead - z, z - trail);
        double half = Math.min(rootHalf, 0.45 + 0.4 * aheadOfTrail);
        return Math.abs(y - NACELLE_Y) <= half;
    }

    /** One blade nacelle: a circular section whose radius swells aft and runs out to a point forward. */
    private static boolean nacelle(int x, int y, int z) {
        double radius = nacelleRadius(z);
        if (radius <= 0) {
            return false;
        }
        double dx = Math.abs(x) - NACELLE_X;
        double dy = y - NACELLE_Y;
        return dx * dx + dy * dy <= radius * radius;
    }

    /** The nacelle radius at {@code z}, in cells; zero outside her length. */
    static double nacelleRadius(int z) {
        if (z < ENGINE_FACE + 1 || z > 14) {
            return 0;
        }
        if (z < -42) {
            return 2.2 + (z - (ENGINE_FACE + 1)) * 0.12;
        }
        if (z < -16) {
            return 2.8;
        }
        return 2.8 * (1 - smooth((z + 16) / 30.0)) + 0.35;
    }

    /** The dorsal fin: a swept blade on the centreline, tallest at its trailing edge. */
    private static boolean fin(int x, int y, int z) {
        if (z < -44 || z > 8) {
            return false;
        }
        double base = hullTop(z) - 0.3;
        // Leading edge sweeps from (z = 6, flush) up to the tip at (z = -34, y = 13).
        double height = z >= -36 ? 5.0 * (8 - z) / 44.0 : 5.0 * (1 - (-36 - z) / 8.0);
        double top = base + Math.max(0, height) + 1.0;
        int ax = Math.abs(x);
        return y > base - 1 && y <= top && (ax == 0 || (ax == 1 && y <= base + 1.9));
    }

    private static boolean superellipse(double u, double v) {
        return Math.pow(u, EXPONENT) + Math.pow(v, EXPONENT) <= 1.0;
    }

    private static double smooth(double t) {
        double c = Math.min(1, Math.max(0, t));
        return c * c * (3 - 2 * c);
    }

    private static double lerp(int[] knots, double[] values, int z) {
        if (z <= knots[0]) {
            return values[0];
        }
        for (int i = 1; i < knots.length; i++) {
            if (z <= knots[i]) {
                double t = (z - knots[i - 1]) / (double) (knots[i] - knots[i - 1]);
                return values[i - 1] + (values[i] - values[i - 1]) * t;
            }
        }
        return values[values.length - 1];
    }
}
