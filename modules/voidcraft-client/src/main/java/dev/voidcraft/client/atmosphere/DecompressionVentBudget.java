package dev.voidcraft.client.atmosphere;

/**
 * How many venting particles a client may spend on hull-breach decompression, per breach source
 * and per tick.
 *
 * <p>Pure and engine-agnostic on purpose, the same split {@link
 * dev.voidcraft.client.damage.HullImpactSparkBudget} makes between the lifetime/cap policy and the
 * renderer that spends what it is granted: this class names no Minecraft and no particle type, so
 * the whole budget policy is unit-testable with no game running.
 *
 * <p><b>What bounds the work.</b> Two caps, because one is not enough: the per-source cap stops a
 * single severe breach from spending a tick's whole allowance on its own directional stream, and
 * the per-tick cap stops many simultaneous breaches — each individually reasonable — from doing the
 * same thing collectively. Cost is therefore a function of the caps, never of how many ships or
 * compartments are venting at once, matching Issue #160's own particle-budget requirement.
 *
 * <p>Unlike a one-shot hull-impact burst, venting is continuous: a breach that is still open asks
 * for particles again every client tick for as long as {@code DecompressionSourceProjection}
 * carries it. A tick that differs from the last one seen refreshes the allowance, in either
 * direction: a clock that went backwards is a reconnect or a reset, and leaving particles
 * suppressed until the counter climbed back would be a silent, lasting loss of feedback.
 *
 * <p>Single-threaded by contract: the client thread owns an instance.
 */
public final class DecompressionVentBudget {

    /** The shipped per-source cap: the most particles any one breach may ask for in one tick. */
    public static final int DEFAULT_MAX_PER_SOURCE = 6;

    /** The shipped per-tick cap, across every breach a client is venting in one tick. */
    public static final int DEFAULT_MAX_PER_TICK = 48;

    private final int maxPerSource;
    private final int maxPerTick;

    private boolean tickSeen;
    private long currentTick;
    private int spentThisTick;

    /**
     * @param maxPerSource the most particles one breach source may be granted in a tick, positive
     * @param maxPerTick the most particles all breach sources in one tick may be granted together,
     *     positive and at least {@code maxPerSource}
     */
    public DecompressionVentBudget(int maxPerSource, int maxPerTick) {
        if (maxPerSource <= 0) {
            throw new IllegalArgumentException("maxPerSource must be positive, got " + maxPerSource);
        }
        if (maxPerTick <= 0) {
            throw new IllegalArgumentException("maxPerTick must be positive, got " + maxPerTick);
        }
        if (maxPerSource > maxPerTick) {
            throw new IllegalArgumentException(
                    "maxPerSource must fit inside maxPerTick, got " + maxPerSource + " against "
                            + maxPerTick);
        }
        this.maxPerSource = maxPerSource;
        this.maxPerTick = maxPerTick;
    }

    /** A budget with the shipped default caps. */
    public DecompressionVentBudget() {
        this(DEFAULT_MAX_PER_SOURCE, DEFAULT_MAX_PER_TICK);
    }

    /**
     * The most particles any one breach source may ask for from this instance.
     *
     * <p>A caller that wants to size its request should read this rather than {@link
     * #DEFAULT_MAX_PER_SOURCE}: the two only agree when the instance was built with the default
     * constructor, and diverge silently otherwise.
     *
     * @return this instance's per-source cap
     */
    public int maxPerSource() {
        return maxPerSource;
    }

    /**
     * The most particles all breach sources together may be granted in one tick.
     *
     * @return this instance's per-tick cap
     */
    public int maxPerTick() {
        return maxPerTick;
    }

    /**
     * Asks for one breach source's particle stream for the current tick and spends what it grants.
     *
     * @param requested how many particles the source would like, scaled by committed severity;
     *     zero or negative asks for nothing and spends nothing
     * @param nowTick the current client tick
     * @return how many particles the caller may actually emit, never negative
     */
    public int grant(int requested, long nowTick) {
        if (requested <= 0) {
            return 0;
        }
        if (!tickSeen || nowTick != currentTick) {
            tickSeen = true;
            currentTick = nowTick;
            spentThisTick = 0;
        }
        int granted = Math.min(requested, maxPerSource);
        granted = Math.min(granted, maxPerTick - spentThisTick);
        if (granted <= 0) {
            return 0;
        }
        spentThisTick += granted;
        return granted;
    }

    /**
     * Forgets the current tick's spending.
     *
     * <p>Called on disconnect and on joining a world: a reconnecting client must not carry a spent
     * allowance into a session whose tick clock has nothing to do with the last one's.
     */
    public void reset() {
        tickSeen = false;
        currentTick = 0L;
        spentThisTick = 0;
    }
}
