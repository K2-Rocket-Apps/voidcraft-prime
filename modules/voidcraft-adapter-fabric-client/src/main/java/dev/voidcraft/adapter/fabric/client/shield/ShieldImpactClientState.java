package dev.voidcraft.adapter.fabric.client.shield;

import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import java.util.Optional;
import net.minecraft.world.entity.Entity;

/**
 * The client's one live {@link ShieldImpactEffects} store and its own tick clock.
 *
 * <p>A private counter rather than {@code Level#getGameTime} on purpose: effect lifetimes are a
 * presentation concern, and a world whose game time is frozen — {@code /tick freeze}, a paused
 * singleplayer world — must not leave a ripple burned onto a hull forever. This clock advances
 * with the client, so an effect always ages and always expires.
 *
 * <p>Client-thread confined. Every method here is called from the client tick or the render
 * thread, which in Minecraft are the same thread; the network receiver hands its work over with
 * {@code execute} rather than touching the store from the netty thread.
 */
public final class ShieldImpactClientState {

    private static final ShieldImpactEffects EFFECTS = new ShieldImpactEffects();

    private static long clientTick;
    private static long aboardShipId;
    private static boolean aboardKnown;
    private static long aboardResolvedAtTick = Long.MIN_VALUE;
    private static int aboardResolvedFor = Integer.MIN_VALUE;

    private ShieldImpactClientState() {
    }

    /**
     * The ship the given entity is aboard, resolved at most once per client tick.
     *
     * <p>The underlying Valkyrien Skies lookup is a spatial query. Both the HUD overlay and the
     * viewscreen ask this question, and both run per frame rather than per tick, so caching it on
     * the tick clock keeps the query rate at the simulation rate instead of the frame rate.
     *
     * <p>The cache is keyed on both the tick and the entity, so a second caller in the same tick
     * asking about a different entity gets that entity's answer rather than the first one's.
     *
     * @param entity the viewer, may be null
     * @return the ship's id, empty when the entity is not aboard a ship
     */
    public static Optional<Long> aboard(Entity entity) {
        if (entity == null) {
            return Optional.empty();
        }
        if (aboardResolvedAtTick != clientTick || aboardResolvedFor != entity.getId()) {
            Optional<Long> resolved = VsClientShipTransforms.shipCarrying(entity);
            aboardKnown = resolved.isPresent();
            aboardShipId = resolved.orElse(0L);
            aboardResolvedAtTick = clientTick;
            aboardResolvedFor = entity.getId();
        }
        return aboardKnown ? Optional.of(aboardShipId) : Optional.empty();
    }

    /**
     * The live effect store.
     *
     * @return the store
     */
    public static ShieldImpactEffects effects() {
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

    /** Whether any effect is currently live, the cheap early-out every per-frame hook takes. */
    public static boolean idle() {
        return EFFECTS.activeCount(clientTick) == 0;
    }

    /**
     * Drops every effect.
     *
     * <p>Called on disconnect and on joining a world: a reconnecting client must not keep a ripple
     * anchored to a Valkyrien Skies ship id the server may have re-minted while it was away, and
     * an id that no longer resolves would otherwise sit in the store until it aged out.
     */
    public static void reset() {
        EFFECTS.clear();
        aboardKnown = false;
        aboardResolvedAtTick = Long.MIN_VALUE;
        aboardResolvedFor = Integer.MIN_VALUE;
    }
}
