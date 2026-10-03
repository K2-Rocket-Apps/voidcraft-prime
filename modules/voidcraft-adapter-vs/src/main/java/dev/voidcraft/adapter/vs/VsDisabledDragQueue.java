package dev.voidcraft.adapter.vs;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.LongSupplier;
import org.valkyrienskies.core.api.ships.DragController;

/**
 * ADR-0082 Amendment 2 (Issue #338): keeps the block-change queue of a <i>disabled</i> Valkyrien Skies
 * drag controller bounded.
 *
 * <p><b>The mechanism</b> (VS core 1.1.0, read from its bytecode; the version ADR-0001 pins):
 * <ul>
 *   <li>The world adds one event to the controller's queue for every block set on a loaded ship and for
 *       every solid block of a chunk the ship loads. It does that unconditionally: nothing asks whether
 *       the controller is enabled.
 *   <li>The controller removes events from that queue in one place, the top of its {@code physTick},
 *       after the check that the drag flag is on. {@link DragController#disableDrag()} therefore leaves
 *       the queue growing for the rest of the ship's life.
 *   <li>Removing events and computing aerodynamics are one step. The drain applies each event to the
 *       controller's block and exposed-face maps, scanning the face sets as it goes, and the same
 *       {@code physTick} then computes drag and lift from those maps. Enabling the controller long
 *       enough to drain it is paying for the aerodynamics ADR-0082 removed, on the physics thread, in
 *       proportion to the hull and the backlog.
 *   <li>The supported surface ({@link DragController}) has no way to empty the queue or to decline the
 *       events, and the controller is a final class the world casts to, so it cannot be replaced.
 * </ul>
 *
 * <p><b>What this does.</b> A capital hull's controller is disabled for good (ADR-0082 D1), so none of
 * its queued events is ever read. This finds that one queue on the live controller and removes events
 * from it each reconciliation, on the server thread, up to {@link #DRAIN_BUDGET} events and
 * {@link #DRAIN_SLICE_NANOS} of time. The controller stays disabled, so no aerodynamic term is ever
 * computed. The queue is a {@link ConcurrentLinkedQueue}, so the physics thread, which never reads it
 * while the controller is disabled, and the world, which adds to it, need no coordination with this.
 *
 * <p><b>How the queue is found.</b> By shape, from the live object, not by the name of an
 * implementation class or field: the controller's one non-static {@link ConcurrentLinkedQueue} field
 * whose element type is a plain class. (Its other queue holds a parameterized element, the wind
 * impulses.) A controller that does not have exactly that is reported unavailable, with the reason, and
 * nothing is removed from anything: the failure is the old, documented behaviour, not a crash and not a
 * guess. {@code VsCapitalDragRealControllerTest} holds the pinned release to the shape, so a pin
 * change that breaks it fails a build rather than a server.
 *
 * <p><b>The ceiling.</b> The queue holds at most the events added since the last pass plus whatever one
 * pass could not remove. The count bound is twice the most the streamed scenario build changes in a tick
 * (16,384) and the most one {@code /fill} changes (32,768). The time bound is what keeps a cold queue
 * from costing a tick: removing an event is a few hundred nanoseconds on the live server, because its
 * nodes are old and scattered, so 2 ms removes some thousands, and a hull-sized flood is taken over
 * tens of ticks. Only a rate sustained above that, tick after tick, grows the queue, and by the
 * difference.
 */
final class VsDisabledDragQueue {

    /** Events removed from one ship's queue in one reconciliation at most. */
    static final int DRAIN_BUDGET = 32_768;

    /** Server-thread time one reconciliation spends removing events from one ship's queue, at most. */
    static final long DRAIN_SLICE_NANOS = 2_000_000L;

    /** The clock is read once in this many removals, so reading it costs nothing next to them. */
    private static final int CLOCK_CHECK_EVERY = 256;

    private final Queue<?> events;
    private final String unavailableReason;
    private final int budget;
    private final long sliceNanos;
    private final LongSupplier clock;
    private long removedTotal;
    private boolean limited;

    private VsDisabledDragQueue(Queue<?> events, String unavailableReason, int budget, long sliceNanos,
            LongSupplier clock) {
        this.events = events;
        this.unavailableReason = unavailableReason;
        this.budget = budget;
        this.sliceNanos = sliceNanos;
        this.clock = clock;
    }

