package dev.voidcraft.adapter.fabric.client.propulsion;

import dev.voidcraft.client.propulsion.ThrusterPlumeEffects;

/**
 * The client's one live {@link ThrusterPlumeEffects} store and its own tick clock, mirroring
 * {@code WeaponFireClientState} exactly and for the same reason: a private counter rather than
 * {@code Level#getGameTime}, so a plume always ages — and always cuts out — even when the world's
 * own game time is frozen.
 *
 * <p>Client-thread confined. Every method here is called from the client tick or the render
 * thread, which in Minecraft are the same thread; the network receiver hands its work over with
 * {@code execute} rather than touching the store from the netty thread.
 */
public final class ThrusterPlumeClientState {

    private static final ThrusterPlumeEffects EFFECTS = new ThrusterPlumeEffects();

    private static long clientTick;

    private ThrusterPlumeClientState() {
    }

    /**
     * The live plume store.
     *
     * @return the store
     */
    public static ThrusterPlumeEffects effects() {
        return EFFECTS;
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
     * Drops every ship's exhaust.
     *
     * <p>Called on disconnect and on joining a world: a reconnecting client must not keep a plume
     * anchored to a Valkyrien Skies ship id the server may have re-minted while it was away, and
     * must not carry a burn into a session whose tick clock has nothing to do with the last one's.
     */
    public static void reset() {
        EFFECTS.clear();
    }
}
