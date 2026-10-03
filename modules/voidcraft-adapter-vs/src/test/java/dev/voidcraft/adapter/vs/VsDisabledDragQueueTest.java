package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The contract of the drain over a controller shaped like Valkyrien Skies' (ADR-0082 Amendment 2): it finds
 * the block-change queue by shape, takes only that queue's events, takes at most its budget, and says why
 * when it cannot. The pinned release itself is held to the same shape by
 * {@link VsCapitalDragRealControllerTest}.
 */
class VsDisabledDragQueueTest {

    /** What a controller queues for one block change. */
    record BlockChange(int x) {
    }

    /** A controller with the shape of the pinned one: an event queue, a wind queue and a static queue. */
    static final class ShapedController extends RecordingDragController {

        private static final ConcurrentLinkedQueue<BlockChange> SHARED = new ConcurrentLinkedQueue<>();

        private final ConcurrentLinkedQueue<BlockChange> events = new ConcurrentLinkedQueue<>();
        private final ConcurrentLinkedQueue<List<Double>> windImpulses = new ConcurrentLinkedQueue<>();

        void blockChanged(int x) {
            events.add(new BlockChange(x));
        }

        void windBlew() {
            windImpulses.add(List.of(1.0));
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

    /** Two queues of plain element type: nothing says which is the block-change queue. */
    static final class AmbiguousController extends RecordingDragController {

        private final ConcurrentLinkedQueue<BlockChange> first = new ConcurrentLinkedQueue<>();
        private final ConcurrentLinkedQueue<String> second = new ConcurrentLinkedQueue<>();
    }

    /** Only a parameterized queue, as if the block-change queue were gone. */
    static final class QueuelessController extends RecordingDragController {

        private final ConcurrentLinkedQueue<List<Double>> windImpulses = new ConcurrentLinkedQueue<>();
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
        ShapedController.SHARED.add(new BlockChange(-1));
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
        assertEquals(new BlockChange(4), controller.oldest(), "the oldest events went first");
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
        controller.first.add(new BlockChange(1));
        controller.second.add("x");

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
