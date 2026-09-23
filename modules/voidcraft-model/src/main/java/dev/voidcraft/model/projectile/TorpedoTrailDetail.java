package dev.voidcraft.model.projectile;

/**
 * How aggressively one guided round's exhaust trail emits new points at a given range.
 *
 * <p>The decision lives in the model rather than in the client tick loop for the same reason
 * {@code WeaponBeamDetail} and {@code ProjectileBodyDetail} do: it is pure arithmetic over two tuned
 * thresholds, so it is testable with no client running.
 *
 * <p>The two thresholds are the same two kinds of bound those enums use. The nearer one is
 * <i>presentational</i> — past it a trail this dense is spending points a viewer can no longer
 * resolve, so emission slows and each point lives a shorter time, which is what actually shortens the
 * visible trail. The further one is the <i>authoritative</i> bound: it is the radius within which a
 * server tells a client about a round at all ({@code ProjectileBroadcast.INTEREST_RADIUS_METRES}), so
 * a round outside it is already stale or was never meant for this viewer, and emitting a trail for it
 * would draw a flight nobody was told about.
 */
public enum TorpedoTrailDetail {

    /** Near enough that the trail emits at its full cadence and lives its full lifetime. */
    FULL,

    /** Far enough that the trail emits less often and each point is shorter-lived. */
    REDUCED,

    /** Past the interest radius. No point is emitted. */
    CULLED;

    /**
     * The furthest any coordinate of a legitimate round can be from a viewer, in metres. Mirrors
     * {@code ProjectileBodyDetail.MAX_DRAWABLE_RANGE_METRES}: a wire coordinate only has to be
     * <i>finite</i> to be stored, and finite is not the same as legitimate.
     */
    public static final double MAX_DRAWABLE_RANGE_METRES = 1024.0;

    /**
     * Picks the detail level for one round's trail emission.
     *
     * @param distanceMetres how far the round is from the viewer; a negative value is treated as
     *     zero, and a non-finite or absurd one culls rather than emitting at an unknown range
     * @param reducedBeyondMetres the range at or past which emission is throttled, positive and
     *     below {@code cullBeyondMetres}
     * @param cullBeyondMetres the range at or past which nothing is emitted, normally the broadcast
     *     interest radius
     * @return the level to emit at
     */
    public static TorpedoTrailDetail select(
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
     * Whether a trail point may be emitted at this level.
     *
     * @return {@code true} for every level except {@link #CULLED}
     */
    public boolean emitsPoints() {
        return this != CULLED;
    }
}
