package dev.voidcraft.adapter.vs;

import java.util.Locale;
import java.util.Objects;
import java.util.function.LongSupplier;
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
 * voxel bound turns the aerodynamics off, once. Every call after that removes up to
 * {@link VsDisabledDragQueue#DRAIN_BUDGET} queued events or {@link VsDisabledDragQueue#DRAIN_SLICE_NANOS}
 * of them, once the gate below is open. A ship below the capital size costs one bound test; a capital
 * ship costs one attachment lookup, one identity comparison and, with an empty queue, one failed
 * {@code poll}. The class is the whole of the policy and holds no Valkyrien Skies ship, so
 * {@code VsCapitalDragStateTest} runs it against fakes with the pinned controller's shape, and
 * {@code VsCapitalDragRealControllerTest} against the pinned controller itself.
 *
 * <p><b>The gate (never a second consumer).</b> The engine's own {@code physTick} drains this queue too,
 * and only while the controller is enabled. A step that began before {@code disableDrag()} has read the
 * flag already and keeps draining to the end of its loop, however long that takes (over a minute on the
 * Cosco), without checking again; a drain here that took its last event between that loop's
 * {@code isEmpty()} and {@code poll()} would crash the engine's physics thread
 * ({@link VsDisabledDragQueue} says how). So no drain runs until the adapter's physics callback has fired
 * {@value #PHYSICS_FIRINGS_BEFORE_DRAIN} times since the controller was disabled, counted from a reading taken
 * <i>after</i> {@code disableDrag()} returned. The engine fires that callback at the start of each physics
 * step, before any ship's {@code physTick}, and runs steps one after another on one thread. Every firing of
 * the step that was in flight is therefore already in that reading, so one more firing is a later step's,
 * which started after the in-flight {@code physTick} returned; and if the engine's order were the other way
 * round, a firing after the reading would still be that step's or a later one's, after its listeners. That
 * holds for any number of physics levels; the rest of the count is margin. The early flood is the engine's own
 * in-flight step's to take. The gate closes again, with the same count, whenever a ship's controller is
 * replaced.
 *
 * <p><b>The controller can be replaced.</b> The engine builds a new drag controller, enabled, whenever it
 * makes a new ship object, which it does for a ship that left the loaded set and came back (a
 * dimension change is one way). {@link #reconcile} therefore looks the controller up every tick and
 * compares identity; a new one is disabled and attached afresh, and the old one's queue is let go.
 *
 * <p><b>Switch.</b> {@code -Dvoidcraft.capitalDragQueue=off} (or {@code false}) leaves the queue alone,
 * which is what the controller did before Amendment 2. It exists so one build can be measured with and
 * without the drain; it is not a setting a server should need. {@code on} and {@code true} are the
 * default; any other value is logged and leaves the drain on.
 *
 * <p><b>If anything ever re-enables a controller after a drain,</b> its block and face maps are stale
 * (it applies only events queued after the re-enable) and it would compute drag and lift from the
 * geometry the ship had when it was disabled. Nothing does: the pinned core calls
 * {@code enableDrag}, {@code enableLift} and {@code enableRotDrag} nowhere, and the adapter does not.
 */
final class VsCapitalDragState {

    /** The system property that switches the drain off when it is {@code off} or {@code false}. */
    static final String DRAIN_PROPERTY = "voidcraft.capitalDragQueue";

    /** Reconciliations between two summary lines in the log: about a minute of server ticks. */
    static final long SUMMARY_PASSES = 1_200;

    /** Physics-callback firings that must follow a disable before the first drain; see the class comment. */
    static final long PHYSICS_FIRINGS_BEFORE_DRAIN = 4;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/vs-drag-queue");

    private final String label;
    private final boolean drainEnabled;
    private final int budget;
    private final long sliceNanos;
    private final LongSupplier clock;

    private boolean disabled;
    private boolean qualified;
    private long knownBlocks;
    private final VsOccupiedBlockCount.Cache workload = new VsOccupiedBlockCount.Cache();
    private DragController controller;
    private VsDisabledDragQueue queue;
    private long gateOpensAtFiring;
    private long gatedReconciliations;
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
        this(label, drainEnabled, budget, Long.MAX_VALUE, System::nanoTime);
    }

    /**
     * @param label how the log names the ship
     * @param drainEnabled whether to drain the queue after disabling the controller
     * @param budget the most events one pass removes
     * @param sliceNanos the most time one pass spends removing them
     * @param clock the nanosecond clock a pass reads to hold its slice
     */
    VsCapitalDragState(String label, boolean drainEnabled, int budget, long sliceNanos, LongSupplier clock) {
        this.label = Objects.requireNonNull(label, "label");
        this.drainEnabled = drainEnabled;
        this.budget = budget;
        this.sliceNanos = sliceNanos;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** @return the state for a ship in production: the drain on unless the property says it is off */
    static VsCapitalDragState forShip(String label) {
        return forShip(label, System::nanoTime);
    }

    /**
     * The production state with a clock of the caller's, which is how a test holds the time slice still.
     *
     * @param label how the log names the ship
     * @param clock the nanosecond clock a pass reads
     * @return the state, with {@link VsDisabledDragQueue#DRAIN_BUDGET} and
     *     {@link VsDisabledDragQueue#DRAIN_SLICE_NANOS} and the drain as the property says
     */
    static VsCapitalDragState forShip(String label, LongSupplier clock) {
        return new VsCapitalDragState(label, drainEnabledBy(System.getProperty(DRAIN_PROPERTY)),
                VsDisabledDragQueue.DRAIN_BUDGET, VsDisabledDragQueue.DRAIN_SLICE_NANOS, clock);
    }

    /**
     * What the switch's value means: {@code off} and {@code false} switch the drain off, {@code on}, {@code true}
     * and nothing switch it on (case and surrounding space are ignored). Any other value is logged, and leaves
     * the drain on, because a typo should not silently turn a safety off.
     *
     * @param value the property's value, or null when it is not set
     * @return whether the drain is on
     */
    static boolean drainEnabledBy(String value) {
        if (value == null) {
            return true;
        }
        String normal = value.strip().toLowerCase(Locale.ROOT);
        switch (normal) {
            case "", "on", "true":
                return true;
            case "off", "false":
                return false;
            default:
                LOGGER.warn("ADR-0082 Amendment 2: -D{}='{}' is not one of on, off, true or false; the drag queue"
                        + " drain stays on", DRAIN_PROPERTY, value);
                return true;
        }
    }

    /** @return whether this ship's Valkyrien Skies aerodynamics have been turned off */
    boolean disabled() {
        return disabled;
    }

    /** Records a real count or a materialized build before any of its sections are committed. */
    void prepare(long blocks) {
        if (blocks < 0) { throw new IllegalArgumentException("negative hull workload"); }
        knownBlocks = Math.max(knownBlocks, blocks);
        qualified |= VsCapitalAerodynamics.applies(null, knownBlocks);
        if (qualified) { workload.forget(); }
    }

    /** Restores the persisted classification; an absent/incomplete current count never demotes a capital. */
    void retainQualification() {
        qualified = true;
        workload.forget();
    }

    long knownBlocks() { return knownBlocks; }

    boolean qualified() { return qualified || disabled; }

    VsOccupiedBlockCount.Cache workload() { return workload; }

    /** @return the handle on the controller's queue, or null before the aerodynamics are off */
    VsDisabledDragQueue queue() {
        return queue;
    }

    /** @return whether the current flood has been announced in the log, which the queue emptying resets */
    boolean announcedBacklog() {
        return announcedBacklog;
    }

    /**
     * One tick's work for one ship.
     *
     * @param bound the ship's voxel bound, or null while she has none
     * @param current her drag controller as the engine holds it now; asked for only once she is capital
     * @param physicsFirings how many times the adapter's physics callback has fired in all, never decreasing;
     *     read again after a controller is switched off, and on each tick while the gate is shut
     * @return true when this call turned a controller's aerodynamics off: the first time, or again because
     *     the engine gave her a new controller
     */
    boolean reconcile(AABBic bound, Supplier<DragController> current, LongSupplier physicsFirings) {
        if (!qualified() && !VsCapitalAerodynamics.applies(bound, knownBlocks)) { return false; }
        DragController now = current.get();
        if (now == null) { return false; }
        if (protect(bound, () -> now, physicsFirings)) {
            return true;
        }
        if (disabled) { drain(physicsFirings); }
        return false;
    }

    /**
     * Protects a new/replacement controller before its first physics frame. This path never drains a queue;
     * normal reconciliation still waits for the four physics firings even when the disable happened early.
     */
    boolean protect(AABBic bound, Supplier<DragController> current, LongSupplier physicsFirings) {
        if (!qualified() && !VsCapitalAerodynamics.applies(bound, knownBlocks)) {
            return false;
        }
        DragController now = current.get();
        if (now == null) {
            return false;
        }
        if (!disabled) {
            switchOff(now, physicsFirings);
            return true;
        }
        if (now != controller) {
            LOGGER.warn("ADR-0082 Amendment 2: {} has a new drag controller (the engine made her a new ship"
                    + " object, as it does when a ship leaves the loaded set and returns, after a dimension"
                    + " change for one); it starts enabled, so it is switched off again and its queue is taken"
                    + " over", label);
            switchOff(now, physicsFirings);
            return true;
        }
        return false;
    }

    private void switchOff(DragController drag, LongSupplier physicsFirings) {
        VsCapitalAerodynamics.disable(drag);
        disabled = true;
        qualified = true;
        workload.forget();
        controller = drag;
        // Counted from after the flag is written (see the class comment): a reading taken before could miss
        // firings that land while the switches are being thrown.
        gateOpensAtFiring = physicsFirings.getAsLong() + PHYSICS_FIRINGS_BEFORE_DRAIN;
        gatedReconciliations = 0;
        announcedBacklog = false;
        queue = null;
        if (!drainEnabled) {
            LOGGER.info("ADR-0082 Amendment 2: the drag queue drain is switched off (-D{}) for {}; its queue will"
                    + " grow with every block change", DRAIN_PROPERTY, label);
            return;
        }
        queue = VsDisabledDragQueue.attach(drag, budget, sliceNanos, clock);
        if (queue.available()) {
            LOGGER.info("ADR-0082 Amendment 2: draining the disabled drag controller's block-change queue for {},"
                    + " up to {} events and {} ms a tick, once {} physics steps have passed", label, budget,
                    sliceNanos == Long.MAX_VALUE ? "unlimited" : sliceNanos / 1_000_000.0,
                    PHYSICS_FIRINGS_BEFORE_DRAIN);
        } else {
            LOGGER.warn("ADR-0082 Amendment 2: the disabled drag controller's block-change queue for {} cannot"
                    + " be drained, so it will grow with every block change (Issue #338): {}", label,
                    queue.unavailableReason());
        }
    }

    private void drain(LongSupplier physicsFirings) {
        if (queue == null || !queue.available()) {
            return;
        }
        long firings = physicsFirings.getAsLong();
        if (firings < gateOpensAtFiring) {
            if (++gatedReconciliations == SUMMARY_PASSES) {
                LOGGER.warn("ADR-0082 Amendment 2: the drag queue drain for {} has waited {} ticks for the physics"
                        + " callback to fire {} more times and the engine's own step to return; until it does the"
                        + " queue is not drained", label, SUMMARY_PASSES, gateOpensAtFiring - firings);
            }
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
        if (!queue.limited()) {
            // The queue is empty: the next flood is a new one, and is announced.
            announcedBacklog = false;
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
