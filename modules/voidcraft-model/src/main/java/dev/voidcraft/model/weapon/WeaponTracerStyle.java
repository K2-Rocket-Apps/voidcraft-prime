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
 * <p><b>What bounds the work.</b> Issue #149 derived the live-tracer cap from fill: a layered
 * discharge was held to exactly twice the width of the single ribbon it replaced, and the cap was
 * halved to pay for it. The beam presentation upgrade spends more fill on purpose — the owner asked
 * for beams that read like the reference art: a white-hot core inside a thick coloured glow inside
 * a wide faint halo, with a bloom at each end — and records the new ceiling rather than pretending
 * the old one still holds. The cap stays at {@value #MAX_ACTIVE_TRACERS}; a tracer is now
 * {@value #QUADS_PER_TRACER} quads, so the per-frame worst case is {@value #MAX_QUADS_PER_FRAME}
 * quads, still a constant of the cap and never of fire rate or ship block count. Fill, the cost that
 * binds an additive pass, is bounded by the widest layer: the halo, at most
 * {@value #MAX_HALO_HALF_WIDTH_METRES} m either side of the beam, which at any range where it is
 * drawn at all is a small fraction of the screen twelve times over.
 *
 * <p>Distance culling then takes most real frames well below that. Past a style's
 * {@link #lodCoreOnlyMetres()} a discharge falls back to one ribbon at
 * {@link #distantHalfWidthMetres()}, and past {@value #MAX_LOD_CORE_ONLY_METRES} metres to nothing.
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
     * The live-tracer cap: half the pre-layering cap, as Issue #149 set it. The beam presentation
     * upgrade kept the cap and spent more fill per tracer instead — see the class doc.
     */
    public static final int MAX_ACTIVE_TRACERS = PRE_LAYERING_TRACER_CAP / 2;

    /**
     * How much wider the halo is than the glow it surrounds. The halo is the wide, faint bloom the
     * reference art draws around a beam: it is what makes a beam read as light rather than as a
     * coloured line.
     */
    public static final double HALO_WIDTH_MULTIPLIER = 2.5;

    /** The halo's brightness as a share of the glow's. */
    public static final double HALO_ALPHA_FRACTION = 0.4;

    /**
     * Quads one tracer contributes at {@link WeaponBeamDetail#FULL}: the halo and the glow as two
     * feathered halves each, the core, and two flashes.
     */
    public static final int QUADS_PER_TRACER = 7;

    /** The per-frame quad worst case that follows. Derived, so the two can never drift apart. */
    public static final int MAX_QUADS_PER_FRAME = MAX_ACTIVE_TRACERS * QUADS_PER_TRACER;

    /** The widest a halo may be either side of its beam, in metres; the fill bound above. */
    public static final double MAX_HALO_HALF_WIDTH_METRES = 2.0;

    /**
     * The furthest a style may keep drawing anything, in metres. It is the broadcast interest
     * radius: past it a server never told this client about the shot, so drawing one would be
     * inventing a discharge. {@code WeaponBeamRenderer} passes the transport's own constant rather
     * than this one — the model may not name a transport module — and a test there pins the two
     * together.
     */
    public static final double MAX_LOD_CORE_ONLY_METRES = 192.0;

    /** The most sparks any one impact may ask for, whatever a style says. */
    public static final int MAX_SPARKS_PER_IMPACT = 20;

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

    /**
     * The near-field core's minimum apparent half width, in pixels (ADR-0067). The near-field layers
     * had no floor, so at 90 m through the 512-by-288 viewscreen a turret's whole discharge was a
     * texel or two wide and a gunner looking for it could not find it.
     */
    public static final double MIN_CORE_HALF_WIDTH_PIXELS = 0.75;

    /** The near-field glow's minimum apparent half width, in pixels (ADR-0067). */
    public static final double MIN_GLOW_HALF_WIDTH_PIXELS = 2.0;

    /** The muzzle and impact flashes' minimum apparent half size, in pixels (ADR-0067). */
    public static final double MIN_FLASH_HALF_SIZE_PIXELS = 4.0;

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
        if (glowHalfWidthMetres * HALO_WIDTH_MULTIPLIER > MAX_HALO_HALF_WIDTH_METRES) {
            throw new IllegalArgumentException(
                    "a glow of " + glowHalfWidthMetres + " m would make a halo wider than the "
                            + MAX_HALO_HALF_WIDTH_METRES + " m fill bound");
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
     * <p>The mean of the core and glow half widths: wider than the bare core, which would thin to
     * nothing at the range the fallback starts, and no wider than the full discharge it stands in
     * for. It costs one quad either way.
     *
     * @return the far-field ribbon's half width, in metres
     */
    public double distantHalfWidthMetres() {
        return (coreHalfWidthMetres + glowHalfWidthMetres) / 2.0;
    }

    /**
     * Half the width of the halo around the glow.
     *
     * @return the halo's half width, in metres
     */
    public double haloHalfWidthMetres() {
        return glowHalfWidthMetres * HALO_WIDTH_MULTIPLIER;
    }

    /**
     * The halo's share of the tracer's fade: a fraction of the glow's, so it is always the faintest
     * layer.
     *
     * @return the halo's alpha scale, in {@code (0, 1]}
     */
    public double haloAlphaScale() {
        return glowAlphaScale * HALO_ALPHA_FRACTION;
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
            case PHASER_ARRAY -> PHASER;
            case NULLSTAR -> nullstarDefaults();
            case FLAK -> flakDefaults();
        };
    }

    /**
     * The phaser array's style (Issue #272, ADR-0071): a white-hot core inside a golden-amber glow,
     * thinner than the turret's and a touch longer-lived, so a volley from a bank of arrays reads as
     * several bright golden strokes rather than the turret's thick red bar or the spinal's orange
     * bloom. The colour is the kind's identity at range (see {@link #distantColorArgb()}), so it is
     * chosen away from both: gold against red and orange.
     */
    public static final WeaponTracerStyle PHASER = phaserDefaults();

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
     * A turreted beam, a phaser: a white-hot core inside a thick red glow inside a faint red halo,
     * burning for 0.7 s — held at full brightness for the first 40% and then faded (ADR-0067): half a
     * second fading from its first frame read as a one-frame flicker through a 512-by-288 viewscreen.
     * Still shorter than the turret's 20-tick cycle, so one mount never has two beams up at once.
     *
     * <p>The beam presentation upgrade replaced Issue #149's 3 cm core inside a 9 cm cyan glow,
     * which Issue #187 confirmed at the time as a deliberate filament next to the spinal's bloom.
     * The owner has since asked for beams as close as possible to reference art that draws a phaser
     * as a thick red beam of light, so the turret is now red and about a metre across its glow; the
     * spinal stays unmistakably heavier by being wider, longer-lived, orange, and bloomed harder.
     *
     * @return the turret style
     */
    public static WeaponTracerStyle beamDefaults() {
        return new WeaponTracerStyle(
                WeaponKind.BEAM, 0.07, 0.32, 0.6, 1.2, 14L, 6L,
                0xFFFFF0EC, 0xFFFF3A2A, 1.0, 0.55, 64.0, 12);
    }

    /**
     * A fixed spinal mount: a heavier white core inside a thick orange glow and a wide halo, burning
     * for most of a second, with a flash at the muzzle and a bloom at the impact several times the
     * turret's, so the two are unmistakable side by side.
     *
     * @return the spinal style
     */
    public static WeaponTracerStyle spinalDefaults() {
        return new WeaponTracerStyle(
                WeaponKind.SPINAL, 0.16, 0.62, 1.4, 2.6, 20L, 9L,
                0xFFFFF6E8, 0xFFFF8A2A, 1.0, 0.6, 128.0, 20);
    }

    /**
     * A phaser array's discharge: see {@link #PHASER}. Burns 0.8 s — longer than the turret's 0.7 s,
     * because an array's shot is a sweep along its emitter strip rather than a bolt — but still
     * shorter than the array's own 24-tick cycle, so one array never has two beams up at once.
     *
     * @return the phaser array style
     */
    public static WeaponTracerStyle phaserDefaults() {
        return new WeaponTracerStyle(
                WeaponKind.PHASER_ARRAY, 0.06, 0.26, 0.5, 1.0, 16L, 6L,
                0xFFFFF8E6, 0xFFFFC23A, 1.0, 0.55, 64.0, 10);
    }

    /**
     * Placeholder Nullstar discharge style until Task 8 ships flash + expanding-ring FX: a violet
     * glow clear of the turret red, spinal orange, phaser gold, and point-defense green, so
     * existing colour-distance tests keep their floors. Live Nullstar presentation is the warhead
     * flash and shockwave ring, not this beam ribbon.
     *
     * @return the Nullstar placeholder style
     */
    public static WeaponTracerStyle nullstarDefaults() {
        return new WeaponTracerStyle(
                WeaponKind.NULLSTAR, 0.08, 0.30, 0.7, 1.4, 12L, 5L,
                0xFFF5ECFF, 0xFFB44DFF, 1.0, 0.55, 64.0, 12);
    }

    /**
     * The flak cannon's style (Issue #716). A flak mount draws no beam ribbon — its shot is a shell,
     * drawn by the flak tracer — so this is only the colour identity a readiness row or a legend uses:
     * an incandescent white core in a hot amber glow.
     *
     * @return the flak style
     */
    public static WeaponTracerStyle flakDefaults() {
        return new WeaponTracerStyle(
                WeaponKind.FLAK, 0.06, 0.26, 0.5, 1.0, 6L, 3L,
                0xFFFFF6E0, 0xFFFF8C1A, 1.0, 0.55, 64.0, 8);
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
