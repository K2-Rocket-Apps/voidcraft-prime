package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static dev.voidcraft.adapter.vs.Firings.at;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.valkyrienskies.core.api.ships.DragController;

/**
 * The per-ship policy of ADR-0082 and its Amendment 2: below the capital size nothing happens, at it the
 * aerodynamics go off, a replaced controller is switched off again, and the controller's queued block changes
 * are taken a bounded pass at a time, never while the engine's own step could still be taking them. Run
 * against fakes with the pinned controller's shape; the same policy runs against the pinned controller itself
 * in {@link VsCapitalDragRealControllerTest}.
 */
class VsCapitalDragStateTest {

    private static final AABBi CAPITAL = new AABBi(-67, 1, -84, 67, 86, 175);
    private static final AABBi ENDEAVOUR = new AABBi(-14, 0, -2, 13, 10, 46);
    private static final List<String> THREE_SWITCHES = List.of("disableDrag", "disableLift", "disableRotDrag");
    private static final long GATE = VsCapitalDragState.PHYSICS_FIRINGS_BEFORE_DRAIN;

    private static Supplier<DragController> mustNotBeAsked() {
        return () -> {
            throw new AssertionError("the controller was asked for when it was not needed");
        };
    }

    private static VsDisabledDragQueueTest.ShapedController shaped(int events) {
        VsDisabledDragQueueTest.ShapedController controller = new VsDisabledDragQueueTest.ShapedController();
        for (int i = 0; i < events; i++) {
            controller.blockChanged(i);
        }
        return controller;
    }

    @Test
    void aKnownConstructionWorkloadProtectsBeforeAnyBoundAndNeverAddsRepeatedCounts() {
        var controller = shaped(5);
        var state = new VsCapitalDragState("known construction", true, 100);
        state.prepare(103_688);
        state.prepare(103_688);
        assertFalse(state.protect(null, mustNotBeAsked(), at(0)), "repeated 100k probe hints do not add up");
        state.prepare(203_415);
        assertTrue(state.protect(null, () -> controller, at(1)), "the planned Bastion is protected before streaming");
        assertEquals(5, controller.queued());
        state.protect(null, () -> controller, at(100));
        assertEquals(5, controller.queued(), "protect-only load/frame callbacks never take the drain's budget");
        state.reconcile(null, () -> null, at(100));
        assertEquals(5, controller.queued(), "an absent current controller is still skipped after the gate opens");
        state.reconcile(null, () -> controller, at(100));
        assertEquals(0, controller.queued());
    }

    @Test
    @DisplayName("a hull below the capital size is left alone and her controller is never asked for")
    void aSmallHullIsLeftAlone() {
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);

