package dev.voidcraft.model.damage;

/**
 * One distance band of a blast's ball: the cells whose squared distance from the blast centre lies in
 * {@code innerDistSq..outerDistSq}, both inclusive.
 *
 * <p>A single plan samples at most {@link DamageConfig#maxScanCellsPerHit()} cells, nearest first, so a blast whose
 * ball is larger than that could only ever reach the same core of cells however often it was repeated: a radius-16
 * ball holds 17,077 cells and the default scan is 1,024 (radius ~6). A producer that must spend a large budget
 * through a whole ball (a Nullstar's splash) delivers it as consecutive pulses, each over one band that
 * {@link ExplosionVolume#shells} cut to fit the scan. Every band is still an ordinary, bounded blast plan: the scan
 * cap, the per-plan unit ceiling and the shield and hull-field layers all apply to it unchanged.
 *
 * @param innerDistSq smallest included squared distance, at least zero
 * @param outerDistSq largest included squared distance, at least {@code innerDistSq}
 */
public record BlastShell(int innerDistSq, int outerDistSq) {

    public BlastShell {
        if (innerDistSq < 0 || outerDistSq < innerDistSq) {
            throw new IllegalArgumentException("invalid blast shell " + innerDistSq + ".." + outerDistSq);
        }
    }

    /** @return whether a cell at this squared distance belongs to the band */
    public boolean contains(long distSq) {
        return distSq >= innerDistSq && distSq <= outerDistSq;
    }

    /**
     * @param radiusCells the blast's radius
     * @return whether the band lies inside that radius's ball
     */
    public boolean fitsRadius(int radiusCells) {
        return (long) outerDistSq <= (long) radiusCells * radiusCells;
    }
}
