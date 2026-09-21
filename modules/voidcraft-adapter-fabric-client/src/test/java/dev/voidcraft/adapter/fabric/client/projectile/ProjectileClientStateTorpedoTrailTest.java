package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.adapter.fabric.projectile.ProjectileSnapshotPacket;
import dev.voidcraft.client.projectile.LaunchFlashEffects;
import dev.voidcraft.client.projectile.TorpedoTrailEffects;
import dev.voidcraft.model.projectile.LaunchFlashStyle;
import dev.voidcraft.model.projectile.MunitionKind;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Where a committed launch becomes a launch flash, and where per-tick emission lays down exhaust
 * trail points from the round's own interpolated position — Issue #154. Every case runs the real
 * wire encoder and decoder, like {@code ProjectileClientStateInterceptFlashTest}.
 */
class ProjectileClientStateTorpedoTrailTest {

    @BeforeEach
    void resetSharedStore() {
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
    @DisplayName("a launch that crossed the wire becomes one flash, at the committed position and family")
    void aLaunchBecomesALaunchFlash() {
        assertTrue(ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                42L, (byte) ProjectileEventKind.LAUNCH.ordinal(), (byte) MunitionKind.TORPEDO.ordinal(),
                120.5, 64.25, -33.75))));

        List<LaunchFlashEffects.Flash> flashes =
                ProjectileClientState.launchFlashes().flashes(ProjectileClientState.tick());
        assertEquals(1, flashes.size());
        assertEquals(42L, flashes.get(0).projectileVisualId());
        assertEquals(MunitionKind.TORPEDO.ordinal(), flashes.get(0).munitionKindOrdinal());
        assertEquals(120.5, flashes.get(0).worldX());
        assertEquals(64.25, flashes.get(0).worldY());
        assertEquals(-33.75, flashes.get(0).worldZ());
    }

    @Test
    @DisplayName("no other moment makes a launch flash: nothing was launched by a hit, a miss or an intercept")
    void onlyALaunchMakesALaunchFlash() {
        for (ProjectileEventKind kind : ProjectileEventKind.values()) {
            if (kind == ProjectileEventKind.LAUNCH) {
                continue;
            }
            ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                    7L, (byte) kind.ordinal(), ProjectileEventPacket.UNKNOWN_MUNITION_KIND, 1.0, 2.0, 3.0)));
        }

        assertEquals(0, ProjectileClientState.launchFlashes().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("a launch flash ages on the client's own clock and is gone when its lifetime has elapsed")
    void aLaunchFlashAgesOnTheClientClock() {
        ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                3L, (byte) ProjectileEventKind.LAUNCH.ordinal(), (byte) MunitionKind.MISSILE.ordinal(),
                1.0, 2.0, 3.0)));

        for (int tick = 0; tick < LaunchFlashStyle.LIFETIME_TICKS; tick++) {
            assertEquals(1, ProjectileClientState.launchFlashes().activeCount(ProjectileClientState.tick()));
            ProjectileClientState.advanceTick();
        }

        assertEquals(0, ProjectileClientState.launchFlashes().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("emitting trail points lays down a point from the round's interpolated position")
    void emitTrailPointsUsesTheInterpolatedPosition() {
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(1L, 10.0, 0.0, 0.0, 0f, 0f, 0f)));

        ProjectileClientState.emitTrailPoints(0.0, 0.0, 0.0);

        List<TorpedoTrailEffects.Point> points =
                ProjectileClientState.torpedoTrails().points(ProjectileClientState.tick());
        assertEquals(1, points.size());
        assertEquals(1L, points.get(0).projectileVisualId());
        assertEquals(10.0, points.get(0).worldX());
    }

    @Test
    @DisplayName("nothing is emitted for a round the track store has never heard of")
    void emitTrailPointsSkipsUnknownRounds() {
        ProjectileClientState.emitTrailPoints(0.0, 0.0, 0.0);

        assertEquals(0, ProjectileClientState.torpedoTrails().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("a terminal event stops the round's trail from growing any further")
    void terminalEventStopsTrailEmission() {
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(2L, 0.0, 0.0, 0.0, 0f, 0f, 0f)));
        ProjectileClientState.emitTrailPoints(0.0, 0.0, 0.0);
        assertEquals(1, ProjectileClientState.torpedoTrails().activeCount(ProjectileClientState.tick()));

        ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                2L, (byte) ProjectileEventKind.IMPACT.ordinal(), ProjectileEventPacket.UNKNOWN_MUNITION_KIND,
                5.0, 0.0, 0.0)));

        for (int i = 0; i < 5; i++) {
            ProjectileClientState.advanceTick();
            ProjectileClientState.emitTrailPoints(0.0, 0.0, 0.0);
        }

        assertEquals(1, ProjectileClientState.torpedoTrails().activeCount(ProjectileClientState.tick()),
                "the one point laid down before the impact is all this round will ever have");
    }

    @Test
    @DisplayName("reset drops every trail point and every launch flash")
    void resetDropsEverything() {
        ProjectileClientState.acceptSnapshot(overTheWire(
                new ProjectileSnapshotPacket.Payload(1L, 0.0, 0.0, 0.0, 0f, 0f, 0f)));
        ProjectileClientState.emitTrailPoints(0.0, 0.0, 0.0);
        ProjectileClientState.acceptEvent(overTheWire(new ProjectileEventPacket.Payload(
                9L, (byte) ProjectileEventKind.LAUNCH.ordinal(), (byte) MunitionKind.TORPEDO.ordinal(),
                1.0, 1.0, 1.0)));

        ProjectileClientState.reset();

        assertEquals(0, ProjectileClientState.torpedoTrails().activeCount(ProjectileClientState.tick()));
        assertEquals(0, ProjectileClientState.launchFlashes().activeCount(ProjectileClientState.tick()));
    }

    @Test
    @DisplayName("a null payload is ignored rather than thrown out of the network thread")
    void nullPayloadIsIgnored() {
        assertFalse(ProjectileClientState.acceptEvent(null));

        assertEquals(0, ProjectileClientState.launchFlashes().activeCount(ProjectileClientState.tick()));
    }
}
