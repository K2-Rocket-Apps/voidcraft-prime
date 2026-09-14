package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #33 criterion 4: a rated cut link carries its rating and no more.
 *
 * <p>Every case here is the allocator alone, against a published view that already names its
 * segments and rated links — the decomposition that produces one is
 * {@code MeteredLinkDecompositionTest}'s subject, and the whole chain from a real cut conduit to a
 * throttled consumer is {@code RepairRestorationIntegrationTest}'s.
 *
 * <p>The control case matters as much as the throttling ones: the same fixture with the rating
 * unpublished must serve everything, or these would be asserting a fixture rather than a limit.
 */
class PowerLinkLimitedAllocationTest {

    private static final ShipKey SHIP = new ShipKey(7L);
    private static final PowerNetworkId NET = new PowerNetworkId(1L);
    private static final PowerSegmentId NEAR = new PowerSegmentId(1L);
    private static final PowerSegmentId FAR = new PowerSegmentId(2L);
    private static final PowerEdgeId CABLE = new PowerEdgeId(41L);

    private static final PowerNodeId GENERATOR = new PowerNodeId(1L);
    private static final PowerNodeId NEAR_CONDUIT = new PowerNodeId(2L);
    private static final PowerNodeId FAR_CONDUIT = new PowerNodeId(3L);
    private static final PowerNodeId FAR_CONSUMER = new PowerNodeId(4L);

    @Test
    @DisplayName("a consumer behind a link rated 4 receives 4 of the 8 watts it asked for")
    void aRatedCutLinkCarriesOnlyItsRating() {
        PowerAllocationView view = PowerAllocator.allocate(
                acrossACable(4, 64, 8), Map.of(), Map.of(), Map.of(), List.of());

        assertTrue(view.conserves());
        assertEquals(4, view.consumers().get(FAR_CONSUMER).served());
        assertEquals(8, view.consumers().get(FAR_CONSUMER).demand());
        assertEquals(PowerShedReason.LINK_LIMITED, view.consumers().get(FAR_CONSUMER).reason());
        PowerNetworkFlow flow = view.flow(NET).orElseThrow();
        assertEquals(64, flow.generation());
        assertEquals(4, flow.consumption());
        assertEquals(60, flow.unused(), "generation it cannot reach is unused, not consumed");
    }

    @Test
    @DisplayName("the same fixture with no rated link published serves the whole demand")
    void anUnratedNetworkIsUnchanged() {
        PowerPublishedView limited = acrossACable(4, 64, 8);
        PowerPublishedView unlimited = new PowerPublishedView(
                limited.ship(),
                limited.topologyVersion(),
                true,
                false,
                limited.networkOf(),
                limited.members(),
                limited.aggregates(),
                limited.isolated(),
                limited.contributions());

        PowerAllocationView view = PowerAllocator.allocate(
                unlimited, Map.of(), Map.of(), Map.of(), List.of());

        assertEquals(8, view.consumers().get(FAR_CONSUMER).served());
        assertEquals(PowerShedReason.NONE, view.consumers().get(FAR_CONSUMER).reason());
        assertTrue(view.linkLoads().isEmpty(), "no rated link means nothing to report");
    }

    @Test
    @DisplayName("the link reports what it was asked for, what it carried, and that it overloaded")
    void overloadIsReportedFromTheCommittedAllocation() {
        PowerAllocationView view = PowerAllocator.allocate(
                acrossACable(4, 64, 8), Map.of(), Map.of(), Map.of(), List.of());

        PowerLinkLoad load = view.linkLoads().get(CABLE);
        assertEquals(4, load.capacity());
        assertEquals(4, load.flowWatts());
        assertEquals(8, load.requiredWatts());
        assertEquals(4, load.throttledWatts());
        assertTrue(load.overloaded());
        assertTrue(load.saturated());
        assertEquals(List.of(load), view.overloadedLinks());
        assertTrue(load.touches(new BlockCell(1, 0, 0)), "either endpoint cell identifies it");
        assertTrue(load.touches(new BlockCell(3, 0, 0)));
        assertFalse(load.touches(new BlockCell(9, 0, 0)));
    }

