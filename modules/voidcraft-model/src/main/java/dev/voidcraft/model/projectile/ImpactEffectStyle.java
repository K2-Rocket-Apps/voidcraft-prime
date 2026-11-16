package dev.voidcraft.model.projectile;

import java.util.Objects;

/**
 * Fixed presentation constants for Issue #155's layered impact-effect sequence: how many
 * sequences and particles a client ever holds live, how a salvo landing on the same spot
 * coalesces into one intensified sequence rather than a stack, how a sequence scales with the
 * warhead that produced it, and the four layered {@link ImpactPhaseWindow}s — flash, spark/debris,
 * explosion, residue — each {@link ImpactPresentationKind} draws.
 *
 * <p>Pure and engine-agnostic, the same discipline every other projectile presentation table in
 * this package follows: nothing here decides whether an impact happened or where, only how to
 * show one already committed by the server.
 *
 * <p><b>Warhead scale, honestly declared.</b> {@code ProjectileEventPacket} does not carry {@code
 * WarheadSpec} — adding it would grow the causal-event wire budget for a value this issue's own
 * acceptance criteria allow to be "explicitly declared absent with a named follow-up" instead.
 * What the packet already carries, since Issue #153, is the round's munition family, learned once
 * from its launch and held for the life of its track — including through the pin a terminal event
 * applies, so it is still known at the moment a sequence is created. Every {@code WarheadSpec} this
 * codebase constructs is one of exactly two fixed values, {@link WarheadSpec#torpedoDefaults()} or
 * {@link WarheadSpec#missileDefaults()}, chosen by {@code MunitionKind} alone ({@code
 * ProjectileTuning}), so {@link #warheadScale} reads that already-committed family and answers with
 * the ratio of blast radii the two fixed warheads actually have. This is real committed data, not
 * a scale invented from the causal event kind the issue forbids inferring one from — it happens to
 * be reachable without a wire change only because the two are still in lockstep today. A future
 * warhead whose size does not follow from its {@code MunitionKind} alone would need the follow-up
 * this class's javadoc names: carrying a scale value on {@code ProjectileEventPacket} directly.
 */
public final class ImpactEffectStyle {

    // ------------------------------------------------------------------
    // Caps
    // ------------------------------------------------------------------

    /**
     * The most impact sequences ever held live at once, across every round. Issue #155's named
     * acceptance scenario is twenty simultaneous impacts; this leaves headroom above that for a
     * salvo landing faster than sequences expire, while a client watching a much larger engagement
     * still degrades by dropping the oldest sequence rather than growing without bound.
     */
    public static final int MAX_ACTIVE_SEQUENCES = 24;

    /**
     * The most rounds remembered as having already produced a sequence, guarding a duplicate
     * network delivery of the same terminal event. Bounded exactly like {@code
     * InterceptFlashEffects.MAX_REMEMBERED_ROUNDS}, for the same reason.
     */
    public static final int MAX_REMEMBERED_ROUNDS = 256;

    /** Spark/debris quads one sequence contributes at {@link ImpactDetail#FULL}. */
    public static final int SPARK_COUNT = 8;

    /** Non-spark quads one sequence contributes: flash core, flash glow, explosion core, explosion outer, residue. */
    public static final int QUADS_PER_SEQUENCE_BASE = 5;

    /**
     * The most quads one sequence could ever contribute in a single frame: every layer's quads
     * summed, whether or not their windows actually overlap in practice. A conservative bound
     * rather than the true simultaneous peak, exactly the way {@code
     * MunitionVisualStyle.QUADS_PER_ROUND} and {@code LaunchFlashStyle.QUADS_PER_FLASH} are stated —
     * it can only overstate a frame's real cost, never understate it.
     */
    public static final int QUADS_PER_SEQUENCE = QUADS_PER_SEQUENCE_BASE + SPARK_COUNT;

    /**
     * The per-frame quad worst case that follows. Derived, so a change to either input cannot
     * silently raise this ceiling without the constant that states it moving too.
     */
    public static final int MAX_QUADS_PER_FRAME = MAX_ACTIVE_SEQUENCES * QUADS_PER_SEQUENCE;

    // ------------------------------------------------------------------
    // Coalescing
    // ------------------------------------------------------------------

    /**
     * How many ticks apart two impacts of the same {@link ImpactPresentationKind} may land and
     * still coalesce into one sequence, measured from the running sequence's most recent hit —
     * sliding with the salvo, exactly like {@code ShieldFeedbackTuning.coalesceWindowTicks()},
     * rather than anchored to the first hit, which is what would let a fast salvo restart the
     * sequence's flash every window and strobe.
     */
    public static final long COALESCE_WINDOW_TICKS = 6L;

    /**
     * How close two impacts must land, in metres, to coalesce. A torpedo salvo aimed at one spot
     * lands within a few blocks of scatter; two rounds that land tens of metres apart are two
     * genuinely different hits and must draw two sequences.
     */
    public static final double COALESCE_RADIUS_METRES = 3.0;

