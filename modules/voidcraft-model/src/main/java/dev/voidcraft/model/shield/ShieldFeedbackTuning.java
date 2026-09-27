package dev.voidcraft.model.shield;

/**
 * Bounds for client-side shield impact feedback: how large a localized ripple may grow, how long
 * one lives, how closely two impacts on the same region coalesce, and how many may be alive at
 * once.
 *
 * <p>These are <b>presentation bounds, not balance data</b>. Nothing here can change an
 * absorption, a bypass, or a collapse — those are already committed by {@link ShieldFrequencyMath}
 * before any of this is read. What they do own is the promise this feature makes twice over: a
 * ripple is a <i>local</i> disturbance over the struck region, never a ship-enclosing bubble, and
 * the work a client does is bounded by visible impacts rather than by ship size or hit rate.
 *
 * <p>They are a tuning record rather than constants for the same reason
 * {@link ShieldFrequencyTuning} is: a server that renders a 400 m capital ship and a server that
 * renders a shuttle want different absolute radii, and a number a test asserts should be a value
 * a caller can vary.
 *
 * @param rippleCapFractionPermille thousandths of the struck face's smaller half-extent a ripple
 *     may reach at full intensity; strictly below 1000 so a ripple can never span its own face,
 *     let alone the ship
 * @param maxRippleRadiusMetres absolute ceiling on that radius, so a mega-ship's face does not
 *     produce a ripple the size of a building
 * @param lifetimeTicks how many client ticks one impact's band remains visible, positive; the
 *     effect outlives it by a severity-scaled residual-glow tail presentation derives from it
 * @param coalesceWindowTicks two impacts on the same region within this many ticks become one
 *     effect at the stronger severity instead of two overlapping ones, non-negative
 * @param maxActivePerShip how many effects one ship may have alive at once, positive
 * @param maxActiveTotal how many effects a client may have alive across every ship, positive and
 *     at least {@code maxActivePerShip}
 */
public record ShieldFeedbackTuning(
        int rippleCapFractionPermille,
        double maxRippleRadiusMetres,
        int lifetimeTicks,
        int coalesceWindowTicks,
        int maxActivePerShip,
        int maxActiveTotal) {

    public ShieldFeedbackTuning {
        if (rippleCapFractionPermille <= 0 || rippleCapFractionPermille >= 1000) {
            throw new IllegalArgumentException(
                    "ripple cap fraction must be in 1..999 permille so a ripple cannot span its "
                            + "own face, got " + rippleCapFractionPermille);
        }
        if (!Double.isFinite(maxRippleRadiusMetres) || maxRippleRadiusMetres <= 0.0) {
            throw new IllegalArgumentException(
                    "max ripple radius must be finite and positive, got " + maxRippleRadiusMetres);
        }
        if (lifetimeTicks <= 0) {
            throw new IllegalArgumentException(
                    "effect lifetime must be positive, got " + lifetimeTicks);
        }
        if (coalesceWindowTicks < 0) {
            throw new IllegalArgumentException(
                    "coalesce window must not be negative, got " + coalesceWindowTicks);
        }
        if (maxActivePerShip <= 0) {
            throw new IllegalArgumentException(
                    "max active per ship must be positive, got " + maxActivePerShip);
        }
        if (maxActiveTotal < maxActivePerShip) {
            throw new IllegalArgumentException(
                    "max active total " + maxActiveTotal + " must be at least the per-ship cap "
                            + maxActivePerShip);
        }
    }

    /**
     * The shipped defaults: a ripple reaches at most 60% of its face's smaller half-extent and no
     * more than 9 m, its band lives 30 ticks (1.5 s) before a severity-scaled glow tail of up to
     * as long again, hits coalesce within 4 ticks of one another, and a client renders at most
     * six per ship and twenty-four in total.
     *
     * <p>The cap was 35% and 6 m until the shield presentation upgrade: small enough that a hit
     * lit a spot on the plating rather than a section of field, so an absorbed hit read as a
     * decal. At 60% the struck face lights up across most of its width — a section of shield, as
     * the reference art draws it — and it is still strictly one face's patch, never a bubble.
     *
     * <p>Six per ship is deliberately one per {@link ShieldRegion}: a ship being hit on every face
     * at once still shows every face, and a face being hit repeatedly still shows one ripple. That
     * is what makes the per-frame cost a function of visible impacts rather than of hit rate.
     *
     * @return the default bounds
     */
    public static ShieldFeedbackTuning defaults() {
        return new ShieldFeedbackTuning(600, 9.0, 30, 4, 6, 24);
    }
}
