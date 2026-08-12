package dev.voidcraft.domain.bridge;

import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.FIRST;
import static dev.voidcraft.domain.bridge.PhysicsBridgeFixture.result;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The physics-to-game half of ADR-0002 Decision D3's bridge: bounded, oldest dropped and counted.
 */
class PhysicsResultRingTest {

    private final List<PhysicsResultFrame> drained = new ArrayList<>();

    private PhysicsDrainSummary drain(PhysicsResultRing ring) {
        return ring.drain(drained::add);
    }

    private List<Long> drainedTickIndexes() {
        return drained.stream().map(PhysicsResultFrame::physTickIndex).toList();
    }

    @Test
    @DisplayName("capacity must be a power of two of at least two")
    void capacityIsAPowerOfTwoOfAtLeastTwo() {
        assertThrows(IllegalArgumentException.class, () -> new PhysicsResultRing(0));
        assertThrows(IllegalArgumentException.class, () -> new PhysicsResultRing(-4));
        assertThrows(IllegalArgumentException.class, () -> new PhysicsResultRing(6));
        // One is a power of two and passed the original guard. Vyukov's encoding cannot express it:
        // "filled at position p" and "free for position p + 1" are the same sequence value, so the
        // ring never reports full, overwrites in place — losing a frame neither delivered nor
        // counted — and then leaves drain() spinning forever on the game thread. Three independent
        // reviewers found this; one executed the hang.
        assertThrows(IllegalArgumentException.class, () -> new PhysicsResultRing(1));
        assertEquals(2, new PhysicsResultRing(2).capacity());
        assertEquals(4, new PhysicsResultRing(4).capacity());
    }

    @Test
    @DisplayName("draining an empty ring reports nothing rather than blocking")
    void emptyDrainIsEmpty() {
        assertEquals(PhysicsDrainSummary.EMPTY, drain(new PhysicsResultRing(4)));
        assertEquals(List.of(), drainedTickIndexes());
    }

    @Test
    @DisplayName("frames are delivered in the order the physics thread produced them")
    void framesArriveInOrder() {
        PhysicsResultRing ring = new PhysicsResultRing(4);
        ring.offer(result(FIRST, 1L, 10L));
        ring.offer(result(FIRST, 2L, 11L));
        ring.offer(result(FIRST, 3L, 12L));

        assertEquals(new PhysicsDrainSummary(3, 0), drain(ring));
        assertEquals(List.of(10L, 11L, 12L), drainedTickIndexes());
    }

    @Test
    @DisplayName("overflow drops the oldest frame and counts it")
    void overflowDropsTheOldestAndCountsIt() {
        PhysicsResultRing ring = new PhysicsResultRing(2);
        ring.offer(result(FIRST, 1L, 10L));
        ring.offer(result(FIRST, 2L, 11L));
        ring.offer(result(FIRST, 3L, 12L));

        // ADR-0002 D3: "capacity bounded, oldest superseded frame dropped and counted". A starving
        // bridge must not look identical to a healthy idle one, which is what the count is for.
        assertEquals(new PhysicsDrainSummary(2, 1), drain(ring));
        assertEquals(List.of(11L, 12L), drainedTickIndexes(),
                "the newest frames survive; the oldest is the one that goes");
    }

    @Test
    @DisplayName("the drop count is reported once and then reset")
    void dropCountIsReportedOnceAndReset() {
        PhysicsResultRing ring = new PhysicsResultRing(2);
        ring.offer(result(FIRST, 1L, 10L));
        ring.offer(result(FIRST, 2L, 11L));
        ring.offer(result(FIRST, 3L, 12L));
        assertEquals(new PhysicsDrainSummary(2, 1), drain(ring));

        assertEquals(PhysicsDrainSummary.EMPTY, drain(ring),
                "a drop already reported must not be reported again next tick");
    }

    @Test
    @DisplayName("a drain is bounded by capacity so a hot producer cannot starve the game thread")
    void drainIsBoundedByCapacity() {
        PhysicsResultRing ring = new PhysicsResultRing(4);
        for (long index = 0; index < 4; index++) {
            ring.offer(result(FIRST, index + 1, 100L + index));
        }

        PhysicsDrainSummary summary = drain(ring);
        assertEquals(4, summary.delivered());
        assertEquals(4, drained.size(),
                "one drain must never deliver more frames than the ring can hold at once");
    }

    @Test
    @DisplayName("clearing discards everything queued without delivering or counting it")
    void clearDiscardsWithoutDelivering() {
        PhysicsResultRing ring = new PhysicsResultRing(4);
        ring.offer(result(FIRST, 1L, 10L));
        ring.offer(result(FIRST, 2L, 11L));

        ring.clear();

        // The lifecycle fence discards the ring. Those frames belong to an incarnation that has
        // ended, so counting them as drops would report a starving bridge that is merely fenced.
        assertEquals(PhysicsDrainSummary.EMPTY, drain(ring));
        assertEquals(List.of(), drainedTickIndexes());
    }

    @Test
    @DisplayName("the ring keeps working after it has overflowed and been drained")
    void ringRecoversAfterOverflow() {
        PhysicsResultRing ring = new PhysicsResultRing(2);
        for (long index = 0; index < 10; index++) {
            ring.offer(result(FIRST, index + 1, 200L + index));
        }
        assertEquals(new PhysicsDrainSummary(2, 8), drain(ring));
        assertEquals(List.of(208L, 209L), drainedTickIndexes());

        drained.clear();
        ring.offer(result(FIRST, 11L, 300L));
        assertEquals(new PhysicsDrainSummary(1, 0), drain(ring));
        assertEquals(List.of(300L), drainedTickIndexes());
    }
}
