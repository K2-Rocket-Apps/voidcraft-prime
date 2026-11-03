package dev.voidcraft.model.hullfield;

/**
 * A coarse reading of how full a polarized section or a breach field is (ADR-0148 D9).
 *
 * <p>Only the band leaves the server for anyone but the crew, because only the band is something an outsider can
 * see on the hull: a strong shimmer, a fair one, a flickering one, none. Ordinals are append-only wire keys.
 */
public enum HullFieldBand {

    /** Nothing left. */
    DEPLETED,

    /** Under a third. */
    LOW,

    /** A third to two thirds. */
    FAIR,

    /** Over two thirds. */
    STRONG;

    /**
     * The band at a wire ordinal.
     *
     * @param ordinal the ordinal
     * @return the band
     * @throws IllegalArgumentException for an ordinal no band has
     */
    public static HullFieldBand ofOrdinal(int ordinal) {
        HullFieldBand[] values = values();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("no hull field band " + ordinal);
        }
        return values[ordinal];
    }
}