    @Test
    @DisplayName("a link carrying exactly its rating is saturated but not overloaded")
    void aLinkThatKeepsUpIsNotOverloaded() {
        PowerAllocationView view = PowerAllocator.allocate(
                acrossACable(4, 64, 4), Map.of(), Map.of(), Map.of(), List.of());

        PowerLinkLoad load = view.linkLoads().get(CABLE);
        assertEquals(4, load.flowWatts());
        assertEquals(4, load.requiredWatts());
        assertTrue(load.saturated());
        assertFalse(load.overloaded());
        assertEquals(0, load.throttledWatts());
        assertEquals(List.of(), view.overloadedLinks());
        assertEquals(PowerShedReason.NONE, view.consumers().get(FAR_CONSUMER).reason());
    }

    @Test
    @DisplayName("running out of watts behind an open link is priority shedding, not a link limit")
    void anExhaustedSupplyIsNotALinkLimit() {
        PowerAllocationView view = PowerAllocator.allocate(
                acrossACable(4, 2, 8), Map.of(), Map.of(), Map.of(), List.of());

        assertEquals(2, view.consumers().get(FAR_CONSUMER).served());
        assertEquals(PowerShedReason.PRIORITY, view.consumers().get(FAR_CONSUMER).reason(),
                "the cable had room left; the plant did not");
        assertFalse(view.linkLoads().get(CABLE).saturated());
    }

