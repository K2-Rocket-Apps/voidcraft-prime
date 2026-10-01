package dev.voidcraft.adapter.vs;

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
 * <p><b>Stated limit.</b> A disabled controller still queues an event for every block change on the
 * ship and drains that queue only while enabled, so the queue holds one entry per block changed
 * after it was disabled: about the whole hull once for a hull disabled as it streams in (the
 * Cosco's 1.18 million, tens of megabytes), then one per block broken, placed or repaired. The ship
 * is deleted with the scenario that built it, and the queue with it.
 */
final class VsCapitalAerodynamics {

    /**
     * A voxel bound of at least this many cells is a capital hull. 4,000,000 is about 160³. The
     * Endeavour, the largest fitted hull below the capital class, spans about 50 × 30 × 12 blocks,
     * a few tens of thousands of cells; the Cosco's bound is 21.7 million.
     */
    static final long CAPITAL_BOUND_CELLS = 4_000_000L;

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
        long x = (long) voxels.maxX() - voxels.minX();
        long y = (long) voxels.maxY() - voxels.minY();
        long z = (long) voxels.maxZ() - voxels.minZ();
        if (x <= 0 || y <= 0 || z <= 0) {
            return false;
        }
        // Each side is at most 2^32; a product past the threshold is decided before it can overflow.
        if (x >= CAPITAL_BOUND_CELLS || y >= CAPITAL_BOUND_CELLS || z >= CAPITAL_BOUND_CELLS) {
            return true;
        }
        long xy = x * y;
        return xy >= CAPITAL_BOUND_CELLS || xy * z >= CAPITAL_BOUND_CELLS;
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
