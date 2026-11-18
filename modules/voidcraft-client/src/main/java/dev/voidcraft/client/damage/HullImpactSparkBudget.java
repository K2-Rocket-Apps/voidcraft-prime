package dev.voidcraft.client.damage;

/**
 * How many spark/debris particles a client may spend on hull impacts, per impact and per tick.
 *
 * <p>Pure and engine-agnostic on purpose, the same split {@code WeaponImpactSparkBudget} makes
 * between the lifetime/cap policy and the renderer that spends what it is granted: this class names
 * no Minecraft and no particle type, so the whole budget policy is unit-testable with no game
 * running.
 *
 * <p><b>What bounds the work.</b> Two caps, because one is not enough: the per-impact cap stops a
 * single heavy hit from spending a frame's whole allowance, and the per-tick cap stops a sustained
 * bombardment — many impacts, each individually reasonable — from doing the same thing collectively.
 * Cost is therefore a function of the caps, never of how many ships are under fire, matching Issue
 * #158's performance section.
 *
 * <p>A tick that differs from the last one seen refreshes the allowance, in either direction: a
 * clock that went backwards is a reconnect or a reset, and leaving particles suppressed until the
 * counter climbed back would be a silent, lasting loss of feedback.
 *
 * <p>Single-threaded by contract: the client thread owns an instance.
 */
public final class HullImpactSparkBudget {

    /** The shipped per-impact cap: the most particles any one hit may ask for. */
    public static final int DEFAULT_MAX_PER_IMPACT = 12;

    /** The shipped per-tick cap, across every impact a client sees in one tick. */
    public static final int DEFAULT_MAX_PER_TICK = 36;

    private final int maxPerImpact;
    private final int maxPerTick;

    private boolean tickSeen;
    private long currentTick;
    private int spentThisTick;

    /**
     * @param maxPerImpact the most particles one impact may be granted, positive
     * @param maxPerTick the most particles all impacts in one tick may be granted together,
     *     positive and at least {@code maxPerImpact}
     */
    public HullImpactSparkBudget(int maxPerImpact, int maxPerTick) {
        if (maxPerImpact <= 0) {
            throw new IllegalArgumentException("maxPerImpact must be positive, got " + maxPerImpact);
        }
        if (maxPerTick <= 0) {
            throw new IllegalArgumentException("maxPerTick must be positive, got " + maxPerTick);
        }
        if (maxPerImpact > maxPerTick) {
            throw new IllegalArgumentException(
                    "maxPerImpact must fit inside maxPerTick, got " + maxPerImpact + " against "
                            + maxPerTick);
        }
        this.maxPerImpact = maxPerImpact;
        this.maxPerTick = maxPerTick;
    }

    /** A budget with the shipped default caps. */
    public HullImpactSparkBudget() {
        this(DEFAULT_MAX_PER_IMPACT, DEFAULT_MAX_PER_TICK);
    }

    /**
     * The most particles any one impact may ask for from this instance.
     *
     * <p>A caller that wants to size its request should read this rather than
     * {@link #DEFAULT_MAX_PER_IMPACT}: the two only agree when the instance was built with the
     * default constructor, and diverge silently otherwise.
     *
     * @return this instance's per-impact cap
     */
    public int maxPerImpact() {
        return maxPerImpact;
    }

    /**
     * Asks for one impact's particle burst and spends what it grants.
     *
     * @param requested how many particles the impact would like, scaled by committed intensity;
     *     zero or negative asks for nothing and spends nothing
     * @param nowTick the current client tick
     * @return how many particles the caller may actually emit, never negative
     */
    public int grant(int requested, long nowTick) {
        return grant(requested, nowTick, maxPerTick);
    }

    /** Applies a runtime cap without resetting the budget already spent in this tick. */
    public int grant(int requested, long nowTick, int runtimeLimit) {
        if (requested <= 0 || runtimeLimit <= 0) {
            return 0;
        }
        if (!tickSeen || nowTick != currentTick) {
            tickSeen = true;
            currentTick = nowTick;
            spentThisTick = 0;
        }
        int granted = Math.min(requested, maxPerImpact);
        granted = Math.min(granted, Math.max(0, Math.min(maxPerTick, runtimeLimit) - spentThisTick));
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
