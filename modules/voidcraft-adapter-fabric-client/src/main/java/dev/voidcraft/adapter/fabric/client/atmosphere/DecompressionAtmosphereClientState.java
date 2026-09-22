package dev.voidcraft.adapter.fabric.client.atmosphere;

import dev.voidcraft.client.atmosphere.DecompressionVentBudget;

/**
 * The client's own tick clock and particle budget for decompression venting presentation.
 *
 * <p>Kept apart from {@link DecompressionClientState} the same way {@code HullImpactClientState}
 * is kept apart from the packet receiver that feeds it: {@link DecompressionClientState} is the
 * authoritative store a server projection lands in, and this class is purely a presentation
 * concern — how many particles have been spent this tick — that a frozen or paused world, a
 * reconnect, or a disconnect must not leave stuck mid-allowance.
 *
 * <p>Client-thread confined: {@link #advanceTick()} is called from the client tick, which in
 * Minecraft is the same thread render callbacks run on.
 */
public final class DecompressionAtmosphereClientState {

    private static final DecompressionVentBudget VENT_BUDGET = new DecompressionVentBudget();

    private static long clientTick;

    private DecompressionAtmosphereClientState() {
    }

    /**
     * The live particle budget venting is granted against.
     *
     * @return the budget
     */
    public static DecompressionVentBudget ventBudget() {
        return VENT_BUDGET;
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
     * Drops the budget's spent allowance.
     *
     * <p>Called on disconnect and on joining a world: a reconnecting client must not carry a spent
     * particle allowance, or a stale tick clock, into a session that has nothing to do with the
     * last one.
     */
    public static void reset() {
        VENT_BUDGET.reset();
    }
}
