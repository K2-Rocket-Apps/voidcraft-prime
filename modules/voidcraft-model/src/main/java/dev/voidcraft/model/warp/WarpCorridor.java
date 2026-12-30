package dev.voidcraft.model.warp;

/**
 * Where the subspace corridor is (ADR-0171 D2): a square of {@value #SLOTS_PER_ROW} by {@value #SLOTS_PER_ROW} slots in
 * the space dimension, {@value #SLOT_SPACING} m apart, the first at ({@value #X}, {@value #Y}, {@value #Z}). Each ship
 * in transit has a slot of her own. The server places hulls there and the client draws the tunnel there; far hulls and
 * distant ground (ADR-0182) are never shown or served to anybody in the sector, nor is a hull in it shown to anybody.
 */
public final class WarpCorridor {
    /** The first slot's x. */
    public static final double X = 5_600_000.5;
    /** The first slot's z. */
    public static final double Z = 5_600_000.5;
    /** The slots' height. */
    public static final double Y = 128.5;
    /** Metres between slots. */
    public static final double SLOT_SPACING = 20_000;
    /** Slots a row holds. */
    public static final int SLOTS_PER_ROW = 40;

    private WarpCorridor() {
    }

    /**
     * Whether a point of the space dimension is in the corridor's sector: within half a slot's spacing of the square of
     * slots, so a hull pushed off her slot by anything is still in it. The caller checks the dimension.
     *
     * @param x world x
     * @param z world z
     * @return whether the point is in the sector
     */
    public static boolean inSector(double x, double z) {
        double half = SLOT_SPACING / 2;
        double far = (SLOTS_PER_ROW - 1) * SLOT_SPACING + half;
        return x >= X - half && x < X + far && z >= Z - half && z < Z + far;
    }
}
