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
 * Issue #16: allocation is a declared-capacity contract that conserves watts, sheds by priority,
 * charges and discharges storage, and degrades rather than inventing a path.
 */
class PowerAllocatorTest {

    private static final ShipKey SHIP = new ShipKey(1L);
    private static final PowerNetworkId NET = new PowerNetworkId(1L);

    @Test
    void aStandardBatteryDrawsAtMost102WattsFromSurplus() {
        Fixture fixture = line(1_024, 102_400, 8);
        var allocation = PowerAllocator.allocate(fixture.published, Map.of(), Map.of(), Map.of(), List.of());
        assertEquals(102, allocation.flow(NET).orElseThrow().storageCharge());
        assertEquals(102, allocation.stored(fixture.storage).orElseThrow());
        assertTrue(allocation.conserves());
    }

    @Test
    void aStandardBatteryDeliversAtMostItsReactorsOutput() {
        Fixture fixture = line(0, 102_400, 2_000);
        var allocation = PowerAllocator.allocate(fixture.published, Map.of(fixture.storage, 102_400),
                Map.of(), Map.of(), List.of());
        assertEquals(1_024, allocation.flow(NET).orElseThrow().storageDischarge());
        assertEquals(101_376, allocation.stored(fixture.storage).orElseThrow());
        assertTrue(allocation.conserves());
    }

    @Test
    void aCriticalLoadCannotSpendTheLifeSupportReserve() {
        Fixture fixture = line(0, 102_400, 32);
        var allocation = PowerAllocator.allocate(fixture.published, Map.of(fixture.storage, 20_490),
                Map.of(fixture.consumer, PowerPriority.CRITICAL), Map.of(), List.of());
        assertEquals(10, allocation.consumers().get(fixture.consumer).served());
        assertEquals(20_480, allocation.stored(fixture.storage).orElseThrow());
        assertTrue(allocation.conserves());
    }

    @Test
    @DisplayName("surplus generation charges storage and unused is the remainder")
    void surplusChargesStorage() {
        Fixture fixture = line(64, 32, 8);
        PowerAllocationView view = PowerAllocator.allocate(
                fixture.published, Map.of(), Map.of(), Map.of(), List.of());
        assertTrue(view.solvable());
        assertTrue(view.conserves());
        PowerNetworkFlow flow = view.flow(NET).orElseThrow();
        assertEquals(64, flow.generation());
        assertEquals(8, flow.consumption());
        assertEquals(32, flow.storageCharge());
        assertEquals(0, flow.storageDischarge());
        assertEquals(24, flow.unused());
        assertEquals(32, view.stored(fixture.storage).orElseThrow());
        assertEquals(8, view.consumers().get(fixture.consumer).served());
        assertEquals(PowerShedReason.NONE, view.consumers().get(fixture.consumer).reason());
    }

    @Test
    @DisplayName("deficit discharges storage after generation is exhausted")
    void deficitDischargesStorage() {
        Fixture fixture = line(10, 32, 24);
        PowerAllocationView view = PowerAllocator.allocate(
                fixture.published, Map.of(fixture.storage, 20), Map.of(), Map.of(), List.of());
        assertTrue(view.conserves());
        PowerNetworkFlow flow = view.flow(NET).orElseThrow();
        assertEquals(10, flow.generation());
        assertEquals(14, flow.storageDischarge());
        assertEquals(24, flow.consumption());
        assertEquals(0, flow.storageCharge());
        assertEquals(0, flow.unused());
        assertEquals(6, view.stored(fixture.storage).orElseThrow());
    }

