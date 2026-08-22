package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.client.projectile.ProjectileTracks;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The client half of Issue #26's presentation pipeline, exercised across the real wire format:
 * bytes written by the server-side encoder, read back by the client-side decoder, and applied to
 * the same static store {@code ProjectileClientNetworking} feeds from the Fabric receiver.
 *
 * <p>What this closes is not a decoding detail. {@code ProjectileBroadcast} gates every send on
 * {@code ServerPlayNetworking.canSend(player, CHANNEL)}, which is only ever true for a client that
 * has declared a receiver on that channel — so without a real client-side receiver and a real store
 * behind it, every packet the server commits is dropped before it leaves the server. These cases
 * prove the store the receiver feeds actually holds what the wire carried.
 *
 * <p>The Fabric registration itself ({@code ClientPlayNetworking.registerGlobalReceiver}) is not
 * driven here: it needs a running Minecraft client, the same reason {@code
 * ShieldImpactClientNetworking}'s registration is not directly unit-tested either.
 */
class ProjectileClientStateTest {

    @BeforeEach
    void resetSharedStore() {
        // The store is static, exactly like ShieldImpactClientState's, so each case starts clean.
        ProjectileClientState.reset();
    }

    private static ProjectileSnapshotPacket.Payload overTheWire(ProjectileSnapshotPacket.Payload sent) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileSnapshotPacket.write(buf, sent);
        return ProjectileSnapshotPacket.read(buf);
    }

    private static ProjectileEventPacket.Payload overTheWire(ProjectileEventPacket.Payload sent) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ProjectileEventPacket.write(buf, sent);
        return ProjectileEventPacket.read(buf);
    }

    @Test
    @DisplayName("a snapshot that crossed the real wire lands in the client's track store")
    void snapshotFromTheWireIsHeldClientSide() {
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(4242L, 120.5, 64.0, -33.25, 2.5f, 0.0f, -1.25f)));

        ProjectileTracks.Track track = ProjectileClientState.tracks().track(4242L).orElseThrow();
        assertEquals(120.5, track.worldX());
        assertEquals(64.0, track.worldY());
        assertEquals(-33.25, track.worldZ());
        assertEquals(2.5f, track.velocityX());
        assertEquals(-1.25f, track.velocityZ());
    }

    @Test
    @DisplayName("a launch event opens a flight the snapshot stream then keeps updating")
    void launchEventDoesNotEndTheFlight() {
        ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                7L, (byte) ProjectileEventKind.LAUNCH.ordinal(), 1.0, 2.0, 3.0)));
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(7L, 20.0, 2.0, 3.0, 4f, 0f, 0f)));

        assertEquals(20.0, ProjectileClientState.tracks().track(7L).orElseThrow().worldX());
        assertEquals(1, ProjectileClientState.tracks().recentEvents().size());
    }

    @Test
    @DisplayName("every flight-ending event drops the round's track but is itself remembered")
    void terminalEventsForgetTheTrack() {
        for (ProjectileEventKind kind : ProjectileEventKind.values()) {
            if (kind == ProjectileEventKind.LAUNCH) {
                continue;
            }
            ProjectileClientState.reset();
            ProjectileClientState.acceptSnapshot(overTheWire(
                    new ProjectileSnapshotPacket.Payload(9L, 0.0, 0.0, 0.0, 1f, 0f, 0f)));
            assertEquals(1, ProjectileClientState.tracks().trackCount());

            ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                    9L, (byte) kind.ordinal(), 50.0, 0.0, 0.0)));

            assertEquals(0, ProjectileClientState.tracks().trackCount(),
                    kind + " ends a flight and must drop the round's trajectory");
            assertEquals(1, ProjectileClientState.tracks().recentEvents().size(),
                    kind + " must still be remembered as a causal moment");
        }
    }

    @Test
    @DisplayName("an event-kind ordinal this client does not know is dropped instead of throwing")
    void unknownEventOrdinalIsRefusedQuietly() {
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(11L, 5.0, 0.0, 0.0, 1f, 0f, 0f)));

        ProjectileClientState.acceptEvent(overTheWire(
                new ProjectileEventPacket.Payload(11L, (byte) 120, 6.0, 0.0, 0.0)));

        assertEquals(1, ProjectileClientState.tracks().trackCount(),
                "an unreadable kind must leave the known trajectory alone, not guess at it");
        assertEquals(5.0, ProjectileClientState.tracks().track(11L).orElseThrow().worldX());
        assertTrue(ProjectileClientState.tracks().recentEvents().isEmpty());
    }

    @Test
    @DisplayName("reset drops everything, so a reconnecting client starts from nothing")
    void resetDropsEverything() {
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(1L, 1.0, 1.0, 1.0, 1f, 1f, 1f)));
        ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                1L, (byte) ProjectileEventKind.LAUNCH.ordinal(), 1.0, 1.0, 1.0)));

        ProjectileClientState.reset();

        assertEquals(0, ProjectileClientState.tracks().trackCount());
        assertTrue(ProjectileClientState.tracks().recentEvents().isEmpty());
    }

    @Test
    @DisplayName("a null payload is ignored rather than thrown out of the network thread")
    void nullPayloadIsIgnored() {
        ProjectileClientState.acceptSnapshot(null);
        ProjectileClientState.acceptEvent(null);

        assertEquals(0, ProjectileClientState.tracks().trackCount());
        assertTrue(ProjectileClientState.tracks().recentEvents().isEmpty());
    }
}
