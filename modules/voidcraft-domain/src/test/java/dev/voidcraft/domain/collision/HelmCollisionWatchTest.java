package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionWarning.Band;
import dev.voidcraft.domain.collision.CollisionWarning.Ground;
import dev.voidcraft.domain.collision.CollisionWarning.Sample;
import dev.voidcraft.domain.collision.CollisionWarning.Source;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class HelmCollisionWatchTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ShipKey SHIP = new ShipKey(1);

    @Test
    void aDescentWarnsOfTheGroundFromAProbeAlongHerVelocity() {
        // She sinks at 10 m/s with her centre 40 m up and a 5 m radius: the probe starts at her keel and finds stone
        // after 35 m, 3.5 s away.
        List<String> asked = new ArrayList<>();
        HelmCollisionWatch watch = new HelmCollisionWatch(
                ship -> Optional.of(new HelmCollisionWatch.Own(OVERWORLD, new WorldPoint(0, 40, 0),
                        new WorldVector(0, -10, 0), 5)),
                ship -> List.of(),
                (dimension, from, direction, length, samples) -> {
                    asked.add(from + " " + direction + " " + length);
                    return List.of(new Sample(17.5, Ground.CLEAR), new Sample(35, Ground.SOLID));
                });
        CollisionWarning.Result result = watch.of(SHIP, 7).orElseThrow();
        assertEquals(Band.COLLISION, result.band());
        assertEquals(Source.TERRAIN, result.source().orElseThrow());
        assertEquals(3.5, result.seconds(), 1e-9);
        assertEquals(List.of(new WorldPoint(0, 35, 0) + " " + new WorldVector(0, -1, 0) + " 150.0"), asked);
    }

    @Test
    void itIsComputedOnceATickAndNotAtAllForAShipItCannotPlace() {
        AtomicInteger probes = new AtomicInteger();
        HelmCollisionWatch watch = new HelmCollisionWatch(
                ship -> ship.equals(SHIP) ? Optional.of(new HelmCollisionWatch.Own(OVERWORLD, WorldPoint.ORIGIN,
                        new WorldVector(30, 0, 0), 5)) : Optional.empty(),
                ship -> List.of(),
                (dimension, from, direction, length, samples) -> {
                    probes.incrementAndGet();
                    return List.of(new Sample(4, Ground.UNKNOWN));
                });
        assertTrue(watch.of(SHIP, 1).orElseThrow().terrainNoData());
        watch.of(SHIP, 1);
        assertEquals(1, probes.get());
        watch.of(SHIP, 2);
        assertEquals(2, probes.get());
        assertTrue(watch.of(new ShipKey(2), 2).isEmpty());
        assertEquals(2, watch.assessed());
    }

    @Test
    void onlyTheNearestContactsAreConsidered() {
        List<CollisionWarning.Contact> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            many.add(new CollisionWarning.Contact(i, new WorldPoint(0, 0, 1000 + i), WorldVector.ZERO, 5));
        }
        many.add(new CollisionWarning.Contact(99, new WorldPoint(0, 0, 100), WorldVector.ZERO, 5));
        HelmCollisionWatch watch = new HelmCollisionWatch(
                ship -> Optional.of(new HelmCollisionWatch.Own(OVERWORLD, WorldPoint.ORIGIN,
                        new WorldVector(0, 0, 30), 5)),
                ship -> many,
                (dimension, from, direction, length, samples) -> List.of());
        assertEquals(99, watch.of(SHIP, 1).orElseThrow().contact().getAsLong());
    }
}
