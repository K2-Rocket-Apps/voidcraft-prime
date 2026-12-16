package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.space.DimensionKey;
import java.util.List;
import org.junit.jupiter.api.Test;

final class CollisionStepRingTest {
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    @Test
    void overrunDiscardsWholeDrainAndFencesLatePublication() {
        var ring = new CollisionStepRing(4);
        var producer = ring.producer();
        for (int step = 1; step <= 30; step++) {
            producer.offer(frame(step));
        }
        var drain = ring.drain();
        assertEquals(26, drain.dropped());
        assertTrue(drain.steps().isEmpty());
        producer.offer(frame(31));
        assertTrue(ring.drain().steps().isEmpty());
        ring.producer().offer(frame(32));
        assertEquals(List.of(frame(32)), ring.drain().steps());
    }

    @Test
    void skippedTicksRetainStepsWithinReadinessWindow() {
        var ring = new CollisionStepRing(32);
        var producer = ring.producer();
        for (int step = 1; step <= 30; step++) {
            producer.offer(frame(step));
        }
        var drain = ring.drain();
        assertEquals(30, drain.steps().size());
        assertEquals(0, drain.dropped());
        assertFalse(drain.steps().isEmpty());
        assertEquals(30, drain.steps().get(29).callback());
    }

    @Test
    void aMountainStallDrainsInOrderWithinTheExistingTickBudgetEvenAcrossWraparound() {
        var ring = new CollisionStepRing(CollisionStepRing.CAPACITY);
        var producer = ring.producer();
        long next = 1;
        long expected = 1;
        for (int burst : new int[] {47, 33, 46, 17, 0}) {
            for (int index = 0; index < burst; index++) {
                producer.offer(frame(next++));
            }
            var drain = ring.drain();
            assertEquals(0, drain.dropped());
            assertEquals(next - expected, drain.highWater());
            assertEquals(Math.min(32, next - expected), drain.steps().size());
            for (var step : drain.steps()) { assertEquals(expected++, step.callback()); }
        }
        assertEquals(next, expected);
        assertTrue(ring.drain().steps().isEmpty());
    }

    private static CollisionStepRing.Step frame(long callback) {
        return new CollisionStepRing.Step(SPACE, callback, callback, callback, List.of(),
                new CollisionWitness.Engine("fake", "test"), 0);
    }
}
