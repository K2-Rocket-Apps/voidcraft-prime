package dev.voidcraft.adapter.fabric.client.pointdefense;

import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseFirePacket;
import dev.voidcraft.client.pointdefense.PointDefenseTracerEffects;
import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;

/**
 * The client's one live {@link PointDefenseTracerEffects} store, its own tick clock, and the only
 * place a wire outcome ordinal becomes a decision about that store.
 *
 * <p>Mirrors {@code WeaponFireClientState}'s shape exactly and for the same reason: a private tick
 * counter rather than {@code Level#getGameTime}, so a burst always ages and always expires even when
 * the world's own game time is frozen. <b>It is a different store from {@code WeaponFireClientState}'s
 * on purpose</b>: Issue #156 requires that a busy point-defense array cannot evict every beam, and a
 * burst that is only ever held here can only ever evict another burst.
 *
 * <p>Client-thread confined. The network receiver hands its work over with {@code Minecraft#execute}
 * rather than touching the store from the netty thread.
 */
public final class PointDefenseClientState {

    private static final PointDefenseTracerEffects TRACERS = new PointDefenseTracerEffects();

    private static long clientTick;

    private PointDefenseClientState() {
    }

    /**
     * The live burst store.
     *
     * @return the store
     */
    public static PointDefenseTracerEffects tracers() {
        return TRACERS;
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
     * Applies one decoded volley, one burst per shot the client can draw.
     *
     * <p>The decode is deliberately defensive, for the reason {@code ProjectileClientState}'s is: an
     * outcome arrives as an ordinal, so one a newer server minted and this client has never heard of
     * names nothing it can draw. That shot is dropped, and only that shot — the rest of the volley is
     * still a set of committed engagements — never thrown out of the network thread. A shot that
     * names an outcome but cannot be drawn, because no mount can fire that far, is dropped by the
     * store and not counted.
     *
     * <p>The outcome is drawn as committed. Nothing here decides whether a shot stopped a round, and
     * nothing predicts which mount engaged what: both arrive from the server and are handed on.
     *
     * @param payload the volley
     * @return how many shots became bursts
     */
    public static int acceptVolley(PointDefenseFirePacket.Payload payload) {
        if (payload == null) {
            return 0;
        }
        InterceptOutcome[] outcomes = InterceptOutcome.values();
        int accepted = 0;
        for (PointDefenseFirePacket.Shot shot : payload.shots()) {
            int ordinal = shot.outcomeOrdinal();
            if (ordinal < 0 || ordinal >= outcomes.length) {
                continue;
            }
            ModelPoint origin = new BlockCell(shot.cellX(), shot.cellY(), shot.cellZ()).centreInModel();
            ModelPoint target = new ModelPoint(
                    origin.x() + shot.offsetX(), origin.y() + shot.offsetY(), origin.z() + shot.offsetZ());
            if (TRACERS.accept(
                    payload.shipId(), origin, target, outcomes[ordinal] == InterceptOutcome.HIT, clientTick)) {
                accepted++;
            }
        }
        return accepted;
    }

    /**
     * Drops every burst.
     *
     * <p>Called on disconnect and on joining a world: a reconnecting client must not keep a tracer
     * anchored to a Valkyrien Skies ship id the server may have re-minted while it was away. The
     * clock is left alone, as the shield and weapon clocks are: it is monotonic for the client's
     * lifetime, and the store it stamps is now empty.
     */
    public static void reset() {
        TRACERS.clear();
    }
}