    @Test
    @DisplayName("lower priority sheds first when supply cannot meet demand")
    void lowerPriorityShedsFirst() {
        PowerNodeId generator = new PowerNodeId(1L);
        PowerNodeId high = new PowerNodeId(2L);
        PowerNodeId low = new PowerNodeId(3L);
        PowerPublishedView published = network(
                Map.of(
                        generator, contrib(PowerNodeRole.GENERATOR, 10, 0),
                        high, contrib(PowerNodeRole.CONSUMER, 8, 1),
                        low, contrib(PowerNodeRole.CONSUMER, 8, 2)),
                List.of(generator, high, low));
        PowerAllocationView view = PowerAllocator.allocate(
                published,
                Map.of(),
                Map.of(high, PowerPriority.HIGH, low, PowerPriority.LOW),
                Map.of(),
                List.of());
        assertTrue(view.conserves());
        assertEquals(8, view.consumers().get(high).served());
        assertEquals(2, view.consumers().get(low).served());
        assertEquals(PowerShedReason.NONE, view.consumers().get(high).reason());
        assertEquals(PowerShedReason.PRIORITY, view.consumers().get(low).reason());
        assertEquals(10, view.flow(NET).orElseThrow().consumption());
    }

    @Test
    @DisplayName("isolated consumers contribute isolated demand and receive nothing")
    void isolatedConsumersAreUnserved() {
        PowerNodeId generator = new PowerNodeId(1L);
        PowerNodeId connected = new PowerNodeId(2L);
        PowerNodeId isolated = new PowerNodeId(3L);
        PowerPublishedView published = new PowerPublishedView(
                SHIP,
                1L,
                true,
                false,
                Map.of(generator, NET, connected, NET),
                Map.of(NET, List.of(generator, connected)),
                Map.of(NET, new PowerNetworkAggregates(NET, 16, 0, 4, 0, 0, 2)),
                Map.of(isolated, PowerIsolationCause.DAMAGED_NODE),
                Map.of(
                        generator, contrib(PowerNodeRole.GENERATOR, 16, 0),
                        connected, contrib(PowerNodeRole.CONSUMER, 4, 1),
                        isolated, contrib(PowerNodeRole.CONSUMER, 8, 5)));
        PowerAllocationView view = PowerAllocator.allocate(
                published, Map.of(), Map.of(), Map.of(), List.of());
        assertTrue(view.conserves());
        assertEquals(4, view.consumers().get(connected).served());
        assertEquals(0, view.consumers().get(isolated).served());
        assertEquals(PowerShedReason.ISOLATED, view.consumers().get(isolated).reason());
        assertEquals(8, view.isolatedDemand());
        assertEquals(0, view.flow(NET).orElseThrow().isolated());
    }

    @Test
    @DisplayName("an exact match leaves storage idle: no charge and no discharge")
    void exactMatchLeavesStorageIdle() {
        Fixture fixture = line(24, 32, 24);
        PowerAllocationView view = PowerAllocator.allocate(
                fixture.published, Map.of(fixture.storage, 10), Map.of(), Map.of(), List.of());
        assertTrue(view.conserves());
        PowerNetworkFlow flow = view.flow(NET).orElseThrow();
        assertEquals(24, flow.generation());
        assertEquals(24, flow.consumption());
        assertEquals(0, flow.storageCharge());
        assertEquals(0, flow.storageDischarge());
        assertEquals(10, view.stored(fixture.storage).orElseThrow());
    }

    @Test
    @DisplayName("an ownership-invalid view degrades: storage frozen, every load isolated")
    void ownershipInvalidViewDegrades() {
        Fixture fixture = line(64, 32, 8);
        PowerPublishedView invalid = new PowerPublishedView(
                fixture.published.ship(),
                fixture.published.topologyVersion(),
                false,
                false,
                fixture.published.networkOf(),
                fixture.published.members(),
                fixture.published.aggregates(),
                fixture.published.isolated(),
                fixture.published.contributions());
        PowerAllocationView view = PowerAllocator.allocate(
                invalid, Map.of(fixture.storage, 12), Map.of(), Map.of(), List.of());
        assertFalse(view.solvable());
        assertEquals(PowerDegradeReason.OWNERSHIP_INVALID, view.degrade());
        assertTrue(view.conserves());
        assertEquals(12, view.stored(fixture.storage).orElseThrow());
        assertEquals(0, view.flow(NET).orElseThrow().generation());
        assertEquals(PowerShedReason.DEGRADED, view.consumers().get(fixture.consumer).reason());
    }

