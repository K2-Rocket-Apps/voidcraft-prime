package dev.voidcraft.model.projectile;

/**
 * How much of one guided round a client draws at a given range.
 *
 * <p>The decision lives in the model rather than in the renderer for the same reason {@code
 * WeaponBeamDetail}'s does: it is pure arithmetic over two tuned thresholds, so it is testable with
 * no client running, and a renderer that cannot decide the level cannot quietly disagree with the
 * per-frame budget its own tests pin.
 *
 * <p>The two thresholds are deliberately different kinds of bound. The nearer one is
 * <i>presentational</i> — past it an oriented body a fraction of a metre wide is below a pixel, so
 * the round degrades to its engine glow alone rather than to a shimmering sliver. The further one
 * is the <i>authoritative</i> bound: it is the radius within which a server tells a client about a
 * round at all ({@code ProjectileBroadcast.INTEREST_RADIUS_METRES}), so a round outside it is
 * already stale or was never meant for this viewer, and drawing it would invent a flight nobody was
 * told about.
 */
public enum ProjectileBodyDetail {

    /** Near enough to be worth the whole round: the oriented body and its engine glow. */
    FULL,

    /** Far enough that only the engine glow still reads. One quad. */
    GLOW_ONLY,

    /** Past the interest radius. Nothing is drawn. */
    CULLED;

    /**
     * The furthest any coordinate of a legitimate round can be from a viewer, in metres.
     *
     * <p>It exists for the same reason {@code WeaponBeamDetail.MAX_DRAWABLE_RANGE_METRES} does: a
     * wire coordinate only has to be <i>finite</i> to be stored, and finite is not the same as
     * drawable — {@code 1e39} survives every check on the way in and then becomes {@code Infinity}
     * the moment a renderer casts it to {@code float} for a vertex buffer. Beyond this bound a
     * round is refused rather than drawn.
     */
    public static final double MAX_DRAWABLE_RANGE_METRES = 1024.0;

    /**
     * Picks the detail level for one round.
     *
     * @param distanceMetres how far the round is from the viewer; a negative value is treated as
     *     zero, and a non-finite or absurd one culls rather than drawing at an unknown range
     * @param glowOnlyBeyondMetres the range at or past which the body is dropped, positive and
     *     below {@code cullBeyondMetres}
     * @param cullBeyondMetres the range at or past which nothing is drawn, normally the broadcast
     *     interest radius
     * @return the level to draw at
     */
    public static ProjectileBodyDetail select(
            double distanceMetres, double glowOnlyBeyondMetres, double cullBeyondMetres) {
        if (!Double.isFinite(glowOnlyBeyondMetres) || glowOnlyBeyondMetres <= 0.0
                || !Double.isFinite(cullBeyondMetres)
                || cullBeyondMetres <= glowOnlyBeyondMetres) {
            throw new IllegalArgumentException(
                    "thresholds must satisfy 0 < glowOnlyBeyond < cullBeyond, got "
                            + glowOnlyBeyondMetres + " and " + cullBeyondMetres);
        }
        if (!Double.isFinite(distanceMetres) || distanceMetres > MAX_DRAWABLE_RANGE_METRES) {
            // A round whose range cannot be computed, or which is far outside anything the wire can
            // legitimately carry, is not drawn. Picking a level anyway puts geometry on screen at a
            // position nothing verified.
            return CULLED;
        }
        double distance = Math.max(0.0, distanceMetres);
        if (distance >= cullBeyondMetres) {
            return CULLED;
        }
        if (distance >= glowOnlyBeyondMetres) {
            return GLOW_ONLY;
        }
        return FULL;
    }

    /**
     * Whether the engine glow is drawn at this level.
     *
     * @return {@code true} for every level except {@link #CULLED}
     */
    public boolean drawsGlow() {
        return this != CULLED;
    }

    /**
     * Whether the oriented body is drawn at this level.
     *
     * @return {@code true} only at {@link #FULL}
     */
    public boolean drawsBody() {
        return this == FULL;
    }
}
