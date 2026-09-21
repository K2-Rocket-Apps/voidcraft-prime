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

    /**
     * Far enough that the layers stop earning their vertices and one ribbon carries the discharge.
     *
     * <p>The name is older than what it draws. It degrades to a <i>single</i> quad, which is the
     * cost this level exists to buy, but that quad is neither the core's width nor the core's
     * colour: it is the pre-layering ribbon, at the mean of the core and glow half widths and in
     * the firing kind's own colour. A bare 6cm core is about a pixel at the range this starts, and
     * a beam that degrades into invisibility is not a level of detail. See
     * {@link WeaponTracerStyle#distantHalfWidthMetres()} and
     * {@link WeaponTracerStyle#distantColorArgb()}.
     */
    CORE_ONLY,

    /** Past the interest radius. Nothing is drawn. */
    CULLED;

    /**
     * The furthest any coordinate of a legitimate discharge can be from a viewer, in metres.
     *
     * <p>A client is only told about a shot inside {@code WeaponFireBroadcast}'s 192m interest
     * radius, and the longest shot any mount can make is {@code WeaponTuning}'s 256-cell spinal
     * range, so 448m bounds every real discharge and this leaves better than twice that in hand —
     * no legitimate shot is ever refused by it.
     *
     * <p>It exists because {@code ModelPoint} only requires a coordinate to be <i>finite</i>, and
     * finite is not the same as drawable: a wire value of {@code 1e39} survives every check on the
     * way in and then becomes {@code Infinity} the moment a renderer casts it to {@code float} for
     * a vertex buffer. Beyond this bound a discharge is refused rather than drawn.
     */
    public static final double MAX_DRAWABLE_RANGE_METRES = 1024.0;

    /**
     * Picks the detail level for one discharge from <i>both</i> of its ends.
     *
     * <p>This is the entry point a renderer should use. Selecting on the nearer end alone is right
     * for the level of detail — a long shot landing at a viewer's feet from a distant ship is
     * exactly the one they should see in full — but it means the far end is never examined, and
     * the far end is the one that carries a bad coordinate into the vertex buffer. Both ends are
     * range-checked here first, and either one failing culls the whole discharge.
     *
     * @param originRangeMetres how far the mount is from the viewer
     * @param endpointRangeMetres how far the shot's terminus is from the viewer
     * @param coreOnlyBeyondMetres the range at or past which the glow and flashes are dropped
     * @param cullBeyondMetres the range at or past which nothing is drawn
     * @return the level to draw at
     */
    public static WeaponBeamDetail selectForSpan(
            double originRangeMetres, double endpointRangeMetres, double coreOnlyBeyondMetres,
            double cullBeyondMetres) {
        if (!isDrawableRange(originRangeMetres) || !isDrawableRange(endpointRangeMetres)) {
            return CULLED;
        }
        return select(
                Math.min(originRangeMetres, endpointRangeMetres), coreOnlyBeyondMetres,
                cullBeyondMetres);
    }

    private static boolean isDrawableRange(double metres) {
        return Double.isFinite(metres) && metres >= 0.0 && metres <= MAX_DRAWABLE_RANGE_METRES;
    }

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
