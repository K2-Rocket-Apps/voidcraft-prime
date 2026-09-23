package dev.voidcraft.model.projectile;

/**
 * How much of a live impact-effect sequence a client draws at a given range.
 *
 * <p>Issue #155's performance section asks for "distance LOD" alongside the sequence's own hard
 * caps. This mirrors {@code TorpedoTrailDetail} exactly: a nearer, presentational threshold past
 * which the more expensive layers are skipped, and a farther, authoritative one — the broadcast
 * interest radius — past which nothing is drawn at all, because a server never told this client
 * about a moment that far away.
 */
public enum ImpactDetail {

    /** Near enough that every layer of the sequence is drawn. */
    FULL,

    /** Far enough that the spark/debris burst is skipped; the flash, explosion, and residue remain. */
    REDUCED,

    /** Past the interest radius. Nothing is drawn. */
    CULLED;

    /**
     * The furthest any coordinate of a legitimate sequence can be from a viewer, in metres. Mirrors
     * {@code TorpedoTrailDetail.MAX_DRAWABLE_RANGE_METRES}: a wire coordinate only has to be
     * <i>finite</i> to be stored, and finite is not the same as legitimate.
     */
    public static final double MAX_DRAWABLE_RANGE_METRES = 1024.0;

    /**
     * Picks the detail level for one sequence.
     *
     * @param distanceMetres how far the sequence is from the viewer; a negative value is treated as
     *     zero, and a non-finite or absurd one culls rather than drawing at an unknown range
     * @param reducedBeyondMetres the range at or past which the spark/debris burst is skipped,
     *     positive and below {@code cullBeyondMetres}
     * @param cullBeyondMetres the range at or past which nothing is drawn, normally the broadcast
     *     interest radius
     * @return the level to draw at
     */
    public static ImpactDetail select(
            double distanceMetres, double reducedBeyondMetres, double cullBeyondMetres) {
        if (!Double.isFinite(reducedBeyondMetres) || reducedBeyondMetres <= 0.0
                || !Double.isFinite(cullBeyondMetres)
                || cullBeyondMetres <= reducedBeyondMetres) {
            throw new IllegalArgumentException(
                    "thresholds must satisfy 0 < reducedBeyond < cullBeyond, got "
                            + reducedBeyondMetres + " and " + cullBeyondMetres);
        }
        if (!Double.isFinite(distanceMetres) || distanceMetres > MAX_DRAWABLE_RANGE_METRES) {
            return CULLED;
        }
        double distance = Math.max(0.0, distanceMetres);
        if (distance >= cullBeyondMetres) {
            return CULLED;
        }
        if (distance >= reducedBeyondMetres) {
            return REDUCED;
        }
        return FULL;
    }

    /**
     * Whether the spark/debris burst may be drawn at this level.
     *
     * @return {@code true} only at {@link #FULL}
     */
    public boolean drawsSparks() {
        return this == FULL;
    }

    /**
     * Whether anything at all is drawn at this level.
     *
     * @return {@code true} for every level except {@link #CULLED}
     */
    public boolean drawsAnything() {
        return this != CULLED;
    }
}
