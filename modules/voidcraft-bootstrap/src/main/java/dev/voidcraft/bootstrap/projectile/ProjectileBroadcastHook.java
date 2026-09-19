package dev.voidcraft.bootstrap.projectile;

import dev.voidcraft.adapter.fabric.projectile.ProjectileBroadcast;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileImpactEvent;
import dev.voidcraft.domain.projectile.ProjectileInterceptEvent;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileMissEvent;
import dev.voidcraft.domain.projectile.ProjectileSnapshotEvent;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;

/**
 * Turns committed guided-weapon presentation events into the client-visible packets, and is the one
 * place the server decides that a client may be told about one.
 *
 * <p>Composition-root code by construction, mirroring {@code ShieldImpactBroadcastHook}: it reads
 * already-committed domain events and hands plain values to the Fabric transport module, naming no
 * {@code FriendlyByteBuf} and encoding nothing — ADR-0002 Decision D1 forbids this module
 * {@code net.minecraft.network} precisely so the module that can reach the domain cannot also speak
 * the wire.
 *
 * <p><b>Simpler than {@code ShieldImpactBroadcastHook} by construction, not by omission.</b> A shield
 * impact event carries a ship-local anchor that must be converted to a world point through a live
 * {@code ShipFrame} before it can be broadcast, which is why that hook depends on
 * {@code VsShipAdapter} and {@code ShieldSystem}. Task 15's projectile presentation events, by
 * contrast, already carry {@link WorldPoint}/{@code WorldVector} world-space fields directly (Task 1's
 * design, confirmed by re-reading the actual committed
 * {@code ProjectileLaunchEvent}/{@code ProjectileImpactEvent}/{@code ProjectileMissEvent}/
 * {@code ProjectileInterceptEvent}/{@code ProjectileSnapshotEvent} record shapes rather than assuming
 * this brief's draft description), so this hook needs no ship-frame conversion and depends on nothing
 * beyond the running {@link MinecraftServer} the broadcast call itself requires.
 *
 * <p>Every event method here also needed a {@link DimensionKey} the pre-Task-16 event shapes did not
 * carry (see each record's own Task 16 javadoc addition); this hook is the reason that field exists.
 */
public final class ProjectileBroadcastHook implements ProjectileEffectHook {

    private final MinecraftServer server;

    /**
     * @param server the running server, used to find the players near an event or snapshot
     */
    public ProjectileBroadcastHook(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    /**
     * The one moment that carries munition identity. Issue #153: {@link ProjectileLaunchEvent}
     * already knows which family left the tube and the periodic snapshot deliberately does not, so
     * this is where a client learns what it is about to draw — once, for the life of the flight.
     */
    @Override
    public void onLaunch(ProjectileLaunchEvent event) {
        Objects.requireNonNull(event, "event");
        sendEvent(
                event.dimension(), event.position(), ProjectileEventKind.LAUNCH, event.key().value(),
                munitionKindOrdinal(event.kind()));
    }

    @Override
    public void onImpact(ProjectileImpactEvent event) {
        Objects.requireNonNull(event, "event");
        sendEvent(
                event.dimension(), event.position(), ProjectileEventKind.IMPACT, event.key().value(),
                ProjectileEventPacket.UNKNOWN_MUNITION_KIND);
    }

    @Override
    public void onMiss(ProjectileMissEvent event) {
        Objects.requireNonNull(event, "event");
        sendEvent(
                event.dimension(), event.lastPosition(), ProjectileEventKind.MISS, event.key().value(),
                ProjectileEventPacket.UNKNOWN_MUNITION_KIND);
    }

    @Override
    public void onIntercept(ProjectileInterceptEvent event) {
        Objects.requireNonNull(event, "event");
        sendEvent(
                event.dimension(), event.position(), ProjectileEventKind.INTERCEPT, event.key().value(),
                ProjectileEventPacket.UNKNOWN_MUNITION_KIND);
    }

    /**
     * Fired on {@code ProjectileSystem}'s bounded snapshot cadence (see its own
     * {@code SNAPSHOT_INTERVAL_TICKS}), not every tick. Carries no munition kind — a client learns
     * that once, from the one-shot {@link #onLaunch}, keyed by the same {@code
     * projectileVisualId}/{@code ProjectileKey} value both payloads carry.
     */
    @Override
    public void onSnapshot(ProjectileSnapshotEvent event) {
        Objects.requireNonNull(event, "event");
        ProjectileBroadcast.broadcastSnapshot(
                server,
                event.dimension().namespace(),
                event.dimension().path(),
                event.position().x(),
                event.position().y(),
                event.position().z(),
                new ProjectileSnapshotPacket.Payload(
                        event.key().value(),
                        event.position().x(),
                        event.position().y(),
                        event.position().z(),
                        (float) event.velocity().x(),
                        (float) event.velocity().y(),
                        (float) event.velocity().z()));
    }

    private void sendEvent(
            DimensionKey dimension,
            WorldPoint position,
            ProjectileEventKind kind,
            long projectileVisualId,
            byte munitionKindOrdinal) {
        ProjectileBroadcast.broadcastEvent(
                server,
                dimension.namespace(),
                dimension.path(),
                position.x(),
                position.y(),
                position.z(),
                new ProjectileEventPacket.Payload(
                        projectileVisualId, (byte) kind.ordinal(), munitionKindOrdinal,
                        position.x(), position.y(), position.z()));
    }

    /**
     * A munition family's wire ordinal. Narrowing to {@code byte} is safe by construction and
     * pinned by a test: {@link MunitionKind} is an enum with far fewer than 128 members, and its
     * javadoc records that its ordinal order is a wire format.
     */
    private static byte munitionKindOrdinal(MunitionKind kind) {
        return (byte) kind.ordinal();
    }
}
