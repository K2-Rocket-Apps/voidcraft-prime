package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.DragController;

/**
 * The per-ship policy of ADR-0082 and its Amendment 2: below the capital size nothing happens, at it the
 * aerodynamics go off once and for good, and from then on each tick takes at most the budget's worth of the
 * controller's queued block changes. Run against a fake with the pinned controller's shape; the same
 * policy runs against the pinned controller itself in {@link VsCapitalDragRealControllerTest}.
 */
class VsCapitalDragStateTest {

    private static final AABBi CAPITAL = new AABBi(-67, 1, -84, 67, 86, 175);
    private static final AABBi ENDEAVOUR = new AABBi(-14, 0, -2, 13, 10, 46);
    private static final List<String> THREE_SWITCHES = List.of("disableDrag", "disableLift", "disableRotDrag");

    private static java.util.function.Supplier<DragController> mustNotBeAsked() {
        return () -> {
            throw new AssertionError("the controller was asked for when it was not needed");
        };
    }

    @Test
    @DisplayName("a hull below the capital size is left alone and her controller is never asked for")
    void aSmallHullIsLeftAlone() {
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);

        assertFalse(state.reconcile(ENDEAVOUR, mustNotBeAsked()));
        assertFalse(state.reconcile(null, mustNotBeAsked()), "a ship with no bound yet is not capital");
        assertFalse(state.disabled());
        assertNull(state.queue());
    }

    @Test
    @DisplayName("a capital hull's aerodynamics go off exactly once, and every later tick only drains")
    void theAerodynamicsGoOffOnce() {
        VsDisabledDragQueueTest.ShapedController controller = new VsDisabledDragQueueTest.ShapedController();
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);

        assertTrue(state.reconcile(CAPITAL, () -> controller), "the call that turns them off says so");
        assertTrue(state.disabled());
        assertEquals(THREE_SWITCHES, controller.calls);

        assertFalse(state.reconcile(CAPITAL, mustNotBeAsked()), "later calls neither report nor ask again");
        assertFalse(state.reconcile(ENDEAVOUR, mustNotBeAsked()), "a capital hull that shrinks stays capital");
        assertEquals(THREE_SWITCHES, controller.calls, "the controller is never switched again");
        assertTrue(state.disabled());
    }

    @Test
    @DisplayName("the pass that turns the aerodynamics off also drains what the controller had already queued")
    void theFirstPassDrains() {
        VsDisabledDragQueueTest.ShapedController controller = new VsDisabledDragQueueTest.ShapedController();
        for (int i = 0; i < 250; i++) {
            controller.blockChanged(i);
        }
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);

        state.reconcile(CAPITAL, () -> controller);
        assertEquals(150, controller.queued(), "one pass takes its budget and no more");
        state.reconcile(CAPITAL, mustNotBeAsked());
        assertEquals(50, controller.queued());
        state.reconcile(CAPITAL, mustNotBeAsked());
        assertEquals(0, controller.queued());
        assertEquals(250, state.queue().removedTotal());
    }

    @Test
    @DisplayName("with the drain switched off the aerodynamics still go off and the queue is left to grow")
    void theDrainCanBeSwitchedOff() {
        VsDisabledDragQueueTest.ShapedController controller = new VsDisabledDragQueueTest.ShapedController();
        VsCapitalDragState state = new VsCapitalDragState("ship#1", false, 100);

        assertTrue(state.reconcile(CAPITAL, () -> controller));
        for (int tick = 0; tick < 50; tick++) {
            for (int i = 0; i < 40; i++) {
                controller.blockChanged(i);
            }
            state.reconcile(CAPITAL, mustNotBeAsked());
        }

        assertEquals(THREE_SWITCHES, controller.calls);
        assertNull(state.queue());
        assertEquals(2_000, controller.queued(), "this is the behaviour before Amendment 2: one entry per change");
    }

    @Test
    @DisplayName("a controller whose queue cannot be found still has its aerodynamics turned off, and nothing throws")
    void aControllerWithoutAQueueStillGoesDragFree() {
        VsDisabledDragQueueTest.AmbiguousController controller = new VsDisabledDragQueueTest.AmbiguousController();
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);

        assertTrue(state.reconcile(CAPITAL, () -> controller));
        assertFalse(state.reconcile(CAPITAL, mustNotBeAsked()));

        assertEquals(THREE_SWITCHES, controller.calls);
        assertNotNull(state.queue());
        assertFalse(state.queue().available());
    }

    @Test
    @DisplayName("repeated damage and repair keep the queue at one tick's changes, not the life of the ship")
    void repeatedDamageAndRepairStayBounded() {
        VsDisabledDragQueueTest.ShapedController controller = new VsDisabledDragQueueTest.ShapedController();
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, VsDisabledDragQueue.DRAIN_BUDGET);
        state.reconcile(CAPITAL, () -> controller);
        int blocksPerCycle = 5_000;
        int largestQueue = 0;

        for (int cycle = 0; cycle < 400; cycle++) {
            for (int phase = 0; phase < 2; phase++) {
                for (int i = 0; i < blocksPerCycle; i++) {
                    controller.blockChanged(i);
                }
                largestQueue = Math.max(largestQueue, controller.queued());
                state.reconcile(CAPITAL, mustNotBeAsked());
                assertEquals(0, controller.queued(), "cycle " + cycle + " phase " + phase + " left events behind");
            }
        }

        assertEquals(blocksPerCycle, largestQueue, "the queue never held more than one tick's block changes");
        assertEquals(400L * 2 * blocksPerCycle, state.queue().removedTotal());
    }
}
