package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BoundedInvalidationQueueTest {

    @Test
    void sameShipOverloadCollapsesToWholeShipWithoutLosingCauseCount() {
        BoundedInvalidationQueue queue = new BoundedInvalidationQueue(2);
        ShipKey ship = new ShipKey(1L);

        assertEquals(BoundedInvalidationQueue.OfferResult.ADDED, queue.offer(event(ship, 0, 1L)));
        assertEquals(BoundedInvalidationQueue.OfferResult.ADDED, queue.offer(event(ship, 100, 2L)));
        assertEquals(
                BoundedInvalidationQueue.OfferResult.COALESCED_TO_WHOLE_SHIP,
                queue.offer(event(ship, 200, 3L)));

        assertEquals(1, queue.size());
        TopologyInvalidation collapsed = queue.poll().orElseThrow();
        assertTrue(collapsed.wholeShip());
        assertFalse(collapsed.region().isPresent());
        assertEquals(3L, collapsed.causeCount());
        assertEquals(3L, collapsed.version());
        assertEquals(InvalidationSource.COALESCED, collapsed.source());
    }

    @Test
    void aNewShipBeyondConfiguredAdmissionIsRejectedExplicitly() {
        BoundedInvalidationQueue queue = new BoundedInvalidationQueue(1);
        assertEquals(
                BoundedInvalidationQueue.OfferResult.ADDED,
                queue.offer(event(new ShipKey(1L), 0, 1L)));
        assertEquals(
                BoundedInvalidationQueue.OfferResult.REJECTED,
                queue.offer(event(new ShipKey(2L), 0, 1L)));
        assertEquals(1, queue.size());
    }

    @Test
    void distantRegionsForOneRelocatedComponentRemainSeparateWithoutOverflow() {
        BoundedInvalidationQueue queue = new BoundedInvalidationQueue(2);
        ShipKey ship = new ShipKey(1L);
        ComponentKey component = new ComponentKey(1L);
        TopologyInvalidation minimum = event(
                ship,
                BlockRegion.of(new BlockCell(
                        Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE)),
                component,
                1L);
        TopologyInvalidation maximum = event(
                ship,
                BlockRegion.of(new BlockCell(
                        Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE)),
                component,
                2L);

        assertEquals(BoundedInvalidationQueue.OfferResult.ADDED, queue.offer(minimum));
        assertEquals(BoundedInvalidationQueue.OfferResult.ADDED, queue.offer(maximum));
        assertEquals(2, queue.size());
        assertEquals(minimum.region(), queue.poll().orElseThrow().region());
        assertEquals(maximum.region(), queue.poll().orElseThrow().region());
    }

    @Test
    void componentSnapshotFiltersBeforeApplyingItsLimit() {
        BoundedInvalidationQueue queue = new BoundedInvalidationQueue(3);
        ShipKey ship = new ShipKey(1L);
        ComponentKey target = new ComponentKey(9L);
        queue.offer(event(ship, 0, 1L));
        queue.offer(event(ship, 100, 2L));
        TopologyInvalidation relevant = event(
                ship, BlockRegion.of(new BlockCell(200, 0, 0)), target, 3L);
        queue.offer(relevant);

        assertEquals(
                List.of(relevant),
                queue.snapshotMatching(ship, target, new BlockCell(200, 0, 0), 1));
    }

    private static TopologyInvalidation event(ShipKey ship, int x, long version) {
        return new TopologyInvalidation(
                ship,
                Optional.of(BlockRegion.of(new BlockCell(x, 0, 0))),
                Optional.empty(),
                false,
                InvalidationSource.AUTHORED_BLOCK_EDIT,
                version,
                Set.of(InvalidationTopic.COMPONENT_DISCOVERY),
                new TickStamp(version),
                OptionalLong.of(version),
                1L);
    }

    private static TopologyInvalidation event(
            ShipKey ship, BlockRegion region, ComponentKey component, long version) {
        return new TopologyInvalidation(
                ship,
                Optional.of(region),
                Optional.of(component),
                false,
                InvalidationSource.COMPONENT_TRANSITION,
                version,
                Set.of(InvalidationTopic.COMPONENT_INDEX),
                new TickStamp(version),
                OptionalLong.of(version),
                1L);
    }
}