    @Test
    @DisplayName("a dirty view degrades: storage frozen, every load isolated")
    void dirtyViewDegrades() {
        Fixture fixture = line(64, 32, 8);
        PowerPublishedView dirty = new PowerPublishedView(
                fixture.published.ship(),
                fixture.published.topologyVersion(),
                true,
                true,
                fixture.published.networkOf(),
                fixture.published.members(),
                fixture.published.aggregates(),
                fixture.published.isolated(),
                fixture.published.contributions());
        PowerAllocationView view = PowerAllocator.allocate(
                dirty, Map.of(fixture.storage, 12), Map.of(), Map.of(), List.of());
        assertFalse(view.solvable());
        assertEquals(PowerDegradeReason.DIRTY, view.degrade());
        assertTrue(view.conserves());
        assertEquals(12, view.stored(fixture.storage).orElseThrow());
        assertEquals(0, view.flow(NET).orElseThrow().generation());
        assertEquals(8, view.isolatedDemand());
        assertEquals(PowerShedReason.DEGRADED, view.consumers().get(fixture.consumer).reason());
    }

    @Test
    @DisplayName("same-tick extra demand sheds lower priority to cover the spike")
    void transientDemandShedsLowerPriority() {
        PowerNodeId generator = new PowerNodeId(1L);
        PowerNodeId weapons = new PowerNodeId(2L);
        PowerNodeId lights = new PowerNodeId(3L);
        PowerPublishedView published = network(
                Map.of(
                        generator, contrib(PowerNodeRole.GENERATOR, 10, 0),
                        weapons, contrib(PowerNodeRole.CONSUMER, 4, 1),
                        lights, contrib(PowerNodeRole.CONSUMER, 4, 2)),
                List.of(generator, weapons, lights));
        PowerAllocationView view = PowerAllocator.allocate(
                published,
                Map.of(),
                Map.of(weapons, PowerPriority.HIGH, lights, PowerPriority.LOW),
                Map.of(weapons, 8),
                List.of());
        assertTrue(view.conserves());
        assertEquals(12, view.consumers().get(weapons).demand());
        assertEquals(10, view.consumers().get(weapons).served());
        assertEquals(0, view.consumers().get(lights).served());
        assertEquals(PowerShedReason.PRIORITY, view.consumers().get(lights).reason());
    }

    @Test
    @DisplayName("an attached actuator on a face-adjacent cell receives a power fraction")
    void attachedActuatorJoinsByAdjacency() {
        PowerNodeId generator = new PowerNodeId(1L);
        PowerNodeId conduit = new PowerNodeId(2L);
        ComponentKey thruster = new ComponentKey(9L);
        PowerPublishedView published = network(
                Map.of(
                        generator, contrib(PowerNodeRole.GENERATOR, 8, 0),
                        conduit, contrib(PowerNodeRole.CONDUIT, 0, 1)),
                List.of(generator, conduit));
        PowerAttachedLoad load = new PowerAttachedLoad(
                thruster, new BlockCell(2, 0, 0), 8, PowerPriority.HIGH);
        PowerAllocationView view = PowerAllocator.allocate(
                published, Map.of(), Map.of(), Map.of(), List.of(load));
        assertTrue(view.conserves());
        assertEquals(1.0, view.attachedFraction(thruster).orElseThrow());
        assertEquals(8, view.flow(NET).orElseThrow().consumption());
    }

    @Test
    @DisplayName("an attached actuator with no adjacent node is isolated and starved")
    void disconnectedActuatorIsStarved() {
        PowerNodeId generator = new PowerNodeId(1L);
        ComponentKey thruster = new ComponentKey(9L);
        PowerPublishedView published = network(
                Map.of(generator, contrib(PowerNodeRole.GENERATOR, 8, 0)),
                List.of(generator));
        PowerAttachedLoad load = new PowerAttachedLoad(
                thruster, new BlockCell(8, 0, 0), 8, PowerPriority.HIGH);
        PowerAllocationView view = PowerAllocator.allocate(
                published, Map.of(), Map.of(), Map.of(), List.of(load));
        assertEquals(0.0, view.attachedFraction(thruster).orElseThrow());
        assertEquals(PowerShedReason.ISOLATED, view.attached().get(thruster).reason());
        assertEquals(8, view.isolatedDemand());
        assertEquals(8, view.flow(NET).orElseThrow().unused());
    }

