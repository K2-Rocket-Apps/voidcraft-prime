package dev.voidcraft.client.weapon;

import dev.voidcraft.model.weapon.WeaponTracerStyle;

/**
 * How many spark particles a client may spend on weapon impacts, per impact and per tick.
 *
 * <p>Pure and engine-agnostic on purpose — it names no Minecraft and no particle type — so the
 * whole budget policy is unit-testable with no game running, and the adapter that actually spawns
 * particles is left with nothing to decide except where to put the ones it was granted. This is the
 * same split {@link WeaponTracerEffects} already makes between the lifetime/cap policy and the
 * renderer.
 *
 * <p><b>What bounds the work.</b> Two caps, because one is not enough: the per-impact cap stops a
 * single heavy shot from emptying the frame's allowance, and the per-tick cap stops a fleet
 * engagement — many impacts, each individually reasonable — from doing the same thing collectively.
 * Cost is therefore a function of the caps, never of how many ships are shooting.
 *
 * <p>A tick that differs from the last one seen refreshes the allowance, in either direction: a
 * clock that went backwards is a reconnect or a reset, and leaving sparks suppressed until the
 * counter climbed back would be a silent, lasting loss of feedback.
 *
 * <p>Single-threaded by contract: the client thread owns an instance.
 */
public final class WeaponImpactSparkBudget {

    /** The shipped per-impact cap: the most sparks any one hit may ask for. */
    public static final int DEFAULT_MAX_PER_IMPACT = WeaponTracerStyle.MAX_SPARKS_PER_IMPACT;

    /**
     * The shipped per-tick cap, across every impact a client sees in one tick: two of the heaviest
     * bursts, so a single spinal strike is never cut short and a barrage still costs a constant.
     */
    public static final int DEFAULT_MAX_PER_TICK = 2 * WeaponTracerStyle.MAX_SPARKS_PER_IMPACT;

    private final int maxPerImpact;
    private final int maxPerTick;

    private boolean tickSeen;
    private long currentTick;
    private int spentThisTick;

    /**
     * @param maxPerImpact the most sparks one impact may be granted, positive
     * @param maxPerTick the most sparks all impacts in one tick may be granted together, positive
     *     and at least {@code maxPerImpact}
     */
    public WeaponImpactSparkBudget(int maxPerImpact, int maxPerTick) {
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
    public WeaponImpactSparkBudget() {
        this(DEFAULT_MAX_PER_IMPACT, DEFAULT_MAX_PER_TICK);
    }

    /**
     * Asks for one resolved shot's spark burst, and grants nothing at all if the shot missed.
     *
     * <p>This is the only entry point a caller should use, and it exists so the {@code hit} gate
     * lives in tested, engine-agnostic code rather than in an {@code if} inside a class that needs
     * a running Minecraft to exercise. {@code hit} arrives on the wire already committed by the
     * server; nothing here re-decides it. A miss does not touch the tick's allowance, so it cannot
     * starve the hits around it.
     *
     * @param hit whether the server resolved this shot as finding a solid cell
     * @param requested how many sparks the impact would like
     * @param nowTick the current client tick
     * @return how many sparks the caller may emit, always {@code 0} for a miss
     */
    public int grantForImpact(boolean hit, int requested, long nowTick) {
        if (!hit) {
            return 0;
        }
        return grant(requested, nowTick);
    }

    /**
     * Asks for one impact's spark burst and spends what it grants.
     *
     * @param requested how many sparks the impact would like; zero or negative asks for nothing and
     *     spends nothing
     * @param nowTick the current client tick
     * @return how many sparks the caller may actually emit, never negative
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
        int granted = Math.min(requested, maxPerImpact);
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
     * <p>Called on disconnect and on joining a world, for the same reason the tracer store is
     * cleared there: a reconnecting client must not carry a spent allowance into a session whose
     * tick clock has nothing to do with the last one's.
     */
    public void reset() {
        tickSeen = false;
        currentTick = 0L;
        spentThisTick = 0;
    }
}
