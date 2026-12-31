package dev.voidcraft.adapter.fabric.client.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.power.PowerPanelReport;
import dev.voidcraft.contract.power.PowerPanelReport.Breaker;
import dev.voidcraft.contract.power.PowerPanelReport.Lock;
import dev.voidcraft.contract.power.PowerPanelReport.LockCause;
import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.power.EmergencyPowerMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** An order is sent once, from a live report, for the breaker the report shows; its answer frees the key. */
class PowerPanelOrdersTest {
    private static final BlockCell ONE = new BlockCell(0, 3, -12);
    private static final BlockCell TWO = new BlockCell(4, 3, -12);
    private static final Lock LOCKED = new Lock(true, false, false, 90, 1, LockCause.OUT_OF_THE_FIGHT);

    private static Breaker breaker(int number, BlockCell cell, boolean closed) {
        return new Breaker(number, cell, "", closed, false, true, false, BreakerMover.AS_BUILT);
    }

    private static Optional<PowerPanelReport> report(Lock lock, Breaker... breakers) {
        return Optional.of(new PowerPanelReport(new ShipKey(7), EmergencyPowerMode.AUTO, List.of(breakers), 0, 10, 100,
                20, 0, 0, lock));
    }

    @Test
    void aSecondPressWaitsForTheFirstOnesAnswer() {
        var orders = new PowerPanelOrders();
        var shown = report(Lock.OFF, breaker(1, ONE, true));
        assertEquals(Optional.of(breaker(1, ONE, true)), orders.breaker(shown, false, 1, ONE, 0));
        assertTrue(orders.waiting(1, 10));
        assertEquals(Optional.empty(), orders.breaker(shown, false, 1, ONE, 10), "no second order");
        // The report shows it open: answered, and the key is free again.
        orders.answered(report(Lock.OFF, breaker(1, ONE, false)).orElseThrow());
        assertFalse(orders.waiting(1, 20));
        assertTrue(orders.breaker(report(Lock.OFF, breaker(1, ONE, false)), false, 1, ONE, 20).isPresent());
    }

    @Test
    void anUnansweredOrderIsTakenAsRefusedAfterASecond() {
        var orders = new PowerPanelOrders();
        var shown = report(Lock.OFF, breaker(1, ONE, true));
        orders.breaker(shown, false, 1, ONE, 0);
        orders.answered(shown.orElseThrow());
        assertTrue(orders.waiting(1, PowerPanelOrders.ANSWER_MILLIS - 1), "a report that did not move it");
        assertFalse(orders.waiting(1, PowerPanelOrders.ANSWER_MILLIS));
        assertTrue(orders.breaker(shown, false, 1, ONE, PowerPanelOrders.ANSWER_MILLIS).isPresent());
    }

    @Test
    void nothingIsSentFromAStaleReportOrNone() {
        var orders = new PowerPanelOrders();
        var shown = report(LOCKED, breaker(1, ONE, true));
        assertEquals(Optional.empty(), orders.breaker(shown, true, 1, ONE, 0));
        assertEquals(Optional.empty(), orders.breaker(Optional.empty(), false, 1, ONE, 0));
        assertFalse(orders.lock(shown, true, 0));
        assertFalse(orders.lock(Optional.empty(), false, 0));
        assertFalse(orders.waiting(1, 0), "a refused press leaves nothing waiting");
    }

    @Test
    void aBreakerThatIsGoneOrRenumberedIsNotOrdered() {
        var orders = new PowerPanelOrders();
        // Breaker 1 was lost; the one at TWO is number 1 now. A press on the old breaker 2 finds nothing.
        var after = report(Lock.OFF, breaker(1, TWO, true));
        assertEquals(Optional.empty(), orders.breaker(after, false, 2, TWO, 0), "number 2 is gone");
        assertEquals(Optional.empty(), orders.breaker(after, false, 1, ONE, 0), "number 1 is another breaker");
    }

    @Test
    void anOrderForABreakerThatLeavesTheReportIsDropped() {
        var orders = new PowerPanelOrders();
        orders.breaker(report(Lock.OFF, breaker(1, ONE, true), breaker(2, TWO, true)), false, 2, TWO, 0);
        orders.answered(report(Lock.OFF, breaker(1, ONE, true)).orElseThrow());
        assertFalse(orders.waiting(2, 1));
    }

    @Test
    void theLockOrderIsSentOnceWhileTheLockIsOn() {
        var orders = new PowerPanelOrders();
        assertFalse(orders.lock(report(Lock.OFF), false, 0), "no lock to turn off");
        assertTrue(orders.lock(report(LOCKED), false, 0));
        assertFalse(orders.lock(report(LOCKED), false, 5), "the first is waiting");
        orders.answered(report(new Lock(false, true, false, 0, 0, LockCause.NONE)).orElseThrow());
        assertFalse(orders.lockWaiting(6));
        assertFalse(orders.lock(report(new Lock(true, true, false, 90, 1, LockCause.NO_GENERATION)), false, 7),
                "already ordered off");
    }

    @Test
    void anotherConsolesReportForgetsTheOrders() {
        var orders = new PowerPanelOrders();
        orders.breaker(report(Lock.OFF, breaker(1, ONE, true)), false, 1, ONE, 0);
        orders.lock(report(LOCKED), false, 0);
        orders.clear();
        assertFalse(orders.waiting(1, 1));
        assertFalse(orders.lockWaiting(1));
    }
}
