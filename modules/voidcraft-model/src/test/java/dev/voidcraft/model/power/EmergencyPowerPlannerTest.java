package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class EmergencyPowerPlannerTest {

    private static final ShipKey SHIP = new ShipKey(1L);
    private static final PowerNetworkId A = new PowerNetworkId(1L);
    private static final PowerNetworkId B = new PowerNetworkId(2L);
    private static final PowerNetworkId C = new PowerNetworkId(3L);
    private static final PowerNodeId LOAD = new PowerNodeId(100L);
    private static final PowerNodeId SAFETY = new PowerNodeId(101L);
    private static final PowerNodeId FIRST = new PowerNodeId(10L);
    private static final PowerNodeId SECOND = new PowerNodeId(20L);

    @Test
    void choosesOneUsefulTieInsteadOfClosingAll() {
        var before = allocation(0, 5);
        var decision = EmergencyPowerPlanner.plan(before, List.of(
                new EmergencyPowerPlanner.Tie(SECOND, B, C),
                new EmergencyPowerPlanner.Tie(FIRST, A, B)),
                ids -> Optional.of(allocation(ids.contains(FIRST) ? 10 : 0, 5)), 32);
        assertEquals(List.of(FIRST), decision.breakers());
        assertEquals(2, decision.evaluations());
        assertEquals(7, decision.topologyVersion());
        assertFalse(decision.exhausted());
    }

    @Test
    void traversesAnEmptyIntermediateIsland() {
        var decision = EmergencyPowerPlanner.plan(allocation(0, 5), List.of(
                new EmergencyPowerPlanner.Tie(FIRST, A, B),
                new EmergencyPowerPlanner.Tie(SECOND, B, C)),
                ids -> Optional.of(allocation(ids.size() == 2 ? 10 : 0, 5)), 32);
        assertEquals(List.of(FIRST, SECOND), decision.breakers());
        assertEquals(3, decision.evaluations());
    }

    @Test
    void refusesToSacrificeIndividualCriticalLoads() {
        var decision = EmergencyPowerPlanner.plan(allocation(0, 5),
                List.of(new EmergencyPowerPlanner.Tie(FIRST, A, B)),
                ids -> Optional.of(allocation(10, 4)), 32);
        assertTrue(decision.breakers().isEmpty());
    }

    @Test
    void rejectsUnknownEndpointsAndUnavailableCounterfactuals() {
        var decision = EmergencyPowerPlanner.plan(allocation(0, 5), List.of(
                new EmergencyPowerPlanner.Tie(FIRST, A, new PowerNetworkId(4L)),
                new EmergencyPowerPlanner.Tie(SECOND, A, B)),
                ids -> Optional.empty(), 32);
        assertTrue(decision.breakers().isEmpty());
        assertEquals(1, decision.evaluations());
    }

    @Test
    void reportsExhaustionRatherThanInventingAPath() {
        var decision = EmergencyPowerPlanner.plan(allocation(0, 5), List.of(
                new EmergencyPowerPlanner.Tie(FIRST, A, B),
                new EmergencyPowerPlanner.Tie(SECOND, B, C)),
                ids -> Optional.of(allocation(0, 5)), 1);
        assertTrue(decision.breakers().isEmpty());
        assertTrue(decision.exhausted());
        assertEquals(1, decision.evaluations());
    }

    private static PowerAllocationView allocation(int load, int safety) {
        return new PowerAllocationView(SHIP, 7, PowerDegradeReason.NONE,
                Map.of(A, flow(A), B, flow(B), C, flow(C)),
                Map.of(LOAD, share(10, load, PowerPriority.HIGH),
                        SAFETY, share(5, safety, PowerPriority.CRITICAL)),
                Map.of(), Map.of(), 0);
    }

    private static PowerNetworkFlow flow(PowerNetworkId network) {
        return new PowerNetworkFlow(network, 0, 0, 0, 0, 0, 0);
    }

    private static PowerConsumerShare share(int demand, int served, PowerPriority priority) {
        return new PowerConsumerShare(demand, served, priority,
                served == demand ? PowerShedReason.NONE : PowerShedReason.PRIORITY);
    }
}