        assertFalse(state.reconcile(ENDEAVOUR, mustNotBeAsked(), at(0)));
        assertFalse(state.reconcile(null, mustNotBeAsked(), at(1)), "a ship with no bound yet is not capital");
        assertFalse(state.disabled());
        assertNull(state.queue());
    }

    @Test
    @DisplayName("a capital hull's aerodynamics go off once, and the same controller is not switched again")
    void theAerodynamicsGoOffOnce() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(0);
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);

        assertTrue(state.reconcile(CAPITAL, () -> controller, at(100)), "the call that turns them off says so");
        assertTrue(state.disabled());
        assertEquals(THREE_SWITCHES, controller.calls);

        assertFalse(
                state.reconcile(CAPITAL, () -> controller, at(101)), "a later call with the same controller is quiet");
        assertFalse(state.reconcile(ENDEAVOUR, () -> controller, at(102)), "a capital hull that shrinks stays capital");
        assertFalse(state.reconcile(null, () -> controller, at(103)), "and one with no bound at all");
        assertEquals(THREE_SWITCHES, controller.calls, "the controller is never switched again");
        assertTrue(state.disabled());
    }

    @Test
    @DisplayName("no drain runs until the physics callback has fired enough times since the disable, then each tick"
            + " takes a pass")
    void theGateHoldsTheDrainBack() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(250);
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);

        state.reconcile(CAPITAL, () -> controller, at(10));
        for (long firings = 10; firings < 10 + GATE; firings++) {
            state.reconcile(CAPITAL, () -> controller, at(firings));
            assertEquals(250, controller.queued(), "the gate is shut " + (firings - 10) + " firings after the disable");
        }
        state.reconcile(CAPITAL, () -> controller, at(10 + GATE));
        assertEquals(150, controller.queued(), "the gate opens at " + GATE + " firings; a pass takes its budget");
        state.reconcile(CAPITAL, () -> controller, at(10 + GATE + 1));
        assertEquals(50, controller.queued());
        state.reconcile(CAPITAL, () -> controller, at(10 + GATE + 2));
        assertEquals(0, controller.queued());
        assertEquals(250, state.queue().removedTotal());
    }

    @Test
    @DisplayName("the gate is at least two physics firings: one is the engine's step returning, the rest is margin")
    void theGateIsAtLeastTwoFirings() {
        assertTrue(GATE >= 2, "one firing after the disable is the minimum that proves the step in flight returned;"
                + " the second covers a second physics level and the opposite order of callback and listeners");
    }

    @Test
    @DisplayName("the gate is counted from after the switches are thrown, not from a reading taken before them")
    void theGateCountsFromAfterTheSwitchOff() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(10);
        AtomicLong firings = new AtomicLong(100);
        // The physics callback fires three times while the controller is being switched off: the step that was
        // in flight began before those firings, so a baseline read before the switches would trust them.
        controller.whileSwitchingOff = () -> firings.addAndGet(3);
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);

        state.reconcile(CAPITAL, () -> controller, firings::get);
        assertEquals(103, firings.get());
        firings.set(103 + GATE - 1);
        state.reconcile(CAPITAL, () -> controller, firings::get);
        assertEquals(10, controller.queued(), "firings that landed during the switch-off do not count toward the gate");
        firings.set(103 + GATE);
        state.reconcile(CAPITAL, () -> controller, firings::get);
        assertEquals(0, controller.queued());
    }

    @Test
    @DisplayName("the engine's own step, between isEmpty() and poll() of the last event, is never raced by the drain")
    void anEngineStepInFlightIsNeverRaced() throws InterruptedException {
        // The engine's loop, from the bytecode: while (!queue.isEmpty()) { event = queue.poll(); event.position... }
        // with no null check, in a step that read the drag flag before the controller was disabled.
        VsDisabledDragQueueTest.ShapedController controller = shaped(1);
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, VsDisabledDragQueue.DRAIN_BUDGET);
        CountDownLatch betweenIsEmptyAndPoll = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        AtomicReference<Object> polled = new AtomicReference<>();
        AtomicReference<Throwable> engineFailure = new AtomicReference<>();
        Thread engine = new Thread(() -> {
            try {
                if (!controller.engineQueue().isEmpty()) {
                    betweenIsEmptyAndPoll.countDown();
                    proceed.await();
                    Object event = controller.engineQueue().poll();
                    polled.set(event);
                    event.hashCode();
                }
            } catch (Throwable failure) {
                engineFailure.set(failure);
            }
        }, "test-engine-physics");
        engine.start();
        assertTrue(betweenIsEmptyAndPoll.await(10, TimeUnit.SECONDS));

        // The adapter's ticks while that step is still running: the physics callback has not fired again.
        long firings = 50;
        state.reconcile(CAPITAL, () -> controller, at(firings));
        for (int tick = 0; tick < 5; tick++) {
            state.reconcile(CAPITAL, () -> controller, at(firings));
        }
        state.reconcile(CAPITAL, () -> controller, at(firings + GATE - 1));
        proceed.countDown();
        engine.join(10_000);

        assertNull(engineFailure.get(), "the engine's poll() found the event the drain would have taken");
        assertNotNull(polled.get());
        assertEquals(0, controller.queued());
        // And once the engine's step has returned and the callback has fired, the drain is free to work.
        controller.blockChanged(1);
        state.reconcile(CAPITAL, () -> controller, at(firings + GATE));
        assertEquals(0, controller.queued());
        assertEquals(1, state.queue().removedTotal());
    }

    @Test
    @DisplayName("a controller the engine replaces is switched off again, its queue taken over, and its gate shut")
    void aReplacedControllerIsSwitchedOffAgain() {
        VsDisabledDragQueueTest.ShapedController first = shaped(10);
        VsDisabledDragQueueTest.ShapedController second = shaped(7);
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);

        assertTrue(state.reconcile(CAPITAL, () -> first, at(0)));
        state.reconcile(CAPITAL, () -> first, at(GATE));
        assertEquals(0, first.queued(), "the first controller's queue was drained");
        VsDisabledDragQueue firstQueue = state.queue();

        // A dimension change: the engine makes a new ship object and, with it, a new enabled controller.
        assertTrue(state.reconcile(CAPITAL, () -> second, at(1_000)), "a new controller is switched off, and says so");
        assertEquals(THREE_SWITCHES, second.calls);
        assertEquals(THREE_SWITCHES, first.calls, "the old controller is not touched again");
        assertTrue(state.queue() != firstQueue, "the queue handle is the new controller's");
        assertEquals(7, second.queued());
        // Its gate is shut, as the first one's was, and counts from the reading taken when it was switched off.
        assertFalse(state.reconcile(CAPITAL, () -> second, at(1_000)));
        state.reconcile(CAPITAL, () -> second, at(1_000 + GATE - 1));
        assertEquals(7, second.queued(), "the replaced controller's queue waits for the engine's step to return");
        state.reconcile(CAPITAL, () -> second, at(1_000 + GATE));
        assertEquals(0, second.queued());

        first.blockChanged(99);
        state.reconcile(CAPITAL, () -> second, at(1_000 + GATE + 1));
        assertEquals(1, first.queued(), "the dead controller's queue is let go");
        assertFalse(state.reconcile(CAPITAL, () -> second, at(1_000 + GATE + 2)), "the same controller again is quiet");
    }

    @Test
    @DisplayName("the controller is looked up every tick once the ship is capital, and not before")
    void theControllerIsLookedUpEveryTickOnceCapital() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(0);
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);
        int[] asked = {0};
        Supplier<DragController> counting = () -> {
            asked[0]++;
            return controller;
        };

        state.reconcile(ENDEAVOUR, counting, at(0));
        assertEquals(0, asked[0]);
        state.reconcile(CAPITAL, counting, at(1));
        state.reconcile(CAPITAL, counting, at(2));
        state.reconcile(CAPITAL, counting, at(3));
        assertEquals(3, asked[0]);
    }

    @Test
    @DisplayName("a ship whose controller the engine cannot give is skipped for the tick and not given up on")
    void aMissingControllerIsSkipped() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(0);
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);

        assertFalse(state.reconcile(CAPITAL, () -> null, at(0)));
        assertFalse(state.disabled());
        assertTrue(state.reconcile(CAPITAL, () -> controller, at(1)));
        assertFalse(state.reconcile(CAPITAL, () -> null, at(2)));
        assertTrue(state.disabled());
    }

    @Test
    @DisplayName("with the drain switched off the aerodynamics still go off and the queue is left to grow")
    void theDrainCanBeSwitchedOff() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(0);
        VsCapitalDragState state = new VsCapitalDragState("ship#1", false, 100);

        assertTrue(state.reconcile(CAPITAL, () -> controller, at(0)));
        for (int tick = 0; tick < 50; tick++) {
            for (int i = 0; i < 40; i++) {
                controller.blockChanged(i);
            }
            state.reconcile(CAPITAL, () -> controller, at(GATE + tick));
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

        assertTrue(state.reconcile(CAPITAL, () -> controller, at(0)));
        assertFalse(state.reconcile(CAPITAL, () -> controller, at(GATE)));

        assertEquals(THREE_SWITCHES, controller.calls);
        assertNotNull(state.queue());
        assertFalse(state.queue().available());
    }

    @Test
    @DisplayName("repeated damage and repair keep the queue at one tick's changes, not the life of the ship")
    void repeatedDamageAndRepairStayBounded() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(0);
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, VsDisabledDragQueue.DRAIN_BUDGET);
        state.reconcile(CAPITAL, () -> controller, at(0));
        long firings = GATE;
        int blocksPerCycle = 5_000;
        int largestQueue = 0;

        for (int cycle = 0; cycle < 400; cycle++) {
            for (int phase = 0; phase < 2; phase++) {
                for (int i = 0; i < blocksPerCycle; i++) {
                    controller.blockChanged(i);
                }
                largestQueue = Math.max(largestQueue, controller.queued());
                state.reconcile(CAPITAL, () -> controller, at(firings++));
                assertEquals(0, controller.queued(), "cycle " + cycle + " phase " + phase + " left events behind");
            }
        }

        assertEquals(blocksPerCycle, largestQueue, "the queue never held more than one tick's block changes");
        assertEquals(400L * 2 * blocksPerCycle, state.queue().removedTotal());
    }

    @Test
    @DisplayName("a second flood after the queue has emptied is announced again")
    void aSecondFloodIsAnnouncedAgain() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(500);
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, 100);
        state.reconcile(CAPITAL, () -> controller, at(0));
        long firings = GATE;

        state.reconcile(CAPITAL, () -> controller, at(firings++));
        assertTrue(state.announcedBacklog(), "the first flood is more than a pass takes");
        // 500 events at 100 a pass is five passes; a bound, so that a drain that removes nothing fails the test
        // instead of spinning here for ever.
        for (int pass = 0; pass < 10 && controller.queued() > 0; pass++) {
            state.reconcile(CAPITAL, () -> controller, at(firings++));
        }
        assertEquals(0, controller.queued(), "the first flood was taken in the passes it needs");
        state.reconcile(CAPITAL, () -> controller, at(firings++));
        assertFalse(state.announcedBacklog(), "the empty queue ends the announcement");

        for (int i = 0; i < 500; i++) {
            controller.blockChanged(i);
        }
        state.reconcile(CAPITAL, () -> controller, at(firings++));
        assertTrue(state.announcedBacklog(), "the second flood is announced as the first was");
    }

    // ------------------------------------------------------------------
    // The production configuration: forShip, the constants and the property
    // ------------------------------------------------------------------

    /** A clock that reads 100 microseconds later each time: 256 removals at about 390 ns, the slowest measured. */
    private static final class SlowClock implements java.util.function.LongSupplier {

        private long reads;

        @Override
        public long getAsLong() {
            return reads++ * 100_000L;
        }
    }

    private static VsCapitalDragState productionState(java.util.function.LongSupplier clock) {
        String before = System.getProperty(VsCapitalDragState.DRAIN_PROPERTY);
        System.clearProperty(VsCapitalDragState.DRAIN_PROPERTY);
        try {
            return VsCapitalDragState.forShip("ship#1", clock);
        } finally {
            restore(before);
        }
    }

    private static void restore(String before) {
        if (before == null) {
            System.clearProperty(VsCapitalDragState.DRAIN_PROPERTY);
        } else {
            System.setProperty(VsCapitalDragState.DRAIN_PROPERTY, before);
        }
    }

    @Test
    @DisplayName("the production slice takes a whole soak cycle (3,456 changes) in one pass, even at the slowest cost"
            + " measured")
    void theProductionSliceTakesASoakCycleInOnePass() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(3_456);
        VsCapitalDragState state = productionState(new SlowClock());

        state.reconcile(CAPITAL, () -> controller, at(0));
        state.reconcile(CAPITAL, () -> controller, at(GATE));

        assertEquals(0, controller.queued(), "one pass of the production configuration empties a soak cycle");
    }

    @Test
    @DisplayName("the production slice is 2 ms: at 100 us for each 256 removals a pass takes exactly 5,120")
    void theProductionSliceIsTwoMilliseconds() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(10_000);
        VsCapitalDragState state = productionState(new SlowClock());

        state.reconcile(CAPITAL, () -> controller, at(0));
        state.reconcile(CAPITAL, () -> controller, at(GATE));

        assertEquals(10_000 - 5_120, controller.queued(),
                "20 clock readings of 100 us reach 2 ms; a 1 ns slice would stop at 256, an unbounded one at 10,000");
        assertEquals(2_000_000L, VsDisabledDragQueue.DRAIN_SLICE_NANOS);
    }

    @Test
    @DisplayName("the production budget is 32,768 events a pass when the clock never reaches the slice")
    void theProductionBudgetIsEnoughForAHullSizedBurst() {
        VsDisabledDragQueueTest.ShapedController controller = shaped(40_000);
        VsCapitalDragState state = productionState(() -> 0L);

        state.reconcile(CAPITAL, () -> controller, at(0));
        state.reconcile(CAPITAL, () -> controller, at(GATE));

        assertEquals(40_000 - 32_768, controller.queued());
        assertEquals(32_768, VsDisabledDragQueue.DRAIN_BUDGET);
        assertTrue(VsDisabledDragQueue.DRAIN_BUDGET >= 2 * 16_384,
                "twice what the streamed scenario build changes in a tick, and one /fill's worth");
    }

    @Test
    @DisplayName("the property switches the production drain off for off and false, in any case and with space")
    @ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void thePropertySwitchesTheProductionDrainOff() {
        String before = System.getProperty(VsCapitalDragState.DRAIN_PROPERTY);
        try {
            for (String off : List.of("off", "OFF", " Off ", "false", "FALSE")) {
                System.setProperty(VsCapitalDragState.DRAIN_PROPERTY, off);
                VsDisabledDragQueueTest.ShapedController controller = shaped(100);
                VsCapitalDragState state = VsCapitalDragState.forShip("ship#1");

                state.reconcile(CAPITAL, () -> controller, at(0));
                state.reconcile(CAPITAL, () -> controller, at(GATE));

                assertEquals(100, controller.queued(), "'" + off + "' leaves the queue alone");
                assertNull(state.queue());
                assertEquals(THREE_SWITCHES, controller.calls, "and the aerodynamics still go off");
            }
            for (String on : List.of("on", "true", " TRUE ", "")) {
                System.setProperty(VsCapitalDragState.DRAIN_PROPERTY, on);
                VsDisabledDragQueueTest.ShapedController controller = shaped(100);
                VsCapitalDragState state = VsCapitalDragState.forShip("ship#1");

                state.reconcile(CAPITAL, () -> controller, at(0));
                state.reconcile(CAPITAL, () -> controller, at(GATE));

                assertEquals(0, controller.queued(), "'" + on + "' drains");
            }
            System.clearProperty(VsCapitalDragState.DRAIN_PROPERTY);
            VsDisabledDragQueueTest.ShapedController unset = shaped(100);
            VsCapitalDragState state = VsCapitalDragState.forShip("ship#1");
            state.reconcile(CAPITAL, () -> unset, at(0));
            state.reconcile(CAPITAL, () -> unset, at(GATE));
            assertEquals(0, unset.queued(), "unset drains");
        } finally {
            restore(before);
        }
    }

    @Test
    @DisplayName("a value that is not on, off, true or false leaves the drain on, and is not mistaken for off")
    void aTypoLeavesTheDrainOn() {
        for (String typo : List.of("of", "0", "no", "disabled", "offf", "1")) {
            assertTrue(VsCapitalDragState.drainEnabledBy(typo), "'" + typo + "' must not switch the drain off");
        }
        assertTrue(VsCapitalDragState.drainEnabledBy(null));
        assertFalse(VsCapitalDragState.drainEnabledBy("off"));
        assertFalse(VsCapitalDragState.drainEnabledBy("\tFalse\n"));
    }
}
