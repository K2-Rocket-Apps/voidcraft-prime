package dev.voidcraft.adapter.engine.client.draw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.hull.ShipId;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HullStepGateTest {
    private static final ShipId A = new ShipId(1, 20);
    private static final ShipId B = new ShipId(1, 21);
    private static final HullMeshPlan HIT = new HullMeshPlan(A, Set.of(7), Set.of(9));
    private static final HullMeshPlan OTHER = new HullMeshPlan(B, Set.of(7), Set.of());
    private final HullStepGate gate = new HullStepGate();

    @Test
    void twoShipsAtTheSameAddressAndOneRemovalAllChangeInOneFrame() {
        var orders = gate.begin(11, List.of(HIT, OTHER), 100);
        assertEquals(2, orders.size());
        assertTrue(gate.ready(orders.get(1)));
        assertTrue(gate.frame(90_000_100).isEmpty());
        assertEquals(-1, gate.drawnStep());
        assertTrue(gate.ready(orders.get(0)));
        var frame = gate.frame(91_000_100).orElseThrow();
        assertEquals(Set.copyOf(orders), frame.install());
        assertEquals(Set.of(new HullStepGate.Section(A, 9)), frame.hide());
        assertFalse(frame.missed());
        assertEquals(11, gate.drawnStep());
        assertTrue(gate.frame(92_000_100).isEmpty());
        assertEquals(0, gate.misses());
    }

    @Test
    void oneHundredMillisecondsOpensTheGateOnceAndALateMeshFillsTheHole() {
        var order = gate.begin(18, List.of(HIT), 123).get(0);
        assertTrue(gate.frame(100_000_122).isEmpty());
        var deadline = gate.frame(100_000_123).orElseThrow();
        assertEquals(18, deadline.step());
        assertTrue(deadline.missed());
        assertTrue(deadline.install().isEmpty());
        assertEquals(Set.of(order.section(), new HullStepGate.Section(A, 9)), deadline.hide());
        assertTrue(gate.frame(110_000_123).isEmpty());
        assertTrue(gate.ready(order));
        assertFalse(gate.ready(order));
        var recovered = gate.frame(120_000_123).orElseThrow();
        assertEquals(18, recovered.step());
        assertFalse(recovered.missed());
        assertEquals(Set.of(order), recovered.install());
        assertTrue(recovered.hide().isEmpty());
        assertEquals(1, gate.misses());
    }

    @Test
    void anOldJobCannotOverwriteASecondHitOrResurrectARemovedSection() {
        var old = gate.begin(1, List.of(HIT, OTHER), 0);
        gate.frame(100_000_000).orElseThrow();
        var gone = new HullMeshPlan(B, Set.of(), Set.of(7));
        var next = gate.begin(2, List.of(HIT, gone), 101_000_000);
        assertEquals(1, next.size());
        old.forEach(ticket -> assertFalse(gate.ready(ticket)));
        assertTrue(gate.ready(next.get(0)));
        var frame = gate.frame(102_000_000).orElseThrow();
        assertEquals(Set.copyOf(next), frame.install());
        assertTrue(frame.hide().contains(new HullStepGate.Section(B, 7)));
    }

    @Test
    void aMissingMeshDoesNotHoldBackAnUnrelatedLaterStep() {
        var late = gate.begin(1, List.of(HIT), 0).get(0);
        gate.frame(100_000_000).orElseThrow();
        gate.begin(2, List.of(), 101_000_000);
        assertEquals(2, gate.frame(101_000_000).orElseThrow().step());
        assertTrue(gate.ready(late));
        var resumed = gate.frame(102_000_000).orElseThrow();
        assertEquals(2, resumed.step());
        assertEquals(Set.of(late), resumed.install());
        assertEquals(1, gate.misses());
    }

    @Test
    void equalStepNumbersFromAnotherConnectionCannotFulfilAnOrder() {
        var other = new HullStepGate();
        var right = gate.begin(40, List.of(HIT), 0).get(0);
        var foreign = other.begin(40, List.of(HIT), 0).get(0);
        assertFalse(gate.ready(foreign));
        assertTrue(gate.ready(right));
        assertFalse(gate.ready(right));
    }

    @Test
    void aSecondStepCannotDisplaceAWaitingGroupOrMoveBackward() {
        gate.begin(4, List.of(HIT), 5);
        assertThrows(IllegalStateException.class, () -> gate.begin(5, List.of(), 6));
        gate.frame(110_000_000).orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> gate.begin(4, List.of(), 110_000_001));
        assertThrows(IllegalArgumentException.class, () -> gate.begin(1, List.of(), 110_000_001));
    }
}
