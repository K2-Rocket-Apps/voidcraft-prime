package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;
import org.joml.Vector3ic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.DragController;

/**
 * The contract of the drain over a controller shaped like Valkyrien Skies' (ADR-0082 Amendment 2): it finds
 * the block-change queue by shape, takes only that queue's events, takes at most its budget and its time
 * slice, and says why when it cannot. The pinned release itself is held to the same shape by
 * {@link VsCapitalDragRealControllerTest}.
 */
class VsDisabledDragQueueTest {

    /** What a controller queues for one block change: a position and a flag, as the engine's event has. */
    record BlockChange(Vector3ic position, boolean removed) {
    }

    /** A queued thing that has a position but no flag: not a block change. */
    record Marker(Vector3ic position) {
    }

    /** A class that mentions a position and a flag only as statics, which no queued object carries. */
    static final class StaticsOnly {

        static final Vector3ic ORIGIN = new Vector3i();
        static final boolean REMOVED = false;

        private final int serial = 1;

        int serial() {
            return serial;
        }
    }

    /** What a wind impulse would look like if a release made it a plain class: a direction and a size. */
    record Impulse(Vector3dc direction, double magnitude) {
    }

    static BlockChange change(int x) {
        return new BlockChange(new Vector3i(x, 7, -x), false);
    }

    /** A controller with the shape of the pinned one: an event queue, a wind queue and a static queue. */
    static final class ShapedController extends RecordingDragController {

        private static final ConcurrentLinkedQueue<BlockChange> SHARED = new ConcurrentLinkedQueue<>();

        private final ConcurrentLinkedQueue<BlockChange> events = new ConcurrentLinkedQueue<>();
        private final ConcurrentLinkedQueue<List<Double>> windImpulses = new ConcurrentLinkedQueue<>();

        void blockChanged(int x) {
            events.add(change(x));
        }

        void windBlew() {
            windImpulses.add(List.of(1.0));
        }

        /** The queue the engine's own loop would take from, for a test that plays the engine. */
        ConcurrentLinkedQueue<BlockChange> engineQueue() {
            return events;
        }

        int queued() {
            return events.size();
        }

        boolean isEmpty() {
            return events.isEmpty();
        }

        int windQueued() {
            return windImpulses.size();
        }

        BlockChange oldest() {
            return events.peek();
        }
    }

    /** Two queues of block-change shape: nothing says which is the one the engine fills. */
    static final class AmbiguousController extends RecordingDragController {

        private final ConcurrentLinkedQueue<BlockChange> first = new ConcurrentLinkedQueue<>();
        private final ConcurrentLinkedQueue<BlockChange> second = new ConcurrentLinkedQueue<>();
    }

    /** Only a parameterized queue, as if the block-change queue were gone. */
    static final class QueuelessController extends RecordingDragController {

        private final ConcurrentLinkedQueue<List<Double>> windImpulses = new ConcurrentLinkedQueue<>();
    }

    /** The block queue's element became generic and the wind's became plain: the wind queue is the only match. */
    static final class EventBecomesGenericWindBecomesPlain extends RecordingDragController {

        private final ConcurrentLinkedQueue<List<Integer>> blocks = new ConcurrentLinkedQueue<>();
        private final ConcurrentLinkedQueue<Impulse> windImpulses = new ConcurrentLinkedQueue<>();
    }

    /** A plain queue whose element has a position but not a flag. */
    static final class PositionOnlyController extends RecordingDragController {

        private final ConcurrentLinkedQueue<Marker> markers = new ConcurrentLinkedQueue<>();
    }

    /** A plain queue whose element declares a position and a flag only as statics. */
    static final class StaticsOnlyController extends RecordingDragController {

        private final ConcurrentLinkedQueue<StaticsOnly> things = new ConcurrentLinkedQueue<>();
    }

    /** Loads two named test classes afresh and hides {@link HiddenElement}, as a changed release might. */
    private static final class HidingLoader extends ClassLoader {

        private static final Set<String> OWN = Set.of(HiddenElementController.class.getName(),
                HiddenFieldTypeController.class.getName());

