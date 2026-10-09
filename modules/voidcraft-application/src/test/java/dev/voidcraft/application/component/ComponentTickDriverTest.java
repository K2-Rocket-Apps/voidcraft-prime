package dev.voidcraft.application.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ComponentTickDriverTest {

    @Test
    void publishedTopologyIsRetiredBeforeLaterDamageNeedsAnExactRegion() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        IncrementalComponentDiscovery discovery = new IncrementalComponentDiscovery(
                new ComponentRegistry(new ComponentTypeCatalog()),
                new ComponentDiscoveryCatalog(), world.blocks(), world.lifecycle());
        ComponentTickDriver driver = new ComponentTickDriver(discovery, 8_192, 512);
        BoundedInvalidationQueue outbox = discovery.invalidations();
        driver.acknowledgePublishedInvalidations();
        for (int index = 0; index < outbox.capacity(); index++) {
            assertEquals(BoundedInvalidationQueue.OfferResult.ADDED,
                    outbox.offerRegion(new TopologyInvalidation(
                            ship,
                            Optional.of(BlockRegion.of(new BlockCell(index * 10, 8, 0))),
                            Optional.empty(),
                            false,
                            InvalidationSource.COMMITTED_BLOCK_MUTATION,
                            index + 1L,
                            Set.of(InvalidationTopic.DAMAGE_TOPOLOGY),
                            world.tick(),
                            OptionalLong.empty(),
                            1L)));
        }
        BlockRegion nextHit = BlockRegion.of(new BlockCell(1_000, 8, 0));
        assertFalse(outbox.canReserveRegion(ship, nextHit, Map.of()));

        assertEquals(outbox.capacity(), driver.acknowledgePublishedInvalidations());
        assertTrue(outbox.canReserveRegion(ship, nextHit, Map.of()));
        assertEquals(0, driver.acknowledgePublishedInvalidations());
    }
}
