package dev.voidcraft.model.damage;

/**
 * Bounds for client-side hull impact feedback: how many committed hits may be alive at once, how
 * long one lives, and how much committed damage counts as "full intensity" for scaling a spark
 * burst.
 *
 * <p>These are <b>presentation bounds, not balance data</b>, the same discipline
 * {@code ShieldFeedbackTuning} states for shields. Nothing here changes what the damage pipeline
 * destroyed; it only bounds how the destruction is drawn. Issue #158's performance section requires
 * a hard, measured cap on simultaneous effects rather than an unbounded one, and requires that a
 * sustained bombardment degrade by dropping effects rather than by queueing them — this record is
 * what a client-side store enforces both against.
 *
 * @param maxActivePerShip how many struck cells one ship may show an active effect for at once,
 *     positive
 * @param maxActiveTotal how many struck cells may show an active effect across every ship at once,
 *     positive and at least {@code maxActivePerShip}
 * @param lifetimeTicks how many client ticks one impact's spark/flash core remains visible,
 *     positive; the effect outlives it with a short fading debris tail
 * @param glowTailTicks how many additional ticks the fading debris tail lasts after the core,
 *     non-negative
 * @param fullIntensityMutationUnits the committed {@code DamagePlan.mutationUnits()} at or above
 *     which an impact draws at full intensity; positive, so intensity is a monotonic function of
 *     committed magnitude rather than a fixed size regardless of hit
 */
public record HullImpactFeedbackTuning(
        int maxActivePerShip,
        int maxActiveTotal,
        int lifetimeTicks,
        int glowTailTicks,
        int fullIntensityMutationUnits) {

    public HullImpactFeedbackTuning {
        if (maxActivePerShip <= 0) {
            throw new IllegalArgumentException(
                    "max active per ship must be positive, got " + maxActivePerShip);
        }
        if (maxActiveTotal < maxActivePerShip) {
            throw new IllegalArgumentException(
                    "max active total " + maxActiveTotal + " must be at least the per-ship cap "
                            + maxActivePerShip);
        }
        if (lifetimeTicks <= 0) {
            throw new IllegalArgumentException(
                    "effect lifetime must be positive, got " + lifetimeTicks);
        }
        if (glowTailTicks < 0) {
            throw new IllegalArgumentException(
                    "glow tail must not be negative, got " + glowTailTicks);
        }
        if (fullIntensityMutationUnits <= 0) {
            throw new IllegalArgumentException(
                    "full intensity mutation units must be positive, got "
                            + fullIntensityMutationUnits);
        }
    }

    /**
     * The shipped defaults: eight struck cells alive per ship, thirty-two across every ship, a
     * one-second spark/flash core followed by a one-second fading debris tail, reaching full
     * intensity at twelve committed mutation units (comparable to a solid penetrating hit that
     * destroys a handful of blocks and a component in one plan).
     *
     * @return the default bounds
     */
    public static HullImpactFeedbackTuning defaults() {
        return new HullImpactFeedbackTuning(8, 32, 20, 20, 12);
    }
}
