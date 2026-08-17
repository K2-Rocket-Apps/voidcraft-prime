package dev.voidcraft.model.space;

/**
 * One cell of the space dimension's fixed sector lattice.
 *
 * <p>ADR-0025 D1 selects a single space dimension partitioned into sectors with fixed integer
 * origins, rather than one dimension per star system. Valkyrien Skies 2.4.11 publishes no
 * approved teleport contract and no cross-dimension ship transfer (ADR-0001), so a per-system
 * dimension would make every departure an unimplementable operation.
 *
 * <p>The index is not a coordinate. {@link SectorLayout} owns the mapping in both directions,
 * because the span and the envelope belong to the layout and an index that carried them could be
 * compared against one built with different ones.
 *
 * @param x the sector's x index
 * @param y the sector's y index
 * @param z the sector's z index
 */
public record SectorIndex(int x, int y, int z) {

    /** The sector containing the dimension origin. */
    public static final SectorIndex ORIGIN = new SectorIndex(0, 0, 0);

    /**
     * The Chebyshev distance to another sector, in sectors.
     *
     * <p>Chebyshev rather than Euclidean because the lattice is cubic and interest is a cube:
     * "within radius r" and "in the neighbourhood of radius r" have to mean the same thing.
     *
     * <p>Returned as a {@code long} rather than an {@code int}: the difference of two extreme
     * indices is up to 4.29e9, which an {@code int} would wrap to a negative. No layout ever
     * produces indices that far apart, but a distance that can silently come back negative is not
     * a distance, and the narrowing cast that did exactly that was caught by the test below rather
     * than by review.
     *
     * @param other the other sector
     * @return the largest per-axis index difference
     */
    public long chebyshevDistanceTo(SectorIndex other) {
        long dx = Math.abs((long) x - other.x);
        long dy = Math.abs((long) y - other.y);
        long dz = Math.abs((long) z - other.z);
        return Math.max(dx, Math.max(dy, dz));
    }

    @Override
    public String toString() {
        return "sector(" + x + "," + y + "," + z + ")";
    }
}
