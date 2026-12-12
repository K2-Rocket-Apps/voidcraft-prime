package dev.voidcraft.model.ship;

/**
 * Where the capital performance policy begins, by a hull's voxel bound or known block workload (ADR-0082).
 *
 * <p>The bound is the product of a ship's extent along each axis in blocks, the box Valkyrien Skies keeps for
 * every ship and which costs nothing to read. It remains the fallback for large sparse hulls. A hull whose bound
 * holds at least {@link #CELLS} cells, or whose measured/materialized workload has at least
 * {@link #WORKLOAD_BLOCKS} blocks, flies without Valkyrien Skies' aerodynamics, a cost that grows with
 * the hull's blocks and exposed faces (see
 * {@code docs/decisions/0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md}).
 *
 * <p><b>This is a performance cutoff, not a gameplay class.</b> Nothing in Voidcraft's own simulation reads it,
 * and it applies to every hull the same way, whichever scenario built it. The value lives here, in pure Java
 * beside the model, so that the Valkyrien Skies adapter that applies it and the tests that list every hull the
 * generators make against it read the same criteria and cannot drift apart.
 */
public final class CapitalHullBound {

    /**
     * A voxel bound of at least this many cells is a capital hull: 2,000,000 is about 126³.
     *
     * <p>Chosen from the measured gap between the hulls the project builds (the inventory in
     * {@code CapitalHullInventoryTest}): the largest hull below the capital class and the smallest hull the
     * capital generators make.
     */
    public static final long CELLS = 2_000_000L;

    /**
     * A known workload of this many occupied blocks also needs the capital policy. The current compact
     * Bastion has 203,415 blocks inside 608,000 bounding cells; the largest unguarded scale probe has
     * 103,688 blocks. Keep the existing bound fallback for large sparse hulls (ADR-0082 Amendment 3).
     */
    public static final long WORKLOAD_BLOCKS = 150_000L;

    private CapitalHullBound() {
    }

    /**
     * Whether a voxel bound makes a hull capital.
     *
     * @param x the bound's extent along x, in blocks
     * @param y the bound's extent along y
     * @param z the bound's extent along z
     * @return true when the three extents multiply to at least {@link #CELLS}; false when any is not positive
     */
    public static boolean reaches(long x, long y, long z) {
        if (x <= 0 || y <= 0 || z <= 0) {
            return false;
        }
        // Each side is at most 2^32; a product past the threshold is decided before it can overflow.
        if (x >= CELLS || y >= CELLS || z >= CELLS) {
            return true;
        }
        long xy = x * y;
        return xy >= CELLS || xy * z >= CELLS;
    }

    /** Whether the bound or a measured/materialized hull workload needs the capital performance policy. */
    public static boolean reaches(long x, long y, long z, long knownBlocks) {
        return knownBlocks >= WORKLOAD_BLOCKS || reaches(x, y, z);
    }
}
