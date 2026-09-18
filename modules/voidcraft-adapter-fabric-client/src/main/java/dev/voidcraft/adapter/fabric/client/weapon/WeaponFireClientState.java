package dev.voidcraft.adapter.fabric.client.weapon;

import dev.voidcraft.client.weapon.WeaponImpactSparkBudget;
import dev.voidcraft.client.weapon.WeaponTracerEffects;

/**
 * The client's one live {@link WeaponTracerEffects} store, its one
 * {@link WeaponImpactSparkBudget}, and its own tick clock, mirroring {@code ShieldImpactClientState}
 * exactly and for the same reason: a private counter rather than {@code Level#getGameTime}, so a
 * tracer always ages and always expires even when the world's own game time is frozen.
 *
 * <p>Client-thread confined. Every method here is called from the client tick or the render
 * thread, which in Minecraft are the same thread; the network receiver hands its work over with
 * {@code execute} rather than touching the store from the netty thread.
 */
public final class WeaponFireClientState {

    private static final WeaponTracerEffects EFFECTS = new WeaponTracerEffects();

    private static final WeaponImpactSparkBudget SPARK_BUDGET = new WeaponImpactSparkBudget();

    private static long clientTick;

    private WeaponFireClientState() {
    }

    /**
     * The live tracer store.
     *
     * @return the store
     */
    public static WeaponTracerEffects effects() {
        return EFFECTS;
    }

    /**
     * The live impact-spark budget.
     *
     * @return the budget
     */
    public static WeaponImpactSparkBudget sparkBudget() {
        return SPARK_BUDGET;
    }

    /**
     * The current client tick.
     *
     * @return a monotonically increasing count of client ticks since launch
     */
    public static long tick() {
        return clientTick;
    }

    /** Advances the clock. Called once per client tick. */
    public static void advanceTick() {
        clientTick++;
    }

    /**
     * Drops every tracer and forgets the spark allowance.
     *
     * <p>Called on disconnect and on joining a world: a reconnecting client must not keep a tracer
     * anchored to a Valkyrien Skies ship id the server may have re-minted while it was away, and
     * must not carry a spent spark allowance into a session whose tick clock has nothing to do with
     * the last one's. The particles already in flight are the vanilla particle engine's, and it
     * drops those itself when the level goes.
     */
    public static void reset() {
        EFFECTS.clear();
        SPARK_BUDGET.reset();
    }
}
