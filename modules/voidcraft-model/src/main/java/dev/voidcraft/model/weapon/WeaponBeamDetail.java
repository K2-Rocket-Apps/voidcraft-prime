package dev.voidcraft.model.weapon;

/**
 * How much of a beam discharge a client draws at a given range.
 *
 * <p>The decision is here, in the model, rather than in the renderer for the same reason
 * {@link WeaponTracerStyle} is: it is pure arithmetic over two tuned thresholds, so it is testable
 * with no client running, and a renderer that cannot decide the level cannot quietly disagree with
 * the budget the tests pin.
 *
 * <p>The two thresholds are deliberately different kinds of bound. The nearer one is
 * <i>presentational</i> — past it the outer glow and the flashes stop earning their vertices, so
 * the effect degrades to the bright core alone rather than vanishing. The further one is the
 * <i>authoritative</i> bound: it is the radius within which a server tells a client about a shot at
 * all, so a tracer outside it is already stale or was never meant for this viewer, and drawing it
 * would invent a discharge nobody was told about.
 */
public enum WeaponBeamDetail {

    /** Near enough to be worth the whole effect: core, outer glow, muzzle flash, impact flash. */
    FULL,

    /** Far enough that only the bright core still reads. One quad. */
    CORE_ONLY,

    /** Past the interest radius. Nothing is drawn. */
    CULLED;

    /**
     * Picks the detail level for one tracer.
     *
     * @param distanceMetres how far the effect is from the viewer; a negative value is treated as
     *     zero, and a non-finite one culls rather than drawing at an unknown range
     * @param coreOnlyBeyondMetres the range at or past which the glow and flashes are dropped,
     *     positive and below {@code cullBeyondMetres}
     * @param cullBeyondMetres the range at or past which nothing is drawn, normally the broadcast
     *     interest radius
     * @return the level to draw at
     */
    public static WeaponBeamDetail select(
            double distanceMetres, double coreOnlyBeyondMetres, double cullBeyondMetres) {
        if (!Double.isFinite(coreOnlyBeyondMetres) || coreOnlyBeyondMetres <= 0.0
                || !Double.isFinite(cullBeyondMetres)
                || cullBeyondMetres <= coreOnlyBeyondMetres) {
            throw new IllegalArgumentException(
                    "thresholds must satisfy 0 < coreOnlyBeyond < cullBeyond, got "
                            + coreOnlyBeyondMetres + " and " + cullBeyondMetres);
        }
        if (!Double.isFinite(distanceMetres)) {
            // A tracer whose range cannot be computed is not drawn. The alternative — picking a
            // level anyway — puts geometry on screen at a position nothing verified.
            return CULLED;
        }
        double distance = Math.max(0.0, distanceMetres);
        if (distance >= cullBeyondMetres) {
            return CULLED;
        }
        if (distance >= coreOnlyBeyondMetres) {
            return CORE_ONLY;
        }
        return FULL;
    }

    /**
     * Whether the bright core ribbon is drawn at this level.
     *
     * @return {@code true} for every level except {@link #CULLED}
     */
    public boolean drawsCore() {
        return this != CULLED;
    }

    /**
     * Whether the outer glow and the two flash billboards are drawn at this level.
     *
     * @return {@code true} only at {@link #FULL}
     */
    public boolean drawsGlowAndFlashes() {
        return this == FULL;
    }
}