    @Test
    @DisplayName("two rated links in series are limited by the smaller of them")
    void seriesLinksAreLimitedByTheSmaller() {
        PowerSegmentId middle = new PowerSegmentId(3L);
        PowerEdgeId second = new PowerEdgeId(42L);
        PowerNodeId midConduit = new PowerNodeId(5L);
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        contributions.put(GENERATOR, contrib(PowerNodeRole.GENERATOR, 64, 0));
        contributions.put(NEAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 1));
        contributions.put(midConduit, contrib(PowerNodeRole.CONDUIT, 0, 2));
        contributions.put(FAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 3));
        contributions.put(FAR_CONSUMER, contrib(PowerNodeRole.CONSUMER, 8, 4));
        Map<PowerNodeId, PowerSegmentId> segments = new LinkedHashMap<>();
        segments.put(GENERATOR, NEAR);
        segments.put(NEAR_CONDUIT, NEAR);
        segments.put(midConduit, middle);
        segments.put(FAR_CONDUIT, FAR);
        segments.put(FAR_CONSUMER, FAR);
        PowerDeliveryLimits limits = new PowerDeliveryLimits(
                segments,
                List.of(
                        new PowerCutLink(CABLE, NEAR_CONDUIT, midConduit, NEAR, middle, 4),
                        new PowerCutLink(second, midConduit, FAR_CONDUIT, middle, FAR, 2)));

        PowerAllocationView view = PowerAllocator.allocate(
                published(contributions, List.copyOf(contributions.keySet()), limits),
                Map.of(),
                Map.of(),
                Map.of(),
                List.of());

        assertTrue(view.conserves());
        assertEquals(2, view.consumers().get(FAR_CONSUMER).served());
        assertEquals(2, view.linkLoads().get(CABLE).flowWatts(),
                "the fat link only carries what the thin one downstream can take");
        assertEquals(2, view.linkLoads().get(second).flowWatts());
        assertTrue(view.linkLoads().get(second).overloaded());
    }

    @Test
    @DisplayName("priority decides who gets the watts a cable can carry")
    void priorityDecidesWhoGetsTheCableWatts() {
        PowerNodeId low = new PowerNodeId(6L);
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        contributions.put(GENERATOR, contrib(PowerNodeRole.GENERATOR, 64, 0));
        contributions.put(NEAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 1));
        contributions.put(FAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 3));
        contributions.put(FAR_CONSUMER, contrib(PowerNodeRole.CONSUMER, 4, 4));
        contributions.put(low, contrib(PowerNodeRole.CONSUMER, 4, 5));
        Map<PowerNodeId, PowerSegmentId> segments = new LinkedHashMap<>();
        segments.put(GENERATOR, NEAR);
        segments.put(NEAR_CONDUIT, NEAR);
        segments.put(FAR_CONDUIT, FAR);
        segments.put(FAR_CONSUMER, FAR);
        segments.put(low, FAR);
        PowerDeliveryLimits limits = new PowerDeliveryLimits(
                segments,
                List.of(new PowerCutLink(CABLE, NEAR_CONDUIT, FAR_CONDUIT, NEAR, FAR, 4)));

        PowerAllocationView view = PowerAllocator.allocate(
                published(contributions, List.copyOf(contributions.keySet()), limits),
                Map.of(),
                Map.of(FAR_CONSUMER, PowerPriority.CRITICAL, low, PowerPriority.LOW),
                Map.of(),
                List.of());

        assertEquals(4, view.consumers().get(FAR_CONSUMER).served());
        assertEquals(0, view.consumers().get(low).served());
        assertEquals(PowerShedReason.LINK_LIMITED, view.consumers().get(low).reason());
        assertEquals(8, view.linkLoads().get(CABLE).requiredWatts());
    }

    @Test
    @DisplayName("a load on the supply side of the cable is untouched by its rating")
    void theSupplySideIsUnaffected() {
        PowerNodeId nearConsumer = new PowerNodeId(7L);
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        contributions.put(GENERATOR, contrib(PowerNodeRole.GENERATOR, 64, 0));
        contributions.put(NEAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 1));
        contributions.put(nearConsumer, contrib(PowerNodeRole.CONSUMER, 32, 6));
        contributions.put(FAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 3));
        contributions.put(FAR_CONSUMER, contrib(PowerNodeRole.CONSUMER, 8, 4));
        Map<PowerNodeId, PowerSegmentId> segments = new LinkedHashMap<>();
        segments.put(GENERATOR, NEAR);
        segments.put(NEAR_CONDUIT, NEAR);
        segments.put(nearConsumer, NEAR);
        segments.put(FAR_CONDUIT, FAR);
        segments.put(FAR_CONSUMER, FAR);
        PowerDeliveryLimits limits = new PowerDeliveryLimits(
                segments,
                List.of(new PowerCutLink(CABLE, NEAR_CONDUIT, FAR_CONDUIT, NEAR, FAR, 4)));

        PowerAllocationView view = PowerAllocator.allocate(
                published(contributions, List.copyOf(contributions.keySet()), limits),
                Map.of(),
                Map.of(),
                Map.of(),
                List.of());

        assertEquals(32, view.consumers().get(nearConsumer).served());
        assertEquals(4, view.consumers().get(FAR_CONSUMER).served());
        assertEquals(36, view.flow(NET).orElseThrow().consumption());
    }

    @Test
    @DisplayName("storage behind a cable charges no faster than the cable carries")
    void storageBehindACableChargesAtTheCableRate() {
        PowerNodeId battery = new PowerNodeId(8L);
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        contributions.put(GENERATOR, contrib(PowerNodeRole.GENERATOR, 64, 0));
        contributions.put(NEAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 1));
        contributions.put(FAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 3));
        contributions.put(battery, contrib(PowerNodeRole.STORAGE, 32, 4));
        Map<PowerNodeId, PowerSegmentId> segments = new LinkedHashMap<>();
        segments.put(GENERATOR, NEAR);
        segments.put(NEAR_CONDUIT, NEAR);
        segments.put(FAR_CONDUIT, FAR);
        segments.put(battery, FAR);
        PowerDeliveryLimits limits = new PowerDeliveryLimits(
                segments,
                List.of(new PowerCutLink(CABLE, NEAR_CONDUIT, FAR_CONDUIT, NEAR, FAR, 4)));

        PowerAllocationView view = PowerAllocator.allocate(
                published(contributions, List.copyOf(contributions.keySet()), limits),
                Map.of(battery, 0),
                Map.of(),
                Map.of(),
                List.of());

        assertTrue(view.conserves());
        assertEquals(4, view.flow(NET).orElseThrow().storageCharge());
        assertEquals(4, view.stored(battery).orElseThrow());
        assertEquals(60, view.flow(NET).orElseThrow().unused());
    }

    @Test
    @DisplayName("storage on the far side serves its own side without crossing the cable")
    void storageServesItsOwnSideFirst() {
        PowerNodeId battery = new PowerNodeId(8L);
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        contributions.put(GENERATOR, contrib(PowerNodeRole.GENERATOR, 0, 0));
        contributions.put(NEAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 1));
        contributions.put(FAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 3));
        contributions.put(battery, contrib(PowerNodeRole.STORAGE, 32, 4));
        contributions.put(FAR_CONSUMER, contrib(PowerNodeRole.CONSUMER, 12, 5));
        Map<PowerNodeId, PowerSegmentId> segments = new LinkedHashMap<>();
        segments.put(GENERATOR, NEAR);
        segments.put(NEAR_CONDUIT, NEAR);
        segments.put(FAR_CONDUIT, FAR);
        segments.put(battery, FAR);
        segments.put(FAR_CONSUMER, FAR);
        PowerDeliveryLimits limits = new PowerDeliveryLimits(
                segments,
                List.of(new PowerCutLink(CABLE, NEAR_CONDUIT, FAR_CONDUIT, NEAR, FAR, 4)));

        PowerAllocationView view = PowerAllocator.allocate(
                published(contributions, List.copyOf(contributions.keySet()), limits),
                Map.of(battery, 12),
                Map.of(),
                Map.of(),
                List.of());

        assertTrue(view.conserves());
        assertEquals(12, view.consumers().get(FAR_CONSUMER).served());
        assertEquals(12, view.flow(NET).orElseThrow().storageDischarge());
        assertEquals(0, view.linkLoads().get(CABLE).flowWatts(),
                "nothing had to cross the cable, so nothing did");
        assertEquals(0, view.linkLoads().get(CABLE).requiredWatts());
    }

    @Test
    @DisplayName("an attached actuator behind a cable is limited by the cable too")
    void attachedLoadsAreLimitedToo() {
        ComponentKey thruster = new ComponentKey(21L);
        PowerAttachedLoad load =
                new PowerAttachedLoad(thruster, new BlockCell(3, 1, 0), 8, PowerPriority.HIGH);

        PowerAllocationView view = PowerAllocator.allocate(
                acrossACable(4, 64, 0), Map.of(), Map.of(), Map.of(), List.of(load));

        assertTrue(view.conserves());
        assertEquals(4, view.attached().get(thruster).served());
        assertEquals(0.5, view.attachedFraction(thruster).orElseThrow());
        assertEquals(PowerShedReason.LINK_LIMITED, view.attached().get(thruster).reason());
    }

    @Test
    @DisplayName("randomized segmented fixtures conserve and replay bit-identically")
    void randomizedSegmentedFixturesConserveAndRepeat() {
        Random random = new Random(33L);
        for (int i = 0; i < 250; i++) {
            int rating = 1 + random.nextInt(15);
            int generation = random.nextInt(48);
            int demand = random.nextInt(24);
            int storageCap = random.nextInt(16);
            int stored = storageCap == 0 ? 0 : random.nextInt(storageCap + 1);
            PowerNodeId battery = new PowerNodeId(9L);
            Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
            contributions.put(GENERATOR, contrib(PowerNodeRole.GENERATOR, generation, 0));
            contributions.put(NEAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 1));
            contributions.put(FAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 3));
            contributions.put(FAR_CONSUMER, contrib(PowerNodeRole.CONSUMER, demand, 4));
            Map<PowerNodeId, PowerSegmentId> segments = new LinkedHashMap<>();
            segments.put(GENERATOR, NEAR);
            segments.put(NEAR_CONDUIT, NEAR);
            segments.put(FAR_CONDUIT, FAR);
            segments.put(FAR_CONSUMER, FAR);
            Map<PowerNodeId, Integer> storedMap = new LinkedHashMap<>();
            if (storageCap > 0) {
                contributions.put(battery, contrib(PowerNodeRole.STORAGE, storageCap, 5));
                segments.put(battery, random.nextBoolean() ? NEAR : FAR);
                storedMap.put(battery, stored);
            }
            PowerDeliveryLimits limits = new PowerDeliveryLimits(
                    segments,
                    List.of(new PowerCutLink(CABLE, NEAR_CONDUIT, FAR_CONDUIT, NEAR, FAR, rating)));
            PowerPublishedView view =
                    published(contributions, List.copyOf(contributions.keySet()), limits);

            PowerAllocationView first =
                    PowerAllocator.allocate(view, storedMap, Map.of(), Map.of(), List.of());
            PowerAllocationView second =
                    PowerAllocator.allocate(view, storedMap, Map.of(), Map.of(), List.of());

            assertTrue(first.conserves(), "iteration " + i + " violated conservation");
            assertEquals(first, second, "iteration " + i + " was not deterministic");
            PowerLinkLoad load = first.linkLoads().get(CABLE);
            assertTrue(load.flowWatts() <= rating, "iteration " + i + " exceeded the rating");
        }
    }

    private static PowerPublishedView acrossACable(int rating, int generation, int demand) {
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        contributions.put(GENERATOR, contrib(PowerNodeRole.GENERATOR, generation, 0));
        contributions.put(NEAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 1));
        contributions.put(FAR_CONDUIT, contrib(PowerNodeRole.CONDUIT, 0, 3));
        contributions.put(FAR_CONSUMER, contrib(PowerNodeRole.CONSUMER, demand, 4));
        Map<PowerNodeId, PowerSegmentId> segments = new LinkedHashMap<>();
        segments.put(GENERATOR, NEAR);
        segments.put(NEAR_CONDUIT, NEAR);
        segments.put(FAR_CONDUIT, FAR);
        segments.put(FAR_CONSUMER, FAR);
        PowerDeliveryLimits limits = new PowerDeliveryLimits(
                segments,
                List.of(new PowerCutLink(CABLE, NEAR_CONDUIT, FAR_CONDUIT, NEAR, FAR, rating)));
        return published(contributions, List.copyOf(contributions.keySet()), limits);
    }

    private static PowerNodeContribution contrib(PowerNodeRole role, int capacity, int x) {
        return new PowerNodeContribution(role, capacity, new BlockCell(x, 0, 0));
    }

    private static PowerPublishedView published(
            Map<PowerNodeId, PowerNodeContribution> contributions,
            List<PowerNodeId> members,
            PowerDeliveryLimits limits) {
        int generation = 0;
        int storage = 0;
        int demand = 0;
        int conduits = 0;
        Map<PowerNodeId, PowerNetworkId> networkOf = new LinkedHashMap<>();
        for (PowerNodeId id : members) {
            networkOf.put(id, NET);
            PowerNodeContribution contribution = contributions.get(id);
            switch (contribution.role()) {
                case GENERATOR -> generation += contribution.declaredCapacity();
                case STORAGE -> storage += contribution.declaredCapacity();
                case CONSUMER -> demand += contribution.declaredCapacity();
                case CONDUIT -> conduits++;
                default -> {
                }
            }
        }
        return new PowerPublishedView(
                SHIP,
                1L,
                true,
                false,
                networkOf,
                Map.of(NET, new ArrayList<>(members)),
                Map.of(NET, new PowerNetworkAggregates(
                        NET, generation, storage, demand, conduits, 0, members.size())),
                Map.of(),
                contributions,
                limits);
    }
}
