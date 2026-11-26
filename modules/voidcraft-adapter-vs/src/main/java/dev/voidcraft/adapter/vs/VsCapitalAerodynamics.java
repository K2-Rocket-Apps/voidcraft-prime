package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.ship.CapitalHullBound;
import java.util.Objects;
import org.joml.primitives.AABBic;
import org.valkyrienskies.core.api.ships.DragController;

/**
 * ADR-0082: a capital hull flies without Valkyrien Skies' aerodynamics.
 *
 * <p>Valkyrien Skies gives every ship a drag controller, and its {@code physTick} runs three times a
 * game tick. With drag on and nothing queued, a step returns early while the ship is at rest in still
 * air and costs about 7 to 8.5 ms moving at 10 m/s over the Tempest's blocks (an in-process harness, {@code
 * verification/issue-338-drag-queue/}). What costs far more is the queue: the same {@code physTick}
 * applies every queued block change to the controller's block and exposed-face maps, scanning the face
 * sets as it goes. On the USS Cosco (1.18 million blocks, a ship of rooms and corridors, so a great many
 * exposed faces) a step doing that held the physics thread in {@code physTick} in eight thread dumps of
 * nine, the engine logged "Too many game frames in the game frame queue" once a tick, and the server ran
 * at about one tick a second. ADR-0082 first described this as a walk over the maps on every step;
 * Amendment 2 says why that is incomplete. The config switch {@code enableDrag = false} does not help:
 * the controller still runs. Only the controller's own {@link DragController#disableDrag()} makes its
 * {@code physTick} return at once. ({@code disableLift()} does nothing in this release: the lift flag
 * is written and never read.)
 *
 * <p>Voidcraft flies its ships itself (the Helm, the autopilot, lift engines for weight), and no
 * Voidcraft system reads Valkyrien Skies' drag or lift, so a capital hull loses nothing it uses. A
 * hull qualifies by its cheap voxel bound or its known occupied workload. The build supplies an already
 * materialized count before streaming; older saves use a bounded resident-section count at load. Smaller
 * hulls keep the aerodynamics they fly with today (Amendment 3).
 *
 * <p><b>The queue a disabled controller leaves behind.</b> A disabled controller still queues an event
 * for every block change on the ship and removes events only while enabled, so without more its queue
 * gains one entry per block changed after it was disabled, for as long as the ship lives (measured:
 * exactly one per change, 72 bytes each), and holds besides whatever part of the hull streamed in after
 * the disable and was not taken by the physics step that was already running. Issue #338 (Amendment 2)
 * bounds it: {@link VsCapitalDragState} empties up to {@link VsDisabledDragQueue#DRAIN_BUDGET} of those
 * events or {@link VsDisabledDragQueue#DRAIN_SLICE_NANOS} of time each tick, once that running step has
 * returned (the drain is never a second consumer of the engine's own loop), with the controller still
 * disabled, so a capital hull pays neither the aerodynamics nor an unbounded queue.
 */
final class VsCapitalAerodynamics {

    /**
     * A voxel bound of at least this many cells is a capital hull. The value is
     * {@link CapitalHullBound#CELLS}, which the generators' inventory test reads too (ADR-0082, amended for
     * Issue #337).
     */
    static final long CAPITAL_BOUND_CELLS = CapitalHullBound.CELLS;

    private VsCapitalAerodynamics() {
    }

    /**
     * Whether a ship's voxel bound makes it a capital hull.
     *
     * @param voxels the ship's voxel bound, or null while it has none
     * @return true when the bound holds at least {@link #CAPITAL_BOUND_CELLS} cells
     */
    static boolean applies(AABBic voxels) {
        return applies(voxels, 0L);
    }

    /** Includes the already materialized build or a bounded count of resident occupied cells. */
    static boolean applies(AABBic voxels, long knownBlocks) {
        return knownBlocks >= CapitalHullBound.WORKLOAD_BLOCKS || voxels != null
                && CapitalHullBound.reaches((long) voxels.maxX() - voxels.minX(),
                        (long) voxels.maxY() - voxels.minY(), (long) voxels.maxZ() - voxels.minZ());
    }

    /** A smaller bound cannot possibly contain the workload cutoff, so it needs no occupancy read. */
    static boolean couldReachWorkload(AABBic voxels) {
        if (!VsOccupiedBlockCount.valid(voxels)) { return false; }
        long x = (long) voxels.maxX() - voxels.minX();
        long y = (long) voxels.maxY() - voxels.minY();
        long z = (long) voxels.maxZ() - voxels.minZ();
        long cutoff = CapitalHullBound.WORKLOAD_BLOCKS;
        return x >= cutoff || y >= cutoff || z >= cutoff || x * y >= cutoff || x * y * z >= cutoff;
    }

    /**
     * Turns off every aerodynamic term the controller applies: drag, lift and rotational drag.
     *
     * @param controller the ship's drag controller
     */
    static void disable(DragController controller) {
        Objects.requireNonNull(controller, "controller");
        controller.disableDrag();
        controller.disableLift();
        controller.disableRotDrag();
    }
}