        HidingLoader(ClassLoader parent) {
            super(parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (name.equals(HiddenElement.class.getName())) {
                    throw new ClassNotFoundException(name);
                }
                if (OWN.contains(name)) {
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded == null) {
                        try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                            byte[] bytes = in.readAllBytes();
                            loaded = defineClass(name, bytes, 0, bytes.length);
                        } catch (IOException failed) {
                            throw new ClassNotFoundException(name, failed);
                        }
                    }
                    return loaded;
                }
                return super.loadClass(name, resolve);
            }
        }
    }

    /** A fresh instance of a test controller, loaded through a loader that cannot find {@link HiddenElement}. */
    private DragController hidden(Class<?> controller) throws ReflectiveOperationException {
        var constructor = new HidingLoader(getClass().getClassLoader()).loadClass(controller.getName())
                .getDeclaredConstructor();
        constructor.setAccessible(true);
        return (DragController) constructor.newInstance();
    }

    @Test
    @DisplayName("it finds the block-change queue by shape and leaves the wind queue and the static one alone")
    void itFindsTheQueueByShape() {
        ShapedController controller = new ShapedController();
        for (int i = 0; i < 5; i++) {
            controller.blockChanged(i);
        }
        controller.windBlew();
        controller.windBlew();
        ShapedController.SHARED.add(change(-1));
        try {
            VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 100);
            assertTrue(queue.available(), queue.unavailableReason());
            assertNull(queue.unavailableReason());
            assertEquals(5, queue.sizeSlow());

            assertEquals(5, queue.drain());

            assertEquals(0, controller.queued());
            assertEquals(2, controller.windQueued(), "the wind impulses are a different queue and are not ours");
            assertEquals(1, ShapedController.SHARED.size(), "a static queue is not the controller's");
            assertEquals(5, queue.removedTotal());
        } finally {
            ShapedController.SHARED.clear();
        }
    }

    @Test
    @DisplayName("one pass removes at most the budget, oldest first, and says when more may remain")
    void aPassIsBoundedByItsBudget() {
        ShapedController controller = new ShapedController();
        for (int i = 0; i < 10; i++) {
            controller.blockChanged(i);
        }
        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 4);

        assertEquals(4, queue.drain(), "the first pass hits its budget, so more may remain");
        assertTrue(queue.limited(), "a pass that spent its budget says more may remain");
        assertEquals(6, controller.queued());
        assertEquals(change(4), controller.oldest(), "the oldest events went first");
        assertEquals(4, queue.drain());
        assertEquals(2, queue.drain(), "fewer than the budget means the queue is empty");
        assertFalse(queue.limited(), "a pass that found the queue empty says so");
        assertEquals(0, queue.drain(), "an empty queue costs nothing and removes nothing");
        assertFalse(queue.limited());
        assertEquals(10, queue.removedTotal());
        assertEquals(0, queue.sizeSlow());
    }

    @Test
    @DisplayName("a pass also stops when its time slice is spent, however many events remain, and the next resumes")
    void aPassIsBoundedByItsTime() {
        ShapedController controller = new ShapedController();
        for (int i = 0; i < 10_000; i++) {
            controller.blockChanged(i);
        }
        // A clock that advances a millisecond each time it is read, against a slice of three: the pass starts
        // at 0 and reads it once in every 256 removals, so the third reading (768 removals) ends the pass.
        long[] now = {0};
        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 1_000_000, 3_000_000L, () -> {
            long reading = now[0];
            now[0] += 1_000_000L;
            return reading;
        });

        assertEquals(768, queue.drain(), "three clock readings after the start, and the pass stops");
        assertTrue(queue.limited());
        assertEquals(10_000 - 768, controller.queued());
        now[0] = 0;
        assertEquals(768, queue.drain(), "the next pass has a slice of its own");
        assertEquals(768 * 2, queue.removedTotal());
    }

    @Test
    @DisplayName("a pass that empties the queue inside its time slice reports itself unlimited")
    void aPassThatFinishesInTimeIsNotLimited() {
        ShapedController controller = new ShapedController();
        for (int i = 0; i < 1_000; i++) {
            controller.blockChanged(i);
        }
        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 1_000_000, 3_000_000L, () -> 0L);

        assertEquals(1_000, queue.drain());
        assertFalse(queue.limited());
    }

    @Test
    @DisplayName("a controller with two candidate queues is reported unavailable, with the reason, and untouched")
    void anAmbiguousControllerIsRefused() {
        AmbiguousController controller = new AmbiguousController();
        controller.first.add(change(1));
        controller.second.add(change(2));

        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 100);

        assertFalse(queue.available());
        assertNotNull(queue.unavailableReason());
        assertTrue(queue.unavailableReason().contains("2 block-change queue candidates"), queue.unavailableReason());
        assertEquals(0, queue.drain(), "an unavailable handle removes nothing");
        assertEquals(-1, queue.sizeSlow());
        assertEquals(1, controller.first.size());
        assertEquals(1, controller.second.size());
    }

    @Test
    @DisplayName("a controller with no block-change queue is reported unavailable and never throws")
    void aQueuelessControllerIsRefused() {
        QueuelessController controller = new QueuelessController();
        controller.windImpulses.add(List.of(1.0));

        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 100);

        assertFalse(queue.available());
        assertTrue(queue.unavailableReason().contains("0 block-change queue candidates"), queue.unavailableReason());
        assertEquals(0, queue.drain());
        assertEquals(1, controller.windImpulses.size());
    }

    @Test
    @DisplayName("when the block queue's element becomes generic and the wind queue's becomes plain, the wind queue is"
            + " not taken for it")
    void aWindQueueOfPlainElementsIsNotTakenForTheBlockQueue() {
        EventBecomesGenericWindBecomesPlain controller = new EventBecomesGenericWindBecomesPlain();
        controller.blocks.add(List.of(1));
        controller.windImpulses.add(new Impulse(new Vector3d(1, 0, 0), 2.0));

        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 100);

        assertFalse(queue.available(), "an impulse has no Vector3ic position and no boolean flag");
        assertEquals(0, queue.drain());
        assertEquals(1, controller.blocks.size());
        assertEquals(1, controller.windImpulses.size());
    }

    @Test
    @DisplayName("a plain queue whose element has a position but no flag is not a block-change queue")
    void aPositionWithoutAFlagIsNotABlockChange() {
        PositionOnlyController controller = new PositionOnlyController();
        controller.markers.add(new Marker(new Vector3i(1, 2, 3)));

        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 100);

        assertFalse(queue.available());
        assertEquals(1, controller.markers.size());
    }

    @Test
    @DisplayName("a plain queue whose element has a position and a flag only as static fields is not one either")
    void staticFieldsDoNotMakeABlockChange() {
        StaticsOnlyController controller = new StaticsOnlyController();
        controller.things.add(new StaticsOnly());

        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 100);

        assertFalse(queue.available());
        assertEquals(1, controller.things.size());
    }

    @Test
    @DisplayName("a controller whose queue's element type cannot be loaded is reported unavailable, not thrown")
    void anUnreadableGenericSignatureIsRefusedSoftly() throws ReflectiveOperationException {
        DragController controller = hidden(HiddenElementController.class);

        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 100);

        assertFalse(queue.available());
        assertTrue(queue.unavailableReason().contains("could not be inspected"), queue.unavailableReason());
        assertTrue(queue.unavailableReason().contains("TypeNotPresentException"), queue.unavailableReason());
        assertEquals(0, queue.drain());
    }

    @Test
    @DisplayName("a controller with a field of a class that cannot be loaded is reported unavailable, not thrown")
    void anUnloadableFieldTypeIsRefusedSoftly() throws ReflectiveOperationException {
        DragController controller = hidden(HiddenFieldTypeController.class);

        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 100);

        assertFalse(queue.available());
        assertTrue(queue.unavailableReason().contains("could not be inspected"), queue.unavailableReason());
        assertTrue(queue.unavailableReason().contains("NoClassDefFoundError"), queue.unavailableReason());
        assertEquals(0, queue.drain());
    }

    @Test
    @DisplayName("a budget below one is refused")
    void aBudgetMustBePositive() {
        assertThrows(IllegalArgumentException.class,
                () -> VsDisabledDragQueue.attach(new ShapedController(), 0));
    }

    @Test
    @DisplayName("a producer on another thread and the drain lose nothing and need no coordination")
    void aConcurrentProducerLosesNothing() throws InterruptedException {
        ShapedController controller = new ShapedController();
        VsDisabledDragQueue queue = VsDisabledDragQueue.attach(controller, 1_000);
        int produced = 200_000;
        AtomicBoolean done = new AtomicBoolean();
        Thread world = new Thread(() -> {
            for (int i = 0; i < produced; i++) {
                controller.blockChanged(i);
            }
            done.set(true);
        }, "test-world");
        world.start();

        long removed = 0;
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (!done.get() || !controller.isEmpty()) {
            removed += queue.drain();
            // A drain that removed nothing would otherwise spin here for ever instead of failing the test.
            assertTrue(System.nanoTime() < deadline, "the drain did not empty the queue in thirty seconds");
        }
        world.join();
        removed += queue.drain();

        assertEquals(produced, removed, "every event the world added was removed exactly once");
        assertEquals(produced, queue.removedTotal());
        assertEquals(0, controller.queued());
    }
}
