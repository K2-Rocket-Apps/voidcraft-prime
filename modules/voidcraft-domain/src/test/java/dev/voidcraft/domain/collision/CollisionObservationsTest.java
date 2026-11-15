package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CollisionObservationsTest {
    @Test
    void recordsPublicationTimeRatherThanDelayedDrainTime() {
        var clock = new AtomicLong(1000);
        var observations = new CollisionObservations(2, clock::get);
        var sample = sample(1, 1);
        observations.select(List.of(sample.ship()));
        observations.accept(sample, 1, 1.0 / 60);
        clock.set(2000);
        observations.accept(sample, 2, 1.0 / 60);
        clock.set(3000);
        assertEquals(List.of(1000L, 2000L), observations.drain().stream()
                .map(CollisionBodyPort.Observation::capturedNanos).toList());
    }

    @Test
    void boundedQueueCountsLossAndKeepsGlobalPhysicsIdentity() {
        var observations = new CollisionObservations(2);
        var sample = sample(1, 1);
        observations.select(List.of(sample.ship()));
        observations.accept(sample, 40, 1.0 / 60);
        observations.accept(sample, 41, 1.0 / 60);
        observations.accept(sample, 42, 1.0 / 60);
        assertEquals(1, observations.dropped());
        assertEquals(List.of(40L, 41L), observations.drain().stream()
                .map(CollisionBodyPort.Observation::globalStep).toList());
        assertTrue(observations.drain().isEmpty());
    }

    @Test
    void unselectedAndStaleIncarnationsCannotPolluteTheNextRun() {
        var observations = new CollisionObservations(2);
        var sample = sample(1, 2);
        observations.select(List.of(sample.ship()));
        observations.accept(sample(1, 1), 4, 1.0 / 60);
        observations.accept(sample(2, 2), 5, 1.0 / 60);
        assertTrue(observations.drain().isEmpty());
        observations.accept(sample, 6, 1.0 / 60);
        observations.select(List.of());
        assertTrue(observations.drain().isEmpty());
        observations.accept(sample, 7, 1.0 / 60);
        assertTrue(observations.drain().isEmpty());
        assertEquals(0, observations.dropped());
    }

    private static ShipKinematics sample(long key, long epoch) {
        var ship = new ShipHandle(new ShipKey(key), new ShipEpoch(epoch));
        return new ShipKinematics(ship,
                new ShipFrame(new DimensionKey("voidcraft", "space"), ModelPoint.ORIGIN, WorldPoint.ORIGIN,
                        Rotation.IDENTITY, 1),
                new MassProperties(49, ModelPoint.ORIGIN), new InertiaTensor(1, 0, 0, 0, 1, 0, 0, 0, 1),
                WorldVector.ZERO, WorldVector.ZERO, new TickStamp(1), 1);
    }
}
