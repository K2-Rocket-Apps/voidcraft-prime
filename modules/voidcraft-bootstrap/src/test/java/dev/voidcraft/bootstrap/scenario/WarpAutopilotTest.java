package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.WarpAutopilot.News;
import dev.voidcraft.bootstrap.scenario.WarpAutopilot.Order;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** One start of a warp scenario is one jump. */
class WarpAutopilotTest {

    private final WarpAutopilot pilot = new WarpAutopilot();
    private long now;

    /** Every order given while she stays in a state for some ticks. */
    private List<Order> stay(State state, boolean confirmed, int ticks) {
        List<Order> orders = new ArrayList<>();
        for (int i = 0; i < ticks; i++) {
            Order order = pilot.tick(state, confirmed, now++);
            if (order != Order.NONE) {
                orders.add(order);
            }
        }
        return orders;
    }

    @Test
    void sheIsArmedConfirmedAndSentOnceAndThenLeftAlone() {
        assertEquals(List.of(Order.ARM), stay(State.IDLE, false, 1));
        assertEquals(List.of(), stay(State.VALIDATING, false, 5));
        assertEquals(List.of(), stay(State.CHARGING, false, 600));
        assertEquals(List.of(Order.CONFIRM), stay(State.READY, false, 1));
        assertEquals(List.of(Order.ENGAGE), stay(State.READY, true, WarpAutopilot.READY_TICKS));
        assertEquals(List.of(), stay(State.ENGAGING, true, 60));
        assertEquals(List.of(), stay(State.TRANSIT, true, 200));
        assertEquals(List.of(), stay(State.ARRIVING, true, 2));
        assertFalse(pilot.over());
        assertEquals(Order.NONE, pilot.tick(State.COOLDOWN, false, now++));
        assertEquals(News.ARRIVED, pilot.news());
        assertTrue(pilot.over());
        assertEquals(List.of(), stay(State.IDLE, false, 20_000), "she never leaves again by herself");
    }

    @Test
    void aTripThePlayerFliesAfterwardsIsTheirOwn() {
        sheIsArmedConfirmedAndSentOnceAndThenLeftAlone();
        assertEquals(List.of(), stay(State.CHARGING, false, 600));
        assertEquals(List.of(), stay(State.READY, false, 600), "nobody confirms it for them");
        assertEquals(News.NONE, pilot.news());
    }

    @Test
    void aRefusalBeforeSheChargesIsTriedAgainButNotBeforeAnOrdersWait() {
        assertEquals(List.of(Order.ARM), stay(State.IDLE, false, 1));
        // The refused arm's own echo, VALIDATING and then IDLE again two ticks later, used to let the next arm
        // through.
        stay(State.VALIDATING, false, 1);
        assertEquals(List.of(), stay(State.IDLE, false, WarpAutopilot.ORDER_TICKS - 2), "no sooner than its wait");
        assertEquals(List.of(Order.ARM), stay(State.IDLE, false, 1), "a passing refusal only delays her");
    }

    @Test
    void aDriveFlappingIdleAndValidatingIsArmedOnceAnOrdersWait() {
        List<Order> orders = new ArrayList<>();
        for (int i = 0; i < WarpAutopilot.ORDER_TICKS; i++) {
            Order order = pilot.tick(i % 2 == 0 ? State.IDLE : State.VALIDATING, false, now++);
            if (order != Order.NONE) {
                orders.add(order);
            }
        }
        assertEquals(List.of(Order.ARM), orders);
    }

    @Test
    void whileHerChecklistHoldsHerNothingIsOrderedAndSheIsArmedTheTickItClears() {
        for (int i = 0; i < 200; i++) {
            assertEquals(Order.NONE, pilot.tick(State.IDLE, false, true, Refusal.CORE_OFFLINE, now++));
            assertTrue(pilot.holding());
        }
        assertEquals(Refusal.CORE_OFFLINE, pilot.held());
        assertEquals(List.of(Order.ARM), stay(State.IDLE, false, 1), "armed at once when it clears");
        assertFalse(pilot.holding());
        assertFalse(pilot.over());
    }

    @Test
    void aHoldThatNeverClearsIsGivenUpAfterHalfAMinute() {
        long from = now;
        while (!pilot.over() && now - from < 10_000) {
            assertEquals(Order.NONE, pilot.tick(State.IDLE, false, true, Refusal.CORE_OFFLINE, now++));
        }
        assertEquals(News.GAVE_UP, pilot.news());
        assertTrue(pilot.holding());
        assertEquals(WarpAutopilot.HOLD_TICKS + 2, now - from, "half a minute");
        assertEquals(List.of(), stay(State.IDLE, false, 5_000), "and it stays given up");
    }