    /** The most a coalescing salvo may intensify one sequence. */
    public static final int MAX_INTENSITY_LEVEL = 4;

    /** How much larger each coalesced hit past the first makes a sequence's effective scale. */
    public static final double INTENSITY_SCALE_STEP = 0.15;

    // ------------------------------------------------------------------
    // Distance LOD
    // ------------------------------------------------------------------

    /** The range at or past which the spark/debris burst is skipped, in metres. */
    public static final double REDUCED_BEYOND_METRES = 96.0;

    /**
     * The furthest a sequence may be drawn, in metres. It is the broadcast interest radius: past
     * it a server never told this client about the moment, so drawing one would be inventing an
     * impact. {@code voidcraft-model} may not name a transport module, so this restates {@code
     * ProjectileBroadcast.INTEREST_RADIUS_METRES}; {@code ImpactLodBoundTest}, in the one module
     * allowed to see both, pins the two together.
     */
    public static final double MAX_DRAW_RANGE_METRES = 192.0;

    // ------------------------------------------------------------------
    // Sizes and colours
    // ------------------------------------------------------------------

    public static final double FLASH_CORE_HALF_SIZE_METRES = 0.6;
    public static final double FLASH_GLOW_HALF_SIZE_METRES = 1.5;
    public static final int FLASH_CORE_COLOR_ARGB = 0xFFFFFFFF;
    public static final int IMPACT_FLASH_GLOW_COLOR_ARGB = 0xFFFFD9A0;
    public static final int MISS_FLASH_GLOW_COLOR_ARGB = 0xFFB9CBE0;

    public static final double SPARK_SPREAD_METRES = 1.6;
    public static final double SPARK_HALF_SIZE_METRES = 0.08;
    public static final int SPARK_COLOR_ARGB = 0xFFFFB066;

    public static final double EXPLOSION_MAX_RADIUS_METRES = 2.6;
    public static final int EXPLOSION_CORE_COLOR_ARGB = 0xFFFFE2A0;
    public static final int EXPLOSION_OUTER_COLOR_ARGB = 0xFFFF5A1E;

    public static final double IMPACT_RESIDUE_MAX_RADIUS_METRES = 1.3;
    public static final int IMPACT_RESIDUE_COLOR_ARGB = 0xFF3B2A22;
    public static final double MISS_RESIDUE_MAX_RADIUS_METRES = 0.6;
    public static final int MISS_RESIDUE_COLOR_ARGB = 0xFF8B99A6;

    // ------------------------------------------------------------------
    // Phase windows — Issue #155's layered, staggered sequence
    // ------------------------------------------------------------------

    private static final ImpactPhaseWindow IMPACT_FLASH = new ImpactPhaseWindow(0.0, 2.0);
    private static final ImpactPhaseWindow IMPACT_SPARK = new ImpactPhaseWindow(1.0, 8.0);
    private static final ImpactPhaseWindow IMPACT_EXPLOSION = new ImpactPhaseWindow(2.0, 18.0);
    private static final ImpactPhaseWindow IMPACT_RESIDUE = new ImpactPhaseWindow(14.0, 26.0);

    // MISS never draws a spark burst or an explosion ring: nothing was struck. Zero-duration
    // windows are how this class omits a layer rather than by a null or a second enum.
    private static final ImpactPhaseWindow MISS_FLASH = new ImpactPhaseWindow(0.0, 2.0);
    private static final ImpactPhaseWindow MISS_SPARK = new ImpactPhaseWindow(0.0, 0.0);
    private static final ImpactPhaseWindow MISS_EXPLOSION = new ImpactPhaseWindow(0.0, 0.0);
    private static final ImpactPhaseWindow MISS_RESIDUE = new ImpactPhaseWindow(2.0, 8.0);

    private ImpactEffectStyle() {
    }

    /**
     * The flash layer's window for a presentation kind.
     *
     * @param kind the presentation kind
     * @return the window
     */
    public static ImpactPhaseWindow flashWindow(ImpactPresentationKind kind) {
        return kind == ImpactPresentationKind.MISS ? MISS_FLASH : IMPACT_FLASH;
    }

    /**
     * The spark/debris layer's window for a presentation kind, empty for {@link
     * ImpactPresentationKind#MISS}.
     *
     * @param kind the presentation kind
     * @return the window
     */
    public static ImpactPhaseWindow sparkWindow(ImpactPresentationKind kind) {
        return kind == ImpactPresentationKind.MISS ? MISS_SPARK : IMPACT_SPARK;
    }

    /**
     * The expanding-explosion layer's window for a presentation kind, empty for {@link
     * ImpactPresentationKind#MISS}.
     *
     * @param kind the presentation kind
     * @return the window
     */
    public static ImpactPhaseWindow explosionWindow(ImpactPresentationKind kind) {
        return kind == ImpactPresentationKind.MISS ? MISS_EXPLOSION : IMPACT_EXPLOSION;
    }

