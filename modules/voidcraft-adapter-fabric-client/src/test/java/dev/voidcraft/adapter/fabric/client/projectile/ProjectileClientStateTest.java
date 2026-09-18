package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.client.projectile.ProjectilePose;
import dev.voidcraft.client.projectile.ProjectileTracks;
import io.netty.buffer.Unpooled;
import java.util.List;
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
 * prove the store the receiver feeds actually holds what the wire carried, and — since Issue #152 —
 * that every snapshot is stamped with the client's own tick clock and that a terminal event is
 * applied before the round is forgotten.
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
    @DisplayName("a snapshot is stamped with the client tick it arrived on")
    void snapshotIsStampedWithTheClientClock() {
        ProjectileClientState.advanceTick();
        ProjectileClientState.advanceTick();
        long arrival = ProjectileClientState.tick();

        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(5L, 1.0, 2.0, 3.0, 1f, 0f, 0f)));

        assertEquals(arrival, ProjectileClientState.tracks().track(5L).orElseThrow().latest().arrivalTick());
    }

    @Test
    @DisplayName("the clock advances monotonically and reset leaves it alone")
    void theClockAdvancesAndSurvivesReset() {
        long before = ProjectileClientState.tick();

        ProjectileClientState.advanceTick();
        assertEquals(before + 1, ProjectileClientState.tick());

        ProjectileClientState.reset();
        assertEquals(before + 1, ProjectileClientState.tick(),
                "a reconnect empties the store; it does not rewind the clock the next stamp comes from");
    }

    @Test
    @DisplayName("two snapshots across the wire interpolate against the client clock")
    void snapshotsAcrossTheWireInterpolate() {
        long cadence = ProjectileTracks.EXPECTED_CADENCE_TICKS;
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(8L, 0.0, 0.0, 0.0, 2f, 0f, 0f)));
        for (int i = 0; i < cadence; i++) {
            ProjectileClientState.advanceTick();
        }
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(8L, 2.0 * cadence, 0.0, 0.0, 2f, 0f, 0f)));
        for (int i = 0; i < cadence / 2; i++) {
            ProjectileClientState.advanceTick();
        }

        ProjectilePose pose = new ProjectilePose();
        assertTrue(ProjectileClientState.tracks().sample(8L, ProjectileClientState.tick(), 0.0, pose));

        assertEquals(cadence, pose.worldX(), 1e-9, "halfway through the segment, halfway between the samples");
        assertEquals(1.0, pose.headingX(), 1e-6);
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
    @DisplayName("impact, miss, and intercept each leave the exact authoritative position and no ghost track")
    void terminalEventsLeaveTheExactPositionAndNothingToInterpolate() {
        long cadence = ProjectileTracks.EXPECTED_CADENCE_TICKS;
        for (ProjectileEventKind kind : List.of(
                ProjectileEventKind.IMPACT, ProjectileEventKind.MISS, ProjectileEventKind.INTERCEPT)) {
            ProjectileClientState.reset();
            ProjectileClientState.acceptSnapshot(overTheWire(
                    new ProjectileSnapshotPacket.Payload(3L, 0.0, 0.0, 0.0, 2f, 0f, 0f)));
            for (int i = 0; i < cadence; i++) {
                ProjectileClientState.advanceTick();
            }
            ProjectileClientState.acceptSnapshot(overTheWire(
                    new ProjectileSnapshotPacket.Payload(3L, 2.0 * cadence, 0.0, 0.0, 2f, 0f, 0f)));
            ProjectileClientState.advanceTick();
            // The round is being drawn short of where it will end.
            ProjectilePose drawn = new ProjectilePose();
            assertTrue(ProjectileClientState.tracks().sample(3L, ProjectileClientState.tick(), 0.5, drawn));
            assertEquals(1.5 * 2.0, drawn.worldX(), 1e-9, kind + ": the interpolated position lags the truth");

            ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                    3L, (byte) kind.ordinal(), 12.5, -1.0, 4.0)));

            assertFalse(ProjectileClientState.tracks().sample(3L, ProjectileClientState.tick(), 0.5, drawn),
                    kind + ": no interpolated position may survive the terminal event");
            ProjectileTracks.CausalEvent moment = ProjectileClientState.tracks().recentEvents().get(0);
            assertEquals(12.5, moment.worldX(), kind + " is drawn exactly where the server said");
            assertEquals(-1.0, moment.worldY());
            assertEquals(4.0, moment.worldZ());
            assertEquals(kind.ordinal(), moment.eventKindOrdinal());
        }
    }

    @Test
    @DisplayName("a terminal event the store refuses forgets nothing, so a malformed packet cannot delete a live round")
    void refusedTerminalEventForgetsNothing() {
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(6L, 5.0, 0.0, 0.0, 1f, 0f, 0f)));

        ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                6L, (byte) ProjectileEventKind.IMPACT.ordinal(), Double.NaN, 0.0, 0.0)));

        assertEquals(1, ProjectileClientState.tracks().trackCount(),
                "the round is still flying as far as this client knows");
        assertTrue(ProjectileClientState.tracks().recentEvents().isEmpty());
    }

    @Test
    @DisplayName("the tick clock drops a round whose sender has been silent for the stale bound")
    void advancingTheClockDropsASilentRound() {
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(2L, 0.0, 0.0, 0.0, 1f, 0f, 0f)));
        for (long i = 0; i < ProjectileTracks.STALE_AFTER_TICKS - 1; i++) {
            ProjectileClientState.advanceTick();
        }
        assertEquals(1, ProjectileClientState.tracks().trackCount(), "still held one tick before the bound");

        ProjectileClientState.advanceTick();

        assertEquals(0, ProjectileClientState.tracks().trackCount(), "dropped at the bound");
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
        ProjectileClientState.advanceTick();
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(1L, 2.0, 2.0, 2.0, 1f, 1f, 1f)));
        ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                1L, (byte) ProjectileEventKind.LAUNCH.ordinal(), 1.0, 1.0, 1.0)));

        ProjectileClientState.reset();

        assertEquals(0, ProjectileClientState.tracks().trackCount());
        assertTrue(ProjectileClientState.tracks().recentEvents().isEmpty());
        ProjectilePose pose = new ProjectilePose();
        assertFalse(ProjectileClientState.tracks().sample(1L, ProjectileClientState.tick(), 0.0, pose),
                "no stale track may be drawn after a reconnect");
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
