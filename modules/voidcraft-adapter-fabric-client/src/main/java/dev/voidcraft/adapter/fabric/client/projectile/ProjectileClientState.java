package dev.voidcraft.adapter.fabric.client.projectile;

import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.client.projectile.ProjectileTracks;

/**
 * The client's one live {@link ProjectileTracks} store, and the only place a wire event-kind
 * ordinal becomes a decision about that store.
 *
 * <p>Mirrors {@code ShieldImpactClientState}'s shape exactly: a single static store the receiver
 * hands decoded payloads to, plus a reset for the connection lifetime. There is no tick clock here,
 * unlike the shield equivalent — a shield ripple has a presentation lifetime that must age out even
 * in a frozen world, whereas a projectile track is dropped by the causal event that ends the
 * round's flight, and otherwise bounded by {@link ProjectileTracks#MAX_TRACKS}.
 *
 * <p>Client-thread confined. The network receiver hands its work over with {@code
 * Minecraft#execute} rather than touching the store from the netty thread.
 */
public final class ProjectileClientState {

    private static final ProjectileTracks TRACKS = new ProjectileTracks();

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
     * Applies one decoded trajectory snapshot.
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
                payload.velocityZ());
    }

    /**
     * Applies one decoded causal event, dropping the round's track when the event ended its flight.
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
     * to a projectile id the server may have re-minted while it was away.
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
