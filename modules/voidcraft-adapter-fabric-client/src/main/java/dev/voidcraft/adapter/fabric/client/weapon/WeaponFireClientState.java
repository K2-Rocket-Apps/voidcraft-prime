package dev.voidcraft.adapter.fabric.client.weapon;

import dev.voidcraft.client.weapon.WeaponImpactSparkBudget;
import dev.voidcraft.client.weapon.WeaponTracerEffects;
import java.lang.ref.WeakReference;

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

    /**
     * The level this client was last seen in, held weakly so a level it has left can be collected.
     *
     * <p>Weak because the alternative is a static strong reference to a {@code ClientLevel} the
     * game has already discarded, which would pin a whole world's client state for the rest of the
     * session. It can only be cleared once the level is no longer the current one, by which point
     * the identity comparison below has already fired.
     */
    private static WeakReference<Object> observedLevel = new WeakReference<>(null);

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
     * Notes which level this client is in, and resets if it is a different one from last tick.
     *
     * <p>This is the dimension-change leg of Issue #149's "no residue" criterion, and it exists
     * because Fabric has no client-side dimension-change event to register against: a portal or a
     * {@code /execute in} swaps {@code Minecraft.level} for a new instance without firing either
     * {@code ClientPlayConnectionEvents} callback, so a store wired only to join and disconnect
     * carries the last dimension's tracers into the next one. Identity is the whole signal — a new
     * level object means a new set of Valkyrien Skies ship ids, and a tracer welded to an id from
     * the level just left has nothing left to be welded to.
     *
     * <p>Takes {@code Object} deliberately. Identity is all this needs, and staying free of
     * Minecraft types is what keeps the reset unit-testable in a module whose real events are not.
     *
     * @param level the client's current level, or {@code null} when it has none
     */
    public static void observeLevel(Object level) {
        if (observedLevel.get() == level) {
            return;
        }
        observedLevel = new WeakReference<>(level);
        reset();
    }

    /**
     * Drops every tracer and forgets the spark allowance.
     *
     * <p>Called on disconnect, on joining a world, and — through {@link #observeLevel(Object)} —
     * on a dimension change: a reconnecting client must not keep a tracer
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