    @Test
    @DisplayName("two isolated networks do not share generation or storage")
    void networksDoNotShareSupply() {
        PowerNetworkId left = new PowerNetworkId(1L);
        PowerNetworkId right = new PowerNetworkId(2L);
        PowerNodeId gen = new PowerNodeId(1L);
        PowerNodeId consumer = new PowerNodeId(2L);
        PowerPublishedView published = new PowerPublishedView(
                SHIP,
                1L,
                true,
                false,
                Map.of(gen, left, consumer, right),
                Map.of(left, List.of(gen), right, List.of(consumer)),
                Map.of(
                        left, new PowerNetworkAggregates(left, 64, 0, 0, 0, 0, 1),
                        right, new PowerNetworkAggregates(right, 0, 0, 8, 0, 0, 1)),
                Map.of(),
                Map.of(
                        gen, contrib(PowerNodeRole.GENERATOR, 64, 0),
                        consumer, contrib(PowerNodeRole.CONSUMER, 8, 4)));
        PowerAllocationView view = PowerAllocator.allocate(
                published, Map.of(), Map.of(), Map.of(), List.of());
        assertTrue(view.conserves());
        assertEquals(0, view.consumers().get(consumer).served());
        assertEquals(PowerShedReason.PRIORITY, view.consumers().get(consumer).reason());
        assertEquals(64, view.flow(left).orElseThrow().unused());
        assertEquals(0, view.flow(right).orElseThrow().generation());
    }

    @Test
    @DisplayName("randomized fixtures conserve and are bit-identical on replay")
    void randomizedFixturesConserveAndRepeat() {
        Random random = new Random(16L);
        for (int i = 0; i < 250; i++) {
            int generation = random.nextInt(40);
            int storageCap = random.nextInt(20);
            int stored = storageCap == 0 ? 0 : random.nextInt(storageCap + 1);
            int demandA = random.nextInt(20);
            int demandB = random.nextInt(20);
            PowerNodeId generator = new PowerNodeId(1L);
            PowerNodeId battery = new PowerNodeId(2L);
            PowerNodeId a = new PowerNodeId(3L);
            PowerNodeId b = new PowerNodeId(4L);
            Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
            contributions.put(generator, contrib(PowerNodeRole.GENERATOR, generation, 0));
            List<PowerNodeId> members = new ArrayList<>();
            members.add(generator);
            if (storageCap > 0) {
                contributions.put(battery, contrib(PowerNodeRole.STORAGE, storageCap, 1));
                members.add(battery);
            }
            contributions.put(a, contrib(PowerNodeRole.CONSUMER, demandA, 2));
            contributions.put(b, contrib(PowerNodeRole.CONSUMER, demandB, 3));
            members.add(a);
            members.add(b);
            PowerPublishedView published = network(contributions, members);
            Map<PowerNodeId, Integer> storedMap =
                    storageCap > 0 ? Map.of(battery, stored) : Map.of();
            Map<PowerNodeId, PowerPriority> ranks = Map.of(
                    a, PowerPriority.values()[random.nextInt(PowerPriority.values().length)],
                    b, PowerPriority.values()[random.nextInt(PowerPriority.values().length)]);
            PowerAllocationView first = PowerAllocator.allocate(
                    published, storedMap, ranks, Map.of(), List.of());
            PowerAllocationView second = PowerAllocator.allocate(
                    published, storedMap, ranks, Map.of(), List.of());
            assertTrue(first.conserves(), "iteration " + i + " violated conservation");
            assertEquals(first, second, "iteration " + i + " was not deterministic");
        }
    }

