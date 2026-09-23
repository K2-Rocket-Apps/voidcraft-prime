package dev.voidcraft.model.weapon;

import java.util.Objects;

/**
 * Fixed per-{@link WeaponKind} presentation constants for one beam discharge: how wide its core and
 * glow are, how long it and its flashes live, what colour each layer is, how far out it degrades,
 * and how dense its impact spark burst may be.
 *
 * <p>This is the weapon-side twin of {@code ShieldFeedbackTuning}: a purely presentational record
 * that lives in the model so the store that times an effect, the geometry that shapes it, and the
 * renderer that draws it all read one table instead of each carrying its own magic numbers. Nothing
 * here decides whether a shot happened, where it landed, or whether it connected — all three arrive
 * already committed from the server, and this record only says how to show them.
 *
 * <p><b>What bounds the work.</b> Issue #149's performance rule is that the existing budget is the
 * budget and layering must lower the tracer cap rather than raise the ceiling. The cost that
 * actually binds an additive translucent pass is <i>fill</i> — screen area shaded — not vertex
 * count: 96 vertices in one {@code POSITION_COLOR} draw call was already negligible next to a
 * single vanilla chunk section, so conserving vertices would conserve the wrong thing.
 *
 * <p>So the cap is derived from fill. A layered discharge is exactly
 * {@value #LAYERED_FILL_MULTIPLIER}&times; the width of the single ribbon it replaced — the core is
 * half the old half width and the glow one and a half times it, for both kinds — and the ribbon
 * dominates the flashes by two orders of magnitude at any real beam length. Halving the
 * {@value #PRE_LAYERING_TRACER_CAP}-tracer cap to {@value #MAX_ACTIVE_TRACERS} therefore holds the
 * old fill worst case exactly. The quad count does rise, from 24 to
 * {@value #MAX_QUADS_PER_FRAME}, and that is stated here rather than hidden: it is the number that
 * did not need conserving.
 *
 * <p>Distance culling then takes most real frames well below even that. Past a style's
 * {@link #lodCoreOnlyMetres()} a discharge falls back to one ribbon at
 * {@link #distantHalfWidthMetres()} — which is the pre-layering width, so a far tracer costs
 * exactly what it always did — and past {@value #MAX_LOD_CORE_ONLY_METRES} metres to nothing.
 *
 * @param kind which family this style is for
 * @param coreHalfWidthMetres half the width of the hot inner ribbon, in metres
 * @param glowHalfWidthMetres half the width of the coloured outer ribbon, in metres; wider than
 *     the core, which is what makes the core read as sitting inside a glow
 * @param muzzleFlashHalfSizeMetres half the muzzle flash billboard's edge, in metres
 * @param impactFlashHalfSizeMetres half the impact flash billboard's edge, in metres
 * @param lifetimeTicks how many client ticks the beam stays visible
 * @param flashLifetimeTicks how many client ticks the two flashes stay visible; strictly shorter
 *     than the beam, so a discharge reads as a flash followed by a fading beam rather than as one
 *     block of light that ends all at once
 * @param coreColorArgb packed ARGB for the core; near-white, because a weapon core reads as hot
 * @param glowColorArgb packed ARGB for the glow; this is where the kind's colour lives
 * @param coreAlphaScale the core's share of the tracer's fade, in {@code (0, 1]}
 * @param glowAlphaScale the glow's share of the tracer's fade, in {@code (0, 1]}; below the core's,
 *     so the glow stays the dimmer layer at every point in the fade
 * @param lodCoreOnlyMetres the range at or past which only the core is drawn
 * @param impactSparkCount how many spark particles one confirmed hit may ask for
 */
