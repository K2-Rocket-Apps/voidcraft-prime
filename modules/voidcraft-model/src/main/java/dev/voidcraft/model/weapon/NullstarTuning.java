package dev.voidcraft.model.weapon;

import dev.voidcraft.model.component.ComponentGrade;

/**
 * Fixed per-grade Nullstar warhead constants: punch corridor, splash pulses, safety radius, and the
 * tick budgets that keep a shockwave from melting the server tick.
 *
 * <p>Every number a detonation may spend is here or on {@link WeaponTuning}'s Nullstar factories.
 * Domain and application code look these up by {@link ComponentGrade}; they do not invent new
 * budgets of their own.
 *
 * @param budget locked shot EU for this grade (equals {@link WeaponTuning#shotEnergyCost()})
 * @param punchPulses corridor RAY pulses fired along the impact normal
 * @param corridorHalfWidth half-width of the punch corridor, in cells
 * @param punchDepthCells how far the corridor reaches into the target, in cells
 * @param splashPulseEnergy EU per BLAST splash pulse against nearby ship volume
 * @param splashRadii expanding radii (cells) indexed by splash pulse
 * @param maxSplashPulses hard cap on splash pulses before leftover EU goes to terrain
 * @param safetyRadius world cells around the firer that terrain must not break
 * @param breaksPerTick per-wave solid-block break budget each tick
 * @param popsPerTick per-wave soft/pop budget each tick (four times {@code breaksPerTick})
 * @param maxWaveTicks hard lifetime of one terrain wave
 * @param ringVisualTicks client expanding-ring lifetime (2 / 3 / 4 seconds)
 */
public record NullstarTuning(
        int budget,
        int punchPulses,
        int corridorHalfWidth,
        int punchDepthCells,
        int splashPulseEnergy,
        int[] splashRadii,
        int maxSplashPulses,
        int safetyRadius,
        int breaksPerTick,
        int popsPerTick,
        int maxWaveTicks,
        int ringVisualTicks) {

    /** Share of ship-spent EU reserved for the directional punch corridor (permille). */
    public static final int PUNCH_PERMILLE = 400;

    /** Consecutive air cells that end a corridor early. */
    public static final int AIR_RUN_CELLS = 3;

    /** Cells past last solid contact before the corridor fuse expires. */
    public static final int EXPIRY_FUSE_CELLS = 4;

    /** Global (all waves) solid-block breaks allowed in one server tick. */
    public static final int GLOBAL_BREAKS_PER_TICK = 4_096;

    /** Global soft/pop budget in one server tick. */
    public static final int GLOBAL_POPS_PER_TICK = 16_384;

    /** How often a wave re-scans nearby ship bodies for splash, in ticks. */
    public static final int BODY_SWEEP_INTERVAL_TICKS = 4;

    /** Cap on distinct ships one wave may splash. */
    public static final int MAX_SHIPS_SPLASHED_BY_WAVE = 4;

    /** Tick wall time (ms) above which per-wave break budgets are halved. */
    public static final int ADAPTIVE_HALVE_MS = 40;

    /** Tick wall time (ms) below which halved budgets may restore. */
    public static final int ADAPTIVE_RESTORE_MS = 30;

    /** Floor for an adaptively halved per-wave break budget. */
    public static final int MIN_BREAKS_PER_TICK = 128;

    /** When splash spent less than this share of its pulse, treat the pulse as stalled. */
    public static final int SPLASH_STALL_PERMILLE = 50;

    /** Ticks after the last ledger mutation before a wave may close the books. */
    public static final int LEDGER_CLOSE_GRACE_TICKS = 40;

    /**
     * The Nullstar table for one component class.
     *
     * @param grade the mount's class
     * @return that class's tunings
     */
    public static NullstarTuning of(ComponentGrade grade) {
        return switch (grade) {
            case LIGHT -> new NullstarTuning(
                    20_000, 5, 1, 24, 3_000, new int[] {4, 6, 8}, 4, 48, 512, 2_048, 60, 40);
            case STANDARD -> new NullstarTuning(
                    60_000, 9, 1, 48, 6_000, new int[] {6, 9, 12}, 6, 96, 1_024, 4_096, 100, 60);
            case CAPITAL -> new NullstarTuning(
                    250_000, 25, 2, 96, 10_000, new int[] {8, 12, 16}, 15, 160, 2_048, 8_192, 160, 80);
        };
    }

    /**
     * Splash radius for pulse {@code pulseIndex}, clamping past the last published ring.
     *
     * @param pulseIndex zero-based splash pulse
     * @return radius in cells
     */
    public int splashRadius(int pulseIndex) {
        return splashRadii[Math.min(pulseIndex, splashRadii.length - 1)];
    }
}
