package dev.voidcraft.adapter.vs;

import java.util.Objects;
import java.util.function.Supplier;
import org.joml.primitives.AABBic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.ships.DragController;

/**
 * One ship's ADR-0082 state: whether her Valkyrien Skies aerodynamics are off, and the drain that keeps
 * the disabled controller's block-change queue bounded (Amendment 2, Issue #338).
 *
 * <p>The adapter calls {@link #reconcile} once per ship per tick. The first call that sees a capital
 * voxel bound turns the aerodynamics off, once, for the ship's life. Every call after that removes up to
 * {@link VsDisabledDragQueue#DRAIN_BUDGET} queued events. A ship below the capital size costs one bound
 * test; a capital ship with an empty queue costs one failed {@code poll}. The class is the whole of the
 * policy and holds no Valkyrien Skies ship, so {@code VsCapitalDragStateTest} runs it against the real
 * pinned controller with no engine.
 *
 * <p>{@code -Dvoidcraft.capitalDragQueue=off} leaves the queue alone, which is what the controller did
 * before Amendment 2. It exists so one build can be measured with and without the drain; it is not a
 * setting a server should need.
 */
final class VsCapitalDragState {

    /** The system property that switches the drain off when it is {@code off}. */
    static final String DRAIN_PROPERTY = "voidcraft.capitalDragQueue";

    /** Reconciliations between two summary lines in the log: about a minute of server ticks. */
    static final long SUMMARY_PASSES = 1_200;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/vs-drag-queue");

    private final String label;
    private final boolean drainEnabled;
    private final int budget;
    private final long sliceNanos;

    private boolean disabled;
    private VsDisabledDragQueue queue;
    private long passes;
    private long removedSinceSummary;
    private int peakPass;
    private long budgetHitsSinceSummary;
    private long passesWithEventsSinceSummary;
    private long nanosSinceSummary;
    private long peakNanos;
    private boolean announcedBacklog;

    /**
     * @param label how the log names the ship
     * @param drainEnabled whether to drain the queue after disabling the controller
     * @param budget the most events one pass removes
     */
    VsCapitalDragState(String label, boolean drainEnabled, int budget) {
        this(label, drainEnabled, budget, Long.MAX_VALUE);
    }

    /**
     * @param label how the log names the ship
     * @param drainEnabled whether to drain the queue after disabling the controller
     * @param budget the most events one pass removes
     * @param sliceNanos the most time one pass spends removing them
     */
    VsCapitalDragState(String label, boolean drainEnabled, int budget, long sliceNanos) {
        this.label = Objects.requireNonNull(label, "label");
        this.drainEnabled = drainEnabled;
        this.budget = budget;
        this.sliceNanos = sliceNanos;
    }

    /** @return the state for a ship in production: the drain on unless the property says {@code off} */
    static VsCapitalDragState forShip(String label) {
        return new VsCapitalDragState(label, !"off".equalsIgnoreCase(System.getProperty(DRAIN_PROPERTY, "")),
                VsDisabledDragQueue.DRAIN_BUDGET, VsDisabledDragQueue.DRAIN_SLICE_NANOS);
    }

    /** @return whether this ship's Valkyrien Skies aerodynamics have been turned off */
    boolean disabled() {
        return disabled;
    }

    /** @return the handle on the controller's queue, or null before the aerodynamics are off */
    VsDisabledDragQueue queue() {
        return queue;
    }

    /**
     * One tick's work for one ship.
     *
     * @param bound the ship's voxel bound, or null while she has none
     * @param controller her drag controller, asked for only when the aerodynamics are about to go off
     * @return true when this call turned the aerodynamics off
     */
    boolean reconcile(AABBic bound, Supplier<DragController> controller) {
        if (!disabled) {
            if (!VsCapitalAerodynamics.applies(bound)) {
                return false;
            }
            DragController drag = controller.get();
            VsCapitalAerodynamics.disable(drag);
            disabled = true;
            attach(drag);
            drain();
            return true;
        }
        drain();
        return false;
    }

    private void attach(DragController drag) {
        if (!drainEnabled) {
            LOGGER.info("ADR-0082 Amendment 2: the drag queue drain is switched off (-D{}=off) for {};"
                    + " its queue will grow with every block change", DRAIN_PROPERTY, label);
            return;
        }
        queue = VsDisabledDragQueue.attach(drag, budget, sliceNanos, System::nanoTime);
        if (queue.available()) {
            LOGGER.info("ADR-0082 Amendment 2: draining the disabled drag controller's block-change queue for {},"
                    + " up to {} events and {} ms a tick", label, budget, sliceNanos == Long.MAX_VALUE
                    ? "unlimited" : sliceNanos / 1_000_000.0);
        } else {
            LOGGER.warn("ADR-0082 Amendment 2: the disabled drag controller's block-change queue for {} cannot"
                    + " be drained, so it will grow with every block change (Issue #338): {}", label,
                    queue.unavailableReason());
        }
    }

    private void drain() {
        if (queue == null || !queue.available()) {
            return;
        }
        passes++;
        long started = System.nanoTime();
        int removed = queue.drain();
        if (removed > 0) {
            long nanos = System.nanoTime() - started;
            removedSinceSummary += removed;
            passesWithEventsSinceSummary++;
            nanosSinceSummary += nanos;
            peakPass = Math.max(peakPass, removed);
            peakNanos = Math.max(peakNanos, nanos);
            if (queue.limited()) {
                budgetHitsSinceSummary++;
                if (!announcedBacklog) {
                    announcedBacklog = true;
                    LOGGER.info("ADR-0082 Amendment 2: {} has more block-change events queued than one tick's drain"
                            + " takes ({} events or {} ms); it removes that much a tick until the queue is empty",
                            label, budget, sliceNanos == Long.MAX_VALUE ? "unlimited" : sliceNanos / 1_000_000.0);
                }
            }
        }
        if (passes % SUMMARY_PASSES == 0) {
            if (removedSinceSummary > 0) {
                LOGGER.info("ADR-0082 Amendment 2: {} drained {} block-change events in the last {} ticks (most in"
                        + " one tick {}, limit reached {} times, {} drained in all); the {} ticks that removed"
                        + " any took {} us on average and {} us at most", label, removedSinceSummary,
                        SUMMARY_PASSES, peakPass, budgetHitsSinceSummary, queue.removedTotal(),
                        passesWithEventsSinceSummary, nanosSinceSummary / passesWithEventsSinceSummary / 1_000,
                        peakNanos / 1_000);
            }
            removedSinceSummary = 0;
            peakPass = 0;
            budgetHitsSinceSummary = 0;
            passesWithEventsSinceSummary = 0;
            nanosSinceSummary = 0;
            peakNanos = 0;
        }
    }
}
