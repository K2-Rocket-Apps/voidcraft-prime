package dev.voidcraft.model.projectile;

/**
 * Fixed presentation constants for one guided round's exhaust trail: how often a point is laid down,
 * how long each point lives, how wide the ribbon is at its freshest, and how far out it degrades.
 *
 * <p>Issue #154's twin of {@code WeaponTracerStyle}: a single fixed style, not one per {@code
 * MunitionKind}, because a trail's colour already comes from the round's own {@code
 * MunitionVisualStyle.glowColorArgb()} at render time — the same colour a viewer already reads off
 * the round's engine glow, so the trail cannot disagree with the round it follows. Nothing here
 * decides whether a round exists or where it has been; the trail store timestamps positions handed to
 * it by the authoritative track, and this record only says how to lay points down and how to fade
 * them.
 *
 * <p><b>Why interval and lifetime move together for level of detail.</b> Emission is tick-driven, not
 * frame-driven ({@link #EMISSION_INTERVAL_TICKS}), so the number of points one round holds at once in
 * steady state is approximately {@code lifetimeTicks / intervalTicks}. Past {@link
 * #REDUCED_BEYOND_METRES} both numbers shrink together — the interval grows and the lifetime shrinks —
 * which is what the issue means by "reduce the emission interval and the point budget": a distant
 * round does not merely space its points out, it holds fewer of them, so a viewer sees a visibly
 * shorter trail rather than the same length trail sampled more sparsely.
 */
public final class TorpedoTrailStyle {

    /**
     * The most trail points ever held live at once, summed across every round in flight.
     *
     * <p>At {@link #EMISSION_INTERVAL_TICKS} and {@link #POINT_LIFETIME_TICKS} one round holds
     * about 15 points in steady state ({@code 30 / 2}), so twenty simultaneous rounds — the
     * acceptance scenario the issue names — settle around 300 points. 512 leaves comfortable headroom
     * above that for a launch burst without ever growing with engagement size: whatever the round
     * count, the oldest point across every trail is evicted the moment this cap is reached, so the
     * bound holds unconditionally rather than only in the common case.
     */
    public static final int MAX_ACTIVE_POINTS = 512;

    /** How many client ticks apart one round lays down a new trail point, at full detail. */
    public static final long EMISSION_INTERVAL_TICKS = 2L;

    /** How many client ticks apart a point is laid down past {@link #REDUCED_BEYOND_METRES}. */
    public static final long REDUCED_EMISSION_INTERVAL_TICKS = 6L;

    /** How many client ticks one trail point stays visible, at full detail: 1.5 seconds. */
    public static final long POINT_LIFETIME_TICKS = 30L;

    /** How many client ticks one trail point stays visible past {@link #REDUCED_BEYOND_METRES}. */
    public static final long REDUCED_POINT_LIFETIME_TICKS = 12L;

    /** The range at or past which emission throttles down, in metres. */
    public static final double REDUCED_BEYOND_METRES = 96.0;

    /**
     * The furthest a trail may keep emitting anything, in metres. It is the broadcast interest
     * radius: past it a server never told this client about the round, so laying down a point would
     * be inventing a flight.
     *
     * <p>Mirrors {@code WeaponTracerStyle.MAX_LOD_CORE_ONLY_METRES}'s role exactly: the model may not
     * name a transport module, so this is a restatement used to validate {@link #REDUCED_BEYOND_METRES}
     * against, not the value actually passed at the emission call site. {@code
     * ProjectileClientState.emitTrailPoints} passes {@code ProjectileBroadcast.INTEREST_RADIUS_METRES}
     * itself into {@code TorpedoTrailEffects.observeTick}, and {@code TorpedoTrailLodBoundTest} — in
     * the one module allowed to see both — pins the two constants together.
     */
    public static final double MAX_DRAW_RANGE_METRES = 192.0;

    /** Half the ribbon's width at its freshest point, in metres, before per-point fade tapers it. */
    public static final double MAX_HALF_WIDTH_METRES = 0.16;

    /**
     * The brightest a trail point's alpha may reach, strictly below 1.0.
     *
     * <p>The live round's own engine glow (drawn every frame at full alpha by {@code
     * ProjectileBodyGeometry}) is what the issue calls the "exhaust glow at its tail, brighter than
     * the trail behind it." Capping every trail point's alpha below the glow's constant 1.0, rather
     * than drawing a second billboard at the same position, is what keeps that ordering true at every
     * moment of a point's life without a redundant draw call: the freshest possible point is still
     * dimmer than the glow it trails.
     */
    public static final double MAX_ALPHA_SCALE = 0.65;

    /**
     * The most rounds whose emission cadence is tracked at once.
     *
     * <p>Bounded exactly like {@code ProjectileTracks.MAX_TRACKS}, which this is derived from: a
     * round's cadence is only ever tracked while it has a live track, so this can never legitimately
     * hold more entries than that store does.
     */
    public static final int MAX_TRACKED_ROUNDS = 256;

    /**
     * The most rounds remembered as having had their emission stopped by a terminal event.
     *
     * <p>Unlike {@link #MAX_TRACKED_ROUNDS}, a stopped round is exactly the one that has left {@code
     * ProjectileTracks} — {@code stopEmitting} is called in the same moment {@code
     * ProjectileTracks.forget} is — so this set is not bounded by the live-track cap the way the
     * cadence map is; a long session could otherwise grow it without bound. Comfortably above what
     * a single engagement's rounds could plausibly total, mirroring {@code
     * InterceptFlashEffects.MAX_REMEMBERED_ROUNDS}'s own reasoning.
     */
    public static final int MAX_STOPPED_ROUNDS = 256;

    private TorpedoTrailStyle() {
    }

    /**
     * The emission interval to use at a given detail level.
     *
     * @param detail the level, as {@link TorpedoTrailDetail#select} returns it
     * @return {@link #REDUCED_EMISSION_INTERVAL_TICKS} at {@link TorpedoTrailDetail#REDUCED},
     *     {@link #EMISSION_INTERVAL_TICKS} otherwise
     */
    public static long emissionIntervalTicks(TorpedoTrailDetail detail) {
        return detail == TorpedoTrailDetail.REDUCED ? REDUCED_EMISSION_INTERVAL_TICKS : EMISSION_INTERVAL_TICKS;
    }

    /**
     * The point lifetime to use at a given detail level.
     *
     * @param detail the level, as {@link TorpedoTrailDetail#select} returns it
     * @return {@link #REDUCED_POINT_LIFETIME_TICKS} at {@link TorpedoTrailDetail#REDUCED},
     *     {@link #POINT_LIFETIME_TICKS} otherwise
     */
    public static long pointLifetimeTicks(TorpedoTrailDetail detail) {
        return detail == TorpedoTrailDetail.REDUCED ? REDUCED_POINT_LIFETIME_TICKS : POINT_LIFETIME_TICKS;
    }
}
