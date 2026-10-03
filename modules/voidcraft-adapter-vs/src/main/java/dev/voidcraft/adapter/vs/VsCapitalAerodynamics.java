package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.ship.CapitalHullBound;
import java.util.Objects;
import org.joml.primitives.AABBic;
import org.valkyrienskies.core.api.ships.DragController;

/**
 * ADR-0082: a capital hull flies without Valkyrien Skies' aerodynamics.
 *
 * <p>Valkyrien Skies gives every ship a drag controller that, on every physics step (three a game
 * tick), walks maps of the ship's blocks and their exposed faces to compute drag and lift. That is
 * work in proportion to the hull, sixty times a second. On the USS Cosco (1.18 million blocks, a
 * ship of rooms and corridors, so a great many exposed faces) it held the physics thread in the
 * controller's {@code physTick} in eight thread dumps of nine, the engine logged "Too many game
 * frames in the game frame queue" once a tick, and the server ran at about one tick a second. Its
 * config switch {@code enableDrag = false} does not help: the controller still walks the maps. Only
 * the controller's own {@link DragController#disableDrag()} makes its {@code physTick} return at
 * once.
 *
 * <p>Voidcraft flies its ships itself (the Helm, the autopilot, lift engines for weight), and no
 * Voidcraft system reads Valkyrien Skies' drag or lift, so a capital hull loses nothing it uses. A
 * hull is capital here by its voxel bound, which Valkyrien Skies keeps and which costs nothing to
 * read, never by counting its blocks. Smaller hulls keep the aerodynamics they fly with today.
 *
 * <p><b>The queue a disabled controller leaves behind.</b> A disabled controller still queues an event
 * for every block change on the ship and removes events only while enabled, so without more its queue
 * holds one entry per block changed after it was disabled: whatever part of the hull streamed in after
 * that and was not already taken by a physics step in flight, then one per block broken, placed or
 * repaired, for as long as the ship lives (measured: exactly one per change, 72 bytes each). Issue #338
 * (Amendment 2) bounds it: {@link VsCapitalDragState} empties up to {@link VsDisabledDragQueue#DRAIN_BUDGET}
 * of those events each tick, with the controller still disabled, so a capital hull pays neither the walk
 * nor an unbounded queue.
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
        if (voxels == null) {
            return false;
        }
        return CapitalHullBound.reaches((long) voxels.maxX() - voxels.minX(), (long) voxels.maxY() - voxels.minY(),
                (long) voxels.maxZ() - voxels.minZ());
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
