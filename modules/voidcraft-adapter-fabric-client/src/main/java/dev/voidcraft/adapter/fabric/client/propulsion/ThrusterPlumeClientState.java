package dev.voidcraft.adapter.fabric.client.propulsion;

import dev.voidcraft.client.propulsion.ThrusterPlumeEffects;
import dev.voidcraft.client.propulsion.ThrusterTrailHistory;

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
    private static final ThrusterTrailHistory TRAILS = new ThrusterTrailHistory();
    private static final EngineFires FIRES = new EngineFires();

    private static long clientTick;
    private static Object observedLevel;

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
     * What the picture draws this tick: only what the server says burns now. The store's fade after a cut is the
     * engine sound's ({@code EngineSoundClient} reads {@link ThrusterPlumeEffects#exhaust}); drawing it would leave a
     * cut engine alight.
     *
     * @return every ship's fresh plumes
     */
    static java.util.List<ThrusterPlumeEffects.ShipExhaust> drawn() {
        return EFFECTS.freshExhaust(clientTick);
    }

    public static ThrusterTrailHistory trails() {
        return TRAILS;
    }

    /** What each engine is doing over time, for the picture. */
    static EngineFires fires() {
        return FIRES;
    }

    /** Every swivel engine whose nozzle is turning, by its cell, and how fast, degrees a second. */
    public static void forEachTurningNozzle(java.util.function.BiConsumer<Long, Double> each) {
        SwivelEngineRenderer.motion().forEachTurning(each);
    }

    /** Dimension changes do not fire connection callbacks; compare the actual level instance. */
    public static void observeLevel(Object level) {
        if (level != observedLevel) {
            reset();
            observedLevel = level;
        }
    }

    /** A nested view may read the primary world's presentation, never replace its lifetime. */
    public static boolean beginRender(Object level, boolean secondary) {
        if (secondary) {
            return level != null && level == observedLevel;
        }
        observeLevel(level);
        return level != null;
    }

    /** Called on the client thread when model resources reload; live authority is retained. */
    public static void resourceReloaded() {
        TRAILS.clear();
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
        if (clientTick % 200 == 0) {
            SwivelEngineRenderer.motion().forget(clientTick / 20.0);
        }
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
        TRAILS.clear();
        FIRES.clear();
        EngineFireRenderer.reset();
        SwivelEngineRenderer.reset();
        observedLevel = null;
    }
}