public record WeaponTracerStyle(
        WeaponKind kind,
        double coreHalfWidthMetres,
        double glowHalfWidthMetres,
        double muzzleFlashHalfSizeMetres,
        double impactFlashHalfSizeMetres,
        long lifetimeTicks,
        long flashLifetimeTicks,
        int coreColorArgb,
        int glowColorArgb,
        double coreAlphaScale,
        double glowAlphaScale,
        double lodCoreOnlyMetres,
        int impactSparkCount) {

    /** The live-tracer cap the single-quad ribbon shipped with, before Issue #149 layered it. */
    public static final int PRE_LAYERING_TRACER_CAP = 24;

    /**
     * How much wider a layered discharge is than the single ribbon it replaced. Pinned by a test
     * against each kind's own pre-layering half width, so a style edit cannot quietly widen the
     * effect past the fill budget the cap below is derived from.
     */
    public static final int LAYERED_FILL_MULTIPLIER = 2;

    /** The live-tracer cap that holds the pre-layering fill worst case. */
    public static final int MAX_ACTIVE_TRACERS = PRE_LAYERING_TRACER_CAP / LAYERED_FILL_MULTIPLIER;

    /** Quads one tracer contributes at {@link WeaponBeamDetail#FULL}: glow, core, two flashes. */
    public static final int QUADS_PER_TRACER = 4;

    /** The per-frame quad worst case that follows. Derived, so the two can never drift apart. */
    public static final int MAX_QUADS_PER_FRAME = MAX_ACTIVE_TRACERS * QUADS_PER_TRACER;

    /**
     * The furthest a style may keep drawing anything, in metres. It is the broadcast interest
     * radius: past it a server never told this client about the shot, so drawing one would be
     * inventing a discharge. {@code WeaponBeamRenderer} passes the transport's own constant rather
     * than this one — the model may not name a transport module — and a test there pins the two
     * together.
     */
    public static final double MAX_LOD_CORE_ONLY_METRES = 192.0;

    /** The most sparks any one impact may ask for, whatever a style says. */
    public static final int MAX_SPARKS_PER_IMPACT = 12;

    /**
     * The far-field ribbon's minimum apparent half width, in screen pixels, whatever kind or range
     * it is drawn at (Issue #187).
     *
     * <p>{@link #distantHalfWidthMetres()} alone is the pre-layering width, which is what fixed the
     * fallback's colour but not its size: at 120m a turret's 12cm fallback subtends about one
     * pixel, which is honestly coloured and not legible. A renderer with a camera in hand widens the
     * ribbon in metres as range grows, so its on-screen width never falls below this floor; see
     * {@code WeaponTracerGeometry.ScreenSpaceFloor} for the mechanism and why the floor costs no
     * more fill than the near-field discharge already does. One value for every kind, because the
     * floor is a screen-space property, not a per-kind one — the mount's identity still reads from
     * its colour at the range this floor governs, exactly as {@link #distantColorArgb()} already
     * provides for.
     */
    public static final double MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS = 1.0;

    public WeaponTracerStyle {
        Objects.requireNonNull(kind, "kind");
        requirePositive(coreHalfWidthMetres, "coreHalfWidthMetres");
        requirePositive(glowHalfWidthMetres, "glowHalfWidthMetres");
        requirePositive(muzzleFlashHalfSizeMetres, "muzzleFlashHalfSizeMetres");
        requirePositive(impactFlashHalfSizeMetres, "impactFlashHalfSizeMetres");
        if (coreHalfWidthMetres >= glowHalfWidthMetres) {
            throw new IllegalArgumentException(
                    "the core must be narrower than the glow it sits inside, got "
                            + coreHalfWidthMetres + " and " + glowHalfWidthMetres);
        }
        if (lifetimeTicks <= 0) {
            throw new IllegalArgumentException("lifetimeTicks must be positive, got " + lifetimeTicks);
        }
        if (flashLifetimeTicks <= 0 || flashLifetimeTicks >= lifetimeTicks) {
            throw new IllegalArgumentException(
                    "flashLifetimeTicks must be positive and shorter than lifetimeTicks, got "
                            + flashLifetimeTicks + " against " + lifetimeTicks);
        }
        requireUnitFraction(coreAlphaScale, "coreAlphaScale");
        requireUnitFraction(glowAlphaScale, "glowAlphaScale");
        if (glowAlphaScale >= coreAlphaScale) {
            throw new IllegalArgumentException(
                    "the glow must be dimmer than the core, got " + glowAlphaScale + " against "
                            + coreAlphaScale);
        }
        requirePositive(lodCoreOnlyMetres, "lodCoreOnlyMetres");
        if (lodCoreOnlyMetres >= MAX_LOD_CORE_ONLY_METRES) {
            throw new IllegalArgumentException(
                    "lodCoreOnlyMetres must stay inside the interest radius, got "
                            + lodCoreOnlyMetres);
        }
        if (impactSparkCount < 0 || impactSparkCount > MAX_SPARKS_PER_IMPACT) {
            throw new IllegalArgumentException(
                    "impactSparkCount must be 0.." + MAX_SPARKS_PER_IMPACT + ", got "
                            + impactSparkCount);
        }
    }

    /**
     * Half the width of the single ribbon drawn past {@link #lodCoreOnlyMetres()}.
     *
     * <p>Deliberately the mean of the core and glow half widths, which by the fill invariant is
     * exactly the half width this kind drew before Issue #149 layered it. The far-field fallback is
     * therefore the old beam, unchanged, rather than the bare core: a turret core is 6cm across and
     * is about one pixel at the range the fallback starts, and a beam that degrades into
     * invisibility is not a level of detail. It costs one quad either way.
     *
     * @return the far-field ribbon's half width, in metres
     */
    public double distantHalfWidthMetres() {
        return (coreHalfWidthMetres + glowHalfWidthMetres) / 2.0;
    }

    /**
     * The colour of the single ribbon drawn past {@link #lodCoreOnlyMetres()}.
     *
     * <p>The kind's own glow colour, which — with {@link #distantHalfWidthMetres()} — makes the
     * far-field fallback the pre-Issue #149 beam in colour as well as in width. The glow is where
     * a mount's identity lives, and it is also the layer that survives distance physically: it is
     * three times the core's width, so at the range this fallback starts it is what a merged pixel
     * would mostly be made of.
     *
     * <p>Drawing the fallback in {@link #coreColorArgb()} instead would be a real regression rather
     * than a neutral one: every kind's core is near-white, so a distant turret and a distant spinal
     * would be the same white line, and "which mount fired at me" is exactly the question a viewer
     * is asking at that range.
     *
     * @return packed ARGB for the far-field ribbon
     */
    public int distantColorArgb() {
        return glowColorArgb;
    }

    /**
     * The far-field ribbon's share of the tracer's fade.
     *
     * <p>The core's, not the glow's: past the threshold this ribbon is the <i>only</i> layer drawn,
     * so nothing is adding to it and it has to carry the discharge alone. Dimming it to the glow's
     * share would fade a beam out exactly as it got too far away to see.
     *
     * @return the far-field ribbon's alpha scale, in {@code (0, 1]}
     */
    public double distantAlphaScale() {
        return coreAlphaScale;
    }

    /**
     * The style for one weapon kind.
     *
     * @param kind the mount's family
     * @return that family's style
     */
    public static WeaponTracerStyle forKind(WeaponKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case BEAM -> beamDefaults();
            case SPINAL -> spinalDefaults();
        };
    }

    /**
     * The style for a weapon-kind ordinal straight off the wire.
     *
     * <p>An ordinal a newer server minted and this client has never heard of falls back to the
     * turret style rather than throwing: the packet decoder already drops unknown kinds, so this is
     * the second of two guards, and a beam drawn slightly wrong beats a render thread that threw.
     *
     * @param ordinal the wire ordinal
     * @return that ordinal's style, or the turret style if the ordinal is not one this build knows
     */
    public static WeaponTracerStyle forOrdinal(int ordinal) {
        WeaponKind[] values = WeaponKind.values();
        if (ordinal < 0 || ordinal >= values.length) {
            return beamDefaults();
        }
        return forKind(values[ordinal]);
    }

    /**
     * A turreted beam: a thin near-white core inside a narrow cyan glow, gone in six ticks.
     *
     * <p><b>Issue #187's width decision: confirmed, not changed.</b> {@code
     * verification/issue-149-beam-vfx}'s {@code 07-both-lit-hull.png} showed a turret's 0.03m core
     * and 0.09m glow crossing sunlit stone as one bright line rather than a core visibly sitting
     * inside a glow, and asked whether that near-field width was correct or wanted raising. It is
     * confirmed at these values, for three reasons. First, the class doc above states the design
     * intent this pair already serves: {@link #spinalDefaults()} is <i>deliberately</i> three times
     * every one of a turret's dimensions, "so the two are unmistakable side by side" — a turret
     * reading as a thin filament next to a spinal's heavier bloom is the point, not a defect, and
     * widening it narrows that gap. Second, the complaint the evidence actually raised is a range
     * problem, not a near-field one: {@code 09-both-at-120m.png} is what showed a turret becoming
     * illegible, and that is what {@link #MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS} now fixes directly,
     * at the range it happens, without touching what a turret looks like at 9m. Third, changing
     * {@link #coreHalfWidthMetres()} or {@link #glowHalfWidthMetres()} here is not free: {@code
     * WeaponTracerStyleTest.layeredWidthIsTheFillMultiplierOfThePreLayeringWidth} and {@code
     * theCapIsDerivedFromThePreLayeringCap} pin {@link #MAX_ACTIVE_TRACERS} to these exact widths,
     * so raising them would have to lower the live-tracer cap in the same change to hold the fill
     * budget — a real cost for a look this issue's own evidence says <i>may</i> be correct rather
     * than definitely is not. If a future screenshot shows the near-field separation is still wrong
     * once range is no longer confounding the judgement, that is the one to act on.
     *
     * @return the turret style
     */
    public static WeaponTracerStyle beamDefaults() {
        return new WeaponTracerStyle(
                WeaponKind.BEAM, 0.03, 0.09, 0.22, 0.30, 6L, 3L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.0, 0.45, 48.0, 6);
    }

    /**
     * A fixed spinal mount: every dimension three times the turret's, a longer-burning beam, a
     * heavier flash, and a denser spark burst, so the two are unmistakable side by side. The
     * three-to-one width ratio is the one the single-ribbon renderer already shipped (0.18 against
     * 0.06); the glow keeps it and the core inherits it.
     *
     * @return the spinal style
     */
    public static WeaponTracerStyle spinalDefaults() {
        return new WeaponTracerStyle(
                WeaponKind.SPINAL, 0.09, 0.27, 0.55, 0.70, 10L, 5L,
                0xFFFFF4E6, 0xFFFFA23C, 1.0, 0.50, 96.0, 10);
    }

    private static void requirePositive(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and positive, got " + value);
        }
    }

    private static void requireUnitFraction(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0 || value > 1.0) {
            throw new IllegalArgumentException(name + " must be in (0, 1], got " + value);
        }
    }
}