    @Test
    void aWarpThePlayerCallsOffStaysCalledOff() {
        stay(State.IDLE, false, 1);
        stay(State.CHARGING, false, 100);
        assertEquals(Order.NONE, pilot.tick(State.IDLE, false, now++));
        assertEquals(News.CALLED_OFF, pilot.news());
        assertEquals(List.of(), stay(State.IDLE, false, 5_000));
    }

    @Test
    void aSpinUpCalledOffIsNotAnArrival() {
        stay(State.CHARGING, false, 100);
        stay(State.READY, true, 100);
        stay(State.ENGAGING, true, 20);
        pilot.tick(State.COOLDOWN, false, now++);
        assertEquals(News.CALLED_OFF, pilot.news());
        assertTrue(pilot.over());
    }

    @Test
    void aDriveThatKeepsRefusingIsGivenUpOnAfterBoundedTries() {
        List<Order> orders = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            orders.addAll(stay(State.IDLE, false, WarpAutopilot.ORDER_TICKS));
            if (pilot.news() == News.GAVE_UP) {
                break;
            }
            stay(State.VALIDATING, false, 2);
        }
        assertEquals(WarpAutopilot.MAX_TRIES, orders.size(), orders::toString);
        assertTrue(pilot.over());
        assertEquals(List.of(), stay(State.IDLE, false, 5_000), "and it stays given up");
    }

    @Test
    void anEngageThatIsRefusedIsBoundedToo() {
        stay(State.IDLE, false, 1);
        stay(State.CHARGING, false, 100);
        assertEquals(List.of(Order.CONFIRM), stay(State.READY, false, 1));
        List<Order> engages = stay(State.READY, true, 2_000);
        assertEquals(WarpAutopilot.MAX_TRIES, engages.size(), engages::toString);
        assertTrue(pilot.over());
    }

    @Test
    void aDropOutIsAnArrival() {
        stay(State.CHARGING, false, 100);
        stay(State.READY, true, WarpAutopilot.READY_TICKS + 1);
        stay(State.ENGAGING, true, 20);
        stay(State.TRANSIT, true, 20);
        stay(State.DROPPING_OUT, true, 20);
        stay(State.ARRIVING, true, 2);
        pilot.tick(State.COOLDOWN, false, now++);
        assertEquals(News.ARRIVED, pilot.news());
    }

    @Test
    void aConfirmThatKeepsFallingAwayIsBoundedAndReadyIsToldOnce() {
        // A coil overheating clears her confirmation every tick; each flip used to start the count again.
        stay(State.IDLE, false, 1);
        stay(State.CHARGING, false, 100);
        List<Order> confirms = new ArrayList<>();
        int ready = 0;
        for (int i = 0; i < 3_000 && !pilot.over(); i++) {
            State state = i % 200 < 100 ? State.READY : State.CHARGING;
            Order order = pilot.tick(state, i % 2 == 0, now++);
            if (order == Order.CONFIRM) {
                confirms.add(order);
            }
            if (pilot.news() == News.READY) {
                ready++;
            }
        }
        assertTrue(pilot.over(), "it gives up");
        assertTrue(confirms.size() <= WarpAutopilot.MAX_TRIES, confirms::toString);
        assertEquals(1, ready, "READY is told once a leg");
    }

    @Test
    void theWayIsOrderedByItselfFirstAndThenSheIsArmed() {
        assertEquals(Order.WAY, pilot.tick(State.IDLE, false, false, Refusal.NONE, now++));
        for (int i = 1; i < WarpAutopilot.WAY_TICKS; i++) {
            assertEquals(Order.NONE, pilot.tick(State.IDLE, false, false, Refusal.NONE, now++),
                    "given a moment to show");
        }
        assertEquals(Order.ARM, pilot.tick(State.IDLE, false, true, Refusal.NONE, now++), "armed as soon as it shows");
    }

    @Test
    void aWayThatIsNeverTakenIsTriedABoundedNumberOfTimesAndSheIsNeverArmedTheWrongWay() {
        List<Order> orders = new ArrayList<>();
        for (int i = 0; i < 2_000 && !pilot.over(); i++) {
            Order order = pilot.tick(State.IDLE, false, false, Refusal.NONE, now++);
            if (order != Order.NONE) {
                orders.add(order);
            }
        }
        assertTrue(pilot.over());
        assertEquals(News.GAVE_UP, pilot.news());
        assertEquals(WarpAutopilot.MAX_TRIES, orders.size(), orders::toString);
        assertTrue(orders.stream().allMatch(o -> o == Order.WAY), orders::toString);
    }
}
