package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.client.projectile.ProjectileTracks;

/**
 * The client's one live {@link ProjectileTracks} store, its own tick clock, and the only place a
 * wire event-kind ordinal becomes a decision about that store.
 *
 * <p>Mirrors {@code ShieldImpactClientState}'s shape exactly: a single static store the receiver
 * hands decoded payloads to, a private tick counter, and a reset for the connection lifetime. The
 * clock is a private counter rather than {@code Level#getGameTime} for the same reason the shield
 * and weapon equivalents keep one: interpolation and its bounded extrapolation are presentation
 * concerns, and a world whose game time is frozen — {@code /tick freeze}, a paused singleplayer
 * world — must still age a round's correction out and still stop a silent round. Every snapshot is
 * stamped with this clock on arrival, and a renderer samples against it.
 *
 * <p>Client-thread confined. The network receiver hands its work over with {@code
 * Minecraft#execute} rather than touching the store from the netty thread.
 */
public final class ProjectileClientState {

    private static final ProjectileTracks TRACKS = new ProjectileTracks();

    private static long clientTick;

    private ProjectileClientState() {
    }

    /**
     * The live track store.
     *
     * @return the store
     */
    public static ProjectileTracks tracks() {
        return TRACKS;
    }

    /**
     * The current client tick: the clock snapshots are stamped with and tracks are sampled against.
     *
     * @return a monotonically increasing count of client ticks since launch
     */
    public static long tick() {
        return clientTick;
    }

    /**
     * Advances the clock and drops every track whose sender has been silent for {@link
     * ProjectileTracks#STALE_AFTER_TICKS}. Called once per client tick.
     */
    public static void advanceTick() {
        clientTick++;
        TRACKS.expire(clientTick);
    }

    /**
     * Applies one decoded trajectory snapshot, stamped with the current client tick.
     *
     * @param payload the snapshot
     */
    public static void acceptSnapshot(ProjectileSnapshotPacket.Payload payload) {
        if (payload == null) {
            return;
        }
        TRACKS.observeSnapshot(
                payload.projectileVisualId(),
                payload.worldX(),
                payload.worldY(),
                payload.worldZ(),
                payload.velocityX(),
                payload.velocityY(),
                payload.velocityZ(),
                clientTick);
    }

    /**
     * Applies one decoded causal event, dropping the round's track when the event ended its flight.
     *
     * <p>Issue #152's terminal-event contract: the remembered causal moment carries the exact
     * authoritative position an explosion is drawn at, and there is no longer a track to draw a
     * ghost from, so nothing interpolated survives a terminal event. The store is asked to record
     * the moment before the round is forgotten so that a payload the store refuses (a non-finite
     * coordinate) forgets nothing: a malformed packet leaves the live track alone rather than
     * silently deleting a round the server is still flying.
     *
     * <p>The decode is deliberately defensive, for the same reason {@code
     * ShieldImpactClientNetworking}'s is: the kind arrives as an ordinal, so a payload from a newer
     * server naming a member this client does not have is dropped rather than throwing out of the
     * network thread. A client that shows nothing is a far better failure than one that
     * disconnects.
     *
     * @param payload the event
     */
    public static void acceptEvent(ProjectileEventPacket.Payload payload) {
        if (payload == null) {
            return;
        }
        ProjectileEventKind[] kinds = ProjectileEventKind.values();
        int ordinal = payload.eventKindOrdinal();
        if (ordinal < 0 || ordinal >= kinds.length) {
            return;
        }
        boolean stored = TRACKS.observeEvent(
                payload.projectileVisualId(), ordinal, payload.worldX(), payload.worldY(), payload.worldZ());
        if (stored && endsFlight(kinds[ordinal])) {
            TRACKS.forget(payload.projectileVisualId());
        }
    }

    /**
     * Drops every track and every remembered event.
     *
     * <p>Called on disconnect and on joining a world, exactly as {@code
     * ShieldImpactClientState.reset} is: a reconnecting client must not keep a trajectory anchored
     * to a projectile id the server may have re-minted while it was away. The clock is left alone,
     * as the shield and weapon clocks are: it is monotonic for the client's lifetime, and the
     * store it stamps is now empty.
     */
    public static void reset() {
        TRACKS.clear();
    }

    /**
     * Whether a committed causal moment is the last one a client will ever hear about that round.
     *
     * <p>{@link ProjectileEventKind#LAUNCH} is the one member that is not: it opens a flight the
     * snapshot stream then follows. The other three each end one.
     */
    private static boolean endsFlight(ProjectileEventKind kind) {
        return kind != ProjectileEventKind.LAUNCH;
    }
}