    /**
     * The residue layer's window for a presentation kind.
     *
     * @param kind the presentation kind
     * @return the window
     */
    public static ImpactPhaseWindow residueWindow(ImpactPresentationKind kind) {
        return kind == ImpactPresentationKind.MISS ? MISS_RESIDUE : IMPACT_RESIDUE;
    }

    /**
     * How long a whole sequence lives before it is dropped: the latest of its four layers' own
     * ends.
     *
     * @param kind the presentation kind
     * @return the total lifetime, in ticks
     */
    public static double totalLifetimeTicks(ImpactPresentationKind kind) {
        return Math.max(
                Math.max(flashWindow(kind).endTicks(), sparkWindow(kind).endTicks()),
                Math.max(explosionWindow(kind).endTicks(), residueWindow(kind).endTicks()));
    }

    /**
     * The residue colour for a presentation kind: warm ember for a hull hit, a cooler and dimmer
     * grey for a fizzle nothing was struck by.
     *
     * @param kind the presentation kind
     * @return the packed ARGB colour
     */
    public static int residueColorArgb(ImpactPresentationKind kind) {
        return kind == ImpactPresentationKind.MISS ? MISS_RESIDUE_COLOR_ARGB : IMPACT_RESIDUE_COLOR_ARGB;
    }

    /**
     * The residue layer's peak radius for a presentation kind, in metres before warhead/intensity
     * scaling.
     *
     * @param kind the presentation kind
     * @return the radius
     */
    public static double residueMaxRadiusMetres(ImpactPresentationKind kind) {
        return kind == ImpactPresentationKind.MISS
                ? MISS_RESIDUE_MAX_RADIUS_METRES
                : IMPACT_RESIDUE_MAX_RADIUS_METRES;
    }

    /**
     * The flash glow colour for a presentation kind: a warm hull-hit tone, or a cool, dim tone for
     * a fizzle — the same distinction {@code InterceptFlashStyle}'s javadoc gives for why a kill
     * flash must not look like a warhead detonating on armour.
     *
     * @param kind the presentation kind
     * @return the packed ARGB colour
     */
    public static int flashGlowColorArgb(ImpactPresentationKind kind) {
        return kind == ImpactPresentationKind.MISS ? MISS_FLASH_GLOW_COLOR_ARGB : IMPACT_FLASH_GLOW_COLOR_ARGB;
    }

    /**
     * How much larger a sequence's effective scale grows for a given coalesced-hit count.
     *
     * @param intensityLevel how many hits have coalesced into this sequence, at least 1
     * @return the multiplier, {@code 1.0} for a single hit, capped at {@link #MAX_INTENSITY_LEVEL}
     */
    public static double intensityScale(int intensityLevel) {
        if (intensityLevel < 1) {
            throw new IllegalArgumentException("intensityLevel must be at least 1, got " + intensityLevel);
        }
        int capped = Math.min(intensityLevel, MAX_INTENSITY_LEVEL);
        return 1.0 + INTENSITY_SCALE_STEP * (capped - 1);
    }

    /**
     * The warhead-derived scale for a munition family, relative to the smaller of the two shipped
     * warheads (the missile's). See the class javadoc for why this is committed data, not a scale
     * invented from the causal event kind.
     *
     * @param kind the round's munition family
     * @return the scale, {@code 1.0} for a missile
     */
    public static double warheadScale(MunitionKind kind) {
        Objects.requireNonNull(kind, "kind");
        WarheadSpec spec = switch (kind) {
            case TORPEDO -> WarheadSpec.torpedoDefaults();
            case MISSILE -> WarheadSpec.missileDefaults();
            // Placeholder until the Nullstar client effects task gives it its own impact style.
            case NULLSTAR -> WarheadSpec.heavyTorpedoDefaults();
            // A flak burst is drawn by its own starburst; this only scales a fallback impact.
            case FLAK -> WarheadSpec.missileDefaults();
        };
        return spec.blastRadiusCells() / (double) WarheadSpec.missileDefaults().blastRadiusCells();
    }

    /**
     * The warhead-derived scale for a munition-kind ordinal as it arrived on the wire, or as a
     * track remembers not having been told one.
     *
     * <p>Defensive by design, like every other ordinal decode in this pipeline: an ordinal this
     * client does not recognise, or the "unknown" sentinel a round with no known launch carries,
     * both resolve to {@link MunitionVisualStyle#DEFAULT_KIND}'s scale rather than throwing.
     *
     * @param munitionKindOrdinal the ordinal, which need not name a known family
     * @return the scale to draw a sequence at
     */
    public static double warheadScaleForOrdinal(int munitionKindOrdinal) {
        MunitionKind[] kinds = MunitionKind.values();
        if (munitionKindOrdinal < 0 || munitionKindOrdinal >= kinds.length) {
            return warheadScale(MunitionVisualStyle.DEFAULT_KIND);
        }
        return warheadScale(kinds[munitionKindOrdinal]);
    }
}
