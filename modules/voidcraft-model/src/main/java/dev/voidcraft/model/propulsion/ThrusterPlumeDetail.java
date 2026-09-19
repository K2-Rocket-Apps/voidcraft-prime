package dev.voidcraft.model.propulsion;

/**
 * How much of one ship's exhaust a client draws at a given range.
 *
 * <p>The decision lives in the model, not in the renderer, for the same reason
 * {@link ThrusterPlumeStyle} does: it is pure arithmetic over two tuned thresholds, so it is
 * testable with no client running, and a renderer that cannot decide the level cannot quietly
 * disagree with the budget the tests pin.
 *
 * <p>The two thresholds are different kinds of bound. The nearer one is <i>presentational</i>:
 * past it individual nozzles stop resolving on screen, so a hull's plumes collapse into at most
 * {@link ThrusterPlumeStyle#AGGREGATE_GLOWS_PER_SHIP} glows rather than each paying for itself.
 * The further one is <i>authoritative</i>: it is the radius within which a server tells a client
 * about a ship's plumes at all, so past it there is nothing legitimate left to draw.
 */
public enum ThrusterPlumeDetail {

    /** Near enough to be worth every nozzle: core, glow, and nozzle flare per actuator. */
    FULL,

    /** Far enough that the bank reads as light rather than as nozzles. A few glows per ship. */
    AGGREGATE,

    /** Past the interest radius. Nothing is drawn. */
    CULLED;

    /**
     * The furthest a legitimate plume can be from a viewer, in metres.
     *
     * <p>A client is only told about a ship's plumes inside the broadcast interest radius, so this
     * leaves better than five times that in hand and no real plume is ever refused by it. It
     * exists because {@code ModelPoint} only requires a coordinate to be <i>finite</i>, and finite
     * is not drawable: a ship-local value of {@code 1e39} survives every check on the way in and
     * becomes {@code Infinity} the moment a renderer casts it to {@code float} for a vertex
     * buffer.
     */
    public static final double MAX_DRAWABLE_RANGE_METRES = 1024.0;

    /**
     * Whether a coordinate at this range can be put in a vertex buffer at all.
     *
     * <p>Applied per plume by the geometry, not only per ship: the level of detail follows the
     * nearest nozzle — a ship at ten metres should be drawn in full — but the coordinate that
     * cannot be drawn is the far one, which a per-ship test never examines.
     * {@code WeaponBeamDetail.selectForSpan} makes the same argument for a beam's far end.
     *
     * @param metres the range from the viewer
     * @return true when the range is finite, not negative, and inside
     *     {@link #MAX_DRAWABLE_RANGE_METRES}
     */
    public static boolean isDrawableRange(double metres) {
        return Double.isFinite(metres) && metres >= 0.0 && metres <= MAX_DRAWABLE_RANGE_METRES;
    }

    /**
     * Picks the detail level for one ship's exhaust.
     *
     * @param distanceMetres how far the ship's nearest plume is from the viewer; a negative value
     *     is treated as zero, and a non-finite or unreachable one culls rather than drawing
     *     geometry at an unknown range
     * @param aggregateBeyondMetres the range at or past which plumes collapse to aggregate glows,
     *     positive and below {@code cullBeyondMetres}
     * @param cullBeyondMetres the range at or past which nothing is drawn, normally the broadcast
     *     interest radius
     * @return the level to draw at
     */
    public static ThrusterPlumeDetail select(
            double distanceMetres, double aggregateBeyondMetres, double cullBeyondMetres) {
        if (!Double.isFinite(aggregateBeyondMetres) || aggregateBeyondMetres <= 0.0
                || !Double.isFinite(cullBeyondMetres)
                || cullBeyondMetres <= aggregateBeyondMetres) {
            throw new IllegalArgumentException(
                    "thresholds must satisfy 0 < aggregateBeyond < cullBeyond, got "
                            + aggregateBeyondMetres + " and " + cullBeyondMetres);
        }
        if (!Double.isFinite(distanceMetres)) {
            return CULLED;
        }
        double distance = Math.max(0.0, distanceMetres);
        if (!isDrawableRange(distance) || distance >= cullBeyondMetres) {
            return CULLED;
        }
        if (distance >= aggregateBeyondMetres) {
            return AGGREGATE;
        }
        return FULL;
    }

    /**
     * Whether a plume is drawn per actuator at this level.
     *
     * @return true only at {@link #FULL}
     */
    public boolean drawsPlumes() {
        return this == FULL;
    }

    /**
     * Whether a ship's exhaust is drawn as a few aggregate glows at this level.
     *
     * @return true only at {@link #AGGREGATE}
     */
    public boolean drawsAggregateGlows() {
        return this == AGGREGATE;
    }
}
