package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import org.joml.Vector3i;
import org.joml.Vector3ic;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.DragController;

/**
 * ADR-0082 Amendment 2 against the real thing: the drag controller of the Valkyrien Skies core release
 * ADR-0001 pins (the {@code testRuntimeClasspath} carries it), with block-change events added through the
 * same public method the engine's world adds them through.
 *
 * <p>This is the one place that names a Valkyrien Skies implementation class, which
 * {@code module-rules.txt} permits for exactly this class and for no production code. The drain finds the
 * queue by shape on a live controller; these tests are what fail, in a build and not on a server, when a
 * pin change makes that shape stop being the queue the engine fills. They stop at the controller's door:
 * {@code physTick} needs a physics body, and what it does with the queue was read from its bytecode and is
 * recorded in {@link VsDisabledDragQueue}.
 */
class VsCapitalDragRealControllerTest {

    /** The pinned release's controller. The only name of a core implementation class in this repository. */
    private static final String PINNED_CONTROLLER = "org.valkyrienskies.core.impl.shadow.Eh";

    private static final AABBi CAPITAL = new AABBi(-67, 1, -84, 67, 86, 175);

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

    /** A fresh pinned controller, enabled as the engine makes it. */
    private static DragController newController() throws ReflectiveOperationException {
        return (DragController) controllerClass.getConstructor().newInstance();
    }

    /** Adds {@code count} block changes the way the engine's world does. */
    private static void blocksChanged(DragController controller, int count, boolean removed)
            throws ReflectiveOperationException {
        for (int i = 0; i < count; i++) {
            addEvent.invoke(controller, newEvent.newInstance(new Vector3i(i, 7, -i), someBlockState, removed));
        }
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
     * tick after another, the adapter's reconciliation running at the end of each.
     *
     * @return how many ticks ended with block changes still queued
     */
    private static int ticksEndingWithAQueue(VsCapitalDragState state, DragController controller, int cycles,
            int blocksPerPhase) throws ReflectiveOperationException {
        VsDisabledDragQueue observer = VsDisabledDragQueue.attach(controller, 1);
        int ticksWithAQueue = 0;
        for (int cycle = 0; cycle < cycles; cycle++) {
            for (boolean removed : new boolean[] {true, false}) {
                blocksChanged(controller, blocksPerPhase, removed);
                state.reconcile(CAPITAL, () -> controller);
                if (!observer.isEmpty()) {
                    ticksWithAQueue++;
                }
            }
        }
        return ticksWithAQueue;
    }

    private static long queueLength(DragController controller) {
        return VsDisabledDragQueue.attach(controller, 1).sizeSlow();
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
        // A hull that loads with its controller still on queues every solid block at once, before the
        // adapter's next reconciliation turns the aerodynamics off.
        blocksChanged(controller, hull, false);
        long afterPass = hull;
        int passes = 0;
        while (afterPass > 0) {
            state.reconcile(CAPITAL, () -> controller);
            passes++;
            long expected = Math.max(0, hull - (long) passes * VsDisabledDragQueue.DRAIN_BUDGET);
            afterPass = queueLength(controller);
            assertEquals(expected, afterPass, "pass " + passes + " removes exactly one budget until it is empty");
        }

        assertEquals(8, passes, "250,000 events at 32,768 a pass");
        state.reconcile(CAPITAL, () -> controller);
        assertEquals(0, queueLength(controller));
        assertEquals(hull, state.queue().removedTotal());
    }
}
