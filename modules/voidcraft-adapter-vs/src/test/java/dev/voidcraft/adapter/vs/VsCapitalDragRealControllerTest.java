package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static dev.voidcraft.adapter.vs.Firings.at;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;
import org.joml.Vector3ic;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.DragController;
import org.valkyrienskies.core.api.ships.PhysShip;
import org.valkyrienskies.core.api.ships.ShipPhysicsListener;
import org.valkyrienskies.core.api.world.PhysLevel;

/**
 * ADR-0082 Amendment 2 against the real thing: the drag controller of the Valkyrien Skies core release
 * ADR-0001 pins (the {@code testRuntimeClasspath} carries it), with block-change events added through the
 * same public method the engine's world adds them through, and its own {@code physTick} called as the physics
 * thread calls it, over a stub body.
 *
 * <p>This is the one place that names a Valkyrien Skies implementation class, which
 * {@code module-rules.txt} permits for exactly this class in this module. That the permit is for a test is a
 * convention held by review, not by the gate (ADR-0082 D6). The drain finds the queue by shape on a live
 * controller; these tests are what fail, in a build and not on a server, when a pin change makes that shape
 * stop being the queue the engine fills, makes {@code physTick} drain a disabled controller, or changes the
 * loop the drain must never race.
 */
class VsCapitalDragRealControllerTest {

    /** The pinned release's controller. The only name of a core implementation class in this repository. */
    private static final String PINNED_CONTROLLER = "org.valkyrienskies.core.impl.shadow.Eh";

    private static final AABBi CAPITAL = new AABBi(-67, 1, -84, 67, 86, 175);
    private static final AABBi COMPACT_CAPITAL = new AABBi(-40, 0, -95, 40, 40, 95);
    private static final int COMPACT_CAPITAL_BLOCKS = 203_415;
    private static final long GATE = VsCapitalDragState.PHYSICS_FIRINGS_BEFORE_DRAIN;

    /** A body the controller's {@code physTick} can run over: it answers zero to anything it is asked. */
    private static final PhysShip SHIP = stub(PhysShip.class, "minecraft:overworld");
    private static final PhysLevel LEVEL = stub(PhysLevel.class, "minecraft:overworld");

    private static Class<?> controllerClass;
    private static Method addEvent;
    private static Constructor<?> newEvent;
    private static Object someBlockState;

    @BeforeAll
    static void findTheEngineEntryPoints() throws ReflectiveOperationException {
        controllerClass = Class.forName(PINNED_CONTROLLER);
        // The engine's world adds an event with the controller's one public method that takes an object
        // built from (position, block state, flag). Found by that shape, so neither type is named here.
        for (Method method : controllerClass.getDeclaredMethods()) {
            if (!Modifier.isPublic(method.getModifiers()) || method.getParameterCount() != 1
                    || method.getParameterTypes()[0].isPrimitive()) {
                continue;
            }
            for (Constructor<?> constructor : method.getParameterTypes()[0].getConstructors()) {
                Class<?>[] types = constructor.getParameterTypes();
                if (types.length == 3 && types[0] == Vector3ic.class && types[2] == boolean.class) {
                    assertNull(addEvent, "the controller has more than one way to add a block change");
                    addEvent = method;
                    newEvent = constructor;
                }
            }
        }
        assertNotNull(addEvent, "the pinned controller no longer has the block-change entry point the drain was"
                + " written against; re-read its queue (VsDisabledDragQueue) before moving the pin");
        someBlockState = newEvent.getParameterTypes()[1].getConstructors()[0].newInstance(null, null);
    }