    @Test
    @DisplayName("ADR-0068: an idle actuator on a network with nothing to give is starved, not vacuously fed")
    void idleActuatorOnADeadNetworkIsStarved() {
        PowerNodeId conduit = new PowerNodeId(2L);
        ComponentKey thruster = new ComponentKey(9L);
        // A conduit run whose generator was shot away: a network, but no supply on it.
        PowerPublishedView published = network(
                Map.of(conduit, contrib(PowerNodeRole.CONDUIT, 0, 1)), List.of(conduit));
        PowerAttachedLoad idle = new PowerAttachedLoad(thruster, new BlockCell(2, 0, 0), 0, PowerPriority.HIGH);
        PowerAllocationView view = PowerAllocator.allocate(published, Map.of(), Map.of(), Map.of(), List.of(idle));
        assertEquals(0.0, view.attachedFraction(thruster).orElseThrow(),
                "the thruster reads starved while the stick is centred, as it will when it is pushed");
        assertEquals(PowerShedReason.PRIORITY, view.attached().get(thruster).reason());

        PowerAttachedLoad isolated = new PowerAttachedLoad(thruster, new BlockCell(9, 0, 0), 0, PowerPriority.HIGH);
        PowerAllocationView cut = PowerAllocator.allocate(published, Map.of(), Map.of(), Map.of(), List.of(isolated));
        assertEquals(0.0, cut.attachedFraction(thruster).orElseThrow());
    }

    @Test
    @DisplayName("ADR-0068: an idle actuator on a live network is fed")
    void idleActuatorOnALiveNetworkIsFed() {
        PowerNodeId generator = new PowerNodeId(1L);
        PowerNodeId conduit = new PowerNodeId(2L);
        ComponentKey thruster = new ComponentKey(9L);
        PowerPublishedView published = network(
                Map.of(generator, contrib(PowerNodeRole.GENERATOR, 8, 0), conduit, contrib(PowerNodeRole.CONDUIT, 0,
                        1)),
                List.of(generator, conduit));
        PowerAttachedLoad idle = new PowerAttachedLoad(thruster, new BlockCell(2, 0, 0), 0, PowerPriority.HIGH);
        PowerAllocationView view = PowerAllocator.allocate(published, Map.of(), Map.of(), Map.of(), List.of(idle));
        assertEquals(1.0, view.attachedFraction(thruster).orElseThrow());
        assertEquals(PowerShedReason.NONE, view.attached().get(thruster).reason());
    }

    private static PowerNodeContribution contrib(PowerNodeRole role, int capacity, int x) {
        return new PowerNodeContribution(role, capacity, new BlockCell(x, 0, 0));
    }

    private static PowerPublishedView network(
            Map<PowerNodeId, PowerNodeContribution> contributions, List<PowerNodeId> members) {
        int generation = 0;
        int storage = 0;
        int demand = 0;
        int conduits = 0;
        int breakers = 0;
        Map<PowerNodeId, PowerNetworkId> networkOf = new LinkedHashMap<>();
        for (PowerNodeId id : members) {
            networkOf.put(id, NET);
            PowerNodeContribution contribution = contributions.get(id);
            switch (contribution.role()) {
                case GENERATOR -> generation += contribution.declaredCapacity();
                case STORAGE -> storage += contribution.declaredCapacity();
                case CONSUMER -> demand += contribution.declaredCapacity();
                case CONDUIT -> conduits++;
                case BREAKER -> breakers++;
            }
        }
        return new PowerPublishedView(
                SHIP,
                1L,
                true,
                false,
                networkOf,
                Map.of(NET, List.copyOf(members)),
                Map.of(NET, new PowerNetworkAggregates(
                        NET, generation, storage, demand, conduits, breakers, members.size())),
                Map.of(),
                contributions);
    }

    private static Fixture line(int generation, int storage, int demand) {
        PowerNodeId generator = new PowerNodeId(1L);
        PowerNodeId battery = new PowerNodeId(2L);
        PowerNodeId consumer = new PowerNodeId(3L);
        PowerPublishedView published = network(
                Map.of(
                        generator, contrib(PowerNodeRole.GENERATOR, generation, 0),
                        battery, contrib(PowerNodeRole.STORAGE, storage, 1),
                        consumer, contrib(PowerNodeRole.CONSUMER, demand, 2)),
                List.of(generator, battery, consumer));
        return new Fixture(published, battery, consumer);
    }

    private record Fixture(
            PowerPublishedView published, PowerNodeId storage, PowerNodeId consumer) {
    }
}
