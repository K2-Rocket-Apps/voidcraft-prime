package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #17: a generator contributes {@code min(declared, ceiling)} watts, a missing ceiling
 * means declared capacity, and the ADR-0012 conservation identity is unchanged by ceilings.
 */
class PowerGenerationCeilingTest {

    private static final ShipKey SHIP = new ShipKey(1L);
    private static final PowerNetworkId NET = new PowerNetworkId(1L);
    private static final PowerNodeId GENERATOR = new PowerNodeId(1L);
    private static final PowerNodeId CONSUMER = new PowerNodeId(3L);

    @Test
    @DisplayName("a ramped ceiling bounds generation and sheds the un-servable remainder")
    void ceilingBoundsGeneration() {
        PowerPublishedView view = view(64, 40);
        PowerAllocationView allocated = PowerAllocator.allocate(
                view, Map.of(), Map.of(), Map.of(), List.of(), Map.of(GENERATOR, 24));
        assertTrue(allocated.conserves());
        PowerNetworkFlow flow = allocated.flow(NET).orElseThrow();
        assertEquals(24, flow.generation());
        assertEquals(24, flow.consumption());
        assertEquals(24, allocated.consumers().get(CONSUMER).served());
        assertEquals(PowerShedReason.PRIORITY, allocated.consumers().get(CONSUMER).reason());
    }

    @Test
    @DisplayName("a missing ceiling entry means the declared capacity")
    void missingCeilingMeansDeclared() {
        PowerPublishedView view = view(64, 40);
        PowerAllocationView allocated = PowerAllocator.allocate(
                view, Map.of(), Map.of(), Map.of(), List.of(), Map.of());
        assertEquals(64, allocated.flow(NET).orElseThrow().generation());
    }

    @Test
    @DisplayName("a ceiling above declared capacity is clamped to declared and negative to zero")
    void ceilingClampsToDeclaredAndZero() {
        PowerPublishedView view = view(64, 40);
        assertEquals(64, PowerAllocator.allocate(
                view, Map.of(), Map.of(), Map.of(), List.of(), Map.of(GENERATOR, 1_000))
                .flow(NET).orElseThrow().generation());
        assertEquals(0, PowerAllocator.allocate(
                view, Map.of(), Map.of(), Map.of(), List.of(), Map.of(GENERATOR, -5))
                .flow(NET).orElseThrow().generation());
    }

    private static PowerPublishedView view(int generation, int demand) {
        Map<PowerNodeId, PowerNodeContribution> contributions = new LinkedHashMap<>();
        contributions.put(GENERATOR, new PowerNodeContribution(
                PowerNodeRole.GENERATOR, generation, new BlockCell(0, 0, 0)));
        contributions.put(CONSUMER, new PowerNodeContribution(
                PowerNodeRole.CONSUMER, demand, new BlockCell(2, 0, 0)));
        List<PowerNodeId> members = List.of(GENERATOR, CONSUMER);
        return new PowerPublishedView(
                SHIP,
                1L,
                true,
                false,
                Map.of(GENERATOR, NET, CONSUMER, NET),
                Map.of(NET, members),
                Map.of(NET, new PowerNetworkAggregates(NET, generation, 0, demand, 0, 0, 2)),
                Map.of(),
                contributions);
    }
}