    @SuppressWarnings("unchecked")
    private static <T> T stub(Class<T> type, String dimension) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            Class<?> returns = method.getReturnType();
            if (method.getName().equals("getDimension")) {
                return dimension;
            }
            if (returns == boolean.class) {
                return false;
            }
            if (returns == int.class || returns == long.class || returns == double.class || returns == float.class) {
                return returns == int.class ? (Object) 0 : returns == long.class ? (Object) 0L
                        : returns == double.class ? (Object) 0.0 : (Object) 0.0f;
            }
            return Vector3dc.class.isAssignableFrom(returns) ? new Vector3d() : null;
        });
    }

    /** A fresh pinned controller, enabled as the engine makes it. */
    private static DragController newController() throws ReflectiveOperationException {
        return (DragController) controllerClass.getConstructor().newInstance();
    }

    /**
     * A fresh controller the engine's loop will take events from: it has been handed the bound the world
     * hands it, which the loop needs before it will run, and events far outside that bound are taken and skipped.
     */
    private static DragController newControllerWithBound() throws ReflectiveOperationException {
        DragController controller = newController();
        controllerClass.getField("b").set(controller, new AABBi(0, 0, 0, 10, 10, 10));
        return controller;
    }

    /** Adds {@code count} block changes the way the engine's world does. */
    private static void blocksChanged(DragController controller, int count, boolean removed)
            throws ReflectiveOperationException {
        for (int i = 0; i < count; i++) {
            addEvent.invoke(controller, newEvent.newInstance(new Vector3i(i, 7, -i), someBlockState, removed));
        }
    }

    /** Adds events far outside the bound {@link #newControllerWithBound()} gave the controller. */
    private static void farBlocksChanged(DragController controller, int count) throws ReflectiveOperationException {
        for (int i = 0; i < count; i++) {
            addEvent.invoke(controller, newEvent.newInstance(new Vector3i(1000 + i, 1000, 1000), someBlockState,
                    false));
        }
    }

    private static void physTick(DragController controller) {
        ((ShipPhysicsListener) controller).physTick(SHIP, LEVEL);
    }

    private static long queueLength(DragController controller) {
        return VsDisabledDragQueue.attach(controller, 1).sizeSlow();
    }

    @Test
    @DisplayName("the shape finds the queue the engine fills, and draining it empties exactly that")
    void theShapeFindsTheQueueTheEngineFills() throws ReflectiveOperationException {
        DragController controller = newController();
        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 10_000);
        assertTrue(queue.available(), queue.unavailableReason());
        assertEquals(0, queue.sizeSlow());

        blocksChanged(controller, 1_234, false);
        assertEquals(1_234, queue.sizeSlow(), "the queue found is the one the engine's entry point adds to");

        assertEquals(1_234, queue.drain());
        assertEquals(0, queue.sizeSlow());
    }

    @Test
    @DisplayName("the premise: a disabled controller's physTick leaves its queue alone, an enabled one's empties it")
    void aDisabledControllersPhysTickLeavesItsQueueAlone() throws ReflectiveOperationException {
        DragController disabled = newControllerWithBound();
        VsCapitalAerodynamics.disable(disabled);
        farBlocksChanged(disabled, 50);
        DragController enabled = newControllerWithBound();
        farBlocksChanged(enabled, 50);

        physTick(disabled);
        physTick(disabled);
        physTick(enabled);
        physTick(enabled);

        assertEquals(50, queueLength(disabled), "a disabled controller returns before its loop: nothing drains it,"
                + " which is why the adapter must; if this fails, the pin changed what disableDrag does");
        assertEquals(0, queueLength(enabled), "an enabled controller's physTick takes every event, so the test above"
                + " is about the flag and not about the stub body");
    }

    @Test
    @DisplayName("a compact capital's known workload disables the real controller before its first replay")
    void compactCapitalIsProtectedBeforeItsFirstPhysicsStep() throws ReflectiveOperationException {
        assertFalse(VsCapitalAerodynamics.applies(COMPACT_CAPITAL),
                "the 608,000-cell Bastion bound is below the retained 2,000,000-cell cutoff");
        DragController controller = newController();
        controllerClass.getField("b").set(controller, COMPACT_CAPITAL);
        VsCapitalDragState state = new VsCapitalDragState("compact capital", true,
                VsDisabledDragQueue.DRAIN_BUDGET);
        state.prepare(COMPACT_CAPITAL_BLOCKS);

        assertTrue(state.protect(COMPACT_CAPITAL, () -> controller, at(20)),
                "the workload must switch drag off before the first physics frame is published");
        farBlocksChanged(controller, COMPACT_CAPITAL_BLOCKS);
        physTick(controller);
        assertEquals(COMPACT_CAPITAL_BLOCKS, queueLength(controller),
                "the actual pinned physTick must return before consuming the initial hull replay");

        for (long firings = 20; firings < 20 + GATE; firings++) {
            state.reconcile(COMPACT_CAPITAL, () -> controller, at(firings));
            assertEquals(COMPACT_CAPITAL_BLOCKS, queueLength(controller),
                    "the original four-firing no-second-consumer gate remains closed");
        }
        assertFalse(state.protect(COMPACT_CAPITAL, () -> controller, at(20 + GATE)));
        assertEquals(COMPACT_CAPITAL_BLOCKS, queueLength(controller),
                "a protect-only lifecycle callback never drains, even after the gate could open");
        state.reconcile(COMPACT_CAPITAL, () -> controller, at(20 + GATE));
        assertEquals(COMPACT_CAPITAL_BLOCKS - VsDisabledDragQueue.DRAIN_BUDGET, queueLength(controller),
                "ordinary reconciliation consumes only its existing per-pass budget");
        assertEquals(VsDisabledDragQueue.DRAIN_BUDGET, state.queue().removedTotal());
    }

    @Test
    @DisplayName("a compact capital's replacement controller is disabled before replay and gets a fresh gate")
    void compactCapitalReplacementIsProtectedBeforeReplay() throws ReflectiveOperationException {
        DragController original = newControllerWithBound();
        VsCapitalDragState state = new VsCapitalDragState("compact replacement", true,
                VsDisabledDragQueue.DRAIN_BUDGET);
        state.prepare(COMPACT_CAPITAL_BLOCKS);
        assertTrue(state.protect(null, () -> original, at(0)),
                "a construction workload can be known before the first voxel bound exists");
        farBlocksChanged(original, 100);
        physTick(original);
        state.reconcile(COMPACT_CAPITAL, () -> original, at(GATE));
        assertEquals(0, queueLength(original));

        DragController replacement = newController();
        controllerClass.getField("b").set(replacement, COMPACT_CAPITAL);
        farBlocksChanged(replacement, COMPACT_CAPITAL_BLOCKS);
        assertTrue(state.protect(null, () -> replacement, at(100)),
                "the latched qualification must protect a new controller even while its bound is unavailable");
        physTick(replacement);
        assertEquals(COMPACT_CAPITAL_BLOCKS, queueLength(replacement),
                "dimension reload must not replay the whole compact hull before normal reconciliation");
        assertEquals(0, state.queue().removedTotal(), "the replacement owns a new queue and drain counter");

        state.reconcile(COMPACT_CAPITAL, () -> replacement, at(100 + GATE - 1));
        assertEquals(COMPACT_CAPITAL_BLOCKS, queueLength(replacement),
                "the old controller's elapsed gate cannot authorize draining its replacement");
        assertFalse(state.protect(COMPACT_CAPITAL, () -> replacement, at(100 + GATE)));
        assertEquals(COMPACT_CAPITAL_BLOCKS, queueLength(replacement));
        state.reconcile(COMPACT_CAPITAL, () -> replacement, at(100 + GATE));
        assertEquals(COMPACT_CAPITAL_BLOCKS - VsDisabledDragQueue.DRAIN_BUDGET, queueLength(replacement));
    }

    @Test
    @DisplayName("a disabled controller leaves its queue to grow; the drain is what empties it")
    void aDisabledControllerLeavesItsQueueToGrow() throws ReflectiveOperationException {
        DragController controller = newController();
        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 100_000);
        VsCapitalAerodynamics.disable(controller);

        blocksChanged(controller, 5_000, true);
        blocksChanged(controller, 5_000, false);

        assertEquals(10_000, queue.sizeSlow(), "nothing in the disabled controller removes an event");
        queue.drain();
        assertEquals(0, queue.sizeSlow());
    }

    /**
     * Damage and repair, as the engine sees them: a run of blocks removed, then the same blocks placed, one
     * tick after another, the adapter's reconciliation running at the end of each, the physics callback
     * firing three times a tick.
     *
     * @return how many ticks ended with block changes still queued
     */
    private static int ticksEndingWithAQueue(VsCapitalDragState state, DragController controller, int cycles,
            int blocksPerPhase) throws ReflectiveOperationException {
        VsDisabledDragQueue observer = VsDisabledDragQueue.attach(controller, 1);
        long firings = 0;
        state.reconcile(CAPITAL, () -> controller, at(firings));
        firings += GATE;
        int ticksWithAQueue = 0;
        for (int cycle = 0; cycle < cycles; cycle++) {
            for (boolean removed : new boolean[] {true, false}) {
                blocksChanged(controller, blocksPerPhase, removed);
                firings += 3;
                state.reconcile(CAPITAL, () -> controller, at(firings));
                if (!observer.isEmpty()) {
                    ticksWithAQueue++;
                }
            }
        }
        return ticksWithAQueue;
    }

    @Test
    @DisplayName("repeated damage and repair leave the pinned controller's queue empty at the end of every tick")
    void repeatedDamageAndRepairStayBounded() throws ReflectiveOperationException {
        DragController controller = newController();
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, VsDisabledDragQueue.DRAIN_BUDGET);

        int ticksWithAQueue = ticksEndingWithAQueue(state, controller, 200, 2_000);

        assertEquals(0, ticksWithAQueue,
                "events were left in the queue at the end of a tick that changed 2,000 blocks");
        assertEquals(0, queueLength(controller));
        assertEquals(200L * 2 * 2_000, state.queue().removedTotal(), "every change was removed, exactly once");
    }

    @Test
    @DisplayName("the same damage and repair with the drain off grows the queue by one entry per change, so the"
            + " test above is a test of the drain")
    void withoutTheDrainTheQueueGrowsWithoutBound() throws ReflectiveOperationException {
        DragController controller = newController();
        VsCapitalDragState state = new VsCapitalDragState("ship#1", false, VsDisabledDragQueue.DRAIN_BUDGET);

        int ticksWithAQueue = ticksEndingWithAQueue(state, controller, 200, 2_000);

        assertEquals(400, ticksWithAQueue, "every tick ended with a queue");
        assertEquals(200L * 2 * 2_000, queueLength(controller),
                "one queued entry per block changed since the controller was disabled");
    }

    @Test
    @DisplayName("a hull-sized flood is taken a budget at a time and then the queue stays empty")
    void aHullSizedFloodDrainsOverBoundedPasses() throws ReflectiveOperationException {
        DragController controller = newController();
        VsCapitalDragState state = new VsCapitalDragState("ship#1", true, VsDisabledDragQueue.DRAIN_BUDGET);
        int hull = 250_000;
        // A flood queued by the time the adapter's reconciliation turns the aerodynamics off and the gate opens.
        blocksChanged(controller, hull, false);
        state.reconcile(CAPITAL, () -> controller, at(0));
        long firings = GATE;
        long afterPass = hull;
        int passes = 0;
        while (afterPass > 0) {
            state.reconcile(CAPITAL, () -> controller, at(firings++));
            passes++;
            long expected = Math.max(0, hull - (long) passes * VsDisabledDragQueue.DRAIN_BUDGET);
            afterPass = queueLength(controller);
            assertEquals(expected, afterPass, "pass " + passes + " removes exactly one budget until it is empty");
        }

        assertEquals(8, passes, "250,000 events at 32,768 a pass");
        state.reconcile(CAPITAL, () -> controller, at(firings));
        assertEquals(0, queueLength(controller));
        assertEquals(hull, state.queue().removedTotal());
    }

    @Test
    @DisplayName("a physics step already running when the controller is disabled is never raced by the drain")
    void aStepInFlightWhenTheControllerIsDisabledIsNeverRaced() throws Exception {
        int trials = 40;
        int preload = 40_000;
        int raced = 0;
        Throwable firstFailure = null;
        for (int trial = 0; trial < trials; trial++) {
            DragController controller = newControllerWithBound();
            farBlocksChanged(controller, preload);
            VsCapitalDragState state = new VsCapitalDragState("ship#1", true, VsDisabledDragQueue.DRAIN_BUDGET,
                    VsDisabledDragQueue.DRAIN_SLICE_NANOS, System::nanoTime);
            AtomicLong firings = new AtomicLong();
            AtomicBoolean started = new AtomicBoolean();
            AtomicReference<Throwable> engineFailure = new AtomicReference<>();
            // The engine's physics thread: each step fires the adapter's callback, then runs the ship's
            // physTick. The first step began with the controller enabled and is inside its loop when the
            // server thread disables it; the steps after it find the controller disabled.
            Thread physics = new Thread(() -> {
                try {
                    for (int step = 0; step < 7; step++) {
                        firings.incrementAndGet();
                        started.set(true);
                        physTick(controller);
                    }
                } catch (Throwable failure) {
                    engineFailure.set(failure);
                }
            }, "test-physics");
            physics.start();
            while (!started.get() || queueLength(controller) >= preload) {
                Thread.onSpinWait();
            }
            // The engine has taken its first event, so its step is past the flag and inside the loop.
            while (physics.isAlive()) {
                state.reconcile(CAPITAL, () -> controller, firings::get);
                long until = System.nanoTime() + 20_000;
                while (System.nanoTime() < until && physics.isAlive()) {
                    Thread.onSpinWait();
                }
            }
            physics.join();
            state.reconcile(CAPITAL, () -> controller, firings::get);
            if (engineFailure.get() != null) {
                raced++;
                firstFailure = firstFailure == null ? engineFailure.get() : firstFailure;
            }
            assertEquals(0, queueLength(controller), "trial " + trial + " left events behind");
        }

        assertEquals(0, raced, "the drain took events out from under the engine's own loop in " + raced + " of "
                + trials + " trials: " + firstFailure);
    }
}
