package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.adapter.fabric.time.SimulationTimescalePacket;
import dev.voidcraft.client.projectile.ProjectilePose;
import dev.voidcraft.client.projectile.ProjectileTracks;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0059 D5: while the server's developer timescale has slowed the simulation, a round's
 * snapshots arrive proportionally further apart in client ticks, and the projectile presentation
 * clock slows with them so the round is drawn moving steadily forward rather than racing ahead of
 * its samples and snapping back — or, at 0.1, being dropped as stale between two of them.
 */
class ProjectileClientStateTimescaleTest {

    private static final double METRES_PER_SERVER_TICK = 2.0;

    @BeforeEach
    void clean() {
        ProjectileClientState.reset();
        ProjectileClientState.resetTimescale();
    }

    @AfterEach
    void restore() {
        ProjectileClientState.reset();
        ProjectileClientState.resetTimescale();
    }

    @Test
    @DisplayName("the timescale crosses the real wire, and an out-of-range value is refused")
    void packetRoundTrip() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        SimulationTimescalePacket.write(buf, 250);
        assertEquals(250, SimulationTimescalePacket.read(buf));
        FriendlyByteBuf bad = new FriendlyByteBuf(Unpooled.buffer());
        bad.writeVarInt(1500);
        assertThrows(IllegalArgumentException.class, () -> SimulationTimescalePacket.read(bad));
        assertThrows(IllegalArgumentException.class,
                () -> SimulationTimescalePacket.write(new FriendlyByteBuf(Unpooled.buffer()), 50));
    }

    @Test
    @DisplayName("at 1.0 the clock ticks every client tick and the frame's partial tick is untouched")
    void normalIsUnchanged() {
        long before = ProjectileClientState.tick();
        for (int i = 0; i < 10; i++) {
            assertTrue(ProjectileClientState.advanceTick());
        }
        assertEquals(before + 10, ProjectileClientState.tick());
        assertEquals(0.37, ProjectileClientState.partialTick(0.37), 0.0);
    }

    @Test
    @DisplayName("at 0.25 the clock ticks every fourth client tick and the partial tick spans all four")
    void quarterClock() {
        ProjectileClientState.timescale(250);
        long before = ProjectileClientState.tick();
        double previous = -1;
        for (int i = 1; i <= 8; i++) {
            boolean ticked = ProjectileClientState.advanceTick();
            assertEquals(i % 4 == 0, ticked, "client tick " + i);
            double presented = ProjectileClientState.tick() + ProjectileClientState.partialTick(0.5);
            assertTrue(presented > previous, "presentation time only moves forward");
            previous = presented;
        }
        assertEquals(before + 2, ProjectileClientState.tick());
        ProjectileClientState.timescale(5_000);
        assertEquals(0.125, ProjectileClientState.partialTick(0.5), 1e-12,
                "an out-of-range value is ignored: still a quarter of a clock tick per client tick");
    }

    @Test
    @DisplayName("slowed rounds move steadily forward, whatever the phase between server and client clocks")
    void slowedRoundsNeverRunAheadAndSnapBack() {
        for (int thousandths : new int[] {1000, 500, 250, 100}) {
            int clientTicksPerSnapshot = (int) (ProjectileTracks.EXPECTED_CADENCE_TICKS * 1000 / thousandths);
            for (int phase = 0; phase < clientTicksPerSnapshot; phase++) {
                clean();
                ProjectileClientState.timescale(thousandths);
                long id = 900L + phase;
                double lastX = Double.NEGATIVE_INFINITY;
                int snapshots = 0;
                for (int clientTick = 0; clientTick < 12 * clientTicksPerSnapshot; clientTick++) {
                    if ((clientTick + phase) % clientTicksPerSnapshot == 0) {
                        double x = METRES_PER_SERVER_TICK * ProjectileTracks.EXPECTED_CADENCE_TICKS * snapshots++;
                        ProjectileClientState.acceptSnapshot(new ProjectileSnapshotPacket.Payload(
                                id, x, 0.0, 0.0, (float) METRES_PER_SERVER_TICK, 0f, 0f));
                    }
                    ProjectileClientState.advanceTick();
                    if (snapshots < 2) {
                        continue;
                    }
                    for (double frame : new double[] {0.0, 0.5, 1.0}) {
                        ProjectilePose pose = new ProjectilePose();
                        boolean drawn = ProjectileClientState.tracks().sample(
                                id, ProjectileClientState.tick(), ProjectileClientState.partialTick(frame), pose);
                        String at = thousandths + "/1000, phase " + phase + ", client tick " + clientTick;
                        assertTrue(drawn, "the round is never dropped between two of its snapshots: " + at);
                        assertTrue(pose.worldX() >= lastX - 1e-9,
                                "the round never moves backwards: " + at + " x=" + pose.worldX() + " < " + lastX);
                        lastX = pose.worldX();
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("disconnecting returns the clock to 1.0")
    void disconnectRestoresNormal() {
        ProjectileClientState.timescale(100);
        ProjectileClientState.resetTimescale();
        assertTrue(ProjectileClientState.advanceTick());
        assertEquals(0.25, ProjectileClientState.partialTick(0.25), 0.0);
    }
}