    /**
     * Finds the controller's block-change queue, with no time limit on a pass.
     *
     * @param controller a ship's drag controller
     * @param budget the most events one {@link #drain()} removes
     * @return the queue's handle, or an unavailable handle that says why no queue was found
     */
    static VsDisabledDragQueue attach(DragController controller, int budget) {
        return attach(controller, budget, Long.MAX_VALUE, System::nanoTime);
    }

    /**
     * Finds the controller's block-change queue.
     *
     * @param controller a ship's drag controller
     * @param budget the most events one {@link #drain()} removes
     * @param sliceNanos the most time one {@link #drain()} spends removing them
     * @param clock a nanosecond clock, read once in a while during a pass
     * @return the queue's handle, or an unavailable handle that says why no queue was found
     */
    static VsDisabledDragQueue attach(DragController controller, int budget, long sliceNanos, LongSupplier clock) {
        Objects.requireNonNull(controller, "controller");
        Objects.requireNonNull(clock, "clock");
        if (budget < 1) {
            throw new IllegalArgumentException("budget must be positive: " + budget);
        }
        if (sliceNanos < 1) {
            throw new IllegalArgumentException("sliceNanos must be positive: " + sliceNanos);
        }
        List<Field> candidates = new ArrayList<>();
        for (Class<?> type = controller.getClass(); type != null && type != Object.class;
                type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && field.getType() == ConcurrentLinkedQueue.class
                        && elementIsPlainClass(field.getGenericType())) {
                    candidates.add(field);
                }
            }
        }
        if (candidates.size() != 1) {
            return unavailable(budget, sliceNanos, clock, controller.getClass().getName() + " has "
                    + candidates.size() + " block-change queue candidates (a non-static ConcurrentLinkedQueue"
                    + " field of a plain element class); exactly one was expected");
        }
        Field field = candidates.get(0);
        try {
            field.setAccessible(true);
            Object value = field.get(controller);
            if (!(value instanceof ConcurrentLinkedQueue<?> queue)) {
                return unavailable(budget, sliceNanos, clock, controller.getClass().getName() + "."
                        + field.getName() + " holds no queue");
            }
            return new VsDisabledDragQueue(queue, null, budget, sliceNanos, clock);
        } catch (ReflectiveOperationException | RuntimeException refused) {
            return unavailable(budget, sliceNanos, clock, controller.getClass().getName() + "." + field.getName()
                    + " could not be read: " + refused);
        }
    }

    private static VsDisabledDragQueue unavailable(int budget, long sliceNanos, LongSupplier clock, String reason) {
        return new VsDisabledDragQueue(null, reason, budget, sliceNanos, clock);
    }

    private static boolean elementIsPlainClass(Type generic) {
        return generic instanceof ParameterizedType parameterized
                && parameterized.getActualTypeArguments().length == 1
                && parameterized.getActualTypeArguments()[0] instanceof Class<?>;
    }

    /** @return whether the controller's queue was found, so {@link #drain()} can remove anything */
    boolean available() {
        return events != null;
    }

    /** @return why no queue was found, or null when one was */
    String unavailableReason() {
        return unavailableReason;
    }

    /** @return the most events one {@link #drain()} removes */
    int budget() {
        return budget;
    }

    /** @return every event this handle has removed */
    long removedTotal() {
        return removedTotal;
    }

    /**
     * @return whether the last {@link #drain()} stopped on its count or its time rather than because the
     *     queue was empty, so more may remain
     */
    boolean limited() {
        return limited;
    }

    /**
     * Removes events, oldest first, until the queue is empty, the budget is spent or the time slice is.
     * Never blocks and never throws.
     *
     * @return how many were removed
     */
    int drain() {
        limited = false;
        if (events == null) {
            return 0;
        }
        long started = sliceNanos == Long.MAX_VALUE ? 0 : clock.getAsLong();
        int removed = 0;
        while (removed < budget) {
            if (events.poll() == null) {
                removedTotal += removed;
                return removed;
            }
            removed++;
            if (removed % CLOCK_CHECK_EVERY == 0 && sliceNanos != Long.MAX_VALUE
                    && clock.getAsLong() - started >= sliceNanos) {
                break;
            }
        }
        limited = true;
        removedTotal += removed;
        return removed;
    }

    /** @return whether the queue holds nothing; false when no queue was found. Constant time. */
    boolean isEmpty() {
        return events != null && events.isEmpty();
    }

    /**
     * The queue's current length. {@link ConcurrentLinkedQueue#size()} walks the queue, so this is for
     * tests and diagnostics, never for a tick.
     *
     * @return the number of events queued, or -1 when no queue was found
     */
    long sizeSlow() {
        return events == null ? -1 : events.size();
    }
}
